package cz.acidflash.app.core.usb

import cz.acidflash.app.core.ContentTools
import java.io.File

/**
 * Balíček 1 na druhém telefonu přes ADB (servisní stanice):
 * procesy, kontakty, SMS, galerie/hudba/vyzvánění/tapety, přesun na SD,
 * čištění místa. Vše oficiální ADB cestou po autorizaci na cílovém zařízení.
 */
object ContentRemote {

    fun processes(client: AdbClient): List<ContentTools.ProcessInfo> {
        val output = runCatching {
            client.shell("ps -A -o PID,USER,%CPU,%MEM,NAME")
        }.getOrDefault("")
        val parsed = ContentTools.parseProcesses(output)
        if (parsed.isNotEmpty()) return parsed
        // Starší zařízení bez -o: top jednorázově.
        val top = runCatching { client.shell("top -n 1 -b") }.getOrDefault("")
        return top.lineSequence().mapNotNull { line ->
            val parts = line.trim().split(Regex("\\s+"))
            val pid = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
            if (parts.size < 12) return@mapNotNull null
            ContentTools.ProcessInfo(
                pid, parts[1],
                parts.getOrNull(8)?.toDoubleOrNull() ?: 0.0,
                parts.getOrNull(9)?.toDoubleOrNull() ?: 0.0,
                parts.last(),
            )
        }.sortedByDescending { it.cpuPercent }.toList()
    }

    fun killProcess(client: AdbClient, pid: Int, force: Boolean): String =
        client.shell(ContentTools.killProcessCommand(pid, force)).trim()

    /** Kontakty druhého telefonu přes content provider (jen čtení). */
    fun contacts(client: AdbClient): List<ContentTools.ContactEntry> {
        val output = runCatching {
            client.shell(
                "content query --uri content://com.android.contacts/data/phones " +
                    "--projection display_name:data1"
            )
        }.getOrDefault("")
        val byName = linkedMapOf<String, MutableList<String>>()
        for (row in output.split(Regex("(?m)^Row: \\d+ "))) {
            val name = Regex("""display_name=([^,]*?)(?=, \w+=|$)""")
                .find(row.trim())?.groupValues?.get(1)?.trim() ?: continue
            val phone = Regex("""data1=([^,]*?)(?=, \w+=|$)""")
                .find(row.trim())?.groupValues?.get(1)?.trim() ?: continue
            if (name.isBlank() && phone.isBlank()) continue
            byName.getOrPut(name.ifBlank { phone }) { mutableListOf() } += phone
        }
        return byName.map { (name, phones) ->
            ContentTools.ContactEntry(name, phones.distinct())
        }.sortedBy { it.name.lowercase() }
    }

    /** Import vCard do druhého telefonu přes intent (potvrdí uživatel tam). */
    fun importVCard(client: AdbClient, vcf: File): String {
        val remote = "/sdcard/Download/acid-kontakty.vcf"
        client.pushFile(vcf, remote)
        val result = client.shell(
            "am start -a android.intent.action.VIEW -d file://$remote " +
                "-t text/x-vcard"
        )
        return "vCard nahrána do $remote a otevřena na druhém telefonu – " +
            "import tam potvrď. ${result.trim()}"
    }

    fun smsList(client: AdbClient, limit: Int = 200): List<ContentTools.SmsEntry> {
        val output = runCatching {
            client.shell(
                "content query --uri content://sms " +
                    "--projection address:body:date:type --sort \"date DESC\""
            )
        }.getOrDefault("")
        return ContentTools.parseContentQuerySms(output).take(limit)
    }

    /**
     * Odeslání SMS z druhého telefonu: otevře tam SMS aplikaci s předvyplněným
     * číslem a textem (odeslání potvrdí uživatel na cílovém zařízení –
     * tiché odeslání přes shell Android bez role výchozí SMS nedovolí).
     */
    fun composeSms(client: AdbClient, number: String, text: String): String {
        require(number.isNotBlank()) { "Vyplň číslo." }
        val encoded = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")
        val result = client.shell(
            "am start -a android.intent.action.SENDTO -d sms:$number " +
                "--es sms_body \"$encoded\""
        )
        return "SMS aplikace otevřena na druhém telefonu s předvyplněnou zprávou – " +
            "odeslání tam potvrď. ${result.trim()}"
    }

    data class RemoteMedia(val path: String, val size: Long, val kind: ContentTools.MediaKind)

    /** Média druhého telefonu podle druhu (find v typických složkách). */
    fun media(client: AdbClient, kind: ContentTools.MediaKind, limit: Int = 300): List<RemoteMedia> {
        val dirs = when (kind) {
            ContentTools.MediaKind.PHOTO, ContentTools.MediaKind.WALLPAPER ->
                listOf("/sdcard/DCIM", "/sdcard/Pictures")
            ContentTools.MediaKind.VIDEO -> listOf("/sdcard/DCIM", "/sdcard/Movies")
            ContentTools.MediaKind.MUSIC -> listOf("/sdcard/Music", "/sdcard/Download")
            ContentTools.MediaKind.RINGTONE ->
                listOf("/sdcard/Ringtones", "/sdcard/Notifications", "/sdcard/Alarms")
            ContentTools.MediaKind.OTHER -> listOf("/sdcard/Download", "/sdcard/Documents")
        }
        val exts = when (kind) {
            ContentTools.MediaKind.PHOTO, ContentTools.MediaKind.WALLPAPER ->
                listOf("jpg", "jpeg", "png", "webp", "gif", "heic")
            ContentTools.MediaKind.VIDEO -> listOf("mp4", "mkv", "webm", "mov", "3gp")
            ContentTools.MediaKind.MUSIC, ContentTools.MediaKind.RINGTONE ->
                listOf("mp3", "flac", "ogg", "m4a", "wav", "aac", "opus")
            ContentTools.MediaKind.OTHER -> emptyList()
        }
        val nameFilter = if (exts.isEmpty()) "" else
            exts.joinToString(" -o ") { "-iname \"*.$it\"" }.let { "\\( $it \\)" }
        val result = mutableListOf<RemoteMedia>()
        for (dir in dirs) {
            val output = runCatching {
                client.shell("find \"$dir\" -type f $nameFilter 2>/dev/null | head -n $limit")
            }.getOrDefault("")
            for (path in output.lineSequence().map { it.trim() }.filter { it.startsWith("/") }) {
                val size = runCatching {
                    client.shell("stat -c %s \"$path\"").trim().toLongOrNull() ?: 0
                }.getOrDefault(0)
                result += RemoteMedia(path, size, ContentTools.classifyMedia(path))
                if (result.size >= limit) return result
            }
        }
        return result
    }

    fun pullMedia(client: AdbClient, remotePath: String, targetDir: File): File {
        targetDir.mkdirs()
        val target = File(targetDir, remotePath.substringAfterLast('/'))
        client.pullFile(remotePath, target)
        return target
    }

    /** Nastavení vyzvánění druhého telefonu (soubor už musí být v telefonu). */
    fun setRingtone(client: AdbClient, remotePath: String): String {
        require(remotePath.startsWith("/sdcard/")) { "Cesta musí být v /sdcard." }
        val uri = "content://media/external/audio/media/" +
            "by-path" // záložní popis; skutečné nastavení přes settings níže
        val result = client.shell(
            "am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE " +
                "-d file://$remotePath; " +
                "settings put system ringtone \"file://$remotePath\"; echo EXIT:\$?"
        )
        return "Vyzvánění nastaveno na $remotePath (některé ROM vyžadují " +
            "výběr v Nastavení → Zvuk). $uri ${result.trim()}"
    }

    /** Tapeta druhého telefonu: nahraje obrázek a otevře nastavení tapety. */
    fun setWallpaper(client: AdbClient, image: File): String {
        val remote = "/sdcard/Pictures/acid-tapeta-${image.name}"
        client.pushFile(image, remote)
        val result = client.shell(
            "am start -a android.intent.action.ATTACH_DATA -d file://$remote " +
                "-t image/* --es mimeType image/*"
        )
        return "Tapeta nahrána do $remote a otevřena na druhém telefonu – " +
            "nastavení tam potvrď (Android tiché nastavení tapety přes shell " +
            "nedovolí). ${result.trim()}"
    }

    fun movePackage(client: AdbClient, packageName: String, toSd: Boolean): String {
        val result = client.shell(ContentTools.movePackageCommand(packageName, toSd)).trim()
        return if (result.contains("Success")) {
            "Aplikace $packageName přesunuta ${if (toSd) "na SD kartu" else "do interní paměti"}."
        } else {
            "Přesun se nepovedl (novější Androidy přesun na SD často zakazují, " +
                "aplikace to musí podporovat): $result"
        }
    }

    /** Velké soubory druhého telefonu (find + du, omezený výpis). */
    fun largeFiles(client: AdbClient, minMb: Int = 100, limit: Int = 100): List<RemoteMedia> {
        val output = runCatching {
            client.shell(
                "find /sdcard -type f -size +${minMb}M 2>/dev/null | head -n $limit"
            )
        }.getOrDefault("")
        return output.lineSequence().map { it.trim() }.filter { it.startsWith("/") }
            .map { path ->
                val size = runCatching {
                    client.shell("stat -c %s \"$path\"").trim().toLongOrNull() ?: 0
                }.getOrDefault(0)
                RemoteMedia(path, size, ContentTools.classifyMedia(path))
            }.sortedByDescending { it.size }.toList()
    }

    /** Vyčištění cache a odpadu druhého telefonu (jen bezpečné cesty). */
    fun cleanJunk(client: AdbClient): String {
        val before = runCatching { client.shell("df /data | tail -n 1") }.getOrDefault("")
        val result = client.shell(
            "rm -rf /sdcard/.thumbnails/* /sdcard/DCIM/.thumbnails/* " +
                "/sdcard/Android/data/*/cache/* 2>/dev/null; " +
                "pm trim-caches 999999999999; echo EXIT:\$?"
        )
        val after = runCatching { client.shell("df /data | tail -n 1") }.getOrDefault("")
        return "Cache a miniatury vyčištěny. Před: ${before.trim()} · Po: ${after.trim()} ${result.trim()}"
    }

    fun deleteRemoteFile(client: AdbClient, remotePath: String): String {
        require(remotePath.startsWith("/sdcard/") && !remotePath.contains('"')) {
            "Mazat lze jen soubory v /sdcard."
        }
        return client.shell("rm \"$remotePath\"; echo EXIT:\$?").trim()
    }
}
