package cz.acidflash.app.core

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.content.Context
import android.mtp.MtpDevice
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Balíček 2: iPhone a iPad (Apple zařízení) – offline databáze, detekce přes
 * USB OTG a vlastní klient protokolu usbmuxd / lockdownd v Kotlinu.
 *
 * Zásady:
 * - Žádné obcházení zámků, Activation Lock ani párování. Komunikace běží jen
 *   po potvrzení „Důvěřovat“ na odemčeném zařízení vlastníka.
 * - Databáze je offline a přibalená v aplikaci.
 * - USB část je experimentální: rámcování a plist vrstva jsou otestované
 *   jednotkovými testy, skutečné spojení s iPhonem přes OTG ověřené není
 *   (Android host nemusí zařízení vždy zpřístupnit, záleží na kabelu/OTG).
 */

// ---------------------------------------------------------------- databáze

enum class AppleFamily(val title: String) { IPHONE("iPhone"), IPAD("iPad") }

data class AppleModel(
    val name: String,
    /** Interní identifikátor, např. iPhone15,2. Více variant oddělených čárkou. */
    val identifier: String,
    val family: AppleFamily,
    val chip: String,
    val year: Int,
    /** Úhlopříčka a typ displeje. */
    val display: String,
    val note: String = "",
)

object AppleDatabase {
    val models: List<AppleModel> = listOf(
        // ---- iPhone ----
        AppleModel("iPhone (1. generace)", "iPhone1,1", AppleFamily.IPHONE, "S5L8900", 2007, "3,5″ LCD"),
        AppleModel("iPhone 3G", "iPhone1,2", AppleFamily.IPHONE, "S5L8900", 2008, "3,5″ LCD"),
        AppleModel("iPhone 3GS", "iPhone2,1", AppleFamily.IPHONE, "S5L8920", 2009, "3,5″ LCD"),
        AppleModel("iPhone 4", "iPhone3,1 / 3,2 / 3,3", AppleFamily.IPHONE, "A4", 2010, "3,5″ Retina LCD"),
        AppleModel("iPhone 4s", "iPhone4,1", AppleFamily.IPHONE, "A5", 2011, "3,5″ Retina LCD"),
        AppleModel("iPhone 5", "iPhone5,1 / 5,2", AppleFamily.IPHONE, "A6", 2012, "4,0″ Retina LCD", "První Lightning"),
        AppleModel("iPhone 5c", "iPhone5,3 / 5,4", AppleFamily.IPHONE, "A6", 2013, "4,0″ Retina LCD"),
        AppleModel("iPhone 5s", "iPhone6,1 / 6,2", AppleFamily.IPHONE, "A7", 2013, "4,0″ Retina LCD", "Touch ID, 64bit"),
        AppleModel("iPhone 6", "iPhone7,2", AppleFamily.IPHONE, "A8", 2014, "4,7″ Retina HD LCD"),
        AppleModel("iPhone 6 Plus", "iPhone7,1", AppleFamily.IPHONE, "A8", 2014, "5,5″ Retina HD LCD"),
        AppleModel("iPhone 6s", "iPhone8,1", AppleFamily.IPHONE, "A9", 2015, "4,7″ Retina HD LCD"),
        AppleModel("iPhone 6s Plus", "iPhone8,2", AppleFamily.IPHONE, "A9", 2015, "5,5″ Retina HD LCD"),
        AppleModel("iPhone SE (1. generace)", "iPhone8,4", AppleFamily.IPHONE, "A9", 2016, "4,0″ Retina LCD"),
        AppleModel("iPhone 7", "iPhone9,1 / 9,3", AppleFamily.IPHONE, "A10 Fusion", 2016, "4,7″ Retina HD LCD", "Bez 3,5mm jacku"),
        AppleModel("iPhone 7 Plus", "iPhone9,2 / 9,4", AppleFamily.IPHONE, "A10 Fusion", 2016, "5,5″ Retina HD LCD"),
        AppleModel("iPhone 8", "iPhone10,1 / 10,4", AppleFamily.IPHONE, "A11 Bionic", 2017, "4,7″ Retina HD LCD", "Bezdrátové nabíjení"),
        AppleModel("iPhone 8 Plus", "iPhone10,2 / 10,5", AppleFamily.IPHONE, "A11 Bionic", 2017, "5,5″ Retina HD LCD"),
        AppleModel("iPhone X", "iPhone10,3 / 10,6", AppleFamily.IPHONE, "A11 Bionic", 2017, "5,8″ Super Retina OLED", "Face ID"),
        AppleModel("iPhone XR", "iPhone11,8", AppleFamily.IPHONE, "A12 Bionic", 2018, "6,1″ Liquid Retina LCD"),
        AppleModel("iPhone XS", "iPhone11,2", AppleFamily.IPHONE, "A12 Bionic", 2018, "5,8″ Super Retina OLED"),
        AppleModel("iPhone XS Max", "iPhone11,4 / 11,6", AppleFamily.IPHONE, "A12 Bionic", 2018, "6,5″ Super Retina OLED"),
        AppleModel("iPhone 11", "iPhone12,1", AppleFamily.IPHONE, "A13 Bionic", 2019, "6,1″ Liquid Retina LCD"),
        AppleModel("iPhone 11 Pro", "iPhone12,3", AppleFamily.IPHONE, "A13 Bionic", 2019, "5,8″ Super Retina XDR OLED"),
        AppleModel("iPhone 11 Pro Max", "iPhone12,5", AppleFamily.IPHONE, "A13 Bionic", 2019, "6,5″ Super Retina XDR OLED"),
        AppleModel("iPhone SE (2. generace)", "iPhone12,8", AppleFamily.IPHONE, "A13 Bionic", 2020, "4,7″ Retina HD LCD"),
        AppleModel("iPhone 12 mini", "iPhone13,1", AppleFamily.IPHONE, "A14 Bionic", 2020, "5,4″ Super Retina XDR OLED", "5G, MagSafe"),
        AppleModel("iPhone 12", "iPhone13,2", AppleFamily.IPHONE, "A14 Bionic", 2020, "6,1″ Super Retina XDR OLED"),
        AppleModel("iPhone 12 Pro", "iPhone13,3", AppleFamily.IPHONE, "A14 Bionic", 2020, "6,1″ Super Retina XDR OLED"),
        AppleModel("iPhone 12 Pro Max", "iPhone13,4", AppleFamily.IPHONE, "A14 Bionic", 2020, "6,7″ Super Retina XDR OLED"),
        AppleModel("iPhone 13 mini", "iPhone14,4", AppleFamily.IPHONE, "A15 Bionic", 2021, "5,4″ Super Retina XDR OLED"),
        AppleModel("iPhone 13", "iPhone14,5", AppleFamily.IPHONE, "A15 Bionic", 2021, "6,1″ Super Retina XDR OLED"),
        AppleModel("iPhone 13 Pro", "iPhone14,2", AppleFamily.IPHONE, "A15 Bionic", 2021, "6,1″ ProMotion OLED 120 Hz"),
        AppleModel("iPhone 13 Pro Max", "iPhone14,3", AppleFamily.IPHONE, "A15 Bionic", 2021, "6,7″ ProMotion OLED 120 Hz"),
        AppleModel("iPhone SE (3. generace)", "iPhone14,6", AppleFamily.IPHONE, "A15 Bionic", 2022, "4,7″ Retina HD LCD"),
        AppleModel("iPhone 14", "iPhone14,7", AppleFamily.IPHONE, "A15 Bionic", 2022, "6,1″ Super Retina XDR OLED"),
        AppleModel("iPhone 14 Plus", "iPhone14,8", AppleFamily.IPHONE, "A15 Bionic", 2022, "6,7″ Super Retina XDR OLED"),
        AppleModel("iPhone 14 Pro", "iPhone15,2", AppleFamily.IPHONE, "A16 Bionic", 2022, "6,1″ ProMotion OLED, Dynamic Island"),
        AppleModel("iPhone 14 Pro Max", "iPhone15,3", AppleFamily.IPHONE, "A16 Bionic", 2022, "6,7″ ProMotion OLED, Dynamic Island"),
        AppleModel("iPhone 15", "iPhone15,4", AppleFamily.IPHONE, "A16 Bionic", 2023, "6,1″ Super Retina XDR OLED", "USB-C"),
        AppleModel("iPhone 15 Plus", "iPhone15,5", AppleFamily.IPHONE, "A16 Bionic", 2023, "6,7″ Super Retina XDR OLED", "USB-C"),
        AppleModel("iPhone 15 Pro", "iPhone16,1", AppleFamily.IPHONE, "A17 Pro", 2023, "6,1″ ProMotion OLED", "Titan, USB 3"),
        AppleModel("iPhone 15 Pro Max", "iPhone16,2", AppleFamily.IPHONE, "A17 Pro", 2023, "6,7″ ProMotion OLED", "Titan, 5× zoom"),
        AppleModel("iPhone 16", "iPhone17,3", AppleFamily.IPHONE, "A18", 2024, "6,1″ Super Retina XDR OLED", "Camera Control"),
        AppleModel("iPhone 16 Plus", "iPhone17,4", AppleFamily.IPHONE, "A18", 2024, "6,7″ Super Retina XDR OLED"),
        AppleModel("iPhone 16 Pro", "iPhone17,1", AppleFamily.IPHONE, "A18 Pro", 2024, "6,3″ ProMotion OLED"),
        AppleModel("iPhone 16 Pro Max", "iPhone17,2", AppleFamily.IPHONE, "A18 Pro", 2024, "6,9″ ProMotion OLED"),
        AppleModel("iPhone 16e", "iPhone17,5", AppleFamily.IPHONE, "A18", 2025, "6,1″ Super Retina XDR OLED", "Apple C1 modem"),
        AppleModel("iPhone 17", "iPhone18,3", AppleFamily.IPHONE, "A19", 2025, "6,3″ ProMotion OLED 120 Hz"),
        AppleModel("iPhone Air", "iPhone18,4", AppleFamily.IPHONE, "A19 Pro", 2025, "6,5″ ProMotion OLED", "Ultratenký, jen eSIM"),
        AppleModel("iPhone 17 Pro", "iPhone18,1", AppleFamily.IPHONE, "A19 Pro", 2025, "6,3″ ProMotion OLED"),
        AppleModel("iPhone 17 Pro Max", "iPhone18,2", AppleFamily.IPHONE, "A19 Pro", 2025, "6,9″ ProMotion OLED"),
        // ---- iPad ----
        AppleModel("iPad (1. generace)", "iPad1,1", AppleFamily.IPAD, "A4", 2010, "9,7″ LCD"),
        AppleModel("iPad 2", "iPad2,1 – 2,4", AppleFamily.IPAD, "A5", 2011, "9,7″ LCD"),
        AppleModel("iPad (3. generace)", "iPad3,1 – 3,3", AppleFamily.IPAD, "A5X", 2012, "9,7″ Retina LCD"),
        AppleModel("iPad (4. generace)", "iPad3,4 – 3,6", AppleFamily.IPAD, "A6X", 2012, "9,7″ Retina LCD", "Lightning"),
        AppleModel("iPad Air", "iPad4,1 / 4,2", AppleFamily.IPAD, "A7", 2013, "9,7″ Retina LCD"),
        AppleModel("iPad Air 2", "iPad5,3 / 5,4", AppleFamily.IPAD, "A8X", 2014, "9,7″ Retina LCD"),
        AppleModel("iPad Pro 12,9″ (1. gen.)", "iPad6,7 / 6,8", AppleFamily.IPAD, "A9X", 2015, "12,9″ Retina LCD", "Apple Pencil 1"),
        AppleModel("iPad Pro 9,7″", "iPad6,3 / 6,4", AppleFamily.IPAD, "A9X", 2016, "9,7″ Retina LCD"),
        AppleModel("iPad (5. generace)", "iPad6,11 / 6,12", AppleFamily.IPAD, "A9", 2017, "9,7″ Retina LCD"),
        AppleModel("iPad Pro 10,5″", "iPad7,3 / 7,4", AppleFamily.IPAD, "A10X Fusion", 2017, "10,5″ ProMotion LCD 120 Hz"),
        AppleModel("iPad Pro 12,9″ (2. gen.)", "iPad7,1 / 7,2", AppleFamily.IPAD, "A10X Fusion", 2017, "12,9″ ProMotion LCD"),
        AppleModel("iPad (6. generace)", "iPad7,5 / 7,6", AppleFamily.IPAD, "A10 Fusion", 2018, "9,7″ Retina LCD", "Apple Pencil 1"),
        AppleModel("iPad Pro 11″ (1. gen.)", "iPad8,1 – 8,4", AppleFamily.IPAD, "A12X Bionic", 2018, "11″ Liquid Retina LCD", "USB-C, Face ID"),
        AppleModel("iPad Pro 12,9″ (3. gen.)", "iPad8,5 – 8,8", AppleFamily.IPAD, "A12X Bionic", 2018, "12,9″ Liquid Retina LCD"),
        AppleModel("iPad Air (3. generace)", "iPad11,3 / 11,4", AppleFamily.IPAD, "A12 Bionic", 2019, "10,5″ Retina LCD"),
        AppleModel("iPad (7. generace)", "iPad7,11 / 7,12", AppleFamily.IPAD, "A10 Fusion", 2019, "10,2″ Retina LCD"),
        AppleModel("iPad Pro 11″ (2. gen.)", "iPad8,9 / 8,10", AppleFamily.IPAD, "A12Z Bionic", 2020, "11″ Liquid Retina LCD", "LiDAR"),
        AppleModel("iPad Pro 12,9″ (4. gen.)", "iPad8,11 / 8,12", AppleFamily.IPAD, "A12Z Bionic", 2020, "12,9″ Liquid Retina LCD"),
        AppleModel("iPad (8. generace)", "iPad11,6 / 11,7", AppleFamily.IPAD, "A12 Bionic", 2020, "10,2″ Retina LCD"),
        AppleModel("iPad Air (4. generace)", "iPad13,1 / 13,2", AppleFamily.IPAD, "A14 Bionic", 2020, "10,9″ Liquid Retina LCD", "USB-C, Touch ID v tlačítku"),
        AppleModel("iPad Pro 11″ (3. gen.)", "iPad13,4 – 13,7", AppleFamily.IPAD, "M1", 2021, "11″ Liquid Retina LCD"),
        AppleModel("iPad Pro 12,9″ (5. gen.)", "iPad13,8 – 13,11", AppleFamily.IPAD, "M1", 2021, "12,9″ Liquid Retina XDR mini-LED"),
        AppleModel("iPad (9. generace)", "iPad12,1 / 12,2", AppleFamily.IPAD, "A13 Bionic", 2021, "10,2″ Retina LCD"),
        AppleModel("iPad Air (5. generace)", "iPad13,16 / 13,17", AppleFamily.IPAD, "M1", 2022, "10,9″ Liquid Retina LCD"),
        AppleModel("iPad (10. generace)", "iPad13,18 / 13,19", AppleFamily.IPAD, "A14 Bionic", 2022, "10,9″ Liquid Retina LCD", "USB-C"),
        AppleModel("iPad Pro 11″ (4. gen.)", "iPad14,3 / 14,4", AppleFamily.IPAD, "M2", 2022, "11″ Liquid Retina LCD", "Apple Pencil hover"),
        AppleModel("iPad Pro 12,9″ (6. gen.)", "iPad14,5 / 14,6", AppleFamily.IPAD, "M2", 2022, "12,9″ Liquid Retina XDR mini-LED"),
        AppleModel("iPad Air 11″ (M2)", "iPad14,8 / 14,9", AppleFamily.IPAD, "M2", 2024, "11″ Liquid Retina LCD"),
        AppleModel("iPad Air 13″ (M2)", "iPad14,10 / 14,11", AppleFamily.IPAD, "M2", 2024, "13″ Liquid Retina LCD"),
        AppleModel("iPad Pro 11″ (M4)", "iPad16,3 / 16,4", AppleFamily.IPAD, "M4", 2024, "11″ Ultra Retina XDR OLED"),
        AppleModel("iPad Pro 13″ (M4)", "iPad16,5 / 16,6", AppleFamily.IPAD, "M4", 2024, "13″ Ultra Retina XDR OLED"),
        AppleModel("iPad (11. generace, A16)", "iPad15,7 / 15,8", AppleFamily.IPAD, "A16", 2025, "11″ Liquid Retina LCD"),
        AppleModel("iPad Air 11″ (M3)", "iPad15,3 / 15,4", AppleFamily.IPAD, "M3", 2025, "11″ Liquid Retina LCD"),
        AppleModel("iPad Air 13″ (M3)", "iPad15,5 / 15,6", AppleFamily.IPAD, "M3", 2025, "13″ Liquid Retina LCD"),
        // ---- iPad mini ----
        AppleModel("iPad mini (1. generace)", "iPad2,5 – 2,7", AppleFamily.IPAD, "A5", 2012, "7,9″ LCD"),
        AppleModel("iPad mini 2", "iPad4,4 – 4,6", AppleFamily.IPAD, "A7", 2013, "7,9″ Retina LCD"),
        AppleModel("iPad mini 3", "iPad4,7 – 4,9", AppleFamily.IPAD, "A7", 2014, "7,9″ Retina LCD", "Touch ID"),
        AppleModel("iPad mini 4", "iPad5,1 / 5,2", AppleFamily.IPAD, "A8", 2015, "7,9″ Retina LCD"),
        AppleModel("iPad mini (5. generace)", "iPad11,1 / 11,2", AppleFamily.IPAD, "A12 Bionic", 2019, "7,9″ Retina LCD"),
        AppleModel("iPad mini (6. generace)", "iPad14,1 / 14,2", AppleFamily.IPAD, "A15 Bionic", 2021, "8,3″ Liquid Retina LCD", "USB-C"),
        AppleModel("iPad mini (7. generace, A17 Pro)", "iPad16,1 / 16,2", AppleFamily.IPAD, "A17 Pro", 2024, "8,3″ Liquid Retina LCD"),
    )

    fun byIdentifier(identifier: String): AppleModel? {
        val wanted = identifier.trim()
        return models.firstOrNull { model ->
            model.identifier.split("/", "–", ",").map { it.trim() }
                .any { part -> part == wanted || model.identifier.startsWith(wanted) }
        } ?: models.firstOrNull { it.identifier.contains(wanted) }
    }

    fun search(query: String): List<AppleModel> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return models
        return models.filter {
            it.name.lowercase().contains(q) || it.identifier.lowercase().contains(q) ||
                it.chip.lowercase().contains(q) || it.year.toString() == q
        }
    }
}

// ------------------------------------------------------------- USB detekce

enum class AppleUsbMode(val title: String, val advice: String) {
    NORMAL("Normální režim (iOS/iPadOS)",
        "Zařízení běží. Po odemčení a potvrzení „Důvěřovat“ lze číst informace přes lockdownd a fotky přes PTP."),
    RECOVERY("Recovery režim",
        "Obrazovka s kabelem k počítači. Obnovu/aktualizaci iOS umí jen Finder/iTunes nebo Apple Devices na PC; tato aplikace firmware neflashuje."),
    DFU("DFU režim",
        "Černá obrazovka, hlubší obnova. Stejně jako recovery patří do Finderu/iTunes na PC. Activation Lock tím nezmizí."),
    WTF("WTF režim (starý DFU předchůdce)",
        "Historický režim starých modelů; obnova přes PC."),
    UNKNOWN("Neznámý Apple režim",
        "Zařízení je od Apple, ale PID neodpovídá známému režimu."),
}

object AppleUsb {
    const val VENDOR_ID = 0x05AC

    /** Známé PID normálního režimu (novější zařízení sdílí 0x12A8). */
    private val NORMAL_PIDS = mapOf(
        0x1290 to "iPhone", 0x1291 to "iPod touch", 0x1292 to "iPhone 3G",
        0x1294 to "iPhone 3GS", 0x1297 to "iPhone 4", 0x129A to "iPad",
        0x129C to "iPad (PTP)", 0x129F to "iPad 2", 0x12A0 to "iPhone 4s",
        0x12A2 to "iPad (3. gen.)", 0x12A3 to "iPad (3. gen., PTP)",
        0x12A4 to "iPhone 5", 0x12A5 to "iPad (4. gen.)", 0x12A6 to "iPhone 5c",
        0x12A8 to "iPhone/iPad (novější, sdílené PID)",
        0x12AA to "iPad Air", 0x12AB to "iPad mini 2",
    )

    fun modeOf(productId: Int): AppleUsbMode = when (productId) {
        0x1227 -> AppleUsbMode.DFU
        0x1222 -> AppleUsbMode.WTF
        0x1281 -> AppleUsbMode.RECOVERY
        in NORMAL_PIDS.keys -> AppleUsbMode.NORMAL
        else -> AppleUsbMode.UNKNOWN
    }

    fun pidName(productId: Int): String = NORMAL_PIDS[productId] ?: when (productId) {
        0x1227 -> "DFU"; 0x1281 -> "Recovery"; 0x1222 -> "WTF"; else -> "neznámé PID"
    }

    fun isApple(device: UsbDevice): Boolean = device.vendorId == VENDOR_ID

    fun attachedAppleDevices(context: Context): List<UsbDevice> {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return emptyList()
        return manager.deviceList.values.filter { isApple(it) }
    }

    /** usbmux rozhraní: třída 0xFF, podtřída 0xFE, protokol 2. */
    fun usbmuxInterface(device: UsbDevice): UsbInterface? =
        (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == 0xFF && it.interfaceSubclass == 0xFE && it.interfaceProtocol == 2 }

    /** PTP rozhraní pro fotky: třída 6 (still image), podtřída 1, protokol 1. */
    fun ptpInterface(device: UsbDevice): UsbInterface? =
        (0 until device.interfaceCount).map { device.getInterface(it) }
            .firstOrNull { it.interfaceClass == UsbConstants.USB_CLASS_STILL_IMAGE }

    fun describe(device: UsbDevice): String {
        val mode = modeOf(device.productId)
        return buildString {
            append(device.productName ?: pidName(device.productId))
            append(" · ").append(mode.title)
            append(" · %04x:%04x".format(device.vendorId, device.productId))
            device.serialNumber?.let { append(" · S/N ").append(it) }
            append("\nusbmux rozhraní: ").append(if (usbmuxInterface(device) != null) "ano" else "ne")
            append(" · PTP (fotky): ").append(if (ptpInterface(device) != null) "ano" else "ne")
            append("\n").append(mode.advice)
        }
    }
}

// ------------------------------------------------------------------- plist

/**
 * Minimální XML plist (Apple property list) – generování a parsování bez
 * externích knihoven. Podporuje dict, array, string, integer, real, true/
 * false a data (Base64). Binární plist (bplist) se nepodporuje; lockdownd
 * při vyžádání XML odpovídá XML.
 */
object Plist {
    fun escape(text: String): String = text
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;")

    fun unescape(text: String): String = text
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")

    fun toXml(value: Any?): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" ")
        append("\"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n")
        append("<plist version=\"1.0\">\n")
        appendValue(value, 0)
        append("</plist>\n")
    }

    private fun StringBuilder.appendValue(value: Any?, indent: Int) {
        val pad = "\t".repeat(indent)
        when (value) {
            null -> append(pad).append("<string></string>\n")
            is String -> append(pad).append("<string>").append(escape(value)).append("</string>\n")
            is Boolean -> append(pad).append(if (value) "<true/>\n" else "<false/>\n")
            is Int, is Long -> append(pad).append("<integer>").append(value).append("</integer>\n")
            is Double, is Float -> append(pad).append("<real>").append(value).append("</real>\n")
            is ByteArray -> append(pad).append("<data>")
                .append(java.util.Base64.getEncoder().encodeToString(value))
                .append("</data>\n")
            is Map<*, *> -> {
                append(pad).append("<dict>\n")
                for ((k, v) in value) {
                    append(pad).append("\t<key>").append(escape(k.toString())).append("</key>\n")
                    appendValue(v, indent + 1)
                }
                append(pad).append("</dict>\n")
            }
            is List<*> -> {
                append(pad).append("<array>\n")
                for (item in value) appendValue(item, indent + 1)
                append(pad).append("</array>\n")
            }
            else -> append(pad).append("<string>").append(escape(value.toString())).append("</string>\n")
        }
    }

    /** Parsuje XML plist na Map/List/String/Long/Double/Boolean/ByteArray. */
    fun parse(xml: String): Any? {
        val tokens = Regex("<(/?)(plist|dict|array|key|string|integer|real|true|false|data)(\\s[^>]*)?(/?)>|([^<]+)")
            .findAll(xml).toList()
        var pos = 0

        fun nextSignificant(): MatchResult? {
            while (pos < tokens.size) {
                val t = tokens[pos++]
                val text = t.groupValues[5]
                if (text.isNotBlank() || t.groupValues[2].isNotEmpty()) return t
            }
            return null
        }

        fun parseValue(): Any? {
            val t = nextSignificant() ?: return null
            val tag = t.groupValues[2]
            val selfClose = t.groupValues[4] == "/"
            return when (tag) {
                "plist" -> parseValue()
                "true" -> true
                "false" -> false
                "string", "key" -> if (selfClose) "" else {
                    val text = nextSignificant()?.groupValues?.get(5) ?: ""
                    nextSignificant() // </string>
                    unescape(text.trim())
                }
                "integer" -> {
                    val text = nextSignificant()?.groupValues?.get(5)?.trim() ?: "0"
                    nextSignificant(); text.toLongOrNull() ?: 0L
                }
                "real" -> {
                    val text = nextSignificant()?.groupValues?.get(5)?.trim() ?: "0"
                    nextSignificant(); text.toDoubleOrNull() ?: 0.0
                }
                "data" -> {
                    val text = nextSignificant()?.groupValues?.get(5)?.replace("\\s".toRegex(), "") ?: ""
                    nextSignificant()
                    runCatching { java.util.Base64.getDecoder().decode(text) }
                        .getOrDefault(ByteArray(0))
                }
                "dict" -> {
                    if (selfClose) return emptyMap<String, Any?>()
                    val map = LinkedHashMap<String, Any?>()
                    while (true) {
                        val peek = nextSignificant() ?: break
                        if (peek.groupValues[1] == "/" && peek.groupValues[2] == "dict") break
                        // peek je <key>; hodnota klíče následuje
                        val keyText = nextSignificant()?.groupValues?.get(5)?.trim() ?: ""
                        nextSignificant() // </key>
                        map[unescape(keyText)] = parseValue()
                    }
                    map
                }
                "array" -> {
                    if (selfClose) return emptyList<Any?>()
                    val list = mutableListOf<Any?>()
                    while (true) {
                        val saved = pos
                        val peek = nextSignificant() ?: break
                        if (peek.groupValues[1] == "/" && peek.groupValues[2] == "array") break
                        pos = saved
                        list.add(parseValue())
                    }
                    list
                }
                else -> parseValue()
            }
        }
        return parseValue()
    }

    @Suppress("UNCHECKED_CAST")
    fun parseDict(xml: String): Map<String, Any?> =
        (parse(xml) as? Map<String, Any?>) ?: emptyMap()
}

// ------------------------------------------------- usbmuxd / lockdownd

/**
 * Rámcování protokolu usbmux nad USB bulk endpointy.
 * Hlavička 16 B little-endian: délka celého paketu, verze, typ, tag.
 * Typy zpráv (shodné s usbmuxd): 1=result, 2=connect, 3=listen,
 * 4=device add, 5=device remove, 6=device paired, 8=plist.
 * Připojení ke službě v zařízení = connect na port (lockdownd = 62078),
 * poté běží prostý proud dat dané služby (u lockdownd: 4B délka + plist).
 */
object UsbmuxFraming {
    const val HEADER_SIZE = 16
    const val PROTO_VERSION = 1
    const val MSG_RESULT = 1
    const val MSG_CONNECT = 2
    const val MSG_LISTEN = 3
    const val MSG_PLIST = 8
    const val LOCKDOWN_PORT = 62078

    data class Header(val length: Int, val version: Int, val type: Int, val tag: Int)

    fun encodeHeader(payloadSize: Int, type: Int, tag: Int, version: Int = PROTO_VERSION): ByteArray =
        ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(HEADER_SIZE + payloadSize).putInt(version).putInt(type).putInt(tag).array()

    fun decodeHeader(bytes: ByteArray): Header? {
        if (bytes.size < HEADER_SIZE) return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        return Header(buf.int, buf.int, buf.int, buf.int)
    }

    /** Connect payload: port v síťovém pořadí (big-endian) + 2B rezerva. */
    fun connectPayload(port: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putShort(port.toShort()).putShort(0).array()

    fun connectPacket(port: Int, tag: Int): ByteArray =
        encodeHeader(4, MSG_CONNECT, tag) + connectPayload(port)

    /** Plist zpráva usbmuxd démona (MessageType v plist slovníku). */
    fun plistPacket(dict: Map<String, Any?>, tag: Int): ByteArray {
        val body = Plist.toXml(dict).toByteArray(Charsets.UTF_8)
        return encodeHeader(body.size, MSG_PLIST, tag) + body
    }

    /** lockdownd rámec: 4B délka big-endian + XML plist. */
    fun lockdownFrame(dict: Map<String, Any?>): ByteArray {
        val body = Plist.toXml(dict).toByteArray(Charsets.UTF_8)
        return ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(body.size).array() + body
    }

    fun lockdownLength(header: ByteArray): Int =
        if (header.size < 4) -1
        else ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN).int
}

/** Dotazy na lockdownd (služba na portu 62078). */
object Lockdown {
    fun queryType(): Map<String, Any?> = mapOf("Request" to "QueryType")

    /** GetValue bez domény vrátí základní informace o zařízení. */
    fun getValue(domain: String? = null, key: String? = null): Map<String, Any?> =
        buildMap {
            put("Request", "GetValue")
            domain?.let { put("Domain", it) }
            key?.let { put("Key", it) }
        }

    fun startSession(hostId: String, systemBuid: String): Map<String, Any?> = mapOf(
        "Request" to "StartSession", "HostID" to hostId, "SystemBUID" to systemBuid,
    )

    /**
     * Pair požadavek. Certifikáty musí být platné X.509 (DER) vygenerované
     * pro tento hostitel; zařízení po potvrzení „Důvěřovat“ vrátí vlastní
     * DeviceCertificate a EscrowBag, které se ukládají jako pair record.
     * Bez potvrzení na odemčeném zařízení párování neproběhne – záměrně.
     */
    fun pair(pairRecord: PairRecord): Map<String, Any?> = mapOf(
        "Request" to "Pair",
        "PairRecord" to pairRecord.toPlistDict(includeDeviceCert = false),
        "ProtocolVersion" to "2",
    )

    fun validatePair(pairRecord: PairRecord): Map<String, Any?> = mapOf(
        "Request" to "ValidatePair",
        "PairRecord" to pairRecord.toPlistDict(includeDeviceCert = true),
    )

    /** Lidsky čitelný výpis odpovědi GetValue. */
    fun describeInfo(info: Map<String, Any?>): String {
        val value = (info["Value"] as? Map<*, *>) ?: info
        val keys = listOf(
            "DeviceName" to "Název", "ProductType" to "Identifikátor modelu",
            "ProductVersion" to "Verze iOS/iPadOS", "BuildVersion" to "Build",
            "SerialNumber" to "Sériové číslo", "UniqueDeviceID" to "UDID",
            "HardwareModel" to "Hardware model", "CPUArchitecture" to "Architektura CPU",
            "DeviceClass" to "Třída", "ModelNumber" to "Modelové číslo",
            "RegionInfo" to "Region", "TimeZone" to "Časové pásmo",
            "WiFiAddress" to "Wi-Fi MAC", "BluetoothAddress" to "Bluetooth MAC",
            "EthernetAddress" to "Ethernet MAC", "ActivationState" to "Stav aktivace",
            "PasswordProtected" to "Chráněno kódem",
        )
        return buildString {
            for ((key, label) in keys) {
                value[key]?.let { append(label).append(": ").append(it).append('\n') }
            }
            (value["ProductType"] as? String)?.let { id ->
                AppleDatabase.byIdentifier(id)?.let {
                    append("Model: ").append(it.name).append(" (").append(it.chip)
                        .append(", ").append(it.year).append(", ").append(it.display).append(")\n")
                }
            }
            if (isEmpty()) append("Zařízení nevrátilo žádné informace (možná čeká na „Důvěřovat“).")
        }.trim()
    }
}

/** Uložený pair record po úspěšném spárování (po „Důvěřovat“). */
data class PairRecord(
    val hostId: String,
    val systemBuid: String,
    val hostCertificate: ByteArray,
    val rootCertificate: ByteArray,
    val deviceCertificate: ByteArray? = null,
    val escrowBag: ByteArray? = null,
    val wifiMacAddress: String? = null,
) {
    fun toPlistDict(includeDeviceCert: Boolean): Map<String, Any?> = buildMap {
        put("HostID", hostId)
        put("SystemBUID", systemBuid)
        put("HostCertificate", hostCertificate)
        put("RootCertificate", rootCertificate)
        if (includeDeviceCert) deviceCertificate?.let { put("DeviceCertificate", it) }
        escrowBag?.let { put("EscrowBag", it) }
        wifiMacAddress?.let { put("WiFiMACAddress", it) }
    }

    override fun equals(other: Any?): Boolean =
        other is PairRecord && hostId == other.hostId && systemBuid == other.systemBuid

    override fun hashCode(): Int = 31 * hostId.hashCode() + systemBuid.hashCode()
}

/**
 * Experimentální přímý klient usbmux přes Android USB host (OTG).
 * Otevře usbmux rozhraní, pošle connect na lockdownd a vymění plist dotaz.
 * Vyžaduje oprávnění k USB zařízení (systémový dialog) a odemčené zařízení;
 * pro GetValue s podrobnostmi je nutné předchozí spárování („Důvěřovat“).
 * Neověřeno na fyzickém iPhonu – chyby se vrací jako text, nic se neobchází.
 */
class UsbmuxClient(
    private val connection: UsbDeviceConnection,
    private val iface: UsbInterface,
) {
    private var tag = 1
    private val bulkOut: UsbEndpoint? =
        (0 until iface.endpointCount).map { iface.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }
    private val bulkIn: UsbEndpoint? =
        (0 until iface.endpointCount).map { iface.getEndpoint(it) }
            .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_IN }

    fun close() {
        runCatching { connection.releaseInterface(iface) }
        runCatching { connection.close() }
    }

    private fun writeAll(data: ByteArray, timeoutMs: Int = 5_000): Boolean {
        val out = bulkOut ?: return false
        var sent = 0
        while (sent < data.size) {
            val chunk = data.copyOfRange(sent, minOf(sent + 16_384, data.size))
            val n = connection.bulkTransfer(out, chunk, chunk.size, timeoutMs)
            if (n <= 0) return false
            sent += n
        }
        return true
    }

    private fun readExact(size: Int, timeoutMs: Int = 5_000): ByteArray? {
        val input = bulkIn ?: return null
        val buffer = ByteArray(size)
        var got = 0
        while (got < size) {
            val chunk = ByteArray(size - got)
            val n = connection.bulkTransfer(input, chunk, chunk.size, timeoutMs)
            if (n <= 0) return null
            System.arraycopy(chunk, 0, buffer, got, n)
            got += n
        }
        return buffer
    }

    /** Připojí se ke službě v zařízení; vrací popis chyby, nebo null při úspěchu. */
    fun connectService(port: Int): String? {
        if (bulkIn == null || bulkOut == null) return "usbmux rozhraní nemá bulk endpointy."
        if (!connection.claimInterface(iface, true)) return "Nepodařilo se převzít usbmux rozhraní."
        if (!writeAll(UsbmuxFraming.connectPacket(port, tag++))) return "Odeslání connect paketu selhalo."
        val headerBytes = readExact(UsbmuxFraming.HEADER_SIZE)
            ?: return "Zařízení neodpovědělo na connect (zkontroluj kabel, odemčení a „Důvěřovat“)."
        val header = UsbmuxFraming.decodeHeader(headerBytes) ?: return "Neplatná hlavička odpovědi."
        val payloadSize = (header.length - UsbmuxFraming.HEADER_SIZE).coerceIn(0, 65_536)
        val payload = if (payloadSize > 0) readExact(payloadSize) else ByteArray(0)
        if (header.type == UsbmuxFraming.MSG_RESULT && payload != null && payload.size >= 4) {
            val code = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN).int
            if (code != 0) return "usbmux connect odmítnut, kód $code."
        }
        return null
    }

    /** Pošle lockdownd dotaz a přečte plist odpověď. */
    fun lockdownQuery(request: Map<String, Any?>): Map<String, Any?>? {
        if (!writeAll(UsbmuxFraming.lockdownFrame(request))) return null
        val lengthBytes = readExact(4) ?: return null
        val length = UsbmuxFraming.lockdownLength(lengthBytes)
        if (length <= 0 || length > 1_048_576) return null
        val body = readExact(length) ?: return null
        return runCatching { Plist.parseDict(String(body, Charsets.UTF_8)) }.getOrNull()
    }

    companion object {
        fun open(context: Context, device: UsbDevice): UsbmuxClient? {
            val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return null
            val iface = AppleUsb.usbmuxInterface(device) ?: return null
            val connection = manager.openDevice(device) ?: return null
            return UsbmuxClient(connection, iface)
        }
    }
}

// --------------------------------------------------------------- PTP fotky

object ApplePhotos {
    /**
     * Fotky přes PTP/MTP: po odemčení a „Důvěřovat“ zařízení zpřístupní
     * DCIM jako fotoaparát. Android MtpDevice umí vyjmenovat úložiště a
     * objekty; stahování probíhá přes importFile. Bez důvěry je seznam prázdný.
     */
    fun listStorage(context: Context, device: UsbDevice): String {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return "USB služba není dostupná."
        if (!manager.hasPermission(device)) return "Chybí oprávnění k USB zařízení (potvrď systémový dialog)."
        val connection = manager.openDevice(device) ?: return "Nepodařilo se otevřít zařízení."
        val mtp = MtpDevice(device)
        return try {
            if (!mtp.open(connection)) {
                "PTP/MTP se neotevřelo. Odemkni zařízení a potvrď „Důvěřovat“."
            } else {
                val ids = mtp.storageIds ?: intArrayOf()
                if (ids.isEmpty()) {
                    "Žádné PTP úložiště – zařízení pravděpodobně čeká na odemčení a „Důvěřovat“."
                } else buildString {
                    for (id in ids) {
                        val info = mtp.getStorageInfo(id)
                        append("Úložiště: ").append(info?.description ?: id.toString())
                        info?.let {
                            append(" · volné ").append(it.freeSpace / 1_000_000).append(" MB z ")
                                .append(it.maxCapacity / 1_000_000).append(" MB")
                        }
                        append('\n')
                        val objects = mtp.getObjectHandles(id, 0, 0) ?: intArrayOf()
                        append("Objektů (fotek/videí) v kořeni DCIM: ").append(objects.size).append('\n')
                    }
                }.trim()
            }
        } finally {
            runCatching { mtp.close() }
            runCatching { connection.close() }
        }
    }
}

// ------------------------------------------------------------------ návody

object AppleGuides {
    val trustSteps: String = """
        Spárování („Důvěřovat“) – nutné pro informace, fotky i zálohu:
        1. Připoj odemčený iPhone/iPad kabelem (USB-C/Lightning) přes OTG.
        2. Na zařízení se objeví dotaz „Důvěřovat tomuto počítači?“ – potvrď
           „Důvěřovat“ a zadej kód zařízení.
        3. Bez tohoto potvrzení zařízení vydá jen základní údaje a fotky
           nezpřístupní. Je to ochrana vlastníka, aplikace ji neobchází.
        4. Důvěru lze kdykoli zrušit: Nastavení → Obecné → Přenést nebo
           resetovat → Resetovat → Resetovat nastavení polohy a soukromí.
    """.trimIndent()

    val backupGuide: String = """
        Záloha iPhonu/iPadu:
        • iCloud: Nastavení → [jméno] → iCloud → Záloha na iCloudu (zdarma 5 GB).
        • Počítač: Finder (macOS) nebo Apple Devices / iTunes (Windows) –
          šifrovaná záloha uchová i hesla a data Zdraví.
        • Linux/PC open source: libimobiledevice (idevicebackup2) po spárování.
        • Z Androidu přes OTG: fotky a videa jdou stáhnout přes PTP (DCIM),
          plná záloha systému z telefonu do telefonu Apple neumožňuje.
        • Přenos na nový iPhone: Rychlý start, nebo obnova z iCloud/PC zálohy.
    """.trimIndent()

    val appsGuide: String = """
        Aplikace:
        • Instalace jen z App Storu (EU: iOS 17.4+ i alternativní obchody
          a instalace z webu u ověřených vývojářů).
        • IPA soubory zvenčí oficiálně instalovat nejdou; vývojářský sideload
          (Xcode, AltStore/SideStore) vyžaduje Apple ID a obnovu podpisu.
        • Data aplikací se zálohují s iCloud/PC zálohou, ne samostatně.
        • Sdílení nákupů: Rodinné sdílení v Nastavení.
    """.trimIndent()

    val mirroringGuide: String = """
        Zrcadlení obrazovky:
        • AirPlay na Apple TV, Mac nebo kompatibilní TV (ovládací centrum →
          Zrcadlení obrazovky).
        • Na PC: QuickTime (Mac, kabel), aplikace třetích stran přes AirPlay
          (např. LonelyScreen, AirServer) – vyžadují stejnou Wi-Fi.
        • Na Android: AirPlay přijímače třetích stran; kvalita a latence se liší.
        • Nahrávání obrazovky: Nastavení → Ovládací centrum → Záznam obrazovky.
    """.trimIndent()

    val recoveryGuide: String = """
        Recovery a DFU (jen pro vlastní zařízení):
        • iPhone 8 a novější / iPad bez Home: hlasitost nahoru, hlasitost dolů,
          pak drž boční tlačítko, dokud se neobjeví obrazovka s kabelem.
        • iPhone 7: drž boční tlačítko + hlasitost dolů.
        • iPhone 6s a starší / iPad s Home: drž Home + boční (horní) tlačítko.
        • Obnovu provede Finder/iTunes/Apple Devices na PC. Smaže data a po
          obnově bude vyžadovat původní Apple ID (Activation Lock) – ten
          legálně odstraní jen vlastník účtu nebo Apple s dokladem koupě.
    """.trimIndent()

    val activationLockNote: String =
        "Activation Lock („iPhone je uzamčený pro vlastníka“) aplikace nijak " +
            "neobchází. Pomůže jen přihlášení původním Apple ID, odebrání " +
            "zařízení z účtu vlastníka (iCloud.com/find) nebo žádost u Apple " +
            "s dokladem o koupi."
}
