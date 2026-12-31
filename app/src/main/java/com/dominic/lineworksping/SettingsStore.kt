package com.dominic.lineworksping

import android.content.Context
import android.content.SharedPreferences
import java.time.LocalDate

/**
 * Thin wrapper over SharedPreferences holding all user-configurable settings.
 * Every getter reads live from prefs, so the listener service always sees the
 * latest values without needing to be restarted.
 */
class SettingsStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Master on/off for the whole app. */
    var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(v) = prefs.edit().putBoolean(KEY_ENABLED, v).apply()

    /** Package names of the apps whose notifications we react to. */
    var monitoredPackages: Set<String>
        get() = prefs.getStringSet(KEY_PACKAGES, emptySet()) ?: emptySet()
        set(v) = prefs.edit().putStringSet(KEY_PACKAGES, v).apply()

    /** Raw multi-line / comma-separated keyword text as typed by the user. */
    var keywordsRaw: String
        get() = prefs.getString(KEY_KEYWORDS, "") ?: ""
        set(v) = prefs.edit().putString(KEY_KEYWORDS, v).apply()

    /** Parsed, trimmed, non-empty keywords used for @mention matching. */
    val keywords: List<String>
        get() = splitList(keywordsRaw)

    /** Names of people who always ping, also in groups, as typed by the user. */
    var vipsRaw: String
        get() = prefs.getString(KEY_VIPS, "") ?: ""
        set(v) = prefs.edit().putString(KEY_VIPS, v).apply()

    val vips: List<String>
        get() = splitList(vipsRaw)

    private fun splitList(raw: String) = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Ring again after 2 and 5 minutes while a ping is still unread. */
    var repeatUntilSeen: Boolean
        get() = prefs.getBoolean(KEY_REPEAT, true)
        set(v) = prefs.edit().putBoolean(KEY_REPEAT, v).apply()

    /** Whether an @mention of one of your keywords counts as important. */
    var mentionEnabled: Boolean
        get() = prefs.getBoolean(KEY_MENTION, true)
        set(v) = prefs.edit().putBoolean(KEY_MENTION, v).apply()

    /** If true, a keyword only matches when written as "@keyword". */
    var requireAtSymbol: Boolean
        get() = prefs.getBoolean(KEY_REQUIRE_AT, false)
        set(v) = prefs.edit().putBoolean(KEY_REQUIRE_AT, v).apply()

    /** Whether a direct message (1:1 chat) counts as important. */
    var dmImportant: Boolean
        get() = prefs.getBoolean(KEY_DM, true)
        set(v) = prefs.edit().putBoolean(KEY_DM, v).apply()

    /** URI of the chosen "important" sound, or null to use the system default. */
    var soundUri: String?
        get() = prefs.getString(KEY_SOUND, null)
        set(v) = prefs.edit().putString(KEY_SOUND, v).apply()

    /** Play the ping at alarm volume, which also sounds while the phone is on silent or vibrate. */
    var ringOnSilent: Boolean
        get() = prefs.getBoolean(KEY_RING_ON_SILENT, true)
        set(v) = prefs.edit().putBoolean(KEY_RING_ON_SILENT, v).apply()

    /** Whether important pings should pierce Do Not Disturb. */
    var bypassDnd: Boolean
        get() = prefs.getBoolean(KEY_BYPASS_DND, true)
        set(v) = prefs.edit().putBoolean(KEY_BYPASS_DND, v).apply()

    /** Suppress pings while the phone is plugged into a charger (e.g. overnight). */
    var silenceWhileCharging: Boolean
        get() = prefs.getBoolean(KEY_SILENCE_CHARGING, false)
        set(v) = prefs.edit().putBoolean(KEY_SILENCE_CHARGING, v).apply()

    /** Epoch millis until which pings are snoozed; 0 (or past) means not snoozed. */
    var snoozeUntil: Long
        get() = prefs.getLong(KEY_SNOOZE_UNTIL, 0L)
        set(v) = prefs.edit().putLong(KEY_SNOOZE_UNTIL, v).apply()

    /** True while a temporary snooze is still running. Auto-expires on its own. */
    fun isSnoozed(): Boolean = System.currentTimeMillis() < snoozeUntil

    /** Read the sender + message aloud (text-to-speech) on an important ping. */
    var readAloud: Boolean
        get() = prefs.getBoolean(KEY_READ_ALOUD, false)
        set(v) = prefs.edit().putBoolean(KEY_READ_ALOUD, v).apply()

    /** Suppress pings while connected to one of the configured office Wi-Fi networks. */
    var silenceOnOfficeWifi: Boolean
        get() = prefs.getBoolean(KEY_WIFI, false)
        set(v) = prefs.edit().putBoolean(KEY_WIFI, v).apply()

    /** Raw SSID list (comma / newline separated) treated as "office". */
    var officeSsidsRaw: String
        get() = prefs.getString(KEY_SSIDS, "") ?: ""
        set(v) = prefs.edit().putString(KEY_SSIDS, v).apply()

    val officeSsids: List<String>
        get() = officeSsidsRaw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** Who wrote while pings were paused, one entry per message; shown when the pause ends. */
    var missedSenders: List<String>
        get() = prefs.getString(KEY_MISSED, "").orEmpty().lines().filter { it.isNotEmpty() }
        set(v) = prefs.edit().putString(KEY_MISSED, v.joinToString("\n")).apply()

    /** When a watched app last posted a notification (epoch millis), 0 if never. */
    var lastEventTime: Long
        get() = prefs.getLong(KEY_LAST_EVENT, 0L)
        set(v) = prefs.edit().putLong(KEY_LAST_EVENT, v).apply()

    // ---- Statistics (DMs and mentions only) ----
    var dmTotal: Int
        get() = prefs.getInt(KEY_DM_TOTAL, 0)
        private set(v) = prefs.edit().putInt(KEY_DM_TOTAL, v).apply()
    var mentionTotal: Int
        get() = prefs.getInt(KEY_MEN_TOTAL, 0)
        private set(v) = prefs.edit().putInt(KEY_MEN_TOTAL, v).apply()
    var dmToday: Int
        get() = if (statDay == today()) prefs.getInt(KEY_DM_TODAY, 0) else 0
        private set(v) = prefs.edit().putInt(KEY_DM_TODAY, v).apply()
    var mentionToday: Int
        get() = if (statDay == today()) prefs.getInt(KEY_MEN_TODAY, 0) else 0
        private set(v) = prefs.edit().putInt(KEY_MEN_TODAY, v).apply()
    private var statDay: Long
        get() = prefs.getLong(KEY_STAT_DAY, 0L)
        set(v) = prefs.edit().putLong(KEY_STAT_DAY, v).apply()

    /** Records one important message for the stats counters, rolling over daily. */
    fun recordImportant(isMention: Boolean) {
        if (statDay != today()) {
            statDay = today()
            dmToday = 0
            mentionToday = 0
        }
        if (isMention) {
            mentionTotal += 1
            mentionToday += 1
        } else {
            dmTotal += 1
            dmToday += 1
        }
    }

    private fun today() = LocalDate.now().toEpochDay()

    fun resetStats() {
        dmTotal = 0; mentionTotal = 0; dmToday = 0; mentionToday = 0
    }

    /** Whether message text stays hidden until the phone is unlocked. */
    var hideTextWhenLocked: Boolean
        get() = prefs.getBoolean(KEY_HIDE_LOCKED, true)
        set(v) = prefs.edit().putBoolean(KEY_HIDE_LOCKED, v).apply()

    /** Troubleshooting: record every notification (not just monitored apps) in the log. */
    var logAllApps: Boolean
        get() = prefs.getBoolean(KEY_LOG_ALL, false)
        set(v) = prefs.edit().putBoolean(KEY_LOG_ALL, v).apply()

    /** Whether to also show the full-screen colourful takeover alert. */
    var fullScreenAlert: Boolean
        get() = prefs.getBoolean(KEY_FULLSCREEN, true)
        set(v) = prefs.edit().putBoolean(KEY_FULLSCREEN, v).apply()

    /** Full-screen alert colour style: 0 rainbow, 1 warm, 2 cool, 3 solid red. */
    var alertColor: Int
        get() = prefs.getInt(KEY_ALERT_COLOR, 0)
        set(v) = prefs.edit().putInt(KEY_ALERT_COLOR, v).apply()

    /** Colour-cycling speed: 0 slow, 1 medium, 2 fast. */
    var alertSpeed: Int
        get() = prefs.getInt(KEY_ALERT_SPEED, 1)
        set(v) = prefs.edit().putInt(KEY_ALERT_SPEED, v).apply()

    /** Alert text size: 0 normal, 1 large, 2 huge. */
    var alertTextSize: Int
        get() = prefs.getInt(KEY_ALERT_TEXT, 0)
        set(v) = prefs.edit().putInt(KEY_ALERT_TEXT, v).apply()

    /** Whether the full-screen alert vibrates. */
    var alertVibrate: Boolean
        get() = prefs.getBoolean(KEY_ALERT_VIB, true)
        set(v) = prefs.edit().putBoolean(KEY_ALERT_VIB, v).apply()

    /** Whether the full-screen alert text pulses. */
    var alertPulse: Boolean
        get() = prefs.getBoolean(KEY_ALERT_PULSE, true)
        set(v) = prefs.edit().putBoolean(KEY_ALERT_PULSE, v).apply()

    companion object {
        private const val PREFS = "lineworks_ping_prefs"
        private const val KEY_ENABLED = "enabled"
        private const val KEY_PACKAGES = "packages"
        private const val KEY_KEYWORDS = "keywords"
        private const val KEY_RING_ON_SILENT = "ring_on_silent"
        private const val KEY_VIPS = "vips"
        private const val KEY_REPEAT = "repeat_until_seen"
        private const val KEY_MENTION = "mention_enabled"
        private const val KEY_REQUIRE_AT = "require_at"
        private const val KEY_DM = "dm_important"
        private const val KEY_SOUND = "sound_uri"
        private const val KEY_BYPASS_DND = "bypass_dnd"
        private const val KEY_SILENCE_CHARGING = "silence_while_charging"
        private const val KEY_SNOOZE_UNTIL = "snooze_until"
        private const val KEY_READ_ALOUD = "read_aloud"
        private const val KEY_WIFI = "silence_office_wifi"
        private const val KEY_SSIDS = "office_ssids"
        private const val KEY_MISSED = "missed_senders"
        private const val KEY_HIDE_LOCKED = "hide_text_when_locked"
        private const val KEY_LAST_EVENT = "last_event_time"
        private const val KEY_DM_TOTAL = "dm_total"
        private const val KEY_MEN_TOTAL = "mention_total"
        private const val KEY_DM_TODAY = "dm_today"
        private const val KEY_MEN_TODAY = "mention_today"
        private const val KEY_STAT_DAY = "stat_day"
        private const val KEY_LOG_ALL = "log_all_apps"
        private const val KEY_FULLSCREEN = "fullscreen_alert"
        private const val KEY_ALERT_COLOR = "alert_color"
        private const val KEY_ALERT_SPEED = "alert_speed"
        private const val KEY_ALERT_TEXT = "alert_text_size"
        private const val KEY_ALERT_VIB = "alert_vibrate"
        private const val KEY_ALERT_PULSE = "alert_pulse"
    }
}
