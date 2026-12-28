package cz.acidflash.app.core

import android.content.Context
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * Párování s desktopovou ACID FLASH v místní síti.
 * Desktop zobrazí QR kód: acidflash://pair?host=IP&port=PORT&token=TOKEN&name=PC
 * Telefon si uloží PC a token; každá operace z PC se potvrzuje na telefonu.
 */
data class PairedPc(val name: String, val host: String, val port: Int, val token: String) {
    val baseUrl: String get() = "http://$host:$port"
    fun toJson(): JSONObject = JSONObject()
        .put("name", name).put("host", host).put("port", port).put("token", token)

    companion object {
        fun fromJson(o: JSONObject) = PairedPc(
            o.optString("name", "PC"), o.optString("host"),
            o.optInt("port", 8766), o.optString("token"),
        )

        /** Rozparsuje obsah QR kódu z desktopu. */
        fun parseQr(text: String): PairedPc? {
            if (!text.startsWith("acidflash://pair")) return null
            val query = text.substringAfter('?', "")
            val params = query.split('&').mapNotNull {
                val parts = it.split('=', limit = 2)
                if (parts.size == 2) parts[0] to java.net.URLDecoder.decode(parts[1], "UTF-8") else null
            }.toMap()
            val host = params["host"] ?: return null
            val token = params["token"] ?: return null
            return PairedPc(
                name = params["name"] ?: "PC",
                host = host,
                port = params["port"]?.toIntOrNull() ?: 8766,
                token = token,
            )
        }
    }
}

object PairingStore {
    private fun prefs(context: Context) =
        context.getSharedPreferences("paired_pcs", Context.MODE_PRIVATE)

    fun list(context: Context): List<PairedPc> {
        val raw = prefs(context).getString("pcs", "[]") ?: "[]"
        val arr = JSONArray(raw)
        return List(arr.length()) { PairedPc.fromJson(arr.getJSONObject(it)) }
    }

    fun add(context: Context, pc: PairedPc) {
        val current = list(context).filterNot { it.host == pc.host && it.port == pc.port }
        save(context, current + pc)
        if (activeKey(context) == null) setActive(context, pc)
    }

    fun remove(context: Context, pc: PairedPc) {
        save(context, list(context).filterNot { it.host == pc.host && it.port == pc.port })
        if (activeKey(context) == key(pc)) {
            prefs(context).edit().remove("active").apply()
        }
    }

    private fun key(pc: PairedPc) = "${pc.host}:${pc.port}"

    private fun activeKey(context: Context): String? =
        prefs(context).getString("active", null)

    /** Aktivní PC pro zálohy a vzdálené operace (výchozí první spárované). */
    fun active(context: Context): PairedPc? {
        val pcs = list(context)
        return pcs.firstOrNull { key(it) == activeKey(context) } ?: pcs.firstOrNull()
    }

    fun setActive(context: Context, pc: PairedPc) =
        prefs(context).edit().putString("active", key(pc)).apply()

    fun isActive(context: Context, pc: PairedPc): Boolean =
        active(context)?.let { key(it) == key(pc) } == true

    private fun save(context: Context, pcs: List<PairedPc>) {
        val arr = JSONArray()
        pcs.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("pcs", arr.toString()).apply()
    }

    fun deviceId(context: Context): String {
        val sp = prefs(context)
        return sp.getString("device_id", null) ?: UUID.randomUUID().toString().also {
            sp.edit().putString("device_id", it).apply()
        }
    }
}

/** Klient desktopového párovacího serveru (HTTP v místní síti, token v hlavičce). */
class PcClient(val pc: PairedPc) {

    fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val conn = URL(pc.baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 5000
        conn.readTimeout = 15000
        conn.setRequestProperty("X-Acid-Token", pc.token)
        conn.setRequestProperty("Content-Type", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("PC odpovědělo $code: $text")
        return JSONObject(text.ifBlank { "{}" })
    }

    fun ping(): JSONObject = request("/api/ping")

    fun registerDevice(context: Context): JSONObject = request(
        "/api/device", "POST", JSONObject()
            .put("device_id", PairingStore.deviceId(context))
            .put("model", Build.MODEL)
            .put("manufacturer", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT),
    )

    /** Stav operací běžících na PC (flash, záloha, instalace…). */
    fun operations(): JSONArray = request("/api/operations").optJSONArray("operations") ?: JSONArray()

    /** Požádá PC o spuštění operace; PC si ji nechá potvrdit na telefonu. */
    fun startOperation(type: String, params: JSONObject = JSONObject()): JSONObject =
        request("/api/operations", "POST", JSONObject().put("type", type).put("params", params))

    fun confirmOperation(id: String, approved: Boolean): JSONObject =
        request("/api/operations/$id/confirm", "POST", JSONObject().put("approved", approved))

    /** Odešle zálohovací balíček (ZIP) do PC. */
    fun uploadBackup(file: java.io.File): JSONObject {
        val conn = URL(pc.baseUrl + "/api/backup?name=" + file.name)
            .openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 5000
        conn.readTimeout = 120000
        conn.setRequestProperty("X-Acid-Token", pc.token)
        conn.setRequestProperty("Content-Type", "application/zip")
        conn.doOutput = true
        conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("PC odpovědělo $code: $text")
        return JSONObject(text.ifBlank { "{}" })
    }
}
