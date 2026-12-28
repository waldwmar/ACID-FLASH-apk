package cz.acidflash.app

import cz.acidflash.app.core.PairedPc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTest {
    @Test
    fun parsesQrCode() {
        val pc = PairedPc.parseQr(
            "acidflash://pair?host=192.168.1.10&port=8766&token=abc123&name=Muj%20PC"
        )
        assertEquals("192.168.1.10", pc?.host)
        assertEquals(8766, pc?.port)
        assertEquals("abc123", pc?.token)
        assertEquals("Muj PC", pc?.name)
    }

    @Test
    fun rejectsForeignCode() {
        assertNull(PairedPc.parseQr("https://example.com"))
        assertNull(PairedPc.parseQr("acidflash://pair?host=1.2.3.4"))
    }
}
