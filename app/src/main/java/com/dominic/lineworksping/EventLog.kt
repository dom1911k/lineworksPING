package com.dominic.lineworksping

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The last notifications the listener has seen and how they were classified, shown on the
 * "Recent activity" screen. DMs and mentions are kept on disk, so messages held back overnight
 * survive a restart; the rest is only for diagnosis and lives in memory.
 */
object EventLog {

    data class Entry(
        val time: Long,
        val pkg: String,
        val label: String,
        val text: String,
        val decision: String,
        val pinged: Boolean,
        val detail: String = "",
        val important: Boolean = false
    )

    private const val MAX = 80
    private val entries = ArrayDeque<Entry>()
    private var file: AtomicFile? = null

    /** Reads the saved entries once per process. They hold message text, so they're never backed up. */
    @Synchronized
    fun load(context: Context) {
        if (file != null) return
        val saved = AtomicFile(File(context.noBackupFilesDir, "events.json")).also { file = it }
        if (!saved.baseFile.exists()) return
        try {
            val json = JSONArray(String(saved.readFully()))
            for (i in 0 until json.length()) entries.addLast(fromJson(json.getJSONObject(i)))
        } catch (e: Exception) {
            // Unreadable file: start empty, the next important entry replaces it.
        }
    }

    @Synchronized
    fun add(entry: Entry) {
        entries.addFirst(entry)
        if (entries.size > MAX) {
            // "Log every app" must not push out the messages that matter.
            val oldestNoise = entries.indexOfLast { !it.important }
            entries.removeAt(if (oldestNoise >= 0) oldestNoise else entries.lastIndex)
        }
        if (entry.important) save()
    }

    @Synchronized
    fun snapshot(): List<Entry> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
        save()
    }

    private fun save() {
        val target = file ?: return
        val json = JSONArray(entries.filter { it.important }.map(::toJson)).toString()
        val out = try {
            target.startWrite()
        } catch (e: Exception) {
            return // Disk full: the entries are still in memory.
        }
        try {
            out.write(json.toByteArray())
            target.finishWrite(out)
        } catch (e: Exception) {
            target.failWrite(out)
        }
    }

    private fun toJson(e: Entry) = JSONObject()
        .put("time", e.time).put("pkg", e.pkg).put("label", e.label).put("text", e.text)
        .put("decision", e.decision).put("pinged", e.pinged).put("detail", e.detail)

    private fun fromJson(o: JSONObject) = Entry(
        o.getLong("time"), o.getString("pkg"), o.getString("label"), o.getString("text"),
        o.getString("decision"), o.getBoolean("pinged"), o.getString("detail"), important = true
    )
}
