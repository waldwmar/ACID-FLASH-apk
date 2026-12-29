package cz.acidflash.app

import cz.acidflash.app.core.AdbUsbGuide
import cz.acidflash.app.core.BatterySnapshot
import cz.acidflash.app.core.MirrorStatus
import cz.acidflash.app.core.OperationProgress
import cz.acidflash.app.core.PairedPc
import cz.acidflash.app.core.PcAddress
import cz.acidflash.app.core.PcCommandPolicy
import cz.acidflash.app.core.PcControlCommand
import cz.acidflash.app.core.PcEndpoint
import cz.acidflash.app.core.PcFlatJson
import cz.acidflash.app.core.PcIncomingCommand
import cz.acidflash.app.core.PcMessage
import cz.acidflash.app.core.PcPayloads
import cz.acidflash.app.core.PcQrPayload
import cz.acidflash.app.core.PcRemoteGuides
import cz.acidflash.app.core.PcTransport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PcConnectionTest {

    @Test
    fun qrPayloadRoundTripWifi() {
        val endpoint = PcEndpoint(
            name = "Můj PC", host = "192.168.1.10", port = 8766,
            token = "tajny-token-123", transport = PcTransport.WIFI_LAN,
        )
        val parsed = PcQrPayload.parse(PcQrPayload.generate(endpoint))
        assertEquals(endpoint, parsed)
        // Zpětná kompatibilita: starý parser payload taky přečte.
        val legacy = PairedPc.parseQr(PcQrPayload.generate(endpoint))
        assertEquals("192.168.1.10", legacy?.host)
        assertEquals("tajny-token-123", legacy?.token)
    }

    @Test
    fun qrPayloadParsesLegacyAndBluetoothAndHttps() {
        val legacy = PcQrPayload.parse(
            "acidflash://pair?host=192.168.1.10&port=8766&token=abc12345&name=PC",
        )
        assertEquals(PcTransport.WIFI_LAN, legacy?.transport)
        assertFalse(legacy!!.useHttps)

        val bt = PcQrPayload.parse(
            "acidflash://pair?transport=bluetooth&mac=aa:bb:cc:dd:ee:ff&token=abc12345",
        )
        assertEquals(PcTransport.BLUETOOTH, bt?.transport)
        assertEquals("AA:BB:CC:DD:EE:FF", bt?.host)

        val remote = PcEndpoint(
            name = "PC", host = "mujpc.example.cz", port = 443, token = "abc12345",
            transport = PcTransport.INTERNET, useHttps = true, pathPrefix = "/acid",
        )
        assertEquals(remote, PcQrPayload.parse(PcQrPayload.generate(remote)))
        assertEquals("https://mujpc.example.cz:443/acid", remote.baseUrl)
    }

    @Test
    fun qrPayloadRejectsForeignOrIncomplete() {
        assertNull(PcQrPayload.parse("https://example.com"))
        assertNull(PcQrPayload.parse("acidflash://pair?host=192.168.1.1"))
        assertNull(PcQrPayload.parse("acidflash://pair?host=999.1.1.1&token=abc12345"))
        assertNull(PcQrPayload.parse("acidflash://pair?transport=bluetooth&mac=xyz&token=abc12345"))
    }

    @Test
    fun addressParsingAndPrivateRanges() {
        assertTrue(PcAddress.isLocalOrVpnHost("192.168.1.10"))
        assertTrue(PcAddress.isLocalOrVpnHost("10.8.0.2"))
        assertTrue(PcAddress.isLocalOrVpnHost("172.16.0.5"))
        assertTrue(PcAddress.isLocalOrVpnHost("100.101.102.103")) // Tailscale
        assertTrue(PcAddress.isLocalOrVpnHost("mujpc.ts.net"))
        assertTrue(PcAddress.isLocalOrVpnHost("127.0.0.1"))
        assertFalse(PcAddress.isLocalOrVpnHost("8.8.8.8"))
        assertFalse(PcAddress.isLocalOrVpnHost("172.32.0.1"))
        assertFalse(PcAddress.isLocalOrVpnHost("example.cz"))

        val tailscale = PcAddress.parseAddressInput("100.101.102.103", "token123")
        assertEquals(8766, tailscale?.port)
        assertFalse(tailscale!!.useHttps)

        val https = PcAddress.parseAddressInput("https://mujpc.example.cz/acid", "token123")
        assertEquals("mujpc.example.cz", https?.host)
        assertEquals(443, https?.port)
        assertEquals("/acid", https?.pathPrefix)
        assertTrue(https!!.useHttps)

        val barePublic = PcAddress.parseAddressInput("mujpc.example.cz", "token123")
        assertTrue(barePublic!!.useHttps) // veřejná adresa bez schématu = HTTPS

        assertNull(PcAddress.parseAddressInput("", "token123"))
        assertNull(PcAddress.parseAddressInput("999.1.1.1", "token123"))
        assertTrue(PcAddress.isValidMacAddress("AA:BB:CC:DD:EE:FF"))
        assertFalse(PcAddress.isValidMacAddress("AA:BB:CC"))
    }

    @Test
    fun endpointValidationBlocksPlainHttpOverInternet() {
        val unsafe = PcEndpoint(
            host = "203.0.113.5", token = "token123",
            transport = PcTransport.INTERNET, useHttps = false,
        )
        assertTrue(unsafe.validate().isNotEmpty())

        val vpn = PcEndpoint(
            host = "100.101.102.103", token = "token123",
            transport = PcTransport.INTERNET, useHttps = false,
        )
        assertTrue(vpn.validate().isEmpty())

        val lan = PcEndpoint(host = "192.168.1.10", token = "token123")
        assertTrue(lan.validate().isEmpty())
        assertTrue(PcEndpoint(host = "192.168.1.10", token = "").validate().isNotEmpty())
        assertTrue(
            PcEndpoint(host = "192.168.1.10", port = 70000, token = "token123")
                .validate().isNotEmpty(),
        )
    }

    @Test
    fun adbUsbGuideCommandsAndEndpoint() {
        assertEquals("adb reverse tcp:8766 tcp:8766", AdbUsbGuide.reverseCommand)
        assertEquals("adb forward tcp:8766 tcp:8766", AdbUsbGuide.forwardCommand)
        val endpoint = AdbUsbGuide.endpoint("token123")
        assertEquals("127.0.0.1", endpoint.host)
        assertEquals(PcTransport.USB_ADB, endpoint.transport)
        assertTrue(endpoint.validate().isEmpty())
        assertTrue(AdbUsbGuide.stepsCs.any { it.contains("adb reverse") })
    }

    @Test
    fun flatJsonAndMessageRoundTrip() {
        val fields = mapOf(
            "text" to "Ahoj \"PC\"\n druhý řádek ěščřž",
            "count" to "42",
        )
        assertEquals(fields, PcFlatJson.decode(PcFlatJson.encode(fields)))
        assertEquals(
            mapOf("a" to "1", "b" to "true"),
            PcFlatJson.decode("""{"a":1,"b":true}"""),
        )
        assertNull(PcFlatJson.decode("není json"))
        assertNull(PcFlatJson.decode("""{"a":}"""))

        val message = PcMessage(type = "clipboard", id = "1", fields = fields)
        assertEquals(message, PcMessage.decode(message.encode()))
        assertNull(PcMessage.decode("""{"id":"1"}""")) // chybí type
    }

    @Test
    fun commandPolicyAllowlistAndConfirmation() {
        val ring = PcIncomingCommand.fromFields(mapOf("id" to "1", "type" to "ring"))
        assertTrue(ring.isAllowed)
        assertTrue(PcCommandPolicy.canExecute(ring, confirmedByUser = false))

        val clipboard = PcIncomingCommand.fromFields(
            mapOf("id" to "2", "type" to "clipboard_get"),
        )
        assertFalse(PcCommandPolicy.canExecute(clipboard, confirmedByUser = false))
        assertTrue(PcCommandPolicy.canExecute(clipboard, confirmedByUser = true))

        val unknown = PcIncomingCommand.fromFields(mapOf("id" to "3", "type" to "format_disk"))
        assertFalse(unknown.isAllowed)
        assertFalse(PcCommandPolicy.canExecute(unknown, confirmedByUser = true))

        assertFalse(PcCommandPolicy.canSendControl(
            PcControlCommand.SHUTDOWN, confirmedByUser = false,
        ))
        assertTrue(PcCommandPolicy.canSendControl(
            PcControlCommand.SHUTDOWN, confirmedByUser = true,
        ))
        assertTrue(PcCommandPolicy.canSendControl(
            PcControlCommand.VOLUME_UP, confirmedByUser = false,
        ))
    }

    @Test
    fun payloadsBatteryOperationMirror() {
        assertEquals("text", PcPayloads.clipboard("text")["text"])
        assertEquals("Banka", PcPayloads.notification("Banka", "t", "x")["app"])
        assertEquals("+420123456789", PcPayloads.sms("+420123456789", "ahoj")["sender"])

        assertEquals(50, BatterySnapshot.percent(50, 100))
        assertEquals(100, BatterySnapshot.percent(120, 100))
        assertEquals(-1, BatterySnapshot.percent(-1, 100))

        val operation = OperationProgress.fromFields(
            mapOf("id" to "9", "title" to "Flash", "status" to "running", "progress" to "150"),
        )
        assertEquals(100, operation.progressPercent)
        assertFalse(operation.isFinished)

        val mirror = MirrorStatus.fromFields(
            mapOf("active" to "true", "resolution" to "1080x2400", "fps" to "60"),
        )
        assertTrue(mirror.active)
        assertEquals(60, mirror.fps)
    }

    @Test
    fun remoteGuidesCoverAllOptions() {
        val ids = PcRemoteGuides.all.map { it.id }
        assertEquals(listOf("tailscale", "wireguard", "relay", "https-proxy"), ids)
        assertTrue(PcRemoteGuides.all.all { it.stepsCs.isNotEmpty() })
    }
}
