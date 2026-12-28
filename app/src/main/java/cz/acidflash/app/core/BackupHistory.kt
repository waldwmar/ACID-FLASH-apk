package cz.acidflash.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Záznam o provedené záloze (ruční i plánované). */
data class BackupHistoryEntry(
    val time: Long,
    val fileName: String,
    val sizeBytes: Long,
    val target: String,
    val status: String,
)

object BackupHistory {
    private fun prefs(context: Context) =
        context.getSharedPreferences("backup_history", Context.MODE_PRIVATE)

    fun list(context: Context): List<BackupHistoryEntry> {
        val arr = JSONArray(prefs(context).getString("entries", "[]") ?: "[]")
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            BackupHistoryEntry(
                time = o.optLong("time"),
                fileName = o.optString("file"),
                sizeBytes = o.optLong("size"),
                target = o.optString("target"),
                status = o.optString("status"),
            )
        }
    }

    fun add(context: Context, entry: BackupHistoryEntry) {
        val entries = (listOf(entry) + list(context)).take(100)
        val arr = JSONArray()
        entries.forEach {
            arr.put(
                JSONObject().put("time", it.time).put("file", it.fileName)
                    .put("size", it.sizeBytes).put("target", it.target)
                    .put("status", it.status)
            )
        }
        prefs(context).edit().putString("entries", arr.toString()).apply()
    }

    fun clear(context: Context) = prefs(context).edit().remove("entries").apply()
}
