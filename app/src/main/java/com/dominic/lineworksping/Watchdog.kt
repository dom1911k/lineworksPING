package com.dominic.lineworksping

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService

/** Checks regularly that Android still delivers notifications to us, and says so if it doesn't. */
object Watchdog {

    private const val EXTRA_RETRY = "extra_retry"

    fun check(context: Context, retry: Boolean = false) {
        val broken = !PingNotificationListenerService.connected
        if (!broken) {
            Notifier.clearNotListening(context)
        } else {
            NotificationListenerService.requestRebind(
                ComponentName(context, PingNotificationListenerService::class.java)
            )
            val settings = SettingsStore(context)
            // Right after a restart the listener needs a moment, so only the second look counts.
            if (retry && settings.enabled && !settings.isSnoozed()) Notifier.notifyNotListening(context)
        }
        schedule(context, if (broken && !retry) 1 else 15, retry = broken)
    }

    fun schedule(context: Context, minutes: Int = 15, retry: Boolean = false) {
        val intent = Intent(context, WatchdogReceiver::class.java).putExtra(EXTRA_RETRY, retry)
        Snooze.setAlarm(
            context, System.currentTimeMillis() + minutes * 60_000L,
            PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        )
    }

    fun isRetry(intent: Intent) = intent.getBooleanExtra(EXTRA_RETRY, false)
}

/** Runs on the alarm, after a reboot and after an update. */
class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Watchdog.check(context, Watchdog.isRetry(intent))
}
