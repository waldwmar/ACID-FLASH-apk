package cz.acidflash.app.core

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import java.io.File
import java.security.MessageDigest

/**
 * Balíček 1 – správa obsahu (vlastní implementace podle vzoru správců
 * telefonu typu MobileGo/MoboPlay/HiSuite a sledování procesů z Bugjaegeru).
 * Čistá logika je testovatelná bez zařízení.
 */
object ContentTools {

    // ------------------------------------------------------------ procesy
    data class ProcessInfo(
        val pid: Int, val user: String, val cpuPercent: Double,
        val memPercent: Double, val name: String,
    )

    /** Rozparsuje `ps -A -o PID,USER,%CPU,%MEM,NAME` (toybox) i klasický ps. */
    fun parseProcesses(output: String): List<ProcessInfo> {
        val result = mutableListOf<ProcessInfo>()
        for (line in output.lineSequence()) {
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.size < 5) continue
            val pid = parts[0].toIntOrNull() ?: continue
            val cpu = parts[2].toDoubleOrNull() ?: 0.0
            val mem = parts[3].toDoubleOrNull() ?: 0.0
            result += ProcessInfo(pid, parts[1], cpu, mem, parts.drop(4).joinToString(" "))
        }
        return result.sortedByDescending { it.cpuPercent }
    }

    fun killProcessCommand(pid: Int, force: Boolean): String {
        require(pid > 1) { "Neplatné PID." }
        return "kill ${if (force) "-9" else "-15"} $pid; echo EXIT:\$?"
    }

    // ------------------------------------------------------------ kontakty
    data class ContactEntry(val name: String, val phones: List<String>, val emails: List<String> = emptyList())

    /** Normalizace čísla pro hledání duplicit (+420 / 00420 / mezery). */
    fun normalizePhone(phone: String): String {
        var digits = phone.filter { it.isDigit() || it == '+' }
        if (digits.startsWith("00")) digits = "+" + digits.drop(2)
        if (!digits.startsWith("+") && digits.length == 9) digits = "+420$digits"
        return digits
    }

    fun normalizeName(name: String): String = name.trim().lowercase()
        .replace(Regex("\\s+"), " ")

    /** Skupiny pravděpodobných duplicit (stejné číslo nebo stejné jméno). */
    fun findDuplicates(contacts: List<ContactEntry>): List<List<ContactEntry>> {
        val groups = mutableListOf<MutableList<ContactEntry>>()
        for (contact in contacts) {
            val phones = contact.phones.map { normalizePhone(it) }.toSet()
            val name = normalizeName(contact.name)
            val group = groups.firstOrNull { existing ->
                existing.any { other ->
                    (phones.isNotEmpty() && other.phones.any { normalizePhone(it) in phones }) ||
                        (name.isNotBlank() && normalizeName(other.name) == name)
                }
            }
            if (group == null) groups += mutableListOf(contact) else group += contact
        }
        return groups.filter { it.size > 1 }
    }

    /** Import vCard (FN/TEL/EMAIL, i více čísel na kontakt). */
    fun parseVCard(text: String): List<ContactEntry> {
        val result = mutableListOf<ContactEntry>()
        var name = ""
        var phones = mutableListOf<String>()
        var emails = mutableListOf<String>()
        var inCard = false
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.equals("BEGIN:VCARD", true) -> {
                    inCard = true; name = ""; phones = mutableListOf(); emails = mutableListOf()
                }
                line.equals("END:VCARD", true) -> {
                    if (inCard && (name.isNotBlank() || phones.isNotEmpty())) {
                        result += ContactEntry(name.ifBlank { phones.firstOrNull() ?: "Bez jména" }, phones, emails)
                    }
                    inCard = false
                }
                inCard && line.startsWith("FN", true) ->
                    name = line.substringAfter(':').trim()
                inCard && line.startsWith("TEL", true) ->
                    phones += line.substringAfter(':').trim()
                inCard && line.startsWith("EMAIL", true) ->
                    emails += line.substringAfter(':').trim()
            }
        }
        return result
    }

    fun toVCard(contacts: List<ContactEntry>): String = buildString {
        for (contact in contacts) {
            append("BEGIN:VCARD\nVERSION:3.0\nFN:${contact.name}\n")
            contact.phones.forEach { append("TEL:$it\n") }
            contact.emails.forEach { append("EMAIL:$it\n") }
            append("END:VCARD\n")
        }
    }

    // ---------------------------------------------------------------- SMS
    data class SmsEntry(val address: String, val body: String, val date: Long, val type: Int)

    /** Rozparsuje výstup `content query --uri content://sms`. */
    fun parseContentQuerySms(output: String): List<SmsEntry> {
        val result = mutableListOf<SmsEntry>()
        for (row in output.split(Regex("(?m)^Row: \\d+ "))) {
            if (row.isBlank()) continue
            fun field(key: String): String =
                Regex("""(?:^|, )$key=([^,]*?)(?=, \w+=|$)""").find(row.trim())
                    ?.groupValues?.get(1)?.trim() ?: ""
            val address = field("address")
            val body = field("body")
            if (address.isBlank() && body.isBlank()) continue
            result += SmsEntry(
                address, body,
                field("date").toLongOrNull() ?: 0,
                field("type").toIntOrNull() ?: 0,
            )
        }
        return result.sortedByDescending { it.date }
    }

    /** Odeslání SMS z tohoto telefonu (vyžaduje oprávnění SEND_SMS). */
    fun sendSms(context: Context, number: String, text: String): String {
        require(number.isNotBlank() && text.isNotBlank()) { "Vyplň číslo i text zprávy." }
        val manager = if (Build.VERSION.SDK_INT >= 31) {
            context.getSystemService(SmsManager::class.java)
        } else {
            @Suppress("DEPRECATION") SmsManager.getDefault()
        }
        val parts = manager.divideMessage(text)
        if (parts.size == 1) {
            manager.sendTextMessage(number, null, text, null, null)
        } else {
            manager.sendMultipartTextMessage(number, null, parts, null, null)
        }
        return "SMS odeslána na $number (${parts.size} částí)."
    }

    // -------------------------------------------------------------- média
    enum class MediaKind(val title: String) {
        PHOTO("Fotky"), VIDEO("Videa"), MUSIC("Hudba"),
        RINGTONE("Vyzvánění"), WALLPAPER("Tapety"), OTHER("Ostatní"),
    }

    fun classifyMedia(path: String): MediaKind {
        val lower = path.lowercase()
        val ext = lower.substringAfterLast('.', "")
        return when {
            "ringtone" in lower || "notifications" in lower || "alarms" in lower ->
                MediaKind.RINGTONE
            "wallpaper" in lower -> MediaKind.WALLPAPER
            ext in setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp") -> MediaKind.PHOTO
            ext in setOf("mp4", "mkv", "webm", "mov", "avi", "3gp") -> MediaKind.VIDEO
            ext in setOf("mp3", "flac", "ogg", "m4a", "wav", "aac", "opus") -> MediaKind.MUSIC
            else -> MediaKind.OTHER
        }
    }

    fun formatSize(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.2f GB".format(bytes / 1e9)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1e6)
        bytes >= 1_000 -> "%.1f KB".format(bytes / 1e3)
        else -> "$bytes B"
    }

    data class LocalMedia(val name: String, val path: String, val size: Long, val kind: MediaKind)

    /** Seznam médií tohoto telefonu přes MediaStore (fotky/videa/hudba). */
    fun localMedia(context: Context, kind: MediaKind, limit: Int = 300): List<LocalMedia> {
        val uri = when (kind) {
            MediaKind.PHOTO, MediaKind.WALLPAPER -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI
            MediaKind.VIDEO -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            else -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }
        val projection = arrayOf(
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.SIZE,
        )
        val selection = if (kind == MediaKind.RINGTONE) {
            "${MediaStore.Audio.Media.IS_RINGTONE}=1 OR ${MediaStore.Audio.Media.IS_NOTIFICATION}=1"
        } else null
        val result = mutableListOf<LocalMedia>()
        runCatching {
            context.contentResolver.query(
                uri, projection, selection, null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC",
            )?.use { cursor ->
                while (cursor.moveToNext() && result.size < limit) {
                    val path = cursor.getString(1) ?: continue
                    result += LocalMedia(
                        cursor.getString(0) ?: File(path).name, path,
                        cursor.getLong(2), classifyMedia(path),
                    )
                }
            }
        }
        return result
    }

    /** Nastavení tapety tohoto telefonu z obrázku. */
    fun setWallpaper(context: Context, image: File): String {
        val bitmap = BitmapFactory.decodeFile(image.absolutePath)
            ?: throw IllegalArgumentException("Obrázek nejde načíst: ${image.name}")
        WallpaperManager.getInstance(context).setBitmap(bitmap)
        return "Tapeta nastavena z ${image.name}."
    }

    /** Nastavení vyzvánění (vyžaduje povolení měnit systémová nastavení). */
    fun setRingtone(context: Context, audio: File): String {
        if (!Settings.System.canWrite(context)) {
            return "Nejdřív povol aplikaci měnit systémová nastavení " +
                "(Nastavení → Aplikace → ACID FLASH → Změna systémových nastavení), " +
                "pak to zkus znovu."
        }
        val values = android.content.ContentValues().apply {
            put(MediaStore.MediaColumns.DATA, audio.absolutePath)
            put(MediaStore.MediaColumns.TITLE, audio.nameWithoutExtension)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/*")
            put(MediaStore.Audio.Media.IS_RINGTONE, true)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, false)
            put(MediaStore.Audio.Media.IS_ALARM, false)
            put(MediaStore.Audio.Media.IS_MUSIC, false)
        }
        val uri = context.contentResolver.insert(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values,
        ) ?: throw IllegalStateException("Vyzvánění nejde zaregistrovat do MediaStore.")
        RingtoneManager.setActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE, uri)
        return "Vyzvánění nastaveno: ${audio.name}."
    }

    // ------------------------------------------------- přesun aplikací SD
    fun movePackageCommand(packageName: String, toSd: Boolean): String {
        require(packageName.matches(Regex("[A-Za-z0-9_.]+"))) { "Neplatný název balíčku." }
        // 1 = interní, 2 = externí (SD). Na novějších Androidech často zakázáno.
        return "pm move-package $packageName ${if (toSd) 2 else 1}; echo EXIT:\$?"
    }

    fun installLocationCommand(location: Int): String {
        require(location in 0..2) { "Umístění musí být 0 (auto), 1 (interní) nebo 2 (SD)." }
        return "pm set-install-location $location; echo EXIT:\$?"
    }

    // ------------------------------------------------------ čištění místa
    data class JunkItem(val path: String, val size: Long, val reason: String)

    private val junkPatterns = listOf(
        ".thumbnails" to "miniatury",
        "/cache/" to "cache aplikací",
        ".tmp" to "dočasný soubor",
        ".log" to "log soubor",
        ".trashed-" to "koš médií",
    )

    fun junkReason(path: String): String? {
        val lower = path.lowercase()
        return junkPatterns.firstOrNull { lower.contains(it.first) }?.second
            ?: if (File(path).name.startsWith(".")) "skrytý soubor" else null
    }

    /** Sken velkých souborů a odpadu v místní složce (omezený průchod). */
    fun scanStorage(root: File, minLargeBytes: Long = 50_000_000, maxFiles: Int = 20000):
        Pair<List<JunkItem>, List<JunkItem>> {
        val large = mutableListOf<JunkItem>()
        val junk = mutableListOf<JunkItem>()
        if (!root.exists()) return large to junk
        var seen = 0
        root.walkTopDown().onFail { _, _ -> }.forEach { file ->
            if (!file.isFile || seen++ > maxFiles) return@forEach
            val size = file.length()
            if (size >= minLargeBytes) large += JunkItem(file.absolutePath, size, "velký soubor")
            junkReason(file.absolutePath)?.let { junk += JunkItem(file.absolutePath, size, it) }
            if (size == 0L) junk += JunkItem(file.absolutePath, 0, "prázdný soubor")
        }
        return large.sortedByDescending { it.size } to junk.sortedByDescending { it.size }
    }

    /** Duplicitní soubory podle velikosti a hashe začátku+konce. */
    fun findDuplicateFiles(files: List<File>): List<List<File>> {
        fun fingerprint(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(65536)
                val read = input.read(buffer)
                if (read > 0) digest.update(buffer, 0, read)
            }
            return "${file.length()}:" + digest.digest().joinToString("") { "%02x".format(it) }
        }
        return files.filter { it.isFile && it.length() > 0 }
            .groupBy { runCatching { fingerprint(it) }.getOrDefault(it.absolutePath) }
            .values.filter { it.size > 1 }
    }

    // ------------------------------------------------------- převod médií
    enum class ImageFormat(val extension: String, val mime: String) {
        JPEG("jpg", "image/jpeg"), PNG("png", "image/png"), WEBP("webp", "image/webp"),
    }

    /** Převod obrázku mezi JPEG/PNG/WebP vestavěným kodekem Androidu. */
    fun convertImage(source: File, format: ImageFormat, quality: Int = 90): File {
        val bitmap = BitmapFactory.decodeFile(source.absolutePath)
            ?: throw IllegalArgumentException("Obrázek nejde načíst: ${source.name}")
        val target = File(
            source.parentFile,
            source.nameWithoutExtension + "-acid." + format.extension,
        )
        val compressFormat = when (format) {
            ImageFormat.JPEG -> Bitmap.CompressFormat.JPEG
            ImageFormat.PNG -> Bitmap.CompressFormat.PNG
            ImageFormat.WEBP -> if (Build.VERSION.SDK_INT >= 30) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
            }
        }
        target.outputStream().use { out ->
            check(bitmap.compress(compressFormat, quality.coerceIn(1, 100), out)) {
                "Převod do ${format.extension} selhal."
            }
        }
        return target
    }

    const val MEDIA_CONVERT_GUIDE =
        "Obrázky (JPEG/PNG/WebP) převede aplikace sama vestavěným kodekem. " +
            "Video a hudbu bez externích kodeků spolehlivě převést nejde – " +
            "použij desktop ACID FLASH (ffmpeg) nebo přehraj soubor v původním " +
            "formátu; většina telefonů zvládne MP4/H.264 a MP3/AAC přímo."

    /** Uri pro sdílení/otevření souboru jinou aplikací. */
    fun fileUri(context: Context, file: File): Uri =
        androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file,
        )
}
