package cz.acidflash.app.core.usb

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * ADB protokol (host strana) – vlastní implementace podle AOSP dokumentace.
 * Zpráva: command, arg0, arg1, délka dat, checksum, magic (command xor 0xffffffff),
 * vše little-endian, následovaná daty.
 */
object AdbProtocol {
    const val A_CNXN = 0x4e584e43 // "CNXN"
    const val A_AUTH = 0x48545541 // "AUTH"
    const val A_OPEN = 0x4e45504f // "OPEN"
    const val A_OKAY = 0x59414b4f // "OKAY"
    const val A_CLSE = 0x45534c43 // "CLSE"
    const val A_WRTE = 0x45545257 // "WRTE"

    const val AUTH_TOKEN = 1
    const val AUTH_SIGNATURE = 2
    const val AUTH_RSAPUBLICKEY = 3

    const val VERSION = 0x01000001
    const val MAX_PAYLOAD = 256 * 1024

    data class Message(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val data: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Message && command == other.command && arg0 == other.arg0 &&
                arg1 == other.arg1 && data.contentEquals(other.data)

        override fun hashCode(): Int =
            31 * (31 * (31 * command + arg0) + arg1) + data.contentHashCode()
    }

    fun checksum(data: ByteArray): Int = data.sumOf { it.toInt() and 0xFF }

    fun encode(message: Message): ByteArray {
        val buffer = ByteBuffer.allocate(24 + message.data.size)
            .order(ByteOrder.LITTLE_ENDIAN)
        buffer.putInt(message.command)
        buffer.putInt(message.arg0)
        buffer.putInt(message.arg1)
        buffer.putInt(message.data.size)
        buffer.putInt(checksum(message.data))
        buffer.putInt(message.command xor -1)
        buffer.put(message.data)
        return buffer.array()
    }

    /** Rozparsuje hlavičku (24 B); vrací zprávu bez dat a délku dat. */
    fun decodeHeader(header: ByteArray): Pair<Message, Int> {
        require(header.size >= 24) { "Krátká ADB hlavička" }
        val buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val command = buffer.int
        val arg0 = buffer.int
        val arg1 = buffer.int
        val length = buffer.int
        buffer.int // checksum
        val magic = buffer.int
        require(magic == (command xor -1)) { "Neplatný ADB magic" }
        require(length in 0..(16 * 1024 * 1024)) { "Neplatná délka ADB zprávy: $length" }
        return Message(command, arg0, arg1, ByteArray(0)) to length
    }

    fun commandName(command: Int): String = when (command) {
        A_CNXN -> "CNXN"
        A_AUTH -> "AUTH"
        A_OPEN -> "OPEN"
        A_OKAY -> "OKAY"
        A_CLSE -> "CLSE"
        A_WRTE -> "WRTE"
        else -> "0x%08x".format(command)
    }
}

/** Transport pro ADB: USB bulk endpointy nebo TCP socket (bezdrátové ADB). */
interface AdbTransport {
    fun write(bytes: ByteArray)
    /** Přečte přesně [length] bajtů, nebo vyhodí výjimku při timeoutu/odpojení. */
    fun read(length: Int): ByteArray
    fun close()
    val description: String
}
