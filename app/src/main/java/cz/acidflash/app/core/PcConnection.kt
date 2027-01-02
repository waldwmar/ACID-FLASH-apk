package cz.acidflash.app.core

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.BatteryManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.Closeable
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

/**
 * Balíček 1: úplné propojení telefon ↔ PC.
 *
 * Navazuje na existující párování ([PairedPc], [PairingStore], [PcClient])
 * a protokol 2 ([PcLink]). Desktopový server poslouchá na portu 8766 a
 * ověřuje hlavičku `X-Acid-Token`. Tentýž HTTP protokol se používá přes:
 *  - USB kabel (adb reverse, telefon volá 127.0.0.1),
 *  - Wi-Fi v místní síti,
 *  - internet / VPN (Tailscale, WireGuard, relay) – jen HTTPS nebo VPN IP.
 * Bluetooth RFCOMM používá řádkový protokol [PcMessage] (jeden JSON na řádek).
 *
 * Všechny síťové metody jsou blokující – volat z IO vlákna / Dispatchers.IO.
 * Citlivé příkazy (vypnutí PC, restart, …) vyžadují výslovné potvrzení.
 */

// ---------------------------------------------------------------------------
// Transporty a endpoint
// ---------------------------------------------------------------------------

enum class PcTransport(val labelCs: String, val descriptionCs: String) {
    USB_ADB("USB kabel (adb)", "Telefon volá PC přes USB tunel, bez Wi-Fi."),
    WIFI_LAN("Wi-Fi (místní síť)", "Telefon a PC na stejné Wi-Fi, HTTP + token."),
    BLUETOOTH("Bluetooth", "RFCOMM spojení se spárovaným PC, pomalejší, bez sítě."),
    INTERNET("Internet / VPN", "Tailscale, WireGuard nebo HTTPS relay s tokenem."),
}

data class PcEndpoint(
    val name: String = "PC",
    val host: String,
    val port: Int = DEFAULT_PORT,
    val token: String,
    val transport: PcTransport = PcTransport.WIFI_LAN,
    val useHttps: Boolean = false,
    /** Volitelná cesta za reverzní proxy, např. "/acid". Bez koncového lomítka. */
    val pathPrefix: String = "",
) {
    val baseUrl: String
        get() = (if (useHttps) "https" else "http") + "://$host:$port" +
            pathPrefix.trimEnd('/')

    /** Převod na starší typ párování (jen pro HTTP transporty). */
    fun toPairedPc(): PairedPc = PairedPc(name = name, host = host, port = port, token = token)

    fun isLocalOrVpn(): Boolean = PcAddress.isLocalOrVpnHost(host)

    /**
     * Kontrola před připojením. Vrací seznam chyb česky; prázdný = v pořádku.
     * Přes internet se odmítá holé HTTP na veřejnou adresu (token by šel
     * v čitelné podobě) – povolené je HTTPS nebo privátní/VPN adresa.
     */
    fun validate(): List<String> {
        val errors = mutableListOf<String>()
        if (transport == PcTransport.BLUETOOTH) {
            if (!PcAddress.isValidMacAddress(host)) {
                errors += "Bluetooth adresa PC musí být ve tvaru AA:BB:CC:DD:EE:FF."
            }
        } else if (!PcAddress.isValidHost(host)) {
            errors += "Adresa PC není platná (IP adresa nebo název počítače)."
        }
        if (port !in 1..65535) errors += "Port musí být 1 až 65535."
        if (token.isBlank()) errors += "Chybí párovací token z desktopu."
        if (token.length in 1..7) errors += "Token je podezřele krátký – zkontroluj ho."
        if (transport == PcTransport.INTERNET && !useHttps && !isLocalOrVpn()) {
            errors += "Přes internet nepoužívej holé HTTP na veřejnou adresu. " +
                "Použij HTTPS, Tailscale nebo WireGuard."
        }
        if (pathPrefix.isNotEmpty() && !pathPrefix.startsWith("/")) {
            errors += "Cesta za proxy musí začínat lomítkem."
        }
        return errors
    }

    companion object {
        const val DEFAULT_PORT = 8766

        fun fromPairedPc(
            pc: PairedPc,
            transport: PcTransport = PcTransport.WIFI_LAN,
            useHttps: Boolean = false,
        ): PcEndpoint = PcEndpoint(pc.name, pc.host, pc.port, pc.token, transport, useHttps)
    }
}

object PcAddress {
    private val macRegex = Regex("(?i)^([0-9a-f]{2}:){5}[0-9a-f]{2}$")
    private val hostRegex = Regex("^[A-Za-z0-9._-]+$")

    fun isValidMacAddress(text: String): Boolean = macRegex.matches(text.trim())

    fun isValidHost(text: String): Boolean {
        val host = text.trim()
        if (host.isEmpty() || host.length > 253) return false
        if (host.contains("://") || host.contains("/") || host.contains(" ")) return false
        // IPv6 v hranatých závorkách, např. [fd7a:115c::1]
        if (host.startsWith("[") && host.endsWith("]")) {
            return host.substring(1, host.length - 1).all {
                it.isDigit() || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.'
            }
        }
        if (!hostRegex.matches(host)) return false
        // Čistě číselný zápis musí být platná IPv4.
        if (host.all { it.isDigit() || it == '.' }) return parseIpv4(host) != null
        return !host.startsWith(".") && !host.endsWith(".") && !host.contains("..")
    }

    fun parseIpv4(text: String): List<Int>? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        val numbers = parts.map { it.toIntOrNull() ?: return null }
        return if (numbers.all { it in 0..255 }) numbers else null
    }

    /** Privátní, loopback, link-local a VPN rozsahy (vč. Tailscale 100.64.0.0/10). */
    fun isLocalOrVpnHost(host: String): Boolean {
        val h = host.trim().lowercase().removeSurrounding("[", "]")
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".ts.net")) return true
        if (h == "::1" || h.startsWith("fe80:") || h.startsWith("fd") || h.startsWith("fc")) {
            return true
        }
        val ip = parseIpv4(h) ?: return false
        return when {
            ip[0] == 127 -> true                       // loopback (USB tunel)
            ip[0] == 10 -> true                        // 10.0.0.0/8
            ip[0] == 172 && ip[1] in 16..31 -> true    // 172.16.0.0/12
            ip[0] == 192 && ip[1] == 168 -> true       // 192.168.0.0/16
            ip[0] == 169 && ip[1] == 254 -> true       // link-local
            ip[0] == 100 && ip[1] in 64..127 -> true   // CGNAT / Tailscale
            else -> false
        }
    }

    /**
     * Rozparsuje adresu zadanou uživatelem: `192.168.1.10`, `pc:8766`,
     * `https://mujpc.example.cz/acid`, `100.101.102.103` (Tailscale).
     * Bez schématu se u veřejné adresy předpokládá HTTPS, u privátní HTTP.
     */
    fun parseAddressInput(
        input: String,
        token: String,
        name: String = "PC",
        transport: PcTransport = PcTransport.INTERNET,
    ): PcEndpoint? {
        var rest = input.trim()
        if (rest.isEmpty()) return null
        var https: Boolean? = null
        when {
            rest.startsWith("https://", ignoreCase = true) -> {
                https = true; rest = rest.substring(8)
            }
            rest.startsWith("http://", ignoreCase = true) -> {
                https = false; rest = rest.substring(7)
            }
        }
        val slash = rest.indexOf('/')
        val path = if (slash >= 0) rest.substring(slash).trimEnd('/') else ""
        if (slash >= 0) rest = rest.substring(0, slash)
        if (rest.isEmpty()) return null

        var host = rest
        var port: Int? = null
        if (rest.startsWith("[")) { // IPv6
            val close = rest.indexOf(']')
            if (close < 0) return null
            host = rest.substring(0, close + 1)
            val tail = rest.substring(close + 1)
            if (tail.isNotEmpty()) {
                if (!tail.startsWith(":")) return null
                port = tail.substring(1).toIntOrNull() ?: return null
            }
        } else if (rest.count { it == ':' } == 1) {
            host = rest.substringBefore(':')
            port = rest.substringAfter(':').toIntOrNull() ?: return null
        }
        if (!isValidHost(host)) return null
        val useHttps = https ?: !isLocalOrVpnHost(host)
        return PcEndpoint(
            name = name.ifBlank { "PC" },
            host = host,
            port = port ?: if (useHttps && transport == PcTransport.INTERNET &&
                !isLocalOrVpnHost(host)
            ) 443 else PcEndpoint.DEFAULT_PORT,
            token = token.trim(),
            transport = transport,
            useHttps = useHttps,
            pathPrefix = path,
        )
    }
}

// ---------------------------------------------------------------------------
// QR párovací payload (rozšíření původního acidflash://pair)
// ---------------------------------------------------------------------------

/**
 * Generování a čtení QR payloadu. Zpětně kompatibilní s [PairedPc.parseQr]:
 * `acidflash://pair?host=…&port=…&token=…&name=…&v=2&transport=wifi&https=0`
 * Pro Bluetooth: `…&transport=bluetooth&mac=AA:BB:…`
 */
object PcQrPayload {
    fun generate(endpoint: PcEndpoint): String {
        fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
        val params = mutableListOf(
            "v" to "2",
            "name" to endpoint.name,
            "token" to endpoint.token,
            "transport" to when (endpoint.transport) {
                PcTransport.USB_ADB -> "usb"
                PcTransport.WIFI_LAN -> "wifi"
                PcTransport.BLUETOOTH -> "bluetooth"
                PcTransport.INTERNET -> "internet"
            },
        )
        if (endpoint.transport == PcTransport.BLUETOOTH) {
            params += "mac" to endpoint.host
        } else {
            params += "host" to endpoint.host
            params += "port" to endpoint.port.toString()
            params += "https" to if (endpoint.useHttps) "1" else "0"
            if (endpoint.pathPrefix.isNotEmpty()) params += "path" to endpoint.pathPrefix
        }
        return "acidflash://pair?" + params.joinToString("&") { "${it.first}=${enc(it.second)}" }
    }

    fun parse(text: String): PcEndpoint? {
        val trimmed = text.trim()
        if (!trimmed.startsWith("acidflash://pair")) return null
        val query = trimmed.substringAfter('?', "")
        if (query.isEmpty()) return null
        val params = query.split('&').mapNotNull { part ->
            val pieces = part.split('=', limit = 2)
            if (pieces.size == 2) {
                pieces[0] to URLDecoder.decode(pieces[1], "UTF-8")
            } else {
                null
            }
        }.toMap()
        val token = params["token"]?.takeIf { it.isNotBlank() } ?: return null
        val name = params["name"]?.ifBlank { "PC" } ?: "PC"
        val transport = when (params["transport"]?.lowercase()) {
            "usb" -> PcTransport.USB_ADB
            "bluetooth", "bt" -> PcTransport.BLUETOOTH
            "internet", "remote", "vpn" -> PcTransport.INTERNET
            else -> PcTransport.WIFI_LAN
        }
        if (transport == PcTransport.BLUETOOTH) {
            val mac = params["mac"] ?: params["host"] ?: return null
            if (!PcAddress.isValidMacAddress(mac)) return null
            return PcEndpoint(name, mac.uppercase(), PcEndpoint.DEFAULT_PORT, token, transport)
        }
        val host = params["host"]?.takeIf { it.isNotBlank() } ?: return null
        if (!PcAddress.isValidHost(host)) return null
        val port = params["port"]?.toIntOrNull() ?: PcEndpoint.DEFAULT_PORT
        if (port !in 1..65535) return null
        return PcEndpoint(
            name = name,
            host = host,
            port = port,
            token = token,
            transport = transport,
            useHttps = params["https"] == "1" || params["https"] == "true",
            pathPrefix = params["path"] ?: "",
        )
    }
}

// ---------------------------------------------------------------------------
// Plochý JSON (řádkový protokol Bluetooth, testovatelný bez org.json)
// ---------------------------------------------------------------------------

/** Minimální kodér/dekodér plochého JSON objektu {string: string|number|bool}. */
object PcFlatJson {
    fun encode(fields: Map<String, String>): String = buildString {
        append('{')
        fields.entries.forEachIndexed { index, (key, value) ->
            if (index > 0) append(',')
            append('"').append(escape(key)).append("\":\"").append(escape(value)).append('"')
        }
        append('}')
    }

    private fun escape(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    /** Vrátí null při neplatném vstupu. Hodnoty čísel/boolů vrací jako text. */
    fun decode(text: String): Map<String, String>? {
        val s = text.trim()
        if (!s.startsWith("{") || !s.endsWith("}")) return null
        val result = linkedMapOf<String, String>()
        var i = 1
        fun skipWs() { while (i < s.length && s[i].isWhitespace()) i++ }
        fun readString(): String? {
            if (i >= s.length || s[i] != '"') return null
            i++
            val sb = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (i >= s.length) return null
                        when (val e = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'u' -> {
                                if (i + 4 > s.length) return null
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: return null
                                sb.append(code.toChar()); i += 4
                            }
                            else -> return null
                        }
                    }
                    else -> sb.append(c)
                }
            }
            return null
        }
        skipWs()
        if (i < s.length && s[i] == '}') return result
        while (true) {
            skipWs()
            val key = readString() ?: return null
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++; skipWs()
            val value: String = if (i < s.length && s[i] == '"') {
                readString() ?: return null
            } else {
                val start = i
                while (i < s.length && s[i] != ',' && s[i] != '}') i++
                val raw = s.substring(start, i).trim()
                if (raw.isEmpty() || raw == "null") return null
                raw
            }
            result[key] = value
            skipWs()
            when {
                i < s.length && s[i] == ',' -> i++
                i < s.length && s[i] == '}' -> return result
                else -> return null
            }
        }
    }
}

/** Zpráva řádkového protokolu (Bluetooth i vnitřní předávání příkazů). */
data class PcMessage(
    val type: String,
    val id: String = UUID.randomUUID().toString(),
    val fields: Map<String, String> = emptyMap(),
) {
    fun encode(): String = PcFlatJson.encode(
        linkedMapOf("type" to type, "id" to id) + fields,
    )

    companion object {
        const val MAX_LINE_BYTES = 256 * 1024

        fun decode(line: String): PcMessage? {
            if (line.length > MAX_LINE_BYTES) return null
            val map = PcFlatJson.decode(line) ?: return null
            val type = map["type"]?.takeIf { it.isNotBlank() } ?: return null
            return PcMessage(
                type = type,
                id = map["id"] ?: "",
                fields = map - "type" - "id",
            )
        }
    }
}

// ---------------------------------------------------------------------------
// USB přes adb: návod a stav
// ---------------------------------------------------------------------------

data class PcConnectionStatus(
    val transport: PcTransport,
    val reachable: Boolean,
    val detailCs: String,
    val latencyMs: Long? = null,
)

object AdbUsbGuide {
    const val PORT = PcEndpoint.DEFAULT_PORT

    /** Telefon → PC server: tunel z telefonu (127.0.0.1) na PC. Hlavní směr. */
    val reverseCommand: String get() = "adb reverse tcp:$PORT tcp:$PORT"
    /** PC → server v telefonu (kdyby desktop volal telefon). */
    val forwardCommand: String get() = "adb forward tcp:$PORT tcp:$PORT"
    val removeReverseCommand: String get() = "adb reverse --remove tcp:$PORT"
    val listCommand: String get() = "adb reverse --list"

    val stepsCs: List<String> = listOf(
        "Připoj telefon k PC kabelem USB a povol ladění přes USB (vývojářské možnosti).",
        "Na PC spusť desktopovou ACID FLASH – párovací server poslouchá na portu $PORT.",
        "Na PC v příkazovém řádku spusť: $reverseCommand",
        "Tím se port $PORT v telefonu přesměruje kabelem na PC. Wi-Fi není potřeba.",
        "V aplikaci zvol transport USB, zadej token z desktopu a ověř spojení.",
        "Po odpojení kabelu tunel zanikne; příkaz stačí zopakovat. " +
            "Zrušení: $removeReverseCommand",
        "Poznámka: `adb forward` je opačný směr (PC volá server v telefonu), " +
            "pro ovládání PC z telefonu se používá `adb reverse` výše.",
    )

    fun endpoint(token: String, name: String = "PC (USB)"): PcEndpoint = PcEndpoint(
        name = name, host = "127.0.0.1", port = PORT, token = token,
        transport = PcTransport.USB_ADB, useHttps = false,
    )

    /** Blokující ověření tunelu (ping na 127.0.0.1). Volat z IO vlákna. */
    fun checkStatus(token: String): PcConnectionStatus =
        PcConnectionClient(endpoint(token)).checkConnection()
}

// ---------------------------------------------------------------------------
// Vzdálené připojení přes internet: návody
// ---------------------------------------------------------------------------

data class PcRemoteGuide(
    val id: String,
    val titleCs: String,
    val summaryCs: String,
    val stepsCs: List<String>,
    val warningsCs: List<String>,
)

object PcRemoteGuides {
    val all: List<PcRemoteGuide> = listOf(
        PcRemoteGuide(
            id = "tailscale",
            titleCs = "Tailscale (doporučeno)",
            summaryCs = "Soukromá VPN síť mezi telefonem a PC, bez veřejné adresy " +
                "a bez přesměrování portů. Zdarma pro osobní použití.",
            stepsCs = listOf(
                "Nainstaluj Tailscale do telefonu i na PC a přihlas se stejným účtem.",
                "Na PC zjisti Tailscale adresu (100.x.y.z) nebo název *.ts.net.",
                "Spusť desktopovou ACID FLASH a opiš párovací token.",
                "Tady zadej adresu 100.x.y.z (port 8766) a token, ověř spojení.",
                "Spojení funguje odkudkoli, dokud běží Tailscale na obou stranách.",
            ),
            warningsCs = listOf(
                "Token přesto nikomu nedávej – kdo ho má, ovládá propojení.",
            ),
        ),
        PcRemoteGuide(
            id = "wireguard",
            titleCs = "WireGuard (vlastní VPN)",
            summaryCs = "Vlastní VPN tunel, např. přes domácí router nebo vlastní server.",
            stepsCs = listOf(
                "Nastav WireGuard server (router / VPS) a klienty v telefonu i na PC.",
                "PC i telefon dostanou adresy z VPN rozsahu (např. 10.8.0.x).",
                "Zadej VPN adresu PC, port 8766 a token z desktopu.",
            ),
            warningsCs = listOf(
                "Klíče WireGuardu si zálohuj a nikomu je neposílej.",
            ),
        ),
        PcRemoteGuide(
            id = "relay",
            titleCs = "Relay / reverzní tunel",
            summaryCs = "PC se samo připojí ven na relay server (VPS), telefon volá relay. " +
                "Vhodné, když PC nemá veřejnou adresu a VPN nechceš.",
            stepsCs = listOf(
                "Pořiď si malý VPS nebo použij vlastní server s veřejnou adresou.",
                "Na PC spusť reverzní SSH tunel: ssh -R 8766:localhost:8766 uzivatel@relay",
                "Před relay postav HTTPS reverzní proxy (např. Caddy) s platným certifikátem.",
                "Tady zadej https://relay.example.cz a token; port nech 443.",
            ),
            warningsCs = listOf(
                "Bez HTTPS by token i data šly internetem čitelně – aplikace to odmítne.",
                "Relay server vidí provoz, pokud není HTTPS až na PC. Používej vlastní relay.",
            ),
        ),
        PcRemoteGuide(
            id = "https-proxy",
            titleCs = "Přímé HTTPS přes reverzní proxy",
            summaryCs = "Když má PC (nebo domácí server) veřejnou adresu a doménu.",
            stepsCs = listOf(
                "Nasměruj doménu na PC a nastav reverzní proxy s Let's Encrypt certifikátem.",
                "Proxy přesměruje https://mujpc.example.cz/acid na http://localhost:8766.",
                "Tady zadej celou adresu včetně cesty a token z desktopu.",
            ),
            warningsCs = listOf(
                "Nikdy nevystavuj holý port 8766 (HTTP) přímo do internetu.",
                "Token pravidelně měň a sleduj logy proxy.",
            ),
        ),
    )
}

// ---------------------------------------------------------------------------
// Payloady funkcí (schránka, notifikace, SMS, baterie, stav)
// ---------------------------------------------------------------------------

object PcPayloads {
    fun clipboard(text: String, source: String = "phone"): Map<String, String> = mapOf(
        "text" to text, "source" to source,
        "time" to System.currentTimeMillis().toString(),
    )

    fun notification(
        appName: String,
        title: String,
        text: String,
        timeMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> = mapOf(
        "app" to appName, "title" to title, "text" to text,
        "time" to timeMillis.toString(), "source" to "phone",
    )

    fun sms(
        sender: String,
        text: String,
        timeMillis: Long = System.currentTimeMillis(),
    ): Map<String, String> = mapOf(
        "sender" to sender, "text" to text,
        "time" to timeMillis.toString(), "source" to "phone",
    )
}

data class BatterySnapshot(
    val levelPercent: Int,
    val charging: Boolean,
    val pluggedCs: String,
    val temperatureC: Float?,
    val voltageMv: Int?,
    val healthCs: String,
) {
    fun toFields(): Map<String, String> = buildMap {
        put("level_percent", levelPercent.toString())
        put("charging", charging.toString())
        put("plugged", pluggedCs)
        temperatureC?.let { put("temperature_c", "%.1f".format(it)) }
        voltageMv?.let { put("voltage_mv", it.toString()) }
        put("health", healthCs)
        put("time", System.currentTimeMillis().toString())
    }

    fun summaryCs(): String = buildString {
        append("Baterie $levelPercent %")
        append(if (charging) ", nabíjí se ($pluggedCs)" else ", nenabíjí se")
        temperatureC?.let { append(", %.1f °C".format(it)) }
        append(", zdraví: $healthCs")
    }

    companion object {
        fun percent(level: Int, scale: Int): Int =
            if (level < 0 || scale <= 0) -1 else (level * 100 / scale).coerceIn(0, 100)
    }
}

object BatteryReader {
    fun read(context: Context): BatterySnapshot {
        val intent = context.registerReceiver(
            null, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
        )
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val tempTenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val voltage = intent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1
        val health = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "dobré"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "přehřívání"
            BatteryManager.BATTERY_HEALTH_DEAD -> "mrtvá"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "přepětí"
            BatteryManager.BATTERY_HEALTH_COLD -> "studená"
            BatteryManager.BATTERY_HEALTH_UNSPECIFIED_FAILURE -> "chyba"
            else -> "neznámé"
        }
        return BatterySnapshot(
            levelPercent = BatterySnapshot.percent(level, scale),
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL,
            pluggedCs = when (plugged) {
                BatteryManager.BATTERY_PLUGGED_AC -> "síť"
                BatteryManager.BATTERY_PLUGGED_USB -> "USB"
                BatteryManager.BATTERY_PLUGGED_WIRELESS -> "bezdrátově"
                else -> "odpojeno"
            },
            temperatureC = if (tempTenths == Int.MIN_VALUE) null else tempTenths / 10f,
            voltageMv = if (voltage > 0) voltage else null,
            healthCs = health,
        )
    }
}

/** Schránka telefonu (čtení jen na výslovnou akci uživatele v popředí). */
object PhoneClipboard {
    fun read(context: Context): String? {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = manager.primaryClip ?: return null
        if (clip.itemCount == 0) return null
        return clip.getItemAt(0).coerceToText(context)?.toString()
    }

    fun write(context: Context, text: String, label: String = "ACID FLASH z PC") {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
    }
}

/** „Najít telefon“: hlasité zvonění + vibrace, dokud ho uživatel nezastaví. */
object PhoneRing {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null

    val isRinging: Boolean get() = ringtone?.isPlaying == true

    fun start(context: Context) {
        stop()
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(context.applicationContext, uri)?.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
            play()
        }
        vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager)
                .defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= 26) {
            vibrator?.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 600, 400, 600, 400), 0),
            )
        } else {
            @Suppress("DEPRECATION")
            vibrator?.vibrate(longArrayOf(0, 600, 400, 600, 400), 0)
        }
    }

    fun stop() {
        runCatching { ringtone?.stop() }
        ringtone = null
        runCatching { vibrator?.cancel() }
        vibrator = null
    }
}

// ---------------------------------------------------------------------------
// Příkazy: ovládání PC a příkazy z PC do telefonu
// ---------------------------------------------------------------------------

/** Příkaz pro PC. [sensitive] vyžaduje potvrzení uživatele na telefonu. */
enum class PcControlCommand(
    val id: String,
    val labelCs: String,
    val sensitive: Boolean = false,
) {
    LOCK("lock", "Zamknout PC"),
    SLEEP("sleep", "Uspat PC", sensitive = true),
    SHUTDOWN("shutdown", "Vypnout PC", sensitive = true),
    RESTART("restart", "Restartovat PC", sensitive = true),
    VOLUME_UP("volume_up", "Hlasitost +"),
    VOLUME_DOWN("volume_down", "Hlasitost −"),
    VOLUME_MUTE("volume_mute", "Ztlumit zvuk"),
    MEDIA_PLAY_PAUSE("media_play_pause", "Přehrát / pauza"),
    MEDIA_NEXT("media_next", "Další skladba"),
    MEDIA_PREVIOUS("media_previous", "Předchozí skladba"),
    SCREENSHOT("screenshot", "Screenshot PC"),
    RING_PC("ring_pc", "Rozzvonit PC"),
    OPEN_ACID_FLASH("open_acid_flash", "Otevřít ACID FLASH na PC");

    companion object {
        fun fromId(id: String): PcControlCommand? = entries.firstOrNull { it.id == id }
    }
}

/** Příkaz z PC do telefonu. Povolený seznam – nic mimo něj se neprovádí. */
enum class PcIncomingType(val id: String, val labelCs: String, val sensitive: Boolean) {
    RING("ring", "Rozzvonit telefon (najít telefon)", false),
    STOP_RING("stop_ring", "Zastavit zvonění", false),
    VIBRATE("vibrate", "Zavibrovat", false),
    BATTERY("battery", "Odeslat stav baterie", false),
    CLIPBOARD_SET("clipboard_set", "Nastavit schránku telefonu", true),
    CLIPBOARD_GET("clipboard_get", "Přečíst schránku telefonu", true),
    SHOW_NOTIFICATION("show_notification", "Zobrazit notifikaci", false),
    BACKUP_NOW("backup_now", "Zálohovat do PC", true),
    MIRROR_STATUS("mirror_status", "Stav zrcadlení", false);

    companion object {
        fun fromId(id: String): PcIncomingType? = entries.firstOrNull { it.id == id }
    }
}

data class PcIncomingCommand(
    val id: String,
    val type: PcIncomingType?,
    val rawType: String,
    val params: Map<String, String> = emptyMap(),
) {
    val requiresConfirmation: Boolean get() = type?.sensitive == true
    val isAllowed: Boolean get() = type != null

    companion object {
        fun fromFields(fields: Map<String, String>): PcIncomingCommand {
            val raw = fields["type"] ?: ""
            return PcIncomingCommand(
                id = fields["id"] ?: "",
                type = PcIncomingType.fromId(raw),
                rawType = raw,
                params = fields - "id" - "type",
            )
        }
    }
}

object PcCommandPolicy {
    /** Neznámý příkaz se nikdy neprovádí, citlivý jen po potvrzení. */
    fun canExecute(command: PcIncomingCommand, confirmedByUser: Boolean): Boolean =
        command.isAllowed && (!command.requiresConfirmation || confirmedByUser)

    fun canSendControl(command: PcControlCommand, confirmedByUser: Boolean): Boolean =
        !command.sensitive || confirmedByUser
}

data class OperationProgress(
    val id: String,
    val title: String,
    val status: String,
    val progressPercent: Int,
) {
    val isFinished: Boolean
        get() = status in setOf("done", "finished", "error", "failed", "cancelled", "canceled")

    fun summaryCs(): String = "$title: $status · $progressPercent %"

    companion object {
        fun fromFields(fields: Map<String, String>): OperationProgress = OperationProgress(
            id = fields["id"] ?: "",
            title = fields["title"]?.ifBlank { null } ?: fields["type"] ?: "Operace",
            status = fields["status"] ?: "neznámý",
            progressPercent = (fields["progress"]?.toDoubleOrNull()?.toInt() ?: 0)
                .coerceIn(0, 100),
        )
    }
}

data class MirrorStatus(
    val active: Boolean,
    val detailCs: String,
    val resolution: String? = null,
    val fps: Int? = null,
) {
    companion object {
        fun fromFields(fields: Map<String, String>): MirrorStatus = MirrorStatus(
            active = fields["active"] == "true" || fields["status"] == "running",
            detailCs = fields["detail"] ?: fields["status"] ?: "neznámý stav",
            resolution = fields["resolution"]?.ifBlank { null },
            fps = fields["fps"]?.toDoubleOrNull()?.toInt(),
        )
    }
}

// ---------------------------------------------------------------------------
// HTTP klient (USB tunel / Wi-Fi LAN / internet-VPN) nad protokolem desktopu
// ---------------------------------------------------------------------------

/**
 * Klient párovacího serveru desktopu pro libovolný HTTP transport.
 * Pro běžné Wi-Fi párování lze dál používat [PcClient]/[PcLink]; tenhle
 * klient navíc umí HTTPS, cestu za proxy a funkce Balíčku 1.
 * Endpointy navíc oproti protokolu 2 (desktop je musí implementovat):
 * /api/clipboard, /api/notifications, /api/sms, /api/control,
 * /api/mirror/status|start|stop, /api/device/battery, /api/commands.
 */
class PcConnectionClient(val endpoint: PcEndpoint) {

    /** Starší klient pro delegování (soubory, zálohy) u prostého HTTP. */
    val legacyClient: PcClient get() = PcClient(endpoint.toPairedPc())

    private fun encode(name: String): String =
        URLEncoder.encode(name, "UTF-8").replace("+", "%20")

    fun request(path: String, method: String = "GET", body: JSONObject? = null): JSONObject {
        val errors = endpoint.validate()
        require(errors.isEmpty()) { errors.joinToString(" ") }
        val conn = URL(endpoint.baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = method
        conn.connectTimeout = 6_000
        conn.readTimeout = 20_000
        conn.setRequestProperty("X-Acid-Token", endpoint.token)
        conn.setRequestProperty("Content-Type", "application/json")
        if (body != null) {
            conn.doOutput = true
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("PC odpovědělo $code: $text")
        return JSONObject(text.ifBlank { "{}" })
    }

    private fun fieldsBody(fields: Map<String, String>): JSONObject =
        JSONObject().apply { fields.forEach { (k, v) -> put(k, v) } }

    // -- spojení a zařízení --------------------------------------------------

    fun ping(): JSONObject = request("/api/ping")

    /** Nikdy nevyhazuje – vrací stav pro UI (vč. latence). */
    fun checkConnection(): PcConnectionStatus {
        val started = System.currentTimeMillis()
        return try {
            val answer = ping()
            PcConnectionStatus(
                transport = endpoint.transport,
                reachable = true,
                detailCs = "PC ${endpoint.name} odpovídá" +
                    (answer.optString("name").takeIf { it.isNotBlank() }
                        ?.let { " ($it)" } ?: "") + ".",
                latencyMs = System.currentTimeMillis() - started,
            )
        } catch (e: Exception) {
            PcConnectionStatus(
                transport = endpoint.transport,
                reachable = false,
                detailCs = when (endpoint.transport) {
                    PcTransport.USB_ADB ->
                        "USB tunel neodpovídá. Zkontroluj kabel, ladění přes USB a " +
                            "příkaz ${AdbUsbGuide.reverseCommand} na PC. (${e.message})"
                    PcTransport.WIFI_LAN ->
                        "PC neodpovídá. Zkontroluj stejnou Wi-Fi a běžící desktop. (${e.message})"
                    PcTransport.INTERNET ->
                        "PC přes internet/VPN neodpovídá. Zkontroluj VPN/relay a adresu. (${e.message})"
                    PcTransport.BLUETOOTH -> "Bluetooth se přes HTTP nekontroluje."
                },
                latencyMs = System.currentTimeMillis() - started,
            )
        }
    }

    fun info(): JSONObject = request("/api/info")

    fun registerDevice(context: Context): JSONObject = request(
        "/api/device", "POST", JSONObject()
            .put("device_id", PairingStore.deviceId(context))
            .put("model", Build.MODEL)
            .put("manufacturer", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("sdk", Build.VERSION.SDK_INT)
            .put("transport", endpoint.transport.name.lowercase()),
    )

    fun sendBattery(context: Context): BatterySnapshot {
        val battery = BatteryReader.read(context)
        request("/api/device/battery", "POST", fieldsBody(battery.toFields()))
        return battery
    }

    /** Heartbeat: baterie + základní stav telefonu pro desktop. */
    fun sendDeviceStatus(context: Context): JSONObject {
        val battery = BatteryReader.read(context)
        val body = fieldsBody(battery.toFields())
            .put("model", Build.MODEL)
            .put("manufacturer", Build.MANUFACTURER)
            .put("android", Build.VERSION.RELEASE)
            .put("ringing", PhoneRing.isRinging)
            .put("transport", endpoint.transport.name.lowercase())
        return request("/api/device/status", "POST", body)
    }

    // -- průběh operací --------------------------------------------------------

    fun operations(): List<OperationProgress> {
        val array = request("/api/operations").optJSONArray("operations") ?: JSONArray()
        return List(array.length()) { index ->
            val o = array.getJSONObject(index)
            OperationProgress.fromFields(
                mapOf(
                    "id" to o.optString("id"),
                    "title" to o.optString("title"),
                    "type" to o.optString("type"),
                    "status" to o.optString("status"),
                    "progress" to o.optInt("progress").toString(),
                ),
            )
        }
    }

    fun startOperation(type: String, params: JSONObject = JSONObject()): JSONObject =
        request("/api/operations", "POST", JSONObject().put("type", type).put("params", params))

    fun confirmOperation(id: String, approved: Boolean): JSONObject =
        request("/api/operations/${encode(id)}/confirm", "POST",
            JSONObject().put("approved", approved))

    fun cancelOperation(id: String): JSONObject =
        request("/api/operations/${encode(id)}/cancel", "POST", JSONObject())

    // -- soubory oběma směry ---------------------------------------------------

    fun listFiles(): List<PcFile> = PcLink.listFiles(legacyClient)

    fun uploadFile(file: File, displayName: String = file.name): JSONObject {
        if (!endpoint.useHttps && endpoint.pathPrefix.isEmpty()) {
            return PcLink.uploadFile(legacyClient, file, displayName)
        }
        return uploadBinary("/api/files?name=" + encode(displayName), file,
            "application/octet-stream")
    }

    fun downloadFile(name: String, targetDir: File, onProgress: (Int) -> Unit = {}): File {
        if (!endpoint.useHttps && endpoint.pathPrefix.isEmpty()) {
            return PcLink.downloadFile(legacyClient, name, targetDir, onProgress)
        }
        return downloadBinary("/api/files/${encode(name)}", File(targetDir, name), onProgress)
    }

    private fun uploadBinary(path: String, file: File, contentType: String): JSONObject {
        val conn = URL(endpoint.baseUrl + path).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 6_000
        conn.readTimeout = 180_000
        conn.setRequestProperty("X-Acid-Token", endpoint.token)
        conn.setRequestProperty("Content-Type", contentType)
        conn.doOutput = true
        conn.outputStream.use { out -> file.inputStream().use { it.copyTo(out) } }
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("PC odpovědělo $code: $text")
        return JSONObject(text.ifBlank { "{}" })
    }

    private fun downloadBinary(path: String, target: File, onProgress: (Int) -> Unit): File {
        val conn = URL(endpoint.baseUrl + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 6_000
        conn.readTimeout = 180_000
        conn.setRequestProperty("X-Acid-Token", endpoint.token)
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

    // -- záloha do PC ------------------------------------------------------------

    /** Odešle zálohovací ZIP do PC (stejný endpoint jako [PcClient.uploadBackup]). */
    fun uploadBackup(file: File): JSONObject {
        if (!endpoint.useHttps && endpoint.pathPrefix.isEmpty()) {
            return legacyClient.uploadBackup(file)
        }
        return uploadBinary("/api/backup?name=" + encode(file.name), file, "application/zip")
    }

    fun listBackups(): List<PcFile> = PcLink.listBackups(legacyClient)

    fun downloadBackup(name: String, targetDir: File, onProgress: (Int) -> Unit = {}): File =
        downloadBinary("/api/backups/${encode(name)}", File(targetDir, name), onProgress)

    // -- schránka oběma směry ----------------------------------------------------

    fun sendClipboard(text: String): JSONObject =
        request("/api/clipboard", "POST", fieldsBody(PcPayloads.clipboard(text)))

    /** Text schránky z PC, nebo null, když PC žádný nemá. */
    fun fetchClipboard(): String? =
        request("/api/clipboard").optString("text").takeIf { it.isNotEmpty() }

    /** Pošle aktuální schránku telefonu do PC. Vrací odeslaný text. */
    fun pushPhoneClipboard(context: Context): String {
        val text = PhoneClipboard.read(context)
            ?: throw IllegalStateException("Schránka telefonu je prázdná.")
        sendClipboard(text)
        return text
    }

    /** Načte schránku z PC a vloží ji do telefonu. Vrací vložený text. */
    fun pullClipboardToPhone(context: Context): String {
        val text = fetchClipboard()
            ?: throw IllegalStateException("PC žádný text schránky nenabízí.")
        PhoneClipboard.write(context, text)
        return text
    }

    // -- notifikace a SMS do PC ---------------------------------------------------
    // Automatické předávání vyžaduje NotificationListenerService / SMS oprávnění
    // a zapojení koordinátorem; tady je přenosová vrstva pro libovolného volajícího.

    fun forwardNotification(appName: String, title: String, text: String): JSONObject =
        request("/api/notifications", "POST",
            fieldsBody(PcPayloads.notification(appName, title, text)))

    fun forwardSms(sender: String, text: String, timeMillis: Long =
        System.currentTimeMillis()): JSONObject =
        request("/api/sms", "POST", fieldsBody(PcPayloads.sms(sender, text, timeMillis)))

    // -- ovládání PC ----------------------------------------------------------------

    fun control(
        command: PcControlCommand,
        confirmedByUser: Boolean = false,
        params: Map<String, String> = emptyMap(),
    ): JSONObject {
        require(PcCommandPolicy.canSendControl(command, confirmedByUser)) {
            "Příkaz „${command.labelCs}“ musí uživatel nejdřív potvrdit na telefonu."
        }
        val body = fieldsBody(params)
            .put("command", command.id)
            .put("confirmed_on_phone", confirmedByUser)
        return request("/api/control", "POST", body)
    }

    // -- zrcadlení (stav; samotné zrcadlení dělá desktop, např. scrcpy) ---------------

    fun mirrorStatus(): MirrorStatus {
        val o = request("/api/mirror/status")
        return MirrorStatus.fromFields(
            mapOf(
                "active" to o.optBoolean("active").toString(),
                "status" to o.optString("status"),
                "detail" to o.optString("detail"),
                "resolution" to o.optString("resolution"),
                "fps" to o.optInt("fps").toString(),
            ),
        )
    }

    fun startMirror(): JSONObject = request("/api/mirror/start", "POST", JSONObject())
    fun stopMirror(): JSONObject = request("/api/mirror/stop", "POST", JSONObject())

    // -- příkazy z PC do telefonu ------------------------------------------------------

    fun pollCommands(): List<PcIncomingCommand> {
        val array = request("/api/commands").optJSONArray("commands") ?: JSONArray()
        return List(array.length()) { index ->
            val o = array.getJSONObject(index)
            val fields = mutableMapOf<String, String>()
            val keys = o.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                fields[key] = o.optString(key)
            }
            // Parametry můžou být i vnořené v "params".
            o.optJSONObject("params")?.let { params ->
                val paramKeys = params.keys()
                while (paramKeys.hasNext()) {
                    val key = paramKeys.next()
                    fields[key] = params.optString(key)
                }
            }
            PcIncomingCommand.fromFields(fields)
        }
    }

    fun ackCommand(id: String, ok: Boolean, detail: String = ""): JSONObject =
        request("/api/commands/${encode(id)}/ack", "POST",
            JSONObject().put("ok", ok).put("detail", detail))

    /**
     * Provede povolený příkaz z PC. Citlivé jen s [confirmedByUser].
     * Vrací český popis výsledku; neznámý příkaz odmítne výjimkou.
     * BACKUP_NOW jen ohlásí požadavek – samotnou zálohu spouští UI/koordinátor.
     */
    fun executeIncoming(
        context: Context,
        command: PcIncomingCommand,
        confirmedByUser: Boolean = false,
    ): String {
        require(PcCommandPolicy.canExecute(command, confirmedByUser)) {
            if (command.isAllowed) {
                "Příkaz „${command.type?.labelCs}“ vyžaduje potvrzení na telefonu."
            } else {
                "Neznámý příkaz z PC „${command.rawType}“ se neprovádí."
            }
        }
        return when (command.type) {
            PcIncomingType.RING -> { PhoneRing.start(context); "Telefon zvoní." }
            PcIncomingType.STOP_RING -> { PhoneRing.stop(); "Zvonění zastaveno." }
            PcIncomingType.VIBRATE -> {
                val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE)
                        as VibratorManager).defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                }
                if (Build.VERSION.SDK_INT >= 26) {
                    vibrator.vibrate(VibrationEffect.createOneShot(500, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION") vibrator.vibrate(500)
                }
                "Telefon zavibroval."
            }
            PcIncomingType.BATTERY -> sendBattery(context).summaryCs()
            PcIncomingType.CLIPBOARD_SET -> {
                PhoneClipboard.write(context, command.params["text"] ?: "")
                "Schránka telefonu nastavena z PC."
            }
            PcIncomingType.CLIPBOARD_GET -> {
                val text = PhoneClipboard.read(context) ?: ""
                sendClipboard(text)
                "Schránka telefonu odeslána do PC."
            }
            PcIncomingType.SHOW_NOTIFICATION -> {
                Notifications.operation(
                    context,
                    command.params["title"] ?: "Zpráva z PC",
                    command.params["text"] ?: "",
                )
                "Notifikace zobrazena."
            }
            PcIncomingType.BACKUP_NOW ->
                "Požadavek na zálohu přijat – zálohu spusť v záložce Záloha."
            PcIncomingType.MIRROR_STATUS -> mirrorStatus().detailCs
            null -> throw IllegalStateException("Neznámý příkaz.")
        }
    }
}

// ---------------------------------------------------------------------------
// Bluetooth RFCOMM klient a server
// ---------------------------------------------------------------------------

data class PcBluetoothDevice(val name: String, val address: String)

object PcBluetooth {
    /** Vlastní UUID služby ACID FLASH (ne SPP), aby se nepletla s jinými aplikacemi. */
    val SERVICE_UUID: UUID = UUID.fromString("ac1df1a5-0001-4000-8000-000000000001")
    const val SERVICE_NAME = "ACID FLASH PC"

    fun adapter(context: Context): BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

    fun isSupported(context: Context): Boolean = adapter(context) != null
    fun isEnabled(context: Context): Boolean = adapter(context)?.isEnabled == true

    /** Android 12+ vyžaduje BLUETOOTH_CONNECT (musí být i v manifestu). */
    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission("android.permission.BLUETOOTH_CONNECT") ==
            PackageManager.PERMISSION_GRANTED

    fun requireReady(context: Context): BluetoothAdapter {
        val adapter = adapter(context)
            ?: throw IllegalStateException("Tenhle telefon nemá Bluetooth.")
        if (!adapter.isEnabled) throw IllegalStateException("Bluetooth je vypnuté.")
        if (!hasPermission(context)) {
            throw IllegalStateException(
                "Chybí oprávnění Bluetooth (BLUETOOTH_CONNECT). Povol ho v nastavení aplikace.",
            )
        }
        return adapter
    }

    @SuppressLint("MissingPermission")
    fun bondedDevices(context: Context): List<PcBluetoothDevice> {
        val adapter = requireReady(context)
        return adapter.bondedDevices.orEmpty().map {
            PcBluetoothDevice(name = it.name ?: "Bluetooth zařízení", address = it.address)
        }.sortedBy { it.name.lowercase() }
    }
}

/**
 * RFCOMM klient: připojí se ke spárovanému PC a vyměňuje [PcMessage] řádky.
 * Blokující – volat z IO vlákna. Desktop musí poslouchat na stejném UUID.
 */
class PcBluetoothClient(
    private val context: Context,
    val address: String,
) : Closeable {
    private var socket: BluetoothSocket? = null
    private var reader: BufferedReader? = null

    val isConnected: Boolean get() = socket?.isConnected == true

    @SuppressLint("MissingPermission")
    fun connect() {
        require(PcAddress.isValidMacAddress(address)) { "Neplatná Bluetooth adresa PC." }
        val adapter = PcBluetooth.requireReady(context)
        adapter.cancelDiscovery()
        val device: BluetoothDevice = adapter.getRemoteDevice(address.uppercase())
        val created = device.createRfcommSocketToServiceRecord(PcBluetooth.SERVICE_UUID)
        try {
            created.connect()
        } catch (e: Exception) {
            runCatching { created.close() }
            throw IllegalStateException(
                "Bluetooth spojení s PC selhalo. Je PC spárované a běží na něm " +
                    "ACID FLASH Bluetooth server? (${e.message})",
            )
        }
        socket = created
        reader = BufferedReader(InputStreamReader(created.inputStream, Charsets.UTF_8))
    }

    fun send(message: PcMessage) {
        val out = socket?.outputStream
            ?: throw IllegalStateException("Bluetooth není připojené.")
        out.write((message.encode() + "\n").toByteArray(Charsets.UTF_8))
        out.flush()
    }

    /** Přečte jednu zprávu; null při uzavření spojení. */
    fun receive(): PcMessage? {
        val line = reader?.readLine() ?: return null
        if (line.length > PcMessage.MAX_LINE_BYTES) {
            throw IllegalStateException("Bluetooth zpráva je příliš velká.")
        }
        return PcMessage.decode(line)
    }

    /** Ping přes Bluetooth; vrací odpověď PC, nebo vyhazuje výjimku. */
    fun ping(): PcMessage {
        if (!isConnected) connect()
        send(PcMessage(type = "ping", fields = mapOf(
            "model" to Build.MODEL, "source" to "phone",
        )))
        return receive() ?: throw IllegalStateException("PC přes Bluetooth neodpovědělo.")
    }

    fun sendClipboard(text: String) =
        send(PcMessage(type = "clipboard", fields = PcPayloads.clipboard(text)))

    fun forwardNotification(appName: String, title: String, text: String) =
        send(PcMessage(type = "notification",
            fields = PcPayloads.notification(appName, title, text)))

    fun forwardSms(sender: String, text: String) =
        send(PcMessage(type = "sms", fields = PcPayloads.sms(sender, text)))

    fun sendBattery(context: Context): BatterySnapshot {
        val battery = BatteryReader.read(context)
        send(PcMessage(type = "battery", fields = battery.toFields()))
        return battery
    }

    fun control(command: PcControlCommand, confirmedByUser: Boolean = false) {
        require(PcCommandPolicy.canSendControl(command, confirmedByUser)) {
            "Příkaz „${command.labelCs}“ musí uživatel nejdřív potvrdit na telefonu."
        }
        send(PcMessage(type = "control", fields = mapOf("command" to command.id)))
    }

    override fun close() {
        runCatching { reader?.close() }
        runCatching { socket?.close() }
        reader = null
        socket = null
    }
}

/**
 * RFCOMM server v telefonu: PC se připojí a posílá [PcMessage] řádky
 * (ping, ring, clipboard_set, battery…). Blokující [acceptOne] volat z IO
 * vlákna; [close] čekání přeruší. Příkazy se provádí jen přes
 * [PcConnectionClient.executeIncoming]-logiku volajícího, server sám nic
 * neprovádí – jen předá zprávu handleru a odešle jeho odpověď.
 */
class PcBluetoothServer(private val context: Context) : Closeable {
    private var serverSocket: BluetoothServerSocket? = null
    @Volatile private var closed = false

    val isListening: Boolean get() = serverSocket != null && !closed

    @SuppressLint("MissingPermission")
    fun acceptOne(handler: (PcMessage) -> PcMessage?): PcMessage? {
        val adapter = PcBluetooth.requireReady(context)
        closed = false
        val server = adapter.listenUsingRfcommWithServiceRecord(
            PcBluetooth.SERVICE_NAME, PcBluetooth.SERVICE_UUID,
        )
        serverSocket = server
        try {
            val socket = server.accept()
            socket.use { connected ->
                val reader = BufferedReader(
                    InputStreamReader(connected.inputStream, Charsets.UTF_8),
                )
                val line = reader.readLine() ?: return null
                if (line.length > PcMessage.MAX_LINE_BYTES) {
                    throw IllegalStateException("Bluetooth zpráva je příliš velká.")
                }
                val message = PcMessage.decode(line) ?: return null
                handler(message)?.let { reply ->
                    connected.outputStream.write(
                        (reply.encode() + "\n").toByteArray(Charsets.UTF_8),
                    )
                    connected.outputStream.flush()
                }
                return message
            }
        } finally {
            runCatching { server.close() }
            serverSocket = null
        }
    }

    override fun close() {
        closed = true
        runCatching { serverSocket?.close() }
        serverSocket = null
    }
}
