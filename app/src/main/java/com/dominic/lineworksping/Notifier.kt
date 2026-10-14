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
 * (sound, bypassDnd) settings. Changing either creates a fresh channel and the
 * stale ones are removed.
 */
object Notifier {

    private const val CHANNEL_PREFIX = "ping_v2_"
    private val idGenerator = AtomicInteger(2000)
    private val vibration = longArrayOf(0, 250, 150, 250)

    /** Creates (if needed) and returns the id of the channel matching current settings. */
    fun ensureChannel(context: Context, settings: SettingsStore): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        val soundUri = PingPlayer.resolveUri(settings)
        // A channel's DND-bypass is fixed at creation and only "sticks" if DND access
        // is already granted, so the granted state is part of the channel identity:
        // flipping access on later yields a new channel that can actually bypass.
        val bypass = settings.bypassDnd && nm.isNotificationPolicyAccessGranted
        val channelId = CHANNEL_PREFIX + Integer.toHexString(("$soundUri|$bypass").hashCode())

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
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION)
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
     * Posts an important-message heads-up notification. Returns true if it was shown.
     *
     * Tapping it fires [sourceContentIntent] — the original app's own tap action —
     * so it opens the actual chat (e.g. in LINE WORKS). Falls back to launching the
     * source app, then to opening this app's settings.
     */
    fun notifyImportant(
        context: Context,
        settings: SettingsStore,
        title: String,
        text: String,
        sourcePackage: String? = null,
        sourceContentIntent: PendingIntent? = null
    ): Boolean {
        val channelId = ensureChannel(context, settings)

        val contentIntent = sourceContentIntent
            ?: sourcePackage?.let { pkg ->
                context.packageManager.getLaunchIntentForPackage(pkg)?.let { launch ->
                    PendingIntent.getActivity(
                        context, 0, launch,
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                    )
                }
            }
            ?: PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        val notificationId = idGenerator.incrementAndGet()

        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_ping)
            .setContentTitle(title.ifBlank { context.getString(R.string.app_name) })
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setColor(0xFFFF1744.toInt())
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Pre-Android-8 devices ignore channels; set these directly so they still pop.
            .setSound(PingPlayer.resolveUri(settings))
            .setVibrate(vibration)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            // Temporary pause that expires on its own, so it can't be left off.
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_short),
                snoozeIntent(context, Snooze.MINUTES_SHORT, notificationId)
            )
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_long),
                snoozeIntent(context, Snooze.MINUTES_LONG, notificationId)
            )
            .addAction(
                R.drawable.ic_stat_ping,
                context.getString(R.string.snooze_sleep),
                snoozeIntent(context, Snooze.MINUTES_SLEEP, notificationId)
            )

        // Full-screen takeover: launches AlertActivity, and pops over the lock screen.
        if (settings.fullScreenAlert) {
            val fsIntent = Intent(context, AlertActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra(AlertActivity.EXTRA_TITLE, title)
                putExtra(AlertActivity.EXTRA_TEXT, text)
            }
            val fsPendingIntent = PendingIntent.getActivity(
                context, 1, fsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setFullScreenIntent(fsPendingIntent, true)
        }

        return try {
            if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
            NotificationManagerCompat.from(context).notify(notificationId, builder.build())
            true
        } catch (e: SecurityException) {
            // POST_NOTIFICATIONS not granted (Android 13+); nothing we can do here.
            false
        }
    }

    /** A broadcast that pauses pings for [minutes] and clears this notification. */
    private fun snoozeIntent(context: Context, minutes: Int, notificationId: Int): PendingIntent {
        val intent = Intent(context, SnoozeReceiver::class.java)
            .setAction("${context.packageName}.SNOOZE_$minutes")
            .putExtra(SnoozeReceiver.EXTRA_MINUTES, minutes)
            .putExtra(SnoozeReceiver.EXTRA_NOTIF_ID, notificationId)
        return PendingIntent.getBroadcast(
            context,
            notificationId * 100 + minutes,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
