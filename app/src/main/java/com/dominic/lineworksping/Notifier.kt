package com.dominic.lineworksping

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import java.util.concurrent.atomic.AtomicInteger

/**
 * Posts the "important" alert as a real, high-importance notification so it
 * shows an on-screen heads-up pop-up, plays the chosen sound, vibrates, and can
 * bypass Do Not Disturb.
 *
 * A notification channel's sound / DND behaviour is fixed at creation time and
 * cannot be edited afterwards, so the channel id is derived from the current
 * (sound, bypassDnd, ringOnSilent) settings. Changing either creates a fresh channel and the
 * stale ones are removed.
 */
object Notifier {

    private const val CHANNEL_PREFIX = "ping_v2_"
    private const val MISSED_CHANNEL = "missed_while_paused"
    private const val MISSED_ID = 1
    private const val PROBLEM_CHANNEL = "not_listening"
    private const val PROBLEM_ID = 2
    // Starts from the clock, so a restarted app never reuses the id of a ping still showing.
    private val idGenerator = AtomicInteger((System.currentTimeMillis() / 1000).toInt())
    private val vibration = longArrayOf(0, 250, 150, 250)

    fun nextId(): Int = idGenerator.incrementAndGet()

    /** Creates (if needed) and returns the id of the channel matching current settings. */
    fun ensureChannel(context: Context, settings: SettingsStore): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        val soundUri = PingPlayer.resolveUri(settings)
        // A channel's DND-bypass is fixed at creation and only "sticks" if DND access
        // is already granted, so the granted state is part of the channel identity:
        // flipping access on later yields a new channel that can actually bypass.
        val bypass = settings.bypassDnd && nm.isNotificationPolicyAccessGranted
        val usage = if (settings.ringOnSilent) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_NOTIFICATION
        val channelId = CHANNEL_PREFIX + Integer.toHexString(("$soundUri|$bypass|$usage").hashCode())

        if (nm.getNotificationChannel(channelId) == null) {
            // Drop any earlier channels of ours so the system settings list stays clean.
            nm.notificationChannels
                .filter { it.id.startsWith(CHANNEL_PREFIX) && it.id != channelId }
                .forEach { nm.deleteNotificationChannel(it.id) }

            val channel = NotificationChannel(
                channelId,
                context.getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_desc)
                val attrs = AudioAttributes.Builder()
                    .setUsage(usage)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                setSound(soundUri, attrs)
                enableVibration(true)
                vibrationPattern = vibration
                enableLights(true)
                // Only honoured if the app has been granted Do Not Disturb access.
                setBypassDnd(bypass)
            }
            nm.createNotificationChannel(channel)
        }
        return channelId
    }

    /**
     * What tapping a ping does: the source app's own tap action, which opens the actual chat,
     * or else just that app, or else this one.
     */
    fun openChatIntent(context: Context, sourcePackage: String, sourceIntent: PendingIntent?): PendingIntent =
        sourceIntent ?: PendingIntent.getActivity(
            context, 0,
            context.packageManager.getLaunchIntentForPackage(sourcePackage)
                ?: Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    /**
     * Posts an important-message heads-up notification. Returns true if it was shown.
     * [tag] is the source notification's key, so the ping can be cleared along with it.
     */
    fun notifyImportant(
        context: Context,
        settings: SettingsStore,
        title: String,
        text: String,
        openChat: PendingIntent,
        tag: String? = null,
        notificationId: Int = nextId(),
        fullScreen: Boolean = false
    ): Boolean {
        val channelId = ensureChannel(context, settings)

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_ping)
            .setContentTitle(title.ifBlank { context.getString(R.string.app_name) })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setColor(0xFFFF1744.toInt())
            .setAutoCancel(true)
            .setContentIntent(openChat)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Temporary pause that expires on its own, so it can't be left off.
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_short),
                snoozeIntent(context, Snooze.MINUTES_SHORT, notificationId, tag)
            )
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_long),
                snoozeIntent(context, Snooze.MINUTES_LONG, notificationId, tag)
            )
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_sleep),
                snoozeIntent(context, Snooze.MINUTES_SLEEP, notificationId, tag)
            )

        if (settings.hideTextWhenLocked) {
            builder.setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setPublicVersion(
                NotificationCompat.Builder(context, channelId)
                    .setSmallIcon(R.drawable.ic_stat_ping)
                    .setContentTitle(title)
                    .setContentText(context.getString(R.string.text_hidden))
                    .build()
            )
        }

        // Full-screen takeover: launches AlertActivity, and pops over the lock screen.
        if (fullScreen) {
            val fsIntent = AlertActivity.intent(context, title, text, openChat, tag, notificationId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val fsPendingIntent = PendingIntent.getActivity(
                context, 1, fsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setFullScreenIntent(fsPendingIntent, true)
        }

        return post(context, tag, notificationId, builder)
    }

    /** Silent summary of who wrote during a pause: it can end at night, so it mustn't wake anyone. */
    fun notifyMissed(context: Context, senders: List<String>) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                MISSED_CHANNEL, context.getString(R.string.missed_channel), NotificationManager.IMPORTANCE_LOW
            )
        )
        val names = senders.groupingBy { it }.eachCount()
            .map { (name, count) -> if (count > 1) "$name ($count)" else name }.joinToString()
        val builder = NotificationCompat.Builder(context, MISSED_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ping)
            .setContentTitle(
                context.resources.getQuantityString(R.plurals.missed_title, senders.size, senders.size)
            )
            .setContentText(names)
            .setStyle(NotificationCompat.BigTextStyle().bigText(names))
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 2, Intent(context, RecentActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        post(context, null, MISSED_ID, builder)
    }

    /** Without this, a listener that Android has stopped would look just like a quiet day. */
    fun notifyNotListening(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                PROBLEM_CHANNEL, context.getString(R.string.problem_channel), NotificationManager.IMPORTANCE_HIGH
            )
        )
        val text = context.getString(R.string.problem_text)
        val builder = NotificationCompat.Builder(context, PROBLEM_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ping)
            .setContentTitle(context.getString(R.string.problem_title))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context, 3, Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
        post(context, null, PROBLEM_ID, builder)
    }

    fun clearNotListening(context: Context) = NotificationManagerCompat.from(context).cancel(PROBLEM_ID)

    private fun post(context: Context, tag: String?, id: Int, builder: NotificationCompat.Builder): Boolean {
        return try {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            NotificationManagerCompat.from(context).notify(tag, id, builder.build())
            true
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted (Android 13+); nothing we can do here.
            false
        }
    }

    /** A broadcast that pauses pings for [minutes] and clears this notification. */
    private fun snoozeIntent(context: Context, minutes: Int, notificationId: Int, tag: String?): PendingIntent {
        val intent = Intent(context, SnoozeReceiver::class.java)
            .setAction("${context.packageName}.SNOOZE_$minutes")
            .putExtra(SnoozeReceiver.EXTRA_MINUTES, minutes)
            .putExtra(SnoozeReceiver.EXTRA_NOTIF_ID, notificationId)
            .putExtra(SnoozeReceiver.EXTRA_NOTIF_TAG, tag)
        return PendingIntent.getBroadcast(
            context,
            notificationId * 100 + minutes,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
