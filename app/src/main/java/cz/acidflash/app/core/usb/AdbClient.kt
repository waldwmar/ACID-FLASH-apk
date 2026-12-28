package cz.acidflash.app.core.usb

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * ADB klient pro druhý telefon (USB OTG i bezdrátově přes TCP).
 * Shell, sync (soubory), instalace APK, reboot, sideload.
 * Připojení vyžaduje potvrzení ladění na cílovém zařízení (RSA klíč hostitele).
 */
class AdbClient(
    private val transport: AdbTransport,
    private val key: AdbKey,
) {
    var banner: String = ""
        private set
    var maxPayload: Int = AdbProtocol.MAX_PAYLOAD
        private set

    private val nextLocalId = AtomicInteger(1)

    private fun send(message: AdbProtocol.Message) {
        transport.write(AdbProtocol.encode(message))
    }

    private fun receive(): AdbProtocol.Message {
        val header = transport.read(24)
        val (message, length) = AdbProtocol.decodeHeader(header)
        val data = if (length > 0) transport.read(length) else ByteArray(0)
        return message.copy(data = data)
    }

    /** CNXN + případná AUTH výzva. Na druhém telefonu může vyskočit potvrzení. */
    fun connect() {
        send(
            AdbProtocol.Message(
                AdbProtocol.A_CNXN, AdbProtocol.VERSION, AdbProtocol.MAX_PAYLOAD,
                "host::acid-flash\u0000".toByteArray(),
            )
        )
        var sentSignature = false
        var sentPublicKey = false
        while (true) {
            val message = receive()
            when (message.command) {
                AdbProtocol.A_CNXN -> {
                    maxPayload = message.arg1.coerceIn(4096, AdbProtocol.MAX_PAYLOAD)
                    banner = message.data.decodeToString().trim('\u0000', ' ', '\n')
                    return
                }
                AdbProtocol.A_AUTH -> {
                    if (message.arg0 != AdbProtocol.AUTH_TOKEN) {
                        throw IllegalStateException("Neznámá ADB autentizace ${message.arg0}.")
                    }
                    when {
                        !sentSignature -> {
                            sentSignature = true
                            send(
                                AdbProtocol.Message(
                                    AdbProtocol.A_AUTH, AdbProtocol.AUTH_SIGNATURE, 0,
                                    key.signToken(message.data),
                                )
                            )
                        }
                        !sentPublicKey -> {
                            sentPublicKey = true
                            send(
                                AdbProtocol.Message(
                                    AdbProtocol.A_AUTH, AdbProtocol.AUTH_RSAPUBLICKEY, 0,
                                    key.publicKeyBlob(),
                                )
                            )
                        }
                        else -> throw IllegalStateException(
                            "Druhý telefon připojení odmítl. Potvrď na něm dialog " +
                                "„Povolit ladění USB?“ a zkus to znovu."
                        )
                    }
                }
                else -> throw IllegalStateException(
                    "Nečekaná odpověď ${AdbProtocol.commandName(message.command)} při připojování."
                )
            }
        }
    }

    /** Otevře stream (např. "shell:...", "sync:") a vrátí jeho obsluhu. */
    inner class Stream internal constructor(
        val localId: Int,
        val remoteId: Int,
    ) {
        /** Pošle data a počká na OKAY (flow control). */
        fun write(data: ByteArray) {
            var offset = 0
            while (offset < data.size) {
                val chunk = minOf(data.size - offset, maxPayload)
                send(
                    AdbProtocol.Message(
                        AdbProtocol.A_WRTE, localId, remoteId,
                        data.copyOfRange(offset, offset + chunk),
                    )
                )
                offset += chunk
                val ack = receive()
                if (ack.command == AdbProtocol.A_CLSE) {
                    throw IllegalStateException("Druhý telefon stream uzavřel.")
                }
                check(ack.command == AdbProtocol.A_OKAY) {
                    "Čekal jsem OKAY, přišlo ${AdbProtocol.commandName(ack.command)}"
                }
            }
        }

        /** Čte do uzavření streamu; průběžně potvrzuje OKAY. */
        fun readAll(onChunk: (ByteArray) -> Unit = {}): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            while (true) {
                val message = receive()
                when (message.command) {
                    AdbProtocol.A_WRTE -> {
                        out.write(message.data)
                        onChunk(message.data)
                        send(AdbProtocol.Message(AdbProtocol.A_OKAY, localId, remoteId, ByteArray(0)))
                    }
                    AdbProtocol.A_CLSE -> {
                        send(AdbProtocol.Message(AdbProtocol.A_CLSE, localId, remoteId, ByteArray(0)))
                        return out.toByteArray()
                    }
                    AdbProtocol.A_OKAY -> Unit
                    else -> throw IllegalStateException(
                        "Nečekaná zpráva ${AdbProtocol.commandName(message.command)} ve streamu."
                    )
                }
            }
        }

        fun close() {
            runCatching {
                send(AdbProtocol.Message(AdbProtocol.A_CLSE, localId, remoteId, ByteArray(0)))
            }
        }
    }

    fun open(destination: String): Stream {
        val localId = nextLocalId.getAndIncrement()
        send(
            AdbProtocol.Message(
                AdbProtocol.A_OPEN, localId, 0,
                (destination + "\u0000").toByteArray(),
            )
        )
        val reply = receive()
        if (reply.command == AdbProtocol.A_CLSE) {
            throw IllegalStateException(
                "Druhý telefon odmítl službu $destination " +
                    "(recovery umí jen sideload, systém shell/sync)."
            )
        }
        check(reply.command == AdbProtocol.A_OKAY) {
            "Čekal jsem OKAY na OPEN, přišlo ${AdbProtocol.commandName(reply.command)}"
        }
        return Stream(localId, reply.arg0)
    }

    /** Spustí shell příkaz a vrátí výstup. */
    fun shell(command: String): String {
        val stream = open("shell:$command")
        return stream.readAll().decodeToString().trim()
    }

    /** Shell s průběžným výstupem (logcat). */
    fun shellStreaming(command: String, onLine: (String) -> Unit) {
        val stream = open("shell:$command")
        var pending = ""
        stream.readAll { chunk ->
            pending += chunk.decodeToString()
            val lines = pending.split('\n')
            pending = lines.last()
            lines.dropLast(1).forEach { onLine(it.trimEnd('\r')) }
        }
        if (pending.isNotBlank()) onLine(pending)
    }

    /** Binární výstup služby (exec-out) – snímky obrazovky apod. */
    fun execOut(command: String): ByteArray {
        val stream = open("exec-out:$command")
        return stream.readAll()
    }

    /** Snímek obrazovky druhého telefonu jako PNG (bez limitu počtu). */
    fun screenshotPng(): ByteArray {
        val data = execOut("screencap -p")
        check(data.size > 8 && data[1] == 'P'.code.toByte()) {
            "Snímek obrazovky se nepodařil (chráněná obrazovka?)."
        }
        return data
    }

    /**
     * Interaktivní shell: jedno trvalé spojení, příkazy bez limitu,
     * výstup průběžně přes callback. Zavři přes [InteractiveShell.close].
     */
    inner class InteractiveShell internal constructor(private val stream: Stream) {
        @Volatile var open: Boolean = true
            private set

        fun start(onText: (String) -> Unit) {
            Thread {
                try {
                    stream.readAll { chunk -> onText(chunk.decodeToString()) }
                } catch (e: Exception) {
                    if (open) onText("\n[spojení ukončeno: ${e.message}]\n")
                } finally {
                    open = false
                }
            }.apply { isDaemon = true; name = "acid-interactive-shell" }.start()
        }

        fun send(command: String) {
            check(open) { "Interaktivní shell je zavřený." }
            stream.write((command + "\n").toByteArray())
        }

        fun close() {
            open = false
            stream.close()
        }
    }

    fun interactiveShell(): InteractiveShell = InteractiveShell(open("shell:"))

    fun reboot(mode: String = "") {
        // reboot / reboot recovery / reboot bootloader přes shell službu.
        runCatching { shell(if (mode.isEmpty()) "reboot" else "reboot $mode") }
    }

    // --- Sync protokol (soubory) ------------------------------------------
    private fun syncRequest(stream: Stream, id: String, path: String) {
        val buffer = ByteBuffer.allocate(8 + path.toByteArray().size)
            .order(ByteOrder.LITTLE_ENDIAN)
        buffer.put(id.toByteArray())
        buffer.putInt(path.toByteArray().size)
        buffer.put(path.toByteArray())
        stream.write(buffer.array())
    }

    /** Sync odpovědi chodí jako WRTE data; čteme je přes buffer streamu. */
    private inner class SyncReader(private val stream: Stream) {
        private var buffer = ByteArray(0)
        private var closed = false

        fun readExact(length: Int): ByteArray {
            while (buffer.size < length && !closed) {
                val message = receive()
                when (message.command) {
                    AdbProtocol.A_WRTE -> {
                        buffer += message.data
                        send(
                            AdbProtocol.Message(
                                AdbProtocol.A_OKAY, stream.localId, stream.remoteId, ByteArray(0)
                            )
                        )
                    }
                    AdbProtocol.A_CLSE -> closed = true
                    AdbProtocol.A_OKAY -> Unit
                }
            }
            check(buffer.size >= length) { "Sync stream skončil předčasně." }
            val result = buffer.copyOf(length)
            buffer = buffer.copyOfRange(length, buffer.size)
            return result
        }

        fun readId(): String = readExact(4).decodeToString()

        fun readInt(): Int = ByteBuffer.wrap(readExact(4))
            .order(ByteOrder.LITTLE_ENDIAN).int
    }

    data class RemoteFile(val name: String, val size: Long, val mode: Int, val modified: Long) {
        val isDirectory: Boolean get() = mode and 0x4000 != 0
    }

    fun listFiles(path: String): List<RemoteFile> {
        val stream = open("sync:")
        try {
            syncRequest(stream, "LIST", path)
            val reader = SyncReader(stream)
            val result = mutableListOf<RemoteFile>()
            while (true) {
                when (val id = reader.readId()) {
                    "DENT" -> {
                        val mode = reader.readInt()
                        val size = reader.readInt().toLong() and 0xFFFFFFFFL
                        val modified = reader.readInt().toLong() and 0xFFFFFFFFL
                        val nameLength = reader.readInt()
                        val name = reader.readExact(nameLength).decodeToString()
                        if (name != "." && name != "..") {
                            result += RemoteFile(name, size, mode, modified)
                        }
                    }
                    "DONE" -> {
                        reader.readExact(16)
                        break
                    }
                    "FAIL" -> {
                        val length = reader.readInt()
                        throw IllegalStateException(
                            "Výpis $path selhal: " + reader.readExact(length).decodeToString()
                        )
                    }
                    else -> throw IllegalStateException("Neznámá sync odpověď $id")
                }
            }
            return result.sortedWith(
                compareByDescending<RemoteFile> { it.isDirectory }.thenBy { it.name.lowercase() }
            )
        } finally {
            stream.close()
        }
    }

    fun pullFile(remotePath: String, target: File, onProgress: (Long) -> Unit = {}) {
        val stream = open("sync:")
        try {
            syncRequest(stream, "RECV", remotePath)
            val reader = SyncReader(stream)
            target.parentFile?.mkdirs()
            var total = 0L
            target.outputStream().use { output ->
                while (true) {
                    when (val id = reader.readId()) {
                        "DATA" -> {
                            val length = reader.readInt()
                            val data = reader.readExact(length)
                            output.write(data)
                            total += length
                            onProgress(total)
                        }
                        "DONE" -> {
                            reader.readExact(4)
                            break
                        }
                        "FAIL" -> {
                            val length = reader.readInt()
                            throw IllegalStateException(
                                "Stažení $remotePath selhalo: " +
                                    reader.readExact(length).decodeToString()
                            )
                        }
                        else -> throw IllegalStateException("Neznámá sync odpověď $id")
                    }
                }
            }
        } finally {
            stream.close()
        }
    }

    fun pushFile(source: File, remotePath: String, onProgress: (Long) -> Unit = {}) {
        val stream = open("sync:")
        try {
            // SEND cesta,mode
            syncRequest(stream, "SEND", "$remotePath,33188")
            var total = 0L
            source.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
                    header.put("DATA".toByteArray())
                    header.putInt(read)
                    stream.write(header.array() + buffer.copyOf(read))
                    total += read
                    onProgress(total)
                }
            }
            val done = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            done.put("DONE".toByteArray())
            done.putInt((source.lastModified() / 1000).toInt())
            stream.write(done.array())
            val reader = SyncReader(stream)
            when (val id = reader.readId()) {
                "OKAY" -> reader.readExact(4)
                "FAIL" -> {
                    val length = reader.readInt()
                    throw IllegalStateException(
                        "Nahrání $remotePath selhalo: " +
                            reader.readExact(length).decodeToString()
                    )
                }
                else -> throw IllegalStateException("Neznámá sync odpověď $id")
            }
        } finally {
            stream.close()
        }
    }

    /** Instalace APK: push do /data/local/tmp + pm install. */
    fun installApk(apk: File, onProgress: (String) -> Unit = {}): String {
        val remote = "/data/local/tmp/${apk.name}"
        onProgress("Nahrávám ${apk.name} do druhého telefonu…")
        pushFile(apk, remote)
        onProgress("Instaluju…")
        val result = shell("pm install -r \"$remote\"; echo EXIT:\$?")
        runCatching { shell("rm \"$remote\"") }
        if (!result.contains("Success")) {
            throw IllegalStateException("Instalace selhala: $result")
        }
        return result
    }

    /**
     * Sideload v recovery: host servíruje ZIP po blocích
     * (služba sideload-host:<velikost>:<velikost bloku>).
     */
    fun sideload(zip: File, onProgress: (Int) -> Unit = {}): String {
        val blockSize = 64 * 1024
        val stream = open("sideload-host:${zip.length()}:$blockSize")
        val output = StringBuilder()
        var pending = ByteArray(0)
        zip.inputStream().use { input ->
            val blocks = mutableMapOf<Long, ByteArray>()
            fun block(index: Long): ByteArray = blocks.getOrPut(index) {
                val data = ByteArray(blockSize)
                input.channel.position(index * blockSize)
                var read = 0
                while (read < blockSize) {
                    val chunk = input.read(data, read, blockSize - read)
                    if (chunk < 0) break
                    read += chunk
                }
                data.copyOf(read)
            }
            while (true) {
                val message = receive()
                when (message.command) {
                    AdbProtocol.A_WRTE -> {
                        send(
                            AdbProtocol.Message(
                                AdbProtocol.A_OKAY, stream.localId, stream.remoteId, ByteArray(0)
                            )
                        )
                        pending += message.data
                        // Recovery posílá čísla bloků jako 8místné hex řetězce,
                        // případně textový průběh.
                        while (pending.size >= 8) {
                            val text = pending.copyOf(8).decodeToString()
                            val index = text.toLongOrNull(16)
                            if (index == null) {
                                output.append(pending.decodeToString())
                                pending = ByteArray(0)
                                break
                            }
                            pending = pending.copyOfRange(8, pending.size)
                            val data = block(index)
                            if (data.isNotEmpty()) stream.write(data)
                            val percent = ((index + 1) * blockSize * 100 /
                                maxOf(1, zip.length())).toInt().coerceAtMost(100)
                            onProgress(percent)
                        }
                    }
                    AdbProtocol.A_CLSE -> {
                        send(
                            AdbProtocol.Message(
                                AdbProtocol.A_CLSE, stream.localId, stream.remoteId, ByteArray(0)
                            )
                        )
                        return output.toString().trim()
                            .ifBlank { "Sideload dokončen (recovery uzavřelo spojení)." }
                    }
                    AdbProtocol.A_OKAY -> Unit
                }
            }
        }
    }

    fun close() = transport.close()
}
