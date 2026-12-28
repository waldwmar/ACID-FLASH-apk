package cz.acidflash.app.core.usb

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** Vlastní příkaz/skript pro druhý telefon – bez omezení počtu. */
data class RemoteCommand(val name: String, val script: String) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("script", script)
    companion object {
        fun fromJson(o: JSONObject) =
            RemoteCommand(o.optString("name", "Příkaz"), o.optString("script"))
    }
}

object RemoteCommandStore {
    private fun prefs(context: Context) =
        context.getSharedPreferences("remote_commands", Context.MODE_PRIVATE)

    fun list(context: Context): List<RemoteCommand> {
        val arr = JSONArray(prefs(context).getString("commands", "[]") ?: "[]")
        return List(arr.length()) { RemoteCommand.fromJson(arr.getJSONObject(it)) }
    }

    fun save(context: Context, commands: List<RemoteCommand>) {
        val arr = JSONArray()
        commands.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("commands", arr.toString()).apply()
    }
}

/** Čistá logika pro ovládání druhého telefonu (testovatelná bez zařízení). */
object RemoteTools {

    /** Filtr logcatu podle textu a minimální úrovně (V/D/I/W/E/F). */
    fun filterLogcat(lines: List<String>, query: String, minLevel: Char): List<String> {
        val order = "VDIWEF"
        val min = order.indexOf(minLevel).coerceAtLeast(0)
        return lines.filter { line ->
            val level = logLevel(line)
            val levelOk = level == null || order.indexOf(level) >= min
            val queryOk = query.isBlank() || line.contains(query, ignoreCase = true)
            levelOk && queryOk
        }
    }

    fun logLevel(line: String): Char? {
        // threadtime: "12-28 10:00:00.000  123  456 I Tag: zpráva"
        val match = Regex("""\s([VDIWEF])\s[^:]+:""").find(line)
        return match?.groupValues?.get(1)?.firstOrNull()
    }

    /** Příkaz pro otočení displeje (0/1/2/3 = 0/90/180/270 stupňů). */
    fun rotationCommand(rotation: Int): String {
        require(rotation in 0..3) { "Rotace musí být 0 až 3." }
        return "settings put system accelerometer_rotation 0; " +
            "settings put system user_rotation $rotation"
    }

    fun autoRotationCommand(): String =
        "settings put system accelerometer_rotation 1"

    /** Ověří oktalová oprávnění pro chmod (např. 644, 755, 4755). */
    fun validChmod(mode: String): Boolean =
        mode.matches(Regex("[0-7]{3,4}"))

    fun chmodCommand(path: String, mode: String, recursive: Boolean): String {
        require(validChmod(mode)) { "Oprávnění musí být oktalové, např. 644 nebo 755." }
        require(path.isNotBlank() && !path.contains('"')) { "Neplatná cesta." }
        return "chmod ${if (recursive) "-R " else ""}$mode \"$path\"; echo EXIT:\$?"
    }

    /** Rozparsuje `dumpsys battery` na český přehled. */
    fun parseBattery(dumpsys: String): List<Pair<String, String>> {
        fun value(key: String): String =
            Regex("""(?m)^\s*$key:\s*(.+)$""").find(dumpsys)?.groupValues?.get(1)?.trim() ?: ""
        val health = when (value("health").toIntOrNull()) {
            2 -> "dobrá"; 3 -> "přehřátá"; 4 -> "mrtvá"; 5 -> "přepětí"
            6 -> "selhání"; 7 -> "studená"; else -> value("health")
        }
        val status = when (value("status").toIntOrNull()) {
            2 -> "nabíjí se"; 3 -> "vybíjí se"; 4 -> "nenabíjí se"; 5 -> "plná"
            else -> value("status")
        }
        val temp = value("temperature").toIntOrNull()?.let { "%.1f °C".format(it / 10.0) } ?: ""
        val voltage = value("voltage").toIntOrNull()?.let { "%.2f V".format(it / 1000.0) } ?: ""
        return listOf(
            "Úroveň" to value("level").let { if (it.isBlank()) "" else "$it %" },
            "Stav" to status,
            "Zdraví" to health,
            "Teplota" to temp,
            "Napětí" to voltage,
            "Technologie" to value("technology"),
            "Nabíjení AC" to value("AC powered"),
            "Nabíjení USB" to value("USB powered"),
            "Bezdrátové nabíjení" to value("Wireless powered"),
        ).filter { it.second.isNotBlank() }
    }

    /** Z `dumpsys package <pkg>` vytáhne klíčové detaily. */
    fun parsePackageDetails(dumpsys: String): List<Pair<String, String>> {
        fun find(pattern: String): String =
            Regex(pattern).find(dumpsys)?.groupValues?.get(1)?.trim() ?: ""
        return listOf(
            "Verze" to find("""versionName=([^\s]+)"""),
            "Kód verze" to find("""versionCode=(\d+)"""),
            "Cílové SDK" to find("""targetSdk=(\d+)"""),
            "Min. SDK" to find("""minSdk=(\d+)"""),
            "První instalace" to find("""firstInstallTime=([^\n]+)"""),
            "Poslední aktualizace" to find("""lastUpdateTime=([^\n]+)"""),
            "Instalátor" to find("""installerPackageName=([^\s]+)"""),
            "Cesta APK" to find("""codePath=([^\s]+)"""),
            "Data" to find("""dataDir=([^\s]+)"""),
            "UID" to find("""userId=(\d+)"""),
            "Povoleno" to find("""enabled=(\d+)"""),
        ).filter { it.second.isNotBlank() }
    }

    data class BackupEntry(val name: String, val size: Long, val isDirectory: Boolean)

    /** Prohlížení obsahu zálohy (ZIP) bez rozbalení. */
    fun inspectBackup(zipFile: File): List<BackupEntry> =
        ZipFile(zipFile).use { zip ->
            zip.entries().toList()
                .map { BackupEntry(it.name, it.size, it.isDirectory) }
                .sortedBy { it.name }
        }

    /** Rozbalení zálohy do složky (ochrana proti path traversal). */
    fun extractBackup(zipFile: File, targetDir: File): Int {
        targetDir.mkdirs()
        val root = targetDir.canonicalFile
        var count = 0
        ZipFile(zipFile).use { zip ->
            for (entry in zip.entries()) {
                val target = File(root, entry.name).canonicalFile
                require(target.path.startsWith(root.path)) {
                    "Záloha obsahuje nebezpečnou cestu: ${entry.name}"
                }
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    }
                    count++
                }
            }
        }
        return count
    }

    /** Podrobné info o druhém telefonu jedním průchodem. */
    fun deviceDetails(client: AdbClient): List<Pair<String, String>> {
        fun shell(command: String) =
            runCatching { client.shell(command) }.getOrDefault("").trim()
        fun prop(name: String) = shell("getprop $name")
        val display = shell("wm size; wm density")
        val cpu = shell("cat /proc/cpuinfo | grep -m1 -E 'Hardware|model name'").substringAfter(':').trim()
        val rows = mutableListOf(
            "Výrobce" to prop("ro.product.manufacturer"),
            "Model" to prop("ro.product.model"),
            "Codename" to prop("ro.product.device"),
            "Android" to prop("ro.build.version.release"),
            "SDK" to prop("ro.build.version.sdk"),
            "Bezpečnostní záplata" to prop("ro.build.version.security_patch"),
            "ABI" to prop("ro.product.cpu.abi"),
            "Všechna ABI" to prop("ro.product.cpu.abilist"),
            "CPU" to cpu.ifBlank { prop("ro.hardware") },
            "Jader CPU" to shell("nproc"),
            "Displej" to display.replace("\n", " · "),
            "Build" to prop("ro.build.display.id"),
            "Sériové číslo" to prop("ro.serialno"),
            "Bootloader" to prop("ro.bootloader"),
            "SELinux" to shell("getenforce"),
            "Uptime" to shell("uptime"),
        )
        rows += parseBattery(shell("dumpsys battery")).map { "Baterie – ${it.first}" to it.second }
        return rows.filter { it.second.isNotBlank() }
    }
}
