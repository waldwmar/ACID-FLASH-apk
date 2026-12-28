package cz.acidflash.app.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/** Soubor nabízený z PC (nebo APK ve frontě, záloha na PC). */
data class PcFile(
    val name: String,
    val size: Long,
    val modified: Long,
    val sha256: String? = null,
)

data class PcHistoryEntry(
    val time: Long,
    val source: String,
    val title: String,
    val status: String,
    val detail: String,
)

/**
 * Plné propojení telefon↔PC (protokol 2 desktopového párovacího serveru):
 * soubory oběma směry, APK fronta, zálohy ke stažení, sdílená historie.
 */
object PcLink {

    private fun encode(name: String): String =
        URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    private fun parseFiles(array: JSONArray?): List<PcFile> {
        if (array == null) return emptyList()
        return List(array.length()) {
            val o = array.getJSONObject(it)
            PcFile(
                name = o.optString("name"),
                size = o.optLong("size"),
                modified = o.optLong("modified"),
                sha256 = o.optString("sha256").ifBlank { null },
            )
        }
    }

    fun info(client: PcClient): JSONObject = client.request("/api/info")

    fun listFiles(client: PcClient): List<PcFile> =
        parseFiles(client.request("/api/files").optJSONArray("files"))

    fun listApkQueue(client: PcClient): List<PcFile> =
        parseFiles(client.request("/api/apk-queue").optJSONArray("apk"))

    fun listBackups(client: PcClient): List<PcFile> =
        parseFiles(client.request("/api/backups").optJSONArray("backups"))

    fun history(client: PcClient): List<PcHistoryEntry> {
        val array = client.request("/api/history").optJSONArray("history")
            ?: return emptyList()
        return List(array.length()) {
            val o = array.getJSONObject(it)
            PcHistoryEntry(
                time = (o.optDouble("time") * 1000).toLong(),
                source = o.optString("source"),
                title = o.optString("title"),
                status = o.optString("status"),
                detail = o.optString("detail"),
            )
        }
    }

    fun addHistory(client: PcClient, title: String, status: String, detail: String = "") {
        runCatching {
            client.request(
                "/api/history", "POST",
                JSONObject().put("source", "phone").put("title", title)
                    .put("status", status).put("detail", detail),
            )
        }
    }

    fun cancelOperation(client: PcClient, id: String): JSONObject =
        client.request("/api/operations/$id/cancel", "POST", JSONObject())

    fun reportApkResult(client: PcClient, name: String, status: String, message: String = "") {
        runCatching {
            client.request(
                "/api/apk-queue/${encode(name)}/result", "POST",
                JSONObject().put("status", status).put("message", message),
            )
        }
    }

    private fun download(
        client: PcClient,
        path: String,
        target: File,
        onProgress: (Int) -> Unit,
    ): File {
        val conn = URL(client.pc.baseUrl + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 5000
        conn.readTimeout = 120000
        conn.setRequestProperty("X-Acid-Token", client.pc.token)
        val code = conn.responseCode
        if (code !in 200..299) {
            val text = conn.errorStream?.bufferedReader()?.readText() ?: ""
            throw IllegalStateException("PC odpovědělo $code: $text")
        }
        val total = conn.contentLengthLong
        target.parentFile?.mkdirs()
        conn.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            }
        }
        return target
    }

    fun downloadFile(
        client: PcClient, name: String, targetDir: File,
        onProgress: (Int) -> Unit = {},
    ): File = download(client, "/api/files/${encode(name)}", File(targetDir, name), onProgress)

    fun downloadApk(
        client: PcClient, apk: PcFile, targetDir: File,
        onProgress: (Int) -> Unit = {},
    ): File {
        val file = download(
            client, "/api/apk-queue/${encode(apk.name)}",
            File(targetDir, apk.name), onProgress,
        )
        if (apk.sha256 != null) {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (actual != apk.sha256) {
                throw IllegalStateException("SHA-256 staženého APK nesouhlasí s frontou na PC.")
            }
        }
        return file
    }

    fun downloadBackup(
        client: PcClient, name: String, targetDir: File,
        onProgress: (Int) -> Unit = {},
    ): File = download(client, "/api/backups/${encode(name)}", File(targetDir, name), onProgress)

    /** Odešle libovolný soubor z telefonu do PC (příjem v inboxu desktopu). */
    fun uploadFile(client: PcClient, file: File, displayName: String = file.name): JSONObject {
        val conn = URL(client.pc.baseUrl + "/api/files?name=" + encode(displayName))
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 5000
        conn.readTimeout = 120000
        conn.setRequestProperty("X-Acid-Token", client.pc.token)
        conn.setRequestProperty("Content-Type", "application/octet-stream")
        conn.doOutput = true
        conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("PC odpovědělo $code: $text")
        return JSONObject(text.ifBlank { "{}" })
    }
}
