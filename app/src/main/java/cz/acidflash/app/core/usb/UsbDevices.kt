package cz.acidflash.app.core.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build

/** Režim připojeného zařízení podle USB rozhraní. */
enum class UsbMode(val title: String) {
    ADB("ADB (systém/recovery)"),
    FASTBOOT("Fastboot (bootloader)"),
    OTHER("Jiné USB zařízení"),
}

data class UsbTarget(
    val device: UsbDevice,
    val mode: UsbMode,
    val vendorName: String,
) {
    val description: String
        get() = "${device.productName ?: "Android zařízení"} · ${mode.title} · " +
            "%04x:%04x".format(device.vendorId, device.productId) +
            (device.serialNumber?.let { " · $it" } ?: "")
}

/**
 * Detekce druhého telefonu přes USB OTG.
 * ADB rozhraní: třída 0xFF, podtřída 0x42, protokol 0x01.
 * Fastboot rozhraní: třída 0xFF, podtřída 0x42, protokol 0x03.
 */
object UsbDevices {
    const val ACTION_PERMISSION = "cz.acidflash.app.USB_PERMISSION"

    private val VENDORS = mapOf(
        0x18D1 to "Google", 0x04E8 to "Samsung", 0x2717 to "Xiaomi",
        0x22B8 to "Motorola", 0x12D1 to "Huawei", 0x0BB4 to "HTC",
        0x1004 to "LG", 0x0FCE to "Sony", 0x2A70 to "OnePlus",
        0x22D9 to "OPPO", 0x2D95 to "vivo", 0x05C6 to "Qualcomm",
        0x0E8D to "MediaTek", 0x1782 to "Spreadtrum", 0x1D6B to "Linux",
        0x05AC to "Apple",
    )

    fun modeOf(device: UsbDevice): UsbMode {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            if (iface.interfaceClass == 0xFF && iface.interfaceSubclass == 0x42) {
                when (iface.interfaceProtocol) {
                    0x01 -> return UsbMode.ADB
                    0x03 -> return UsbMode.FASTBOOT
                }
            }
        }
        return UsbMode.OTHER
    }

    fun list(context: Context): List<UsbTarget> {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return manager.deviceList.values.map { device ->
            UsbTarget(
                device = device,
                mode = modeOf(device),
                vendorName = VENDORS[device.vendorId] ?: "Neznámý výrobce",
            )
        }.sortedBy { it.mode.ordinal }
    }

    fun hasPermission(context: Context, device: UsbDevice): Boolean {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        return manager.hasPermission(device)
    }

    /** Vyžádá oprávnění k USB zařízení; výsledek přijde do [onResult]. */
    fun requestPermission(
        context: Context,
        device: UsbDevice,
        onResult: (Boolean) -> Unit,
    ) {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        if (manager.hasPermission(device)) {
            onResult(true)
            return
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action == ACTION_PERMISSION) {
                    ctx.unregisterReceiver(this)
                    onResult(manager.hasPermission(device))
                }
            }
        }
        val filter = IntentFilter(ACTION_PERMISSION)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val pending = PendingIntent.getBroadcast(
            context, 0, Intent(ACTION_PERMISSION).setPackage(context.packageName), flags,
        )
        manager.requestPermission(device, pending)
    }

    /** Otevře bulk transport pro daný režim (ADB nebo fastboot rozhraní). */
    fun openTransport(context: Context, target: UsbTarget): UsbBulkTransport {
        val manager = context.getSystemService(Context.USB_SERVICE) as UsbManager
        val protocol = when (target.mode) {
            UsbMode.ADB -> 0x01
            UsbMode.FASTBOOT -> 0x03
            UsbMode.OTHER -> throw IllegalStateException(
                "Zařízení nemá ADB ani fastboot rozhraní. Zapni na něm ladění USB, " +
                    "nebo ho přepni do bootloaderu/recovery."
            )
        }
        var iface: UsbInterface? = null
        for (i in 0 until target.device.interfaceCount) {
            val candidate = target.device.getInterface(i)
            if (candidate.interfaceClass == 0xFF &&
                candidate.interfaceSubclass == 0x42 &&
                candidate.interfaceProtocol == protocol
            ) {
                iface = candidate
                break
            }
        }
        val usbInterface = iface
            ?: throw IllegalStateException("Rozhraní ${target.mode.title} nenalezeno.")
        var inEndpoint: UsbEndpoint? = null
        var outEndpoint: UsbEndpoint? = null
        for (i in 0 until usbInterface.endpointCount) {
            val endpoint = usbInterface.getEndpoint(i)
            if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                if (endpoint.direction == UsbConstants.USB_DIR_IN) inEndpoint = endpoint
                else outEndpoint = endpoint
            }
        }
        val connection = manager.openDevice(target.device)
            ?: throw IllegalStateException(
                "USB zařízení nejde otevřít – chybí oprávnění, nebo je obsazené."
            )
        if (!connection.claimInterface(usbInterface, true)) {
            connection.close()
            throw IllegalStateException("USB rozhraní nejde převzít (claimInterface).")
        }
        return UsbBulkTransport(
            connection, usbInterface,
            inEndpoint ?: throw IllegalStateException("Chybí IN endpoint."),
            outEndpoint ?: throw IllegalStateException("Chybí OUT endpoint."),
            target.description,
        )
    }
}

/** Bulk přenos přes USB OTG. */
class UsbBulkTransport(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val inEndpoint: UsbEndpoint,
    private val outEndpoint: UsbEndpoint,
    override val description: String,
    private val timeoutMs: Int = 10000,
) : AdbTransport {

    override fun write(bytes: ByteArray) {
        var offset = 0
        while (offset < bytes.size) {
            val chunk = minOf(bytes.size - offset, 16384)
            val sent = connection.bulkTransfer(
                outEndpoint, bytes, offset, chunk, timeoutMs,
            )
            if (sent < 0) throw IllegalStateException("USB zápis selhal (odpojeno?).")
            offset += sent
        }
    }

    override fun read(length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        val buffer = ByteArray(maxOf(length, inEndpoint.maxPacketSize))
        while (offset < length) {
            val read = connection.bulkTransfer(inEndpoint, buffer, buffer.size, timeoutMs)
            if (read < 0) {
                throw IllegalStateException(
                    "USB čtení selhalo/timeout (zařízení neodpovídá nebo je odpojené)."
                )
            }
            val copy = minOf(read, length - offset)
            buffer.copyInto(result, offset, 0, copy)
            offset += copy
            // Přebytek nad rámec požadavku by rozbil protokol – bulk endpointy
            // ADB/fastbootu posílají zprávy zarovnaně, přebytek proto nečekáme.
            if (read > copy) {
                throw IllegalStateException("Nečekaná data z USB zařízení.")
            }
        }
        return result
    }

    /** Čtení pro fastboot (odpovědi proměnné délky, max 64 B na paket). */
    fun readPacket(maxLength: Int = 512): ByteArray {
        val buffer = ByteArray(maxLength)
        val read = connection.bulkTransfer(inEndpoint, buffer, buffer.size, timeoutMs)
        if (read < 0) throw IllegalStateException("Fastboot neodpovídá (timeout).")
        return buffer.copyOf(read)
    }

    override fun close() {
        runCatching { connection.releaseInterface(usbInterface) }
        runCatching { connection.close() }
    }
}

/** TCP transport pro bezdrátové ADB (port 5555 po přepnutí adbd do TCP režimu). */
class SocketTransport(host: String, port: Int) : AdbTransport {
    private val socket = java.net.Socket().apply {
        connect(java.net.InetSocketAddress(host, port), 8000)
        soTimeout = 15000
        tcpNoDelay = true
    }
    override val description: String = "Bezdrátové ADB $host:$port"

    override fun write(bytes: ByteArray) {
        socket.getOutputStream().write(bytes)
        socket.getOutputStream().flush()
    }

    override fun read(length: Int): ByteArray {
        val result = ByteArray(length)
        var offset = 0
        val input = socket.getInputStream()
        while (offset < length) {
            val read = input.read(result, offset, length - offset)
            if (read < 0) throw IllegalStateException("Spojení s druhým telefonem skončilo.")
            offset += read
        }
        return result
    }

    override fun close() {
        runCatching { socket.close() }
    }
}
