package cz.acidflash.app.core.usb

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Uložené bezdrátové zařízení (telefon–telefon přes TCP ADB). */
data class WirelessDevice(val name: String, val host: String, val port: Int) {
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("host", host).put("port", port)

    companion object {
        fun fromJson(o: JSONObject) = WirelessDevice(
            o.optString("name", "Telefon"), o.optString("host"), o.optInt("port", 5555),
        )
    }
}

/** Více zařízení: uložená bezdrátová + aktivní cíl pro servisní operace. */
object DeviceRegistry {
    private fun prefs(context: Context) =
        context.getSharedPreferences("service_devices", Context.MODE_PRIVATE)

    fun wireless(context: Context): List<WirelessDevice> {
        val arr = JSONArray(prefs(context).getString("wireless", "[]") ?: "[]")
        return List(arr.length()) { WirelessDevice.fromJson(arr.getJSONObject(it)) }
    }

    fun addWireless(context: Context, device: WirelessDevice) {
        val current = wireless(context)
            .filterNot { it.host == device.host && it.port == device.port }
        val arr = JSONArray()
        (current + device).forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("wireless", arr.toString()).apply()
    }

    fun removeWireless(context: Context, device: WirelessDevice) {
        val arr = JSONArray()
        wireless(context)
            .filterNot { it.host == device.host && it.port == device.port }
            .forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("wireless", arr.toString()).apply()
    }
}

/**
 * Záloha druhého telefonu do hostitele a migrace telefon→telefon.
 * Přes ADB jde bez rootu stáhnout sdílené úložiště, seznam aplikací
 * a nastavení; soukromá data aplikací sandbox nepustí (poctivě hlášeno).
 */
object Migration {

    data class DeviceInfo(
        val model: String,
        val manufacturer: String,
        val codename: String,
        val android: String,
        val sdk: String,
        val serial: String,
        val battery: String,
        val storage: String,
        val packages: Int,
    )

    fun deviceInfo(client: AdbClient): DeviceInfo {
        fun prop(name: String) = runCatching { client.shell("getprop $name") }
            .getOrDefault("").trim()
        val battery = runCatching {
            client.shell("dumpsys battery | grep -E 'level:|status:|temperature:'")
        }.getOrDefault("")
        val storage = runCatching { client.shell("df -h /data | tail -n 1") }
            .getOrDefault("")
        val packages = runCatching {
            client.shell("pm list packages | wc -l").trim().toIntOrNull() ?: 0
        }.getOrDefault(0)
        return DeviceInfo(
            model = prop("ro.product.model"),
            manufacturer = prop("ro.product.manufacturer"),
            codename = prop("ro.product.device"),
            android = prop("ro.build.version.release"),
            sdk = prop("ro.build.version.sdk"),
            serial = prop("ro.serialno"),
            battery = battery.replace("\n", " · "),
            storage = storage,
            packages = packages,
        )
    }

    /**
     * Záloha druhého telefonu do ZIP v hostiteli:
     * soubory ze sdíleného úložiště (DCIM/Download/Documents/Pictures),
     * seznam aplikací, nastavení a informace o zařízení.
     */
    fun backupOtherPhone(
        context: Context,
        client: AdbClient,
        folders: List<String> = listOf("DCIM", "Download", "Documents", "Pictures"),
        onProgress: (String) -> Unit = {},
    ): File {
        val info = deviceInfo(client)
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = File(context.getExternalFilesDir(null), "backups").apply { mkdirs() }
        val zipFile = File(dir, "acid-backup-${info.codename.ifBlank { "telefon" }}-$stamp.zip")
        val workDir = File(context.cacheDir, "migration-$stamp").apply { mkdirs() }
        try {
            ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
                fun addText(name: String, text: String) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(text.toByteArray())
                    zip.closeEntry()
                }
                val manifest = JSONObject()
                    .put("format", "acid-flash-backup")
                    .put("version", 1)
                    .put("created", stamp)
                    .put("model", info.model)
                    .put("manufacturer", info.manufacturer)
                    .put("codename", info.codename)
                    .put("android", info.android)
                    .put("sdk", info.sdk.toIntOrNull() ?: 0)
                    .put("source", "druhy-telefon-otg")
                addText("manifest.json", manifest.toString(1))
                onProgress("Seznam aplikací…")
                addText(
                    "apps.txt",
                    runCatching { client.shell("pm list packages -f") }.getOrDefault(""),
                )
                onProgress("Nastavení…")
                addText(
                    "settings.txt",
                    runCatching {
                        client.shell("settings list system; settings list secure; settings list global")
                    }.getOrDefault(""),
                )
                for (folder in folders) {
                    onProgress("Soubory: $folder…")
                    pullFolder(client, "/sdcard/$folder", "files/$folder", zip, workDir, onProgress)
                }
            }
        } finally {
            workDir.deleteRecursively()
        }
        onProgress("Hotovo: ${zipFile.name} (${zipFile.length() / 1024} KB)")
        return zipFile
    }

    private fun pullFolder(
        client: AdbClient,
        remoteDir: String,
        zipPrefix: String,
        zip: ZipOutputStream,
        workDir: File,
        onProgress: (String) -> Unit,
        depth: Int = 0,
    ) {
        if (depth > 6) return
        val entries = runCatching { client.listFiles(remoteDir) }.getOrDefault(emptyList())
        for (entry in entries) {
            val remote = "$remoteDir/${entry.name}"
            if (entry.isDirectory) {
                pullFolder(client, remote, "$zipPrefix/${entry.name}", zip, workDir, onProgress, depth + 1)
            } else if (entry.size in 1..(2L * 1024 * 1024 * 1024)) {
                val temp = File(workDir, "tmp.bin")
                runCatching {
                    client.pullFile(remote, temp)
                    zip.putNextEntry(ZipEntry("$zipPrefix/${entry.name}"))
                    temp.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    onProgress("$zipPrefix/${entry.name}")
                }
            }
        }
    }

    /**
     * Migrace: rozbalí zálohovací balíček a nahraje soubory do cílového
     * telefonu (přes ADB sync do /sdcard). Kontakty/aplikace řeší obnova
     * v cílovém telefonu nebo desktop.
     */
    fun pushBackupFiles(
        client: AdbClient,
        zipFile: File,
        onProgress: (String) -> Unit = {},
    ): Int {
        var count = 0
        java.util.zip.ZipFile(zipFile).use { zip ->
            for (entry in zip.entries()) {
                if (!entry.name.startsWith("files/") || entry.isDirectory) continue
                val relative = entry.name.removePrefix("files/")
                if (relative.contains("..")) continue
                val temp = File.createTempFile("migrace", ".bin")
                try {
                    zip.getInputStream(entry).use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    }
                    val remote = "/sdcard/$relative"
                    val parent = remote.substringBeforeLast('/')
                    runCatching { client.shell("mkdir -p \"$parent\"") }
                    client.pushFile(temp, remote)
                    count++
                    onProgress(relative)
                } finally {
                    temp.delete()
                }
            }
        }
        return count
    }
}

/** Servisní protokol pro připojené zařízení (export text/JSON). */
object ServiceProtocol {
    private fun prefs(context: Context) =
        context.getSharedPreferences("service_protocol", Context.MODE_PRIVATE)

    fun save(context: Context, json: JSONObject) {
        prefs(context).edit()
            .putString("last", json.toString())
            .putLong("last_time", System.currentTimeMillis())
            .apply()
    }

    fun last(context: Context): JSONObject? =
        prefs(context).getString("last", null)?.let {
            runCatching { JSONObject(it) }.getOrNull()
        }
}
