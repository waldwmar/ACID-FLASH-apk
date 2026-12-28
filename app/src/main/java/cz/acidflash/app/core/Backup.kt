package cz.acidflash.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Build
import android.provider.CallLog
import android.provider.ContactsContract
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Zálohování telefonu bez rootu (kontakty, SMS, hovory, aplikace, soubory)
 * a s rootem navíc data aplikací a Wi-Fi hesla.
 * Balíček je ZIP s manifest.json a SHA-256 hashi – stejný formát jako desktop.
 */
object Backup {

    data class Options(
        val contacts: Boolean = true,
        val sms: Boolean = true,
        val calls: Boolean = true,
        val apps: Boolean = true,
        val files: Boolean = false,
        val appDataRoot: Boolean = false,
        val wifiRoot: Boolean = false,
    )

    fun create(context: Context, options: Options, onProgress: (String) -> Unit): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = File(context.getExternalFilesDir(null), "backups").apply { mkdirs() }
        val zipFile = File(dir, "acid-backup-$stamp.zip")
        val manifest = JSONObject()
            .put("format", "acid-flash-backup")
            .put("version", 1)
            .put("created", stamp)
            .put("model", Build.MODEL)
            .put("manufacturer", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("abi", JSONArray(Build.SUPPORTED_ABIS.toList()))
        val entries = JSONArray()

        ZipOutputStream(zipFile.outputStream().buffered()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
                entries.put(
                    JSONObject().put("name", name).put("size", bytes.size)
                        .put("sha256", sha256(bytes))
                )
            }
            if (options.contacts) {
                onProgress("Kontakty…")
                add("contacts.vcf", exportContacts(context).toByteArray())
            }
            if (options.sms) {
                onProgress("SMS…")
                add("sms.json", exportSms(context).toString(1).toByteArray())
            }
            if (options.calls) {
                onProgress("Hovory…")
                add("calls.json", exportCalls(context).toString(1).toByteArray())
            }
            if (options.apps) {
                onProgress("Seznam aplikací…")
                add("apps.json", exportApps(context).toString(1).toByteArray())
            }
            if (options.files) {
                onProgress("Soubory (DCIM, Download, Documents)…")
                for (folder in listOf("DCIM", "Download", "Documents", "Pictures")) {
                    val root = File("/sdcard/$folder")
                    if (!root.exists()) continue
                    root.walkTopDown().filter { it.isFile }.take(5000).forEach { file ->
                        val rel = "files/$folder/" + file.relativeTo(root).path
                        zip.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                        entries.put(JSONObject().put("name", rel).put("size", file.length()))
                    }
                }
            }
            if (options.appDataRoot) {
                onProgress("Data aplikací (root)…")
                add("app-data-root.txt", rootAppDataNote().toByteArray())
            }
            if (options.wifiRoot) {
                onProgress("Wi-Fi hesla (root)…")
                add("wifi.json", exportWifiRoot().toString(1).toByteArray())
            }
            manifest.put("entries", entries)
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write(manifest.toString(1).toByteArray())
            zip.closeEntry()
        }
        onProgress("Hotovo: ${zipFile.name} (${zipFile.length() / 1024} KB)")
        return zipFile
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun exportContacts(context: Context): String {
        val sb = StringBuilder()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER,
            ),
            null, null, ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
        ) ?: return ""
        cursor.use {
            while (it.moveToNext()) {
                sb.append("BEGIN:VCARD\nVERSION:3.0\n")
                sb.append("FN:").append(it.getString(0) ?: "").append('\n')
                sb.append("TEL:").append(it.getString(1) ?: "").append('\n')
                sb.append("END:VCARD\n")
            }
        }
        return sb.toString()
    }

    fun exportSms(context: Context): JSONArray {
        val result = JSONArray()
        val cursor = context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.TYPE),
            null, null, Telephony.Sms.DATE,
        ) ?: return result
        cursor.use {
            while (it.moveToNext()) {
                result.put(
                    JSONObject()
                        .put("address", it.getString(0))
                        .put("body", it.getString(1))
                        .put("date", it.getLong(2))
                        .put("type", it.getInt(3))
                )
            }
        }
        return result
    }

    fun exportCalls(context: Context): JSONArray {
        val result = JSONArray()
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
            null, null, CallLog.Calls.DATE,
        ) ?: return result
        cursor.use {
            while (it.moveToNext()) {
                result.put(
                    JSONObject()
                        .put("number", it.getString(0))
                        .put("date", it.getLong(1))
                        .put("duration", it.getLong(2))
                        .put("type", it.getInt(3))
                )
            }
        }
        return result
    }

    fun exportApps(context: Context): JSONArray {
        val pm = context.packageManager
        val result = JSONArray()
        for (app in pm.getInstalledApplications(0)) {
            val info = runCatching { pm.getPackageInfo(app.packageName, 0) }.getOrNull()
            result.put(
                JSONObject()
                    .put("package", app.packageName)
                    .put("label", pm.getApplicationLabel(app).toString())
                    .put("version", info?.versionName ?: "")
                    .put("system", (app.flags and ApplicationInfo.FLAG_SYSTEM) != 0)
                    .put("apk", app.sourceDir)
            )
        }
        return result
    }

    /** Wi-Fi sítě a hesla z WifiConfigStore.xml (jen root, vlastní zařízení). */
    fun exportWifiRoot(): JSONArray {
        val result = JSONArray()
        val paths = listOf(
            "/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml",
            "/data/misc/wifi/WifiConfigStore.xml",
        )
        val xml = paths.firstNotNullOfOrNull { path ->
            Shell.run("cat $path", root = true).output.takeIf { it.contains("<WifiConfiguration>") }
        } ?: return result
        val ssidRegex = Regex("""<string name="SSID">&quot;(.+?)&quot;</string>""")
        val pskRegex = Regex("""<string name="PreSharedKey">&quot;(.+?)&quot;</string>""")
        val ssids = ssidRegex.findAll(xml).map { it.groupValues[1] }.toList()
        val psks = pskRegex.findAll(xml).map { it.groupValues[1] }.toList()
        ssids.forEachIndexed { i, ssid ->
            result.put(JSONObject().put("ssid", ssid).put("password", psks.getOrNull(i) ?: ""))
        }
        return result
    }

    private fun rootAppDataNote(): String =
        "Data aplikací se zálohují přes desktop (root tar /data/data) nebo Neo Backup.\n" +
            "V telefonu: ${Shell.rootManager()}\n"
}
