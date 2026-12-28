package cz.acidflash.app

import cz.acidflash.app.core.usb.RemoteTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RemoteToolsTest {

    @Test
    fun logcatFilterByLevelAndText() {
        val lines = listOf(
            "12-28 10:00:00.000  1  2 D Tag: debug zprava",
            "12-28 10:00:01.000  1  2 E Tag: chyba site",
            "12-28 10:00:02.000  1  2 W Jiny: varovani",
        )
        assertEquals(1, RemoteTools.filterLogcat(lines, "", 'E').size)
        assertEquals(2, RemoteTools.filterLogcat(lines, "", 'W').size)
        assertEquals(1, RemoteTools.filterLogcat(lines, "chyba", 'V').size)
        assertEquals('E', RemoteTools.logLevel(lines[1]))
    }

    @Test
    fun rotationAndChmodValidation() {
        assertTrue(RemoteTools.rotationCommand(1).contains("user_rotation 1"))
        assertTrue(RemoteTools.validChmod("644"))
        assertTrue(RemoteTools.validChmod("4755"))
        assertFalse(RemoteTools.validChmod("999"))
        assertFalse(RemoteTools.validChmod("rwx"))
        assertTrue(RemoteTools.chmodCommand("/sdcard/a.txt", "600", false).contains("chmod 600"))
    }

    @Test
    fun batteryParsing() {
        val rows = RemoteTools.parseBattery(
            """
              AC powered: false
              USB powered: true
              level: 87
              status: 2
              health: 2
              temperature: 253
              voltage: 4123
              technology: Li-ion
            """.trimIndent()
        ).toMap()
        assertEquals("87 %", rows["Úroveň"])
        assertEquals("nabíjí se", rows["Stav"])
        assertEquals("dobrá", rows["Zdraví"])
        assertEquals("25.3 °C", rows["Teplota"])
        assertEquals("4.12 V", rows["Napětí"])
    }

    @Test
    fun packageDetailsParsing() {
        val rows = RemoteTools.parsePackageDetails(
            "versionCode=42 minSdk=26 targetSdk=35\nversionName=1.2.3\n" +
                "firstInstallTime=2026-12-01 10:00:00\ncodePath=/data/app/x"
        ).toMap()
        assertEquals("1.2.3", rows["Verze"])
        assertEquals("42", rows["Kód verze"])
        assertEquals("35", rows["Cílové SDK"])
    }

    @Test
    fun backupInspectAndExtract() {
        val zip = File.createTempFile("zaloha", ".zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("manifest.json"))
            out.write("{}".toByteArray()); out.closeEntry()
            out.putNextEntry(ZipEntry("files/DCIM/foto.jpg"))
            out.write(byteArrayOf(1, 2, 3)); out.closeEntry()
        }
        val entries = RemoteTools.inspectBackup(zip)
        assertEquals(2, entries.size)
        val dir = File(System.getProperty("java.io.tmpdir"), "acid-test-${System.nanoTime()}")
        assertEquals(2, RemoteTools.extractBackup(zip, dir))
        assertTrue(File(dir, "files/DCIM/foto.jpg").exists())
        dir.deleteRecursively(); zip.delete()
    }

    @Test
    fun backupExtractRejectsTraversal() {
        val zip = File.createTempFile("zla", ".zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            out.putNextEntry(ZipEntry("../evil.txt"))
            out.write("x".toByteArray()); out.closeEntry()
        }
        var failed = false
        try {
            RemoteTools.extractBackup(zip, File(System.getProperty("java.io.tmpdir"), "acid-x"))
        } catch (e: IllegalArgumentException) { failed = true }
        assertTrue(failed)
        zip.delete()
    }
}
