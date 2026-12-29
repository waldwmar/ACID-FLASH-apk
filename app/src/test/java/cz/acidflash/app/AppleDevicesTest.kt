package cz.acidflash.app

import cz.acidflash.app.core.AppleDatabase
import cz.acidflash.app.core.AppleFamily
import cz.acidflash.app.core.AppleUsb
import cz.acidflash.app.core.AppleUsbMode
import cz.acidflash.app.core.Lockdown
import cz.acidflash.app.core.PairRecord
import cz.acidflash.app.core.Plist
import cz.acidflash.app.core.UsbmuxFraming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleDevicesTest {

    @Test
    fun `databaze obsahuje vsechny generace iPhone a iPad`() {
        assertTrue(AppleDatabase.models.size >= 90)
        assertTrue(AppleDatabase.models.any { it.family == AppleFamily.IPHONE })
        assertTrue(AppleDatabase.models.any { it.family == AppleFamily.IPAD })
        assertEquals("iPhone (1. generace)", AppleDatabase.models.first().name)
        assertNotNull(AppleDatabase.byIdentifier("iPhone15,2"))
        assertEquals("iPhone 14 Pro", AppleDatabase.byIdentifier("iPhone15,2")?.name)
        assertNotNull(AppleDatabase.byIdentifier("iPad16,3"))
        assertTrue(AppleDatabase.search("A17 Pro").isNotEmpty())
        assertTrue(AppleDatabase.search("2024").all { it.year == 2024 })
        // unikátní názvy
        assertEquals(
            AppleDatabase.models.size,
            AppleDatabase.models.map { it.name }.toSet().size,
        )
    }

    @Test
    fun `usb pid urcuje rezim`() {
        assertEquals(0x05AC, AppleUsb.VENDOR_ID)
        assertEquals(AppleUsbMode.DFU, AppleUsb.modeOf(0x1227))
        assertEquals(AppleUsbMode.RECOVERY, AppleUsb.modeOf(0x1281))
        assertEquals(AppleUsbMode.NORMAL, AppleUsb.modeOf(0x12A8))
        assertEquals(AppleUsbMode.NORMAL, AppleUsb.modeOf(0x1297))
        assertEquals(AppleUsbMode.UNKNOWN, AppleUsb.modeOf(0x9999))
    }

    @Test
    fun `plist roundtrip`() {
        val dict = mapOf<String, Any?>(
            "Request" to "GetValue",
            "Key" to "ProductType",
            "Count" to 3,
            "Flag" to true,
            "Nested" to mapOf("A" to "b & c"),
            "List" to listOf("x", "y"),
            "Data" to byteArrayOf(1, 2, 3),
        )
        val parsed = Plist.parseDict(Plist.toXml(dict))
        assertEquals("GetValue", parsed["Request"])
        assertEquals(3L, parsed["Count"])
        assertEquals(true, parsed["Flag"])
        assertEquals("b & c", (parsed["Nested"] as Map<*, *>)["A"])
        assertEquals(listOf("x", "y"), parsed["List"])
        assertTrue((parsed["Data"] as ByteArray).contentEquals(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `plist parsuje odpoved lockdownd`() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <plist version="1.0"><dict>
            <key>Request</key><string>GetValue</string>
            <key>Value</key><dict>
            <key>ProductType</key><string>iPhone15,2</string>
            <key>ProductVersion</key><string>17.4</string>
            </dict></dict></plist>
        """.trimIndent()
        val parsed = Plist.parseDict(xml)
        val text = Lockdown.describeInfo(parsed)
        assertTrue(text.contains("iPhone 14 Pro"))
        assertTrue(text.contains("17.4"))
    }

    @Test
    fun `usbmux ramcovani`() {
        val packet = UsbmuxFraming.connectPacket(UsbmuxFraming.LOCKDOWN_PORT, tag = 7)
        val header = UsbmuxFraming.decodeHeader(packet)
        assertNotNull(header)
        assertEquals(20, header!!.length)
        assertEquals(UsbmuxFraming.MSG_CONNECT, header.type)
        assertEquals(7, header.tag)
        // port big-endian v payloadu
        assertEquals(62078, ((packet[16].toInt() and 0xFF) shl 8) or (packet[17].toInt() and 0xFF))
        assertNull(UsbmuxFraming.decodeHeader(ByteArray(4)))
    }

    @Test
    fun `lockdown ramec a dotazy`() {
        val frame = UsbmuxFraming.lockdownFrame(Lockdown.queryType())
        val length = UsbmuxFraming.lockdownLength(frame.copyOfRange(0, 4))
        assertEquals(frame.size - 4, length)
        val parsed = Plist.parseDict(String(frame.copyOfRange(4, frame.size), Charsets.UTF_8))
        assertEquals("QueryType", parsed["Request"])
        assertEquals("GetValue", Lockdown.getValue()["Request"])
        assertEquals("ProductType", Lockdown.getValue(key = "ProductType")["Key"])
    }

    @Test
    fun `pair record se serializuje do plist`() {
        val record = PairRecord(
            hostId = "HOST-ID", systemBuid = "BUID",
            hostCertificate = byteArrayOf(1), rootCertificate = byteArrayOf(2),
        )
        val request = Lockdown.pair(record)
        assertEquals("Pair", request["Request"])
        val parsed = Plist.parseDict(Plist.toXml(request))
        val inner = parsed["PairRecord"] as Map<*, *>
        assertEquals("HOST-ID", inner["HostID"])
        assertTrue((inner["HostCertificate"] as ByteArray).contentEquals(byteArrayOf(1)))
    }
}
