package cz.acidflash.app.core

import android.content.ContentProviderOperation
import android.content.Context
import android.provider.ContactsContract
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Obnova zálohovacího balíčku ACID FLASH v telefonu (z PC nebo z jiného telefonu).
 * Kontakty se importují do adresáře, soubory se rozbalí do ACID-FLASH/obnova.
 * SMS/hovory Android bez role výchozí SMS aplikace zapsat nedovolí –
 * zůstanou v balíčku jako JSON k ručnímu použití, poctivě to hlásíme.
 */
object Restore {

    data class Summary(
        val model: String,
        val created: String,
        val entries: List<String>,
        val contacts: Int,
        val sms: Int,
        val calls: Int,
        val apps: Int,
        val files: Int,
    )

    fun inspect(file: File): Summary {
        ZipFile(file).use { zip ->
            val manifestEntry = zip.getEntry("manifest.json")
                ?: throw IllegalArgumentException("Balíček nemá manifest.json – není to záloha ACID FLASH.")
            val manifest = JSONObject(
                zip.getInputStream(manifestEntry).bufferedReader().readText()
            )
            require(manifest.optString("format") == "acid-flash-backup") {
                "Neznámý formát balíčku."
            }
            fun countJsonArray(name: String): Int {
                val entry = zip.getEntry(name) ?: return 0
                val text = zip.getInputStream(entry).bufferedReader().readText()
                return runCatching { org.json.JSONArray(text).length() }.getOrDefault(0)
            }
            val names = zip.entries().toList().map { it.name }
            val contactsText = zip.getEntry("contacts.vcf")?.let {
                zip.getInputStream(it).bufferedReader().readText()
            } ?: ""
            return Summary(
                model = manifest.optString("model", "?"),
                created = manifest.optString("created", "?"),
                entries = names,
                contacts = contactsText.split("BEGIN:VCARD").size - 1,
                sms = countJsonArray("sms.json"),
                calls = countJsonArray("calls.json"),
                apps = countJsonArray("apps.json"),
                files = names.count { it.startsWith("files/") && !it.endsWith("/") },
            )
        }
    }

    /** Import kontaktů z vCard v balíčku. Potřebuje oprávnění WRITE_CONTACTS. */
    fun restoreContacts(context: Context, file: File): Int {
        val vcf = ZipFile(file).use { zip ->
            val entry = zip.getEntry("contacts.vcf") ?: return 0
            zip.getInputStream(entry).bufferedReader().readText()
        }
        val cards = parseVcf(vcf)
        var imported = 0
        for ((name, numbers) in cards) {
            if (name.isBlank() && numbers.isEmpty()) continue
            val ops = ArrayList<ContentProviderOperation>()
            ops += ContentProviderOperation
                .newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build()
            if (name.isNotBlank()) {
                ops += ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                    )
                    .withValue(
                        ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, name
                    )
                    .build()
            }
            for (number in numbers) {
                ops += ContentProviderOperation
                    .newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, number)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
                    )
                    .build()
            }
            runCatching {
                context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                imported++
            }
        }
        return imported
    }

    /** Rozbalí soubory ze zálohy do ACID-FLASH/obnova na úložišti. */
    fun restoreFiles(context: Context, file: File): Pair<Int, File> {
        val candidates = listOf(
            File("/sdcard/ACID-FLASH/obnova"),
            File(context.getExternalFilesDir(null), "obnova"),
        )
        val targetDir = candidates.firstOrNull { runCatching { it.mkdirs(); it.canWrite() }.getOrDefault(false) }
            ?: candidates.last().apply { mkdirs() }
        var count = 0
        ZipFile(file).use { zip ->
            for (entry in zip.entries()) {
                if (!entry.name.startsWith("files/") || entry.isDirectory) continue
                val relative = entry.name.removePrefix("files/")
                // Ochrana před path traversal v cizím balíčku.
                if (relative.contains("..")) continue
                val target = File(targetDir, relative)
                target.parentFile?.mkdirs()
                zip.getInputStream(entry).use { input ->
                    target.outputStream().use { input.copyTo(it) }
                }
                count++
            }
        }
        return count to targetDir
    }

    /** Jednoduchý parser vCard 3.0 (FN + TEL), jaký zapisuje naše záloha. */
    fun parseVcf(text: String): List<Pair<String, List<String>>> {
        val result = mutableListOf<Pair<String, List<String>>>()
        var name = ""
        var numbers = mutableListOf<String>()
        var inCard = false
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            when {
                line == "BEGIN:VCARD" -> {
                    inCard = true
                    name = ""
                    numbers = mutableListOf()
                }
                line == "END:VCARD" && inCard -> {
                    result += name to numbers.toList()
                    inCard = false
                }
                inCard && line.startsWith("FN:") -> name = line.removePrefix("FN:")
                inCard && line.startsWith("FN;") ->
                    name = line.substringAfter(':', "")
                inCard && (line.startsWith("TEL:") || line.startsWith("TEL;")) ->
                    numbers += line.substringAfter(':', "")
            }
        }
        return result
    }
}
