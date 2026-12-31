package com.dominic.lineworksping

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import java.util.Calendar
import java.util.Date

/** Temporary "pause pings" that expires by itself, so it can't be forgotten. */
object Snooze {

    const val MINUTES_SHORT = 20
    const val MINUTES_LONG = 60
    const val MINUTES_SLEEP = 8 * 60

    fun pause(context: Context, minutes: Int) {
        val settings = SettingsStore(context)
        // Otherwise pings would stay off after the pause despite "resumes automatically".
        settings.enabled = true
        settings.snoozeUntil = System.currentTimeMillis() + minutes * 60_000L
        scheduleSummary(context, settings.snoozeUntil)
    }

    fun clear(context: Context) {
        SettingsStore(context).snoozeUntil = 0L
        showMissed(context)
    }

    /** Alarms don't survive a reboot, so re-arm the summary or show it if the pause is over. */
    fun restore(context: Context) {
        val settings = SettingsStore(context)
        if (settings.isSnoozed()) scheduleSummary(context, settings.snoozeUntil) else showMissed(context)
    }

    /** Posts "3 messages while paused: Anna (2), Kai", if anything was held back. */
    fun showMissed(context: Context) {
        val settings = SettingsStore(context)
        val senders = settings.missedSenders
        if (senders.isEmpty()) return
        settings.missedSenders = emptyList()
        Notifier.notifyMissed(context, senders)
    }

    private fun scheduleSummary(context: Context, at: Long) = setAlarm(
        context, at,
        PendingIntent.getBroadcast(
            context, 0, Intent(context, SnoozeReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    )

    fun setAlarm(context: Context, at: Long, intent: PendingIntent) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        // Allowed without a permission when the app is exempt from battery optimisation.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent)
        }
    }

    /** Local clock time the snooze ends, e.g. "14:35" or "06:30 tomorrow". */
    fun endTime(context: Context, until: Long): String {
        val time = DateFormat.getTimeFormat(context).format(Date(until))
        val now = Calendar.getInstance()
        val end = Calendar.getInstance().apply { timeInMillis = until }
        val sameDay = now.get(Calendar.YEAR) == end.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == end.get(Calendar.DAY_OF_YEAR)
        return if (sameDay) time else context.getString(R.string.time_tomorrow, time)
    }
}
