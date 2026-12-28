package cz.acidflash.app.core

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.provider.MediaStore
import cz.acidflash.app.core.usb.AdbClient
import cz.acidflash.app.core.usb.Migration
import java.io.File
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Balíček 2 – přenos a zálohy (vlastní implementace podle vzoru
 * Dr.Fone/MobileGo/HiSuite): přenos telefon–telefon jedním kliknutím,
 * selektivní záloha/obnova po kategoriích, obnova smazaných dat ze záloh
 * a koše, bezpečné vymazání před prodejem, bezdrátová záloha podle plánu.
 */
object TransferTools {

    enum class Category(val title: String, val folders: List<String>) {
        CONTACTS("Kontakty", emptyList()),
        SMS("SMS a hovory", emptyList()),
        PHOTOS("Fotky", listOf("DCIM", "Pictures")),
        VIDEOS("Videa", listOf("Movies")),
        MUSIC("Hudba", listOf("Music")),
        DOCUMENTS("Dokumenty a stažené", listOf("Documents", "Download")),
        WHATSAPP("WhatsApp a chaty", listOf(
            "Android/media/com.whatsapp/WhatsApp",
            "WhatsApp",
            "Android/media/org.telegram.messenger/Telegram",
            "Android/media/org.thoughtcrime.securesms/Signal",
        )),
        APPS("Seznam aplikací", emptyList()),
    }

    /**
     * Přenos jedním kliknutím: druhý telefon → tento telefon.
     * Zálohuje vybrané kategorie do balíčku a rovnou obnoví kontakty
     * a soubory do tohoto telefonu. WhatsApp/chaty se přenášejí jako
     * soubory zálohy (obnova uvnitř WhatsAppu při prvním spuštění).
     */
    fun transferFromOther(
        context: Context,
        client: AdbClient,
        categories: Set<Category>,
        onProgress: (String) -> Unit = {},
    ): String {
        val folders = categories.flatMap { it.folders }.distinct()
        onProgress("Zálohuju druhý telefon (${categories.joinToString { it.title }})…")
        val backup = Migration.backupOtherPhone(context, client, folders, onProgress)
        val notes = mutableListOf("Balíček: ${backup.absolutePath}")
        if (Category.CONTACTS in categories) {
            onProgress("Obnovuju kontakty…")
            val count = runCatching { Restore.restoreContacts(context, backup) }
                .getOrDefault(0)
            notes += if (count > 0) "kontaktů obnoveno: $count"
            else "kontakty: v balíčku nejsou (druhý telefon je přes ADB nevydal, " +
                "použij export vCard v záložce Obsah)"
        }
        onProgress("Obnovuju soubory…")
        val (files, dir) = Restore.restoreFiles(context, backup)
        notes += "souborů obnoveno: $files do ${dir.absolutePath}"
        if (Category.WHATSAPP in categories) {
            notes += "WhatsApp: záloha chatů je v balíčku; pro obnovu ji zkopíruj " +
                "do Android/media/com.whatsapp/WhatsApp/Databases a při prvním " +
                "spuštění WhatsAppu zvol Obnovit. Šifrované zálohy vyžadují " +
                "heslo/klíč z původního telefonu."
        }
        if (Category.SMS in categories) {
            notes += "SMS/hovory: Android zápis bez role výchozí SMS aplikace " +
                "nedovolí, zůstávají v balíčku jako JSON."
        }
        return notes.joinToString("\n")
    }

    /** Přenos opačným směrem: tento telefon → druhý telefon (soubory). */
    fun transferToOther(
        context: Context,
        client: AdbClient,
        categories: Set<Category>,
        onProgress: (String) -> Unit = {},
    ): String {
        val options = Backup.Options(
            contacts = Category.CONTACTS in categories,
            sms = Category.SMS in categories,
            calls = Category.SMS in categories,
            apps = Category.APPS in categories,
            files = categories.any { it.folders.isNotEmpty() },
        )
        onProgress("Vytvářím balíček z tohoto telefonu…")
        val backup = Backup.create(context, options, onProgress)
        onProgress("Nahrávám soubory do druhého telefonu…")
        val count = Migration.pushBackupFiles(client, backup, onProgress)
        return "Přenos hotový: $count souborů nahráno do druhého telefonu. " +
            "Balíček: ${backup.absolutePath}. Kontakty na druhém telefonu " +
            "importuj z vCard v záložce Obsah."
    }

    // ------------------------------------------------ selektivní záloha
    /** Selektivní záloha tohoto telefonu jen vybraných kategorií. */
    fun selectiveBackup(
        context: Context,
        categories: Set<Category>,
        onProgress: (String) -> Unit = {},
    ): File {
        val base = Backup.create(
            context,
            Backup.Options(
                contacts = Category.CONTACTS in categories,
                sms = Category.SMS in categories,
                calls = Category.SMS in categories,
                apps = Category.APPS in categories,
                files = false,
            ),
            onProgress,
        )
        val folders = categories.flatMap { it.folders }.distinct()
        if (folders.isEmpty()) return base
        // Doplní vybrané složky (vč. WhatsAppu) do nového balíčku.
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val dir = File(context.getExternalFilesDir(null), "backups").apply { mkdirs() }
        val target = File(dir, "acid-selective-$stamp.zip")
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            ZipFile(base).use { source ->
                for (entry in source.entries()) {
                    zip.putNextEntry(ZipEntry(entry.name))
                    if (!entry.isDirectory) {
                        source.getInputStream(entry).use { it.copyTo(zip) }
                    }
                    zip.closeEntry()
                }
            }
            for (folder in folders) {
                val root = File("/sdcard/$folder")
                if (!root.exists()) continue
                onProgress("Složka $folder…")
                root.walkTopDown().filter { it.isFile }.take(5000).forEach { file ->
                    val rel = "files/$folder/" + file.relativeTo(root).path
                    runCatching {
                        zip.putNextEntry(ZipEntry(rel))
                        file.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
        }
        onProgress("Hotovo: ${target.name} (${ContentTools.formatSize(target.length())})")
        return target
    }

    /** Selektivní obnova: jen vybrané kategorie z balíčku. */
    fun selectiveRestore(
        context: Context,
        backup: File,
        categories: Set<Category>,
    ): String {
        val notes = mutableListOf<String>()
        if (Category.CONTACTS in categories) {
            val count = runCatching { Restore.restoreContacts(context, backup) }
                .getOrDefault(0)
            notes += "kontakty: $count"
        }
        val fileCategories = categories.filter { it.folders.isNotEmpty() }
        if (fileCategories.isNotEmpty()) {
            val (count, dir) = Restore.restoreFiles(context, backup)
            notes += "soubory (${fileCategories.joinToString { it.title }}): " +
                "$count do ${dir.absolutePath}"
        }
        if (Category.SMS in categories) {
            notes += "SMS/hovory zůstávají v balíčku jako JSON (Android zápis " +
                "bez role výchozí SMS nedovolí)."
        }
        if (Category.APPS in categories) {
            notes += "seznam aplikací je v balíčku (apps.json), instalace " +
                "jednotlivě přes záložku Aplikace / desktop."
        }
        return "Selektivní obnova hotová – " + notes.joinToString("; ")
    }

    // ---------------------------------------------- obnova smazaných dat
    data class DeletedItem(val name: String, val path: String, val size: Long, val source: String)

    /**
     * Sken smazaných dat: koš médií (MediaStore IS_TRASHED, Android 11+),
     * soubory .trashed-* a složky košů v úložišti. Nic se nemaže.
     */
    fun scanDeleted(context: Context, limit: Int = 300): List<DeletedItem> {
        val result = mutableListOf<DeletedItem>()
        if (Build.VERSION.SDK_INT >= 30) {
            val uri = MediaStore.Files.getContentUri("external")
            runCatching {
                context.contentResolver.query(
                    uri,
                    arrayOf(
                        MediaStore.MediaColumns.DISPLAY_NAME,
                        MediaStore.MediaColumns.DATA,
                        MediaStore.MediaColumns.SIZE,
                    ),
                    "${MediaStore.MediaColumns.IS_TRASHED}=1",
                    null, null,
                )?.use { cursor ->
                    while (cursor.moveToNext() && result.size < limit) {
                        result += DeletedItem(
                            cursor.getString(0) ?: "?",
                            cursor.getString(1) ?: "",
                            cursor.getLong(2),
                            "koš médií",
                        )
                    }
                }
            }
        }
        for (rootName in listOf("DCIM", "Pictures", "Download", "Movies", "Music")) {
            val root = File("/sdcard/$rootName")
            if (!root.exists()) continue
            runCatching {
                root.walkTopDown().maxDepth(4).filter { it.isFile }
                    .filter {
                        it.name.startsWith(".trashed") ||
                            it.absolutePath.contains("/.Trash", ignoreCase = true) ||
                            it.absolutePath.contains("/.recycle", ignoreCase = true)
                    }
                    .take(limit)
                    .forEach {
                        result += DeletedItem(it.name, it.absolutePath, it.length(), "koš v úložišti")
                    }
            }
        }
        return result.distinctBy { it.path }.take(limit)
    }

    /** Obnova položky z koše: zkopíruje ji do ACID-FLASH/obnovene. */
    fun recoverDeleted(context: Context, item: DeletedItem): String {
        val source = File(item.path)
        require(source.exists()) {
            "Soubor už v koši není – Android ho mezitím definitivně smazal."
        }
        val dir = File("/sdcard/ACID-FLASH/obnovene").apply { mkdirs() }
        val cleanName = item.name.removePrefix(".trashed-")
            .replace(Regex("^\\d+-"), "")
        val target = File(dir, cleanName.ifBlank { source.name })
        source.copyTo(target, overwrite = true)
        return "Obnoveno: ${target.absolutePath} (${ContentTools.formatSize(target.length())})"
    }

    /** Smazaná data ze zálohy: položky balíčku, které v telefonu chybí. */
    fun deletedFromBackup(backup: File): List<DeletedItem> {
        val result = mutableListOf<DeletedItem>()
        ZipFile(backup).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory || !entry.name.startsWith("files/")) continue
                val relative = entry.name.removePrefix("files/")
                val current = File("/sdcard/$relative")
                if (!current.exists()) {
                    result += DeletedItem(
                        relative.substringAfterLast('/'), entry.name,
                        entry.size, "záloha ${backup.name}",
                    )
                }
            }
        }
        return result
    }

    fun recoverFromBackup(context: Context, backup: File, item: DeletedItem): String {
        val dir = File("/sdcard/ACID-FLASH/obnovene").apply { mkdirs() }
        val target = File(dir, item.name)
        ZipFile(backup).use { zip ->
            val entry = zip.getEntry(item.path)
                ?: throw IllegalArgumentException("Položka v záloze není: ${item.path}")
            zip.getInputStream(entry).use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
        }
        return "Obnoveno ze zálohy: ${target.absolutePath}"
    }

    // ------------------------------------------- bezpečné vymazání dat
    const val WIPE_PHRASE = "VYMAZAT"

    fun wipeConfirmed(typed: String): Boolean = typed.trim() == WIPE_PHRASE

    /** Přepíše soubor náhodnými daty a smaže (bezpečné vymazání). */
    fun secureEraseFile(file: File, passes: Int = 1): String {
        require(file.isFile) { "Soubor neexistuje: ${file.absolutePath}" }
        val random = SecureRandom()
        val length = file.length()
        repeat(passes.coerceIn(1, 3)) {
            file.outputStream().use { out ->
                val buffer = ByteArray(65536)
                var remaining = length
                while (remaining > 0) {
                    random.nextBytes(buffer)
                    val chunk = minOf(buffer.size.toLong(), remaining).toInt()
                    out.write(buffer, 0, chunk)
                    remaining -= chunk
                }
                out.flush()
            }
        }
        val name = file.name
        check(file.delete()) { "Soubor nejde smazat: $name" }
        return "Bezpečně vymazáno: $name (${ContentTools.formatSize(length)}, $passes průchodů)"
    }

    fun secureEraseFolder(folder: File): String {
        require(folder.isDirectory) { "Složka neexistuje: ${folder.absolutePath}" }
        var count = 0
        var bytes = 0L
        folder.walkBottomUp().forEach { file ->
            if (file.isFile) {
                bytes += file.length()
                runCatching { secureEraseFile(file) }.onSuccess { count++ }
            } else {
                file.delete()
            }
        }
        return "Bezpečně vymazáno $count souborů (${ContentTools.formatSize(bytes)}) " +
            "ze složky ${folder.name}."
    }

    /**
     * Příprava telefonu na prodej: návod + příkazy. Samotný factory reset
     * musí potvrdit uživatel na zařízení (ochrana proti omylu i krádeži).
     */
    fun saleWipeGuide(): String =
        "1. Zálohuj telefon (záložka Záloha) a ověř balíček.\n" +
            "2. Odhlas účty (Google, Samsung/Xiaomi…) a vypni Najít zařízení – " +
            "jinak po resetu naskočí zámek účtu (FRP).\n" +
            "3. Bezpečně vymaž citlivé soubory tlačítkem výše.\n" +
            "4. Factory reset: Nastavení → Systém → Resetovat → Vymazat všechna " +
            "data, nebo v recovery Wipe data/factory reset.\n" +
            "5. Po resetu telefon nenastavuj, jen zkontroluj, že naběhne do " +
            "úvodního průvodce bez požadavku na původní účet."

    /** Vzdálené vymazání druhého telefonu (recovery wipe, s potvrzením). */
    fun wipeOtherPhoneCommand(): String =
        "recovery --wipe_data; echo EXIT:\$?"

    // -------------------------------------- bezdrátová záloha podle plánu
    fun onWifi(context: Context): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
            ?: return false
        val network = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(network) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    /** Shrnutí plánu bezdrátové zálohy pro UI. */
    fun wirelessPlanSummary(schedule: BackupSchedule): String =
        if (!schedule.enabled) {
            "Plánovaná záloha je vypnutá. Zapni ji v sekci Expert → Plánování."
        } else {
            "Plánovaná záloha ${"%02d:%02d".format(schedule.hour, schedule.minute)}" +
                (if (schedule.wifiOnly) ", jen na Wi-Fi" else "") +
                ", cíl: ${schedule.target.title}."
        }

    /** Hesla ze zálohy (wifi.json / passwords) – jen přehled, maskovaně. */
    fun passwordsFromBackup(backup: File): List<Pair<String, String>> {
        val result = mutableListOf<Pair<String, String>>()
        ZipFile(backup).use { zip ->
            for (name in listOf("wifi.json", "passwords.json", "hesla.json")) {
                val entry = zip.getEntry(name) ?: continue
                val text = zip.getInputStream(entry).bufferedReader().readText()
                parseJsonObjects(text).forEachIndexed { i, obj ->
                    val label = (obj["ssid"] ?: "").ifBlank { obj["name"] ?: "" }
                        .ifBlank { obj["site"] ?: "" }
                        .ifBlank { "položka ${i + 1}" }
                    val secret = (obj["password"] ?: "").ifBlank { obj["heslo"] ?: "" }
                    result += label to maskSecret(secret)
                }
            }
        }
        return result
    }


    /** Jednoduchý parser pole JSON objektů (řetězcové hodnoty). */
    fun parseJsonObjects(text: String): List<Map<String, String>> {
        val result = mutableListOf<Map<String, String>>()
        for (obj in Regex("\\{[^{}]*\\}").findAll(text)) {
            val map = mutableMapOf<String, String>()
            for (pair in Regex("\"([^\"]+)\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").findAll(obj.value)) {
                map[pair.groupValues[1]] = pair.groupValues[2]
                    .replace("\\\"", "\"").replace("\\\\", "\\")
            }
            if (map.isNotEmpty()) result += map
        }
        return result
    }

    fun maskSecret(secret: String): String = when {
        secret.isEmpty() -> "(bez hesla)"
        secret.length <= 2 -> "••"
        else -> secret.first() + "•".repeat(secret.length - 2) + secret.last()
    }
}
