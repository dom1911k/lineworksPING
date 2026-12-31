package com.dominic.lineworksping

import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.BatteryManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log

/**
 * Listens to notifications posted by other apps. For each notification from a
 * monitored app, it decides whether the message is important and, if so, posts
 * a heads-up alert. Requires the user to grant "Notification access" in Settings.
 */
class PingNotificationListenerService : NotificationListenerService() {

    private lateinit var settings: SettingsStore
    private lateinit var classifier: NotificationClassifier
    private var tts: TtsSpeaker? = null

    /** Recent sender+text signatures -> time, to drop duplicate re-posts. */
    private val recentPings = HashMap<String, Long>()

    override fun onCreate() {
        super.onCreate()
        settings = SettingsStore(this)
        classifier = NotificationClassifier(settings)
        tts = TtsSpeaker(this)
        Notifier.ensureChannel(this, settings)
        EventLog.load(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        connected = false
        tts?.shutdown()
        tts = null
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected = true
        logNote(getString(R.string.log_listener_connected))
        Snooze.restore(this)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected = false
        logNote(getString(R.string.log_listener_disconnected))
        requestRebind(ComponentName(this, PingNotificationListenerService::class.java))
    }

    /** Clears our ping once the original message was read or swiped away. */
    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        sbn ?: return
        if (reason !in READ_REASONS) return
        // LINE WORKS seems to withdraw notifications early while its PC client is active. That
        // doesn't mean the message was read, so a quick removal must not clear the ping.
        if (sbn.packageName != GMAIL_PACKAGE && System.currentTimeMillis() - sbn.postTime < MIN_READ_MS) return
        val nm = getSystemService(NotificationManager::class.java)
        nm.activeNotifications.filter { it.tag == sbn.key }.forEach { nm.cancel(it.tag, it.id) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        try {
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return

            val monitored = pkg in settings.monitoredPackages
            if (monitored) settings.lastEventTime = System.currentTimeMillis()
            if (!settings.enabled) return
            if (!monitored && !settings.logAllApps) return

            val isSummary = sbn.notification != null &&
                sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0

            val reason = if (monitored && !isSummary) {
                classifier.classify(sbn)
            } else {
                PingReason.NONE
            }

            val (rawTitle, rawText) = extractText(sbn)
            val bigText = sbn.notification?.extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
            val mail = if (pkg == GMAIL_PACKAGE) parseMailPing("$rawText\n$bigText") else null
            val title = if (mail != null) getString(R.string.mail_title, mail.sender) else rawTitle
            val text = mail?.subject ?: rawText

            val important = reason != PingReason.NONE && reason != PingReason.MAIL_MAYBE
            // Apps often re-post/update the same notification, firing this twice.
            // Ignore a repeat of the same sender+text within a short window.
            // Gmail does so whenever another mail arrives; its raw text has the time, so it's unique.
            val duplicate = reason != PingReason.NONE &&
                isDuplicate(pkg, rawTitle, rawText, if (mail != null) MAIL_DEDUPE_WINDOW_MS else DEDUPE_WINDOW_MS)

            // Count each important message once (skip duplicate re-posts).
            if (!duplicate && (reason == PingReason.DIRECT_MESSAGE || reason == PingReason.MENTION)) {
                settings.recordImportant(reason == PingReason.MENTION)
            }

            // Auto-silence conditions.
            val suppressedByCharging = settings.silenceWhileCharging && isPluggedIn()
            val suppressedByWifi = settings.silenceOnOfficeWifi && onOfficeWifi()
            val suppressedBySnooze = settings.isSnoozed()
            val suppressed = suppressedByCharging || suppressedByWifi || suppressedBySnooze

            val sender = mail?.sender ?: splitSender(text).first.ifBlank { title }
            if (important && !duplicate && suppressedBySnooze) {
                settings.missedSenders += sender.replace('\n', ' ')
            }

            if (reason == PingReason.MAIL_MAYBE && !duplicate) {
                val openMail = Notifier.openChatIntent(this, pkg, sbn.notification?.contentIntent)
                Notifier.notifyMaybe(this, title, text, openMail, sbn.key)
            }

            var pinged = false
            if (important && !duplicate && !suppressed) {
                // Don't take over the screen or talk during a phone or video call.
                val inCall = getSystemService(AudioManager::class.java).mode != AudioManager.MODE_NORMAL
                val takeover = settings.fullScreenAlert && !inCall
                val openChat = Notifier.openChatIntent(this, pkg, sbn.notification?.contentIntent)
                val id = Notifier.nextId()
                pinged = Notifier.notifyImportant(
                    this, settings, title, text, openChat, sbn.key, id, fullScreen = takeover
                )
                if (pinged) Repeat.start(this, sbn.key, id)
                Log.d(TAG, "Important notification ($reason) from $pkg, shown=$pinged")
                // The notification's full-screen intent only fires when the screen is
                // off/locked. With "Display over other apps" granted we can launch the
                // takeover directly, so it shows even while the phone is in use.
                if (takeover && Settings.canDrawOverlays(this)) {
                    launchFullScreenAlert(AlertActivity.intent(this, title, text, openChat, sbn.key, id))
                }
                if (settings.readAloud && !inCall) {
                    tts?.speak(buildSpokenText(reason, sender, if (mail != null) text else splitSender(text).second))
                }
            }

            val decision = when {
                !monitored -> getString(R.string.decision_not_monitored)
                isSummary -> getString(R.string.decision_group_summary)
                reason == PingReason.NONE -> getString(R.string.decision_normal)
                duplicate -> getString(R.string.decision_duplicate)
                reason == PingReason.MAIL_MAYBE -> getString(R.string.decision_mail_maybe)
                suppressedBySnooze -> getString(R.string.decision_snoozed)
                suppressedByCharging -> getString(R.string.decision_charging)
                suppressedByWifi -> getString(R.string.decision_wifi)
                reason == PingReason.DIRECT_MESSAGE -> getString(R.string.decision_ping_dm)
                reason == PingReason.MENTION -> getString(R.string.decision_ping_mention)
                reason == PingReason.VIP -> getString(R.string.decision_ping_vip)
                reason == PingReason.MAIL -> getString(R.string.decision_ping_mail)
                else -> getString(R.string.decision_normal)
            }
            EventLog.add(
                EventLog.Entry(
                    time = System.currentTimeMillis(),
                    pkg = pkg,
                    label = appLabel(pkg),
                    text = buildString {
                        if (title.isNotBlank()) append(title)
                        if (text.isNotBlank()) {
                            if (isNotEmpty()) append(" — ")
                            append(text)
                        }
                    }.take(140),
                    decision = decision,
                    pinged = pinged,
                    detail = buildDetail(sbn, decision),
                    important = important && !duplicate
                )
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to process notification", e)
        }
    }

    private fun extractText(sbn: StatusBarNotification): Pair<String, String> {
        val extras = sbn.notification?.extras ?: return "" to ""
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        return title to text
    }

    /** A raw dump of the notification's key fields, used to diagnose DM vs group. */
    private fun buildDetail(sbn: StatusBarNotification, decision: String): String {
        val e = sbn.notification?.extras ?: return ""
        val hasGroupFlag = e.containsKey(Notification.EXTRA_IS_GROUP_CONVERSATION)
        val isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION, false)
        return buildString {
            appendLine("package: ${sbn.packageName}")
            appendLine("decision: $decision")
            appendLine("category: ${sbn.notification?.category}")
            appendLine("template: ${e.getString(Notification.EXTRA_TEMPLATE)}")
            appendLine("isGroupConversation: ${if (hasGroupFlag) isGroup.toString() else "(not set)"}")
            appendLine("hasMessagingStyle: ${e.containsKey(Notification.EXTRA_MESSAGES)}")
            appendLine("title: ${e.getCharSequence(Notification.EXTRA_TITLE)}")
            appendLine("text: ${e.getCharSequence(Notification.EXTRA_TEXT)}")
            appendLine("bigText: ${e.getCharSequence(Notification.EXTRA_BIG_TEXT)}")
            appendLine("subText: ${e.getCharSequence(Notification.EXTRA_SUB_TEXT)}")
            appendLine("conversationTitle: ${e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)}")
        }.trimEnd()
    }

    /** True if this exact sender+text was already pinged within the dedupe window. */
    private fun isDuplicate(pkg: String, title: String, text: String, windowMs: Long): Boolean {
        val signature = "$pkg$title$text"
        val now = System.currentTimeMillis()
        val previous = recentPings[signature]
        val duplicate = previous != null && (now - previous) < windowMs
        if (!duplicate) recentPings[signature] = now
        if (recentPings.size > 200) {
            recentPings.entries.removeAll { now - it.value > 60_000L }
        }
        return duplicate
    }

    /** True if connected to a configured office Wi-Fi (fails open if SSID unknown). */
    private fun onOfficeWifi(): Boolean {
        val ssid = WifiInfoHelper.currentSsid(this) ?: return false
        return settings.officeSsids.any { it.equals(ssid, ignoreCase = true) }
    }

    /** Builds a natural spoken sentence for text-to-speech. */
    private fun buildSpokenText(reason: PingReason, sender: String, message: String): String {
        val lead = when (reason) {
            PingReason.MENTION -> R.string.tts_mention
            PingReason.VIP -> R.string.tts_vip
            PingReason.MAIL -> R.string.tts_mail
            else -> R.string.tts_dm
        }
        return "${getString(lead, sender)}. $message"
    }

    /** True if the phone is currently plugged into any charger (AC/USB/wireless). */
    private fun isPluggedIn(): Boolean {
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = status?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return plugged != 0
    }

    private fun launchFullScreenAlert(alert: Intent) {
        try {
            startActivity(alert.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch full-screen alert", e)
        }
    }

    private fun appLabel(pkg: String): String = try {
        val pm = packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    private fun logNote(note: String) {
        EventLog.add(
            EventLog.Entry(
                time = System.currentTimeMillis(),
                pkg = "",
                label = "",
                text = note,
                decision = "",
                pinged = false
            )
        )
    }

    companion object {
        private const val TAG = "LineWorksPing"
        private const val MAIL_DEDUPE_WINDOW_MS = 24 * 60 * 60_000L
        private const val DEDUPE_WINDOW_MS = 8_000L
        private const val MIN_READ_MS = 15_000L
        private val READ_REASONS =
            setOf(REASON_CLICK, REASON_CANCEL, REASON_APP_CANCEL, REASON_APP_CANCEL_ALL)

        /** Whether Android is delivering notifications right now; false again if the process dies. */
        @Volatile
        var connected = false
            private set
    }
}
