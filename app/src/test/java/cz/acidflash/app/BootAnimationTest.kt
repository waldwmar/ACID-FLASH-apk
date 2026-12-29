package cz.acidflash.app

import cz.acidflash.app.core.BootAnimation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Čistá JVM logika boot animací – bez Android frameworku a Bitmap. */
class BootAnimationTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun profile(
        width: Int = 1080,
        height: Int = 2400,
        ramGb: Double = 8.0,
        soc: String = "Snapdragon 7 Gen 1",
        brand: String = "Xiaomi",
        manufacturer: String = "Xiaomi",
        model: String = "Test",
        existingFormat: String = "zip",
    ) = BootAnimation.Profile(
        width, height, ramGb, soc, manufacturer, brand, model,
        "/product/media/bootanimation.zip", existingFormat, "Magisk",
    )

    private fun entry(id: String, size: Long = 1_000_000) = BootAnimation.Entry(
        id, id, "popis", "boot_previews/${id}_preview.gif",
        "boot_animations/$id.zip", size, "abc", 15, 45,
    )

    /** Minimální PNG hlavička (podpis + IHDR s rozměry), stačí validaci. */
    private fun pngHeader(width: Int, height: Int): ByteArray {
        val bytes = ByteArray(33)
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        signature.copyInto(bytes, 0)
        bytes[11] = 13 // délka IHDR
        "IHDR".toByteArray().copyInto(bytes, 12)
        fun putInt(offset: Int, value: Int) {
            bytes[offset] = (value ushr 24).toByte()
            bytes[offset + 1] = (value ushr 16).toByte()
            bytes[offset + 2] = (value ushr 8).toByte()
            bytes[offset + 3] = value.toByte()
        }
        putInt(16, width)
        putInt(20, height)
        bytes[24] = 8 // bit depth
        bytes[25] = 2 // color type RGB
        return bytes
    }

    private fun writeBootZip(
        file: File,
        stored: Boolean = true,
        width: Int = 720,
        height: Int = 720,
        fps: Int = 30,
        desc: String? = "$width $height $fps\nc 1 0 part0 #000000\np 0 0 part1\n",
        frameWidth: Int = width,
        frameHeight: Int = height,
    ): File {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                val entry = ZipEntry(name)
                if (stored) {
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.compressedSize = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
            if (desc != null) add("desc.txt", desc.toByteArray())
            repeat(3) { add("part0/%05d.png".format(it), pngHeader(frameWidth, frameHeight)) }
            repeat(2) { add("part1/%05d.png".format(it), pngHeader(frameWidth, frameHeight)) }
        }
        return file
    }

    // --- idealParams ---------------------------------------------------- //

    @Test
    fun idealParamsMidTemplate() {
        val params = BootAnimation.idealParams(profile())
        assertEquals("mid", params.performanceClass)
        assertEquals(30, params.fps)
        // min(1080 * 0.62, 640) = 640
        assertEquals(640, params.canvasWidth)
        assertEquals(640, params.canvasHeight)
        assertEquals(60, params.introFrames)
        assertEquals(60, params.loopFrames)
        assertEquals(3L * 1024 * 1024, params.targetSizeBytes)
    }

    @Test
    fun idealParamsLowAndHigh() {
        val low = BootAnimation.idealParams(
            profile(width = 720, height = 1600, ramGb = 3.0, soc = "Helio G35"),
        )
        assertEquals("low", low.performanceClass)
        assertEquals(24, low.fps)
        // min(720 * 0.62, 480) = 446.4 -> sudé 446
        assertEquals(446, low.canvasWidth)
        assertEquals(48, low.introFrames)

        val high = BootAnimation.idealParams(
            profile(width = 1440, height = 3200, ramGb = 16.0, soc = "Snapdragon 8 Gen 3"),
        )
        assertEquals("high", high.performanceClass)
        assertEquals(30, high.fps)
        assertEquals(720, high.canvasWidth)
        assertEquals(4L * 1024 * 1024, high.targetSizeBytes)
    }

    @Test
    fun idealParamsMediaCapsWidth() {
        val mid = BootAnimation.idealParams(profile(), media = true)
        assertEquals(1080, mid.canvasWidth)
        assertEquals(2400, mid.canvasHeight)
        assertEquals(10L * 1024 * 1024, mid.targetSizeBytes)

        val low = BootAnimation.idealParams(
            profile(width = 1080, height = 2400, ramGb = 3.0, soc = "Unisoc T606"),
            media = true,
        )
        assertEquals("low", low.performanceClass)
        assertEquals(720, low.canvasWidth)
        assertEquals(1600, low.canvasHeight)

        val high = BootAnimation.idealParams(
            profile(width = 1440, height = 3200, ramGb = 12.0, soc = "SM8650"),
            media = true,
        )
        assertEquals(1440, high.canvasWidth)
        assertEquals(3200, high.canvasHeight)
    }

    // --- validate ------------------------------------------------------- //

    @Test
    fun validateAcceptsStoredZip() {
        val file = writeBootZip(tmp.newFile("bootanimation.zip"))
        val result = BootAnimation.validate(file)
        assertTrue(result.errors.toString(), result.valid)
        assertEquals(720, result.width)
        assertEquals(720, result.height)
        assertEquals(30, result.fps)
    }

    @Test
    fun validateRejectsCompressedMissingDescAndBadSize() {
        val compressed = writeBootZip(tmp.newFile("c.zip"), stored = false)
        val compressedResult = BootAnimation.validate(compressed)
        assertFalse(compressedResult.valid)
        assertTrue(compressedResult.errors.any { "STORED" in it })

        val noDesc = writeBootZip(tmp.newFile("d.zip"), desc = null)
        val noDescResult = BootAnimation.validate(noDesc)
        assertFalse(noDescResult.valid)
        assertTrue(noDescResult.errors.any { "desc.txt" in it })

        val badSize = writeBootZip(
            tmp.newFile("s.zip"), frameWidth = 480, frameHeight = 480,
        )
        val badSizeResult = BootAnimation.validate(badSize)
        assertFalse(badSizeResult.valid)
        assertTrue(badSizeResult.errors.any { "480" in it })

        val missing = BootAnimation.validate(File(tmp.root, "neni.zip"))
        assertFalse(missing.valid)
    }

    // --- Magisk modul a .mtz -------------------------------------------- //

    @Test
    fun magiskModuleContentsAndMapping() {
        val boot = writeBootZip(tmp.newFile("bootanimation.zip"))
        val module = File(tmp.root, "module.zip")
        BootAnimation.buildMagiskModule(
            boot, "/product/media/bootanimation.zip", module,
        )
        ZipFile(module).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertTrue("module.prop" in names)
            assertTrue("customize.sh" in names)
            assertTrue("META-INF/com/google/android/update-binary" in names)
            assertTrue("META-INF/com/google/android/updater-script" in names)
            assertTrue("system/product/media/bootanimation.zip" in names)
            val prop = zip.getInputStream(zip.getEntry("module.prop"))
                .readBytes().decodeToString()
            assertTrue(prop.contains("id=acid_flash_bootanim"))
        }

        val oem = File(tmp.root, "oem.zip")
        BootAnimation.buildMagiskModule(boot, "/oem/media/bootanimation.zip", oem)
        ZipFile(oem).use { zip ->
            assertTrue(
                zip.entries().toList().any {
                    it.name == "system/oem/media/bootanimation.zip"
                },
            )
        }

        try {
            BootAnimation.buildMagiskModule(
                boot, "/my_product/media/bootanimation.zip",
                File(tmp.root, "bad.zip"),
            )
            fail("Nemapovatelná cesta měla vyhodit výjimku.")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("nelze namapovat"))
        }
    }

    @Test
    fun xiaomiMtzContents() {
        val boot = writeBootZip(tmp.newFile("bootanimation.zip"))
        val mtz = File(tmp.root, "theme.mtz")
        BootAnimation.buildXiaomiMtz(boot, mtz, title = "Moje <animace>")
        ZipFile(mtz).use { zip ->
            val names = zip.entries().toList().map { it.name }
            assertEquals(listOf("description.xml", "bootanimation.zip"), names)
            val description = zip.getInputStream(zip.getEntry("description.xml"))
                .readBytes().decodeToString()
            assertTrue(description.contains("Moje &lt;animace&gt;"))
            assertTrue(description.contains("<author>ACID FLASH</author>"))
        }
    }

    @Test
    fun exportSamsungFramesWritesSequencesAndReadme() {
        val boot = writeBootZip(tmp.newFile("bootanimation.zip"))
        val outDir = File(tmp.root, "qmg")
        val files = BootAnimation.exportSamsungFrames(boot, outDir)
        assertEquals(3, File(outDir, "bootsamsung").listFiles()!!.size)
        assertEquals(2, File(outDir, "bootsamsungloop").listFiles()!!.size)
        assertTrue(File(outDir, "README-QMG.txt").isFile)
        assertEquals("README-QMG.txt", files.last().name)
        assertTrue(BootAnimation.SAMSUNG_QMG_GUIDE.contains("Theme Designer"))
    }

    // --- suggest -------------------------------------------------------- //

    @Test
    fun suggestByPerformanceAndBrand() {
        val gallery = listOf(
            entry("acid_flash_logo"), entry("minimal_dot", 100_000),
            entry("gradient_wave"), entry("matrix_rain", 2_000_000),
            entry("pulse_circle"),
        )
        assertNull(BootAnimation.suggest(profile(), emptyList()))

        val low = BootAnimation.suggest(
            profile(ramGb = 3.0, soc = "Helio G35", brand = "Tecno",
                manufacturer = "Tecno"),
            gallery,
        )
        assertEquals("minimal_dot", low!!.entry.id)
        assertEquals(24, low.params.fps)
        assertTrue(low.reason.isNotBlank())

        val xiaomi = BootAnimation.suggest(profile(), gallery)
        assertEquals("gradient_wave", xiaomi!!.entry.id)
        assertTrue(xiaomi.reason.contains(".mtz"))

        val high = BootAnimation.suggest(
            profile(ramGb = 16.0, soc = "Snapdragon 8 Gen 3",
                brand = "OnePlus", manufacturer = "OnePlus"),
            gallery,
        )
        assertEquals("matrix_rain", high!!.entry.id)
    }
}
