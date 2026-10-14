package com.dominic.lineworksping

import android.content.Context
import android.text.format.DateFormat
import java.util.Calendar
import java.util.Date

/** Temporary "pause pings" that expires by itself, so it can't be forgotten. */
object Snooze {

    const val MINUTES_SHORT = 20
    const val MINUTES_LONG = 60
    const val MINUTES_SLEEP = 8 * 60

    fun pause(context: Context, minutes: Int) {
        SettingsStore(context).snoozeUntil = System.currentTimeMillis() + minutes * 60_000L
    }

    fun clear(context: Context) {
        SettingsStore(context).snoozeUntil = 0L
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
