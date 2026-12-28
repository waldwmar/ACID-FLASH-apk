package cz.acidflash.app

import cz.acidflash.app.core.Restore
import cz.acidflash.app.core.usb.AdbProtocol
import cz.acidflash.app.core.usb.FastbootClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceTest {

    @Test
    fun adbMessageEncodeDecode() {
        val data = "shell:getprop ro.product.model\u0000".toByteArray()
        val message = AdbProtocol.Message(AdbProtocol.A_OPEN, 7, 0, data)
        val encoded = AdbProtocol.encode(message)
        assertEquals(24 + data.size, encoded.size)
        val (decoded, length) = AdbProtocol.decodeHeader(encoded.copyOf(24))
        assertEquals(AdbProtocol.A_OPEN, decoded.command)
        assertEquals(7, decoded.arg0)
        assertEquals(data.size, length)
        assertEquals(
            AdbProtocol.checksum(data),
            data.sumOf { it.toInt() and 0xFF },
        )
    }

    @Test
    fun adbMagicValidated() {
        val encoded = AdbProtocol.encode(
            AdbProtocol.Message(AdbProtocol.A_CNXN, 1, 2, ByteArray(0))
        )
        encoded[20] = 0 // rozbij magic
        var failed = false
        try {
            AdbProtocol.decodeHeader(encoded.copyOf(24))
        } catch (e: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun vcfParsing() {
        val vcf = """
            BEGIN:VCARD
            VERSION:3.0
            FN:Jan Novák
            TEL:+420123456789
            TEL:+420987654321
            END:VCARD
            BEGIN:VCARD
            VERSION:3.0
            FN:Petr
            TEL:555111222
            END:VCARD
        """.trimIndent()
        val cards = Restore.parseVcf(vcf)
        assertEquals(2, cards.size)
        assertEquals("Jan Novák", cards[0].first)
        assertEquals(listOf("+420123456789", "+420987654321"), cards[0].second)
        assertEquals("Petr", cards[1].first)
    }

    @Test
    fun fastbootOnlySafePartitions() {
        assertTrue("recovery" in FastbootClient.ALLOWED_PARTITIONS)
        assertTrue("boot" in FastbootClient.ALLOWED_PARTITIONS)
        assertTrue("system" !in FastbootClient.ALLOWED_PARTITIONS)
        assertTrue("userdata" !in FastbootClient.ALLOWED_PARTITIONS)
    }
}
