package cz.acidflash.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Záloha a obnova nastavení samotné aplikace (JSON).
 * Zahrnuje vzhled, spárovaná PC, makra, plánování, historii záloh
 * a uložené výsledky skenu trackerů.
 * Pozor: součástí jsou i párovací tokeny k PC – soubor si hlídej.
 */
object SettingsBackup {
    private val PREF_FILES = listOf(
        "acid", "paired_pcs", "expert_macros", "expert_schedule",
        "backup_history", "tracker_cache",
    )

    fun export(context: Context): JSONObject {
        val root = JSONObject()
            .put("format", "acid-flash-settings")
            .put("version", 1)
            .put("exportedAt", System.currentTimeMillis())
            .put("appVersion", Updates.currentVersion(context))
        val files = JSONObject()
        for (name in PREF_FILES) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val entries = JSONObject()
            for ((key, value) in prefs.all) {
                val wrapped = when (value) {
                    is String -> JSONObject().put("t", "s").put("v", value)
                    is Boolean -> JSONObject().put("t", "b").put("v", value)
                    is Int -> JSONObject().put("t", "i").put("v", value)
                    is Long -> JSONObject().put("t", "l").put("v", value)
                    is Float -> JSONObject().put("t", "f").put("v", value.toDouble())
                    is Set<*> -> JSONObject().put("t", "ss").put(
                        "v", JSONArray(value.map { it.toString() })
                    )
                    else -> continue
                }
                entries.put(key, wrapped)
            }
            files.put(name, entries)
        }
        root.put("prefs", files)
        return root
    }

    /** Obnoví nastavení; vrátí počet obnovených položek. */
    fun import(context: Context, root: JSONObject): Int {
        require(root.optString("format") == "acid-flash-settings") {
            "Tohle není záloha nastavení ACID FLASH."
        }
        val files = root.optJSONObject("prefs")
            ?: throw IllegalArgumentException("Záloha neobsahuje nastavení.")
        var count = 0
        for (name in PREF_FILES) {
            val entries = files.optJSONObject(name) ?: continue
            val editor = context.getSharedPreferences(name, Context.MODE_PRIVATE).edit()
            editor.clear()
            for (key in entries.keys()) {
                val wrapped = entries.optJSONObject(key) ?: continue
                when (wrapped.optString("t")) {
                    "s" -> editor.putString(key, wrapped.optString("v"))
                    "b" -> editor.putBoolean(key, wrapped.optBoolean("v"))
                    "i" -> editor.putInt(key, wrapped.optInt("v"))
                    "l" -> editor.putLong(key, wrapped.optLong("v"))
                    "f" -> editor.putFloat(key, wrapped.optDouble("v").toFloat())
                    "ss" -> {
                        val arr = wrapped.optJSONArray("v") ?: JSONArray()
                        editor.putStringSet(
                            key, List(arr.length()) { arr.optString(it) }.toSet()
                        )
                    }
                    else -> continue
                }
                count++
            }
            editor.apply()
        }
        // Po obnově plánování znovu naplánovat budíky.
        Scheduler.schedule(context)
        return count
    }
}
