package cz.acidflash.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Jak se makro spouští. AUTO = root > Shizuku > běžný shell. */
enum class MacroMode(val title: String) {
    AUTO("Auto"),
    SHELL("Shell"),
    SHIZUKU("Shizuku"),
    ROOT("Root"),
}

/** Vlastní příkaz uživatele. [confirm] = před spuštěním se zeptat. */
data class Macro(
    val id: String,
    val name: String,
    val command: String,
    val mode: MacroMode = MacroMode.AUTO,
    val confirm: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("command", command)
        .put("mode", mode.name).put("confirm", confirm)

    companion object {
        fun new(name: String, command: String, mode: MacroMode, confirm: Boolean) =
            Macro(UUID.randomUUID().toString(), name, command, mode, confirm)

        fun fromJson(o: JSONObject) = Macro(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", "Makro"),
            command = o.optString("command"),
            mode = runCatching { MacroMode.valueOf(o.optString("mode", "AUTO")) }
                .getOrDefault(MacroMode.AUTO),
            confirm = o.optBoolean("confirm", false),
        )
    }
}

data class MacroHistoryEntry(
    val time: Long,
    val name: String,
    val command: String,
    val mode: MacroMode,
    val code: Int,
    val output: String,
)

object MacroStore {
    private fun prefs(context: Context) =
        context.getSharedPreferences("expert_macros", Context.MODE_PRIVATE)

    fun list(context: Context): List<Macro> {
        val arr = JSONArray(prefs(context).getString("macros", "[]") ?: "[]")
        return List(arr.length()) { Macro.fromJson(arr.getJSONObject(it)) }
    }

    fun save(context: Context, macro: Macro) {
        val current = list(context).toMutableList()
        val index = current.indexOfFirst { it.id == macro.id }
        if (index >= 0) current[index] = macro else current += macro
        persist(context, current)
    }

    fun remove(context: Context, macro: Macro) =
        persist(context, list(context).filterNot { it.id == macro.id })

    private fun persist(context: Context, macros: List<Macro>) {
        val arr = JSONArray()
        macros.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("macros", arr.toString()).apply()
    }

    fun history(context: Context): List<MacroHistoryEntry> {
        val arr = JSONArray(prefs(context).getString("history", "[]") ?: "[]")
        return List(arr.length()) {
            val o = arr.getJSONObject(it)
            MacroHistoryEntry(
                time = o.optLong("time"),
                name = o.optString("name"),
                command = o.optString("command"),
                mode = runCatching { MacroMode.valueOf(o.optString("mode", "AUTO")) }
                    .getOrDefault(MacroMode.AUTO),
                code = o.optInt("code"),
                output = o.optString("output"),
            )
        }
    }

    fun addHistory(context: Context, entry: MacroHistoryEntry) {
        val entries = (listOf(entry) + history(context)).take(50)
        val arr = JSONArray()
        entries.forEach {
            arr.put(
                JSONObject().put("time", it.time).put("name", it.name)
                    .put("command", it.command).put("mode", it.mode.name)
                    .put("code", it.code).put("output", it.output.take(2000))
            )
        }
        prefs(context).edit().putString("history", arr.toString()).apply()
    }

    fun clearHistory(context: Context) =
        prefs(context).edit().remove("history").apply()

    /** Předvolby, které si uživatel může jedním kliknutím přidat. */
    val PRESETS: List<Macro> = listOf(
        Macro("preset-model", "Model a Android",
            "getprop ro.product.model; getprop ro.build.version.release; getprop ro.build.version.security_patch",
            MacroMode.SHELL),
        Macro("preset-battery", "Stav baterie", "dumpsys battery", MacroMode.AUTO),
        Macro("preset-storage", "Volné místo", "df -h /data /sdcard", MacroMode.SHELL),
        Macro("preset-wifi", "Wi-Fi info", "dumpsys wifi | head -n 40", MacroMode.AUTO),
        Macro("preset-apps", "Počet aplikací", "pm list packages | wc -l", MacroMode.SHELL),
        Macro("preset-logcat-errors", "Chyby v logcatu",
            "logcat -d -t 500 *:E | tail -n 60", MacroMode.AUTO),
        Macro("preset-reboot-recovery", "Restart do recovery",
            "reboot recovery", MacroMode.AUTO, confirm = true),
        Macro("preset-reboot-bootloader", "Restart do bootloaderu",
            "reboot bootloader", MacroMode.AUTO, confirm = true),
        Macro("preset-trim-cache", "Vyčistit mezipaměť aplikací",
            "pm trim-caches 999G", MacroMode.AUTO, confirm = true),
    )
}

object MacroRunner {
    /** Spustí makro a zapíše výsledek do historie. Volat mimo hlavní vlákno. */
    fun run(context: Context, macro: Macro): Shell.Result {
        val result = when (macro.mode) {
            MacroMode.SHELL -> Shell.run(macro.command)
            MacroMode.ROOT -> Shell.run(macro.command, root = true)
            MacroMode.SHIZUKU -> Shell.runShizuku(macro.command)
            MacroMode.AUTO -> Shell.runPrivileged(macro.command)
        }
        MacroStore.addHistory(
            context,
            MacroHistoryEntry(
                System.currentTimeMillis(), macro.name, macro.command,
                macro.mode, result.code, result.output,
            ),
        )
        return result
    }
}
