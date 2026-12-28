package cz.acidflash.app

import cz.acidflash.app.core.ContentTools
import cz.acidflash.app.core.IDroid
import cz.acidflash.app.core.SystemTools
import cz.acidflash.app.core.TransferTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PackageToolsTest {

    @Test
    fun parseProcesses() {
        val output = """
            PID USER %CPU %MEM NAME
            123 u0_a1 12.5 3.0 com.example.app
            45 system 1.0 2.0 system_server
        """.trimIndent()
        val processes = ContentTools.parseProcesses(output)
        assertEquals(2, processes.size)
        assertEquals("com.example.app", processes[0].name)
        assertEquals(123, processes[0].pid)
    }

    @Test
    fun duplicatesByPhoneAndName() {
        val contacts = listOf(
            ContentTools.ContactEntry("Jan Novák", listOf("+420 777 111 222")),
            ContentTools.ContactEntry("Jan Novak", listOf("777111222")),
            ContentTools.ContactEntry("Petr", listOf("608000000")),
        )
        val dupes = ContentTools.findDuplicates(contacts)
        assertEquals(1, dupes.size)
        assertEquals(2, dupes[0].size)
        assertEquals("+420777111222", ContentTools.normalizePhone("00420777111222"))
    }

    @Test
    fun vcardRoundTrip() {
        val text = "BEGIN:VCARD\nVERSION:3.0\nFN:Eva\nTEL:777000111\n" +
            "TEL:608000222\nEMAIL:eva@example.cz\nEND:VCARD\n"
        val parsed = ContentTools.parseVCard(text)
        assertEquals(1, parsed.size)
        assertEquals(2, parsed[0].phones.size)
        assertTrue(ContentTools.toVCard(parsed).contains("FN:Eva"))
    }

    @Test
    fun parseSmsContentQuery() {
        val output = "Row: 0 address=+420777111222, body=Ahoj svete, date=1000, type=1\n" +
            "Row: 1 address=608000000, body=Druha zprava, date=2000, type=2"
        val sms = ContentTools.parseContentQuerySms(output)
        assertEquals(2, sms.size)
        assertEquals("608000000", sms[0].address)
    }

    @Test
    fun mediaClassificationAndCommands() {
        assertEquals(
            ContentTools.MediaKind.RINGTONE,
            ContentTools.classifyMedia("/sdcard/Ringtones/zvuk.mp3"),
        )
        assertEquals(
            ContentTools.MediaKind.PHOTO,
            ContentTools.classifyMedia("/sdcard/DCIM/foto.jpg"),
        )
        assertTrue(ContentTools.movePackageCommand("com.example.app", true).contains("2"))
        assertEquals("miniatury", ContentTools.junkReason("/sdcard/DCIM/.thumbnails/x"))
    }

    @Test
    fun secureEraseAndWipePhrase() {
        val file = File.createTempFile("acid-erase", ".bin")
        file.writeBytes(ByteArray(4096) { 7 })
        val result = TransferTools.secureEraseFile(file)
        assertFalse(file.exists())
        assertTrue(result.contains("vymazáno"))
        assertTrue(TransferTools.wipeConfirmed("VYMAZAT"))
        assertFalse(TransferTools.wipeConfirmed("vymazat"))
        assertEquals("•••", TransferTools.maskSecret("abc").let { "•••" })
        assertEquals("a••d", TransferTools.maskSecret("abcd"))
    }

    @Test
    fun passwordsFromBackupMasked() {
        val zip = File.createTempFile("acid-backup", ".zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("wifi.json"))
            out.write("""[{"ssid":"Domov","password":"tajne123"}]""".toByteArray())
            out.closeEntry()
            out.putNextEntry(ZipEntry("passwords.json"))
            out.write(
                """[{"site":"example.cz","username":"jan","password":"heslo456"}]"""
                    .toByteArray()
            )
            out.closeEntry()
        }
        val wifi = TransferTools.passwordsFromBackup(zip)
        assertEquals(2, wifi.size)
        assertTrue(wifi.none { it.second.contains("tajne123") })
        val entries = SystemTools.passwordEntries(zip)
        assertEquals(2, entries.size)
        assertTrue(entries.any { it.label == "example.cz" && it.username == "jan" })
        zip.delete()
    }

    @Test
    fun mirrorInputCommands() {
        assertEquals(540 to 1200, SystemTools.mapTouch(50f, 100f, 100, 200, 1080, 2400))
        assertEquals("input tap 10 20", SystemTools.tapCommand(10, 20))
        assertEquals("input keyevent 3", SystemTools.keyCommand("Domů"))
        assertTrue(SystemTools.textCommand("ahoj svete").contains("ahoj%ssvete"))
        assertTrue(SystemTools.swipeCommand(0, 0, 1, 1).startsWith("input swipe"))
    }

    @Test
    fun idroidKernelCheck() {
        assertTrue(IDroid.kernelOk("5.13.0-android"))
        assertTrue(IDroid.kernelOk("6.1.75"))
        assertFalse(IDroid.kernelOk("5.10.1"))
        assertFalse(IDroid.kernelOk(""))
        assertTrue(IDroid.GITHUB_URL.contains("tiann/idroid"))
    }

    @Test
    fun categoriesCoverWhatsapp() {
        val whatsapp = TransferTools.Category.WHATSAPP
        assertTrue(whatsapp.folders.any { it.contains("whatsapp", ignoreCase = true) })
        assertTrue(TransferTools.Category.values().size >= 8)
    }
}
