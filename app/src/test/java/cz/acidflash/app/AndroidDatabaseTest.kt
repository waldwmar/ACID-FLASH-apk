package cz.acidflash.app

import cz.acidflash.app.core.AndroidDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class AndroidDatabaseTest {

    private fun gzip(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(text.toByteArray(Charsets.UTF_8)) }
        return out.toByteArray()
    }

    private fun database(): AndroidDatabase = AndroidDatabase.fromBytes(
        devicesGz = gzip(
            """
            {
              "google": [
                ["Redmi", "Redmi Note 11", "spes", "2201117TG"],
                ["Redmi", "Redmi Note 11", "spesn", "2201117TY"],
                ["Google", "Pixel 8", "husky", "G9BQD"],
                ["Fairphone", "The Fairphone (Gen. 6)", "FP6", "FP6"],
                ["Test", "Příliš žluťoučký telefon", "zlutak", "ZL1"]
              ],
              "lineage": [
                {
                  "vendor": "Xiaomi", "name": "Redmi Note 11", "codename": "spes",
                  "type": "phone", "soc": "Qualcomm SM6225 Snapdragon 680",
                  "ram": "4/6 GB", "storage": "64/128 GB",
                  "display": "6.43\" 1080x2400 AMOLED", "battery": "5000 mAh",
                  "release": "2022-01", "models": ["2201117TG", "2201117TI"],
                  "versions": ["21", "22.1"], "rom_note": "LineageOS 21, 22.1"
                }
              ],
              "ios": {"iPhone15,2": "iPhone 14 Pro", "iPad13,4": "iPad Pro"},
              "rom": {
                "spes": {
                  "brand": "xiaomi", "name": "Redmi Note 11",
                  "soc": "Qualcomm SM6225", "released": "2022",
                  "aliases": ["2201117TG"],
                  "note": "Bootloader unlock: yes; ROM: lineageos"
                }
              }
            }
            """.trimIndent(),
        ),
        usbGz = gzip(
            """
            {
              "vendors": {"18d1": "Google Inc.", "04e8": "Samsung Electronics"},
              "products": {
                "18d1:4ee7": "Nexus/Pixel ADB",
                "18d1:4ee0": "Nexus/Pixel Fastboot",
                "04e8:6860": "Galaxy MTP"
              },
              "android_modes": {
                "18d1:4ee7": ["ADB"],
                "18d1:4ee0": ["Fastboot"],
                "04e8:6860": ["MTP + ADB"]
              }
            }
            """.trimIndent(),
        ),
        tacGz = gzip(
            """
            {
              "brands": ["XIAOMI", "GOOGLE"],
              "models": ["XIAOMI REDMI NOTE 11, 2022", "GOOGLE PIXEL 8, 2023"],
              "tac": {"86302407": [0, 0], "35391511": [1, 1], "01020304": [0, 0]}
            }
            """.trimIndent(),
        ),
        metaJson = """
            {
              "format": "acid-flash-device-data-v1",
              "snapshot_date": "2026-12-27",
              "counts": {"google": 5, "lineage": 1, "ios": 2, "rom": 1,
                         "usb_vendors": 2, "usb_products": 3,
                         "usb_android_modes": 3, "tac": 3},
              "sha256": {"devices.json.gz": "abc"},
              "sources": {"google": "https://example.invalid/devices.csv"}
            }
        """.trimIndent().toByteArray(Charsets.UTF_8),
        romSourcesJson = """
            {
              "sources": [
                {"name": "LineageOS", "provider": "lineageos",
                 "homepage": "https://lineageos.org",
                 "url_patterns": ["https://download.lineageos.org/api/v2/devices/{codename}/builds"]},
                {"name": "GrapheneOS", "provider": "grapheneos",
                 "homepage": "https://grapheneos.org",
                 "url_patterns": ["https://releases.grapheneos.org/{codename}-{channel}"]},
                {"name": "Xiaomi firmware", "provider": "xiaomi",
                 "homepage": "https://xiaomifirmwareupdater.com",
                 "url_patterns": ["https://example.invalid/latest.yml"]},
                {"name": "crDroid", "provider": "crdroid",
                 "homepage": "https://crdroid.net",
                 "url_patterns": ["https://example.invalid/{branch}/{codename}.json"]},
                {"name": "GSI", "provider": "gsi_trebledroid",
                 "homepage": "https://example.invalid/gsi",
                 "url_patterns": ["https://example.invalid/gsi/releases"]}
              ]
            }
        """.trimIndent().toByteArray(Charsets.UTF_8),
        recoveryJson = """
            {
              "tools": {
                "twrp": {"name": "TWRP", "description": "Custom recovery",
                         "official": "https://twrp.me/",
                         "device_page": "https://eu.dl.twrp.me/{codename}/"},
                "orangefox": {"name": "OrangeFox", "description": "Custom recovery",
                              "official": "https://orangefox.tech/",
                              "device_page": "https://orangefox.download/device/{codename}"},
                "magisk": {"name": "Magisk", "description": "Root",
                           "official": "https://github.com/topjohnwu/Magisk",
                           "device_page": "https://github.com/topjohnwu/Magisk/releases"},
                "lineage_recovery": {"name": "LineageOS Recovery",
                                     "description": "Recovery z LineageOS",
                                     "official": "https://lineageos.org/",
                                     "device_page": "https://download.lineageos.org/devices/{codename}"}
              }
            }
        """.trimIndent().toByteArray(Charsets.UTF_8),
    )

    @Test
    fun `meta a statistiky z offline dat`() {
        val db = database()
        assertEquals("2026-12-27", db.meta().snapshotDate)
        // Před načtením sekcí hlásí stats počty z meta souboru.
        assertEquals(5, db.stats().google)
        assertEquals(3, db.stats().tac)
        // Po použití sekcí sedí skutečné počty.
        db.searchDevices("spes")
        db.lookupUsb("18d1", "4ee7")
        db.lookupTac("86302407")
        val stats = db.stats()
        assertEquals(5, stats.google)
        assertEquals(1, stats.lineage)
        assertEquals(2, stats.ios)
        assertEquals(1, stats.rom)
        assertEquals(2, stats.usbVendors)
        assertEquals(3, stats.usbProducts)
        assertEquals(3, stats.usbAndroidModes)
        assertEquals(3, stats.tac)
    }

    @Test
    fun `hledani zarizeni podle codename modelu a bez diakritiky`() {
        val db = database()
        assertEquals("spes", db.searchDevices("spes").first().codename)
        assertEquals("spes", db.searchDevices("2201117TG").first().codename)
        assertTrue(db.searchDevices("redmi note 11").any { it.codename == "spes" })
        assertEquals("zlutak", db.searchDevices("prilis zlutoucky").first().codename)
        assertTrue(db.searchDevices("").isEmpty())
        assertTrue(db.searchDevices("neexistujici-telefon-xyz").isEmpty())
    }

    @Test
    fun `specifikace a profil zarizeni`() {
        val db = database()
        val specs = db.specsFor("SPES")
        assertNotNull(specs)
        assertEquals("Qualcomm SM6225 Snapdragon 680", specs!!.soc)
        assertEquals(listOf("2201117TG", "2201117TI"), specs.models)
        assertNull(db.specsFor("husky"))
        assertEquals(1, db.searchSpecs("redmi").size)
        assertEquals(1, db.devicesForCodename("spes").size)

        val profile = db.profileFor("spes", "Redmi")
        assertEquals("Bootloader unlock: yes; ROM: lineageos", profile.romInfo!!.note)
        // ROM záznam jde najít i přes alias (model).
        assertEquals("spes", db.romInfoFor("2201117TG")!!.codename)
    }

    @Test
    fun `rom odkazy respektuji znacku a dosazuji codename`() {
        val db = database()
        val xiaomi = db.romLinksFor("spes", "Redmi")
        val providers = xiaomi.map { it.provider }
        assertTrue("lineageos" in providers)
        assertTrue("xiaomi" in providers)
        assertTrue("gsi_trebledroid" in providers)
        assertFalse("grapheneos" in providers)
        assertEquals(
            "https://download.lineageos.org/api/v2/devices/spes/builds",
            xiaomi.first { it.provider == "lineageos" }.url,
        )
        assertTrue(
            xiaomi.first { it.provider == "lineageos" }.relevance
                .contains("databázi LineageOS"),
        )
        // Vzor s {branch} nesmí vést na neúplnou URL – použije se homepage.
        assertEquals(
            "https://crdroid.net",
            xiaomi.first { it.provider == "crdroid" }.url,
        )

        val pixel = db.romLinksFor("husky", "Google")
        assertTrue(pixel.any { it.provider == "grapheneos" })
        assertFalse(pixel.any { it.provider == "xiaomi" })
        // GrapheneOS vzor potřebuje {channel}, takže odkaz je homepage.
        assertEquals(
            "https://grapheneos.org",
            pixel.first { it.provider == "grapheneos" }.url,
        )
    }

    @Test
    fun `recovery odkazy dosazuji codename`() {
        val db = database()
        val links = db.recoveryLinksFor("spes", hasLineageSpecs = true)
        assertEquals("https://eu.dl.twrp.me/spes/", links.first { it.name == "TWRP" }.url)
        assertEquals(
            "https://orangefox.download/device/spes",
            links.first { it.name == "OrangeFox" }.url,
        )
        assertTrue(
            links.first { it.name == "LineageOS Recovery" }.note.contains("existuje"),
        )
        assertTrue(links.first { it.name == "Magisk" }.note.contains("boot"))
        assertTrue(db.recoveryLinksFor("").isEmpty())
    }

    @Test
    fun `usb vid pid zapisy a dotaz`() {
        assertEquals("18d1" to "4ee7", AndroidDatabase.parseVidPid("18d1:4ee7"))
        assertEquals("18d1" to "4ee7", AndroidDatabase.parseVidPid("18D1 4EE7"))
        assertEquals("18d1" to "4ee7", AndroidDatabase.parseVidPid("0x18d1:0x4ee7"))
        assertEquals(
            "04e8" to "6860",
            AndroidDatabase.parseVidPid("USB\\VID_04E8&PID_6860"),
        )
        assertEquals("18d1" to null, AndroidDatabase.parseVidPid("18d1"))
        assertNull(AndroidDatabase.parseVidPid("redmi note"))
        assertEquals("04e8", AndroidDatabase.normalizeUsbId("4E8"))
        assertNull(AndroidDatabase.normalizeUsbId("xyz"))

        val db = database()
        val info = db.lookupUsb("18d1", "4ee7")
        assertEquals("Google Inc.", info.vendor)
        assertEquals("Nexus/Pixel ADB", info.product)
        assertEquals(listOf("ADB"), info.modes)
        assertTrue(db.lookupUsb("18d1", "ffff").modes.isEmpty())
        assertEquals(1, db.usbAndroidModes("fastboot").size)
        assertEquals(3, db.usbAndroidModes("").size)
        assertTrue(db.searchUsb("samsung").any { it.vid == "04e8" })
        assertTrue(AndroidDatabase.modeDescription("MTP + ADB").contains("ADB"))
        assertTrue(AndroidDatabase.modeDescription("Fastboot").contains("flashování"))
    }

    @Test
    fun `tac z imei i hledani podle modelu`() {
        assertEquals("86302407", AndroidDatabase.extractTac("863024071234567"))
        assertEquals("86302407", AndroidDatabase.extractTac("86302407 123456 7"))
        assertNull(AndroidDatabase.extractTac("1234567"))

        val db = database()
        val info = db.lookupTac("863024071234567")
        assertNotNull(info)
        assertEquals("XIAOMI", info!!.brand)
        assertTrue(info.model.contains("REDMI NOTE 11"))
        // TAC s úvodní nulou se musí najít také (binární hledání nad Int).
        assertEquals("01020304", db.lookupTac("010203049999999")!!.tac)
        assertNull(db.lookupTac("999999990000000"))
        assertTrue(db.searchTac("pixel 8").any { it.tac == "35391511" })
        assertTrue(db.searchTac("").isEmpty())
    }

    @Test
    fun `ios hledani a normalizace`() {
        val db = database()
        assertEquals("iPhone15,2", db.searchIos("iphone 14 pro").first().first)
        assertEquals("prilis zlutoucky", AndroidDatabase.normalize("Příliš ŽLUŤOUČKÝ"))
        assertEquals("redmi note 11", AndroidDatabase.normalize("  Redmi—Note_11 "))
    }

    @Test
    fun `sha256 overeni`() {
        val bytes = "acid flash".toByteArray(Charsets.UTF_8)
        val hash = AndroidDatabase.sha256Hex(bytes)
        assertEquals(64, hash.length)
        assertTrue(AndroidDatabase.verifySha256(bytes, hash.uppercase()))
        assertFalse(AndroidDatabase.verifySha256(bytes, "0".repeat(64)))
        assertFalse(AndroidDatabase.verifySha256(bytes, ""))
    }
}
