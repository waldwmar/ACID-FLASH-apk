package cz.acidflash.app.core.usb

import java.io.File

/**
 * Fastboot klient přes USB OTG (vlastní implementace protokolu).
 * Příkazy jsou ASCII, odpovědi OKAY/FAIL/INFO/DATA. Flash jen na odemčeném
 * bootloaderu a jen oddíly recovery/boot (pojistka v kódu i v UI).
 */
class FastbootClient(private val transport: UsbBulkTransport) {

    data class Response(val status: String, val message: String, val info: List<String>)

    private fun command(command: String): Response {
        transport.write(command.toByteArray(Charsets.UTF_8))
        return readResponse()
    }

    private fun readResponse(): Response {
        val info = mutableListOf<String>()
        while (true) {
            val packet = transport.readPacket(512).decodeToString()
            if (packet.length < 4) continue
            val status = packet.substring(0, 4)
            val message = packet.substring(4).trim()
            when (status) {
                "INFO" -> info += message
                "OKAY", "FAIL", "DATA" -> return Response(status, message, info)
                else -> info += packet.trim()
            }
        }
    }

    fun getVar(name: String): String {
        val response = command("getvar:$name")
        return if (response.status == "OKAY") response.message else ""
    }

    fun variables(): Map<String, String> {
        val names = listOf(
            "product", "version", "version-bootloader", "version-baseband",
            "serialno", "unlocked", "secure", "current-slot", "slot-count",
            "max-download-size", "battery-voltage", "battery-soc-ok",
            "is-userspace", "off-mode-charge",
        )
        return names.associateWith { getVar(it) }.filterValues { it.isNotBlank() }
    }

    fun isUnlocked(): Boolean =
        getVar("unlocked").equals("yes", ignoreCase = true) ||
            getVar("secure").equals("no", ignoreCase = true)

    fun reboot() {
        runCatching { command("reboot") }
    }

    fun rebootBootloader() {
        runCatching { command("reboot-bootloader") }
    }

    fun rebootRecovery() {
        // Novější zařízení: reboot-recovery, starší přes fastbootd/recovery režim.
        val response = runCatching { command("reboot-recovery") }.getOrNull()
        if (response == null || response.status == "FAIL") {
            throw IllegalStateException(
                "Bootloader neumí reboot-recovery. Zvol na zařízení ručně Recovery mode."
            )
        }
    }

    fun continueBoot() {
        runCatching { command("continue") }
    }

    /** Stáhne image do zařízení (download:) a naflashuje na povolený oddíl. */
    fun flash(partition: String, image: File, onProgress: (String) -> Unit = {}): String {
        require(partition in ALLOWED_PARTITIONS) {
            "Flash je povolený jen na oddíly ${ALLOWED_PARTITIONS.joinToString(", ")}."
        }
        if (!isUnlocked()) {
            throw IllegalStateException(
                "Bootloader je zamčený – flash není možný. Odemčení řeší výrobce " +
                    "oficiální cestou, zámky neobcházíme."
            )
        }
        onProgress("Posílám ${image.name} (${image.length() / 1024} KB) do zařízení…")
        val download = command("download:%08x".format(image.length()))
        if (download.status != "DATA") {
            throw IllegalStateException(
                "Zařízení odmítlo download: ${download.status} ${download.message}"
            )
        }
        image.inputStream().use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                transport.write(buffer.copyOf(read))
            }
        }
        val downloadResult = readResponse()
        if (downloadResult.status != "OKAY") {
            throw IllegalStateException(
                "Přenos image selhal: ${downloadResult.status} ${downloadResult.message}"
            )
        }
        onProgress("Flashuju oddíl $partition…")
        val flash = command("flash:$partition")
        if (flash.status != "OKAY") {
            throw IllegalStateException(
                "Flash $partition selhal: ${flash.status} ${flash.message} " +
                    flash.info.joinToString(" ")
            )
        }
        return "Oddíl $partition naflashován. ${flash.info.joinToString(" ")}".trim()
    }

    /** Dočasný boot image bez zápisu (boot:). */
    fun bootImage(image: File, onProgress: (String) -> Unit = {}): String {
        if (!isUnlocked()) {
            throw IllegalStateException("Bootloader je zamčený – dočasný boot není možný.")
        }
        onProgress("Posílám ${image.name}…")
        val download = command("download:%08x".format(image.length()))
        if (download.status != "DATA") {
            throw IllegalStateException("Zařízení odmítlo download: ${download.message}")
        }
        image.inputStream().use { input ->
            val buffer = ByteArray(16384)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                transport.write(buffer.copyOf(read))
            }
        }
        val downloadResult = readResponse()
        if (downloadResult.status != "OKAY") {
            throw IllegalStateException("Přenos image selhal: ${downloadResult.message}")
        }
        onProgress("Bootuju image bez zápisu…")
        val boot = command("boot")
        if (boot.status != "OKAY") {
            throw IllegalStateException("Boot selhal: ${boot.status} ${boot.message}")
        }
        return "Zařízení bootuje z poslaného image (bez zápisu)."
    }

    fun close() = transport.close()

    companion object {
        val ALLOWED_PARTITIONS = setOf("recovery", "boot", "vendor_boot", "init_boot")
    }
}
