package com.dominic.lineworksping

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioManager

/** Rings again 2 and 5 minutes after the newest ping, unless it has been dealt with by then. */
object Repeat {

    private const val EXTRA_TAG = "extra_tag"
    private const val EXTRA_ID = "extra_id"
    private const val EXTRA_LAST = "extra_last"

    /** A newer ping replaces the older one's repeats, so a burst of messages repeats only once. */
    fun start(context: Context, tag: String, id: Int, minutes: Int = 2, last: Boolean = false) {
        if (!SettingsStore(context).repeatUntilSeen) return
        val intent = Intent(context, RepeatReceiver::class.java)
            .putExtra(EXTRA_TAG, tag).putExtra(EXTRA_ID, id).putExtra(EXTRA_LAST, last)
        Snooze.setAlarm(context, System.currentTimeMillis() + minutes * 60_000L, pending(context, intent))
    }

    /** Dismissing the alert counts as seen, although its notification stays. */
    fun stop(context: Context) = pending(context, Intent(context, RepeatReceiver::class.java)).cancel()

    fun ring(context: Context, intent: Intent) {
        val settings = SettingsStore(context)
        if (!settings.enabled || !settings.repeatUntilSeen || settings.isSnoozed()) return
        val tag = intent.getStringExtra(EXTRA_TAG) ?: return
        val id = intent.getIntExtra(EXTRA_ID, 0)
        val nm = context.getSystemService(NotificationManager::class.java)
        val ping = nm.activeNotifications.find { it.tag == tag && it.id == id } ?: return
        // Not into a phone or video call; the next round may still ring.
        if (context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_NORMAL) {
            nm.notify(tag, id, ping.notification)
        }
        if (!intent.getBooleanExtra(EXTRA_LAST, false)) start(context, tag, id, minutes = 3, last = true)
    }

    private fun pending(context: Context, intent: Intent): PendingIntent = PendingIntent.getBroadcast(
        context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class RepeatReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Repeat.ring(context, intent)
}
