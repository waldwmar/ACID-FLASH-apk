package cz.acidflash.app

import cz.acidflash.app.core.RootBranches
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class RootBranchesTest {

    @Test
    fun branchesOrderAndUrls() {
        val branches = RootBranches.branches()
        assertEquals(
            listOf("magisk", "twrp", "orangefox", "root"),
            branches.map { it.id },
        )
        branches.forEach {
            assertTrue(it.title.isNotBlank())
            assertTrue(it.description.isNotBlank())
            assertTrue(it.officialUrl.startsWith("https://"))
            assertTrue(it.downloadUrl.startsWith("https://"))
        }
        assertTrue(branches[1].downloadUrl.contains("twrp.me"))
        assertTrue(branches[2].downloadUrl.contains("orangefox.download"))
    }

    @Test
    fun bundledModulesKnownAndWarnings() {
        val modules = RootBranches.bundledModules()
        val names = modules.map { it.name }
        listOf(
            "Zygisk Next", "LSPosed", "Shamiko", "Systemless Hosts",
            "Play Integrity Fix", "Magisk Bootloop Protector",
        ).forEach { assertTrue("chybí $it", names.any { n -> n.contains(it) }) }
        modules.forEach { assertTrue(it.url.startsWith("https://")) }
        val shamiko = modules.first { it.name == "Shamiko" }
        assertTrue(shamiko.description.contains("VAROVÁNÍ"))
        val pif = modules.first { it.name == "Play Integrity Fix" }
        assertTrue(pif.description.contains("NEDOPORUČENO"))
        assertTrue(pif.description.contains("jen katalog"))
    }

    @Test
    fun parseModulePropBasic() {
        val info = RootBranches.parseModuleProp(
            """
            id=zygisksu
            name=Zygisk Next
            version=v4.2.0
            versionCode=420
            author=Dr-TSNG
            description=Zygisk implementace
            """.trimIndent(),
        )
        assertEquals("zygisksu", info.id)
        assertEquals("Zygisk Next", info.name)
        assertEquals("v4.2.0", info.version)
        assertTrue(info.enabled)
        assertFalse(info.removePending)
    }

    @Test
    fun parseModulePropDisabledAndFallbacks() {
        val info = RootBranches.parseModuleProp(
            "# komentář\nid=acc\n\nversion = v2024\n",
            enabled = false,
            removePending = true,
        )
        assertEquals("acc", info.id)
        assertEquals("acc", info.name) // bez name se použije id
        assertEquals("v2024", info.version)
        assertFalse(info.enabled)
        assertTrue(info.removePending)
        assertEquals("", RootBranches.parseModuleProp("").id)
    }

    @Test
    fun parseOnlineModulesAltRepoSample() {
        val json = """
        {
          "id": "magtrenv2",
          "name": "Magisk Modules Alt Repo",
          "modules": [
            {
              "id": "BuiltIn-BusyBox",
              "name": "Magisk built-in BusyBox",
              "version": "1.0.7",
              "versionCode": 107,
              "author": "zgfg",
              "description": "Systemless BusyBox",
              "verified": false,
              "versions": [
                {"version": "1.0.6", "versionCode": 106,
                 "zipUrl": "https://example.github.io/old.zip"},
                {"version": "1.0.7", "versionCode": 107,
                 "zipUrl": "https://magisk-modules-alt-repo.github.io/json-v2/modules/BuiltIn-BusyBox/1.0.7_107.zip"}
              ]
            },
            {
              "id": "bez-zipu",
              "name": "Bez ZIPu",
              "version": "1",
              "versions": []
            },
            {
              "id": "druhy",
              "name": "Druhý modul",
              "version": "2.0",
              "author": "autor",
              "description": "Popis s \"uvozovkami\" a unicode é",
              "versions": [
                {"version": "1.0", "versionCode": 10,
                 "zipUrl": "https://example.github.io/druhy-1.zip"},
                {"version": "3.0", "versionCode": 30,
                 "zipUrl": "https://example.github.io/druhy-3.zip"}
              ]
            }
          ]
        }
        """.trimIndent()
        val items = RootBranches.parseOnlineModules(json)
        // Modul bez zipUrl se přeskočí.
        assertEquals(2, items.size)
        assertEquals("Magisk built-in BusyBox", items[0].name)
        assertTrue(items[0].url.endsWith("1.0.7_107.zip"))
        assertTrue(items[0].description.contains("Verze 1.0.7"))
        assertTrue(items[0].description.contains("zgfg"))
        // Verze 2.0 v seznamu není -> nejvyšší versionCode.
        assertTrue(items[1].url.endsWith("druhy-3.zip"))
        assertTrue(items[1].description.contains("unicode é"))
        // Limit.
        assertEquals(1, RootBranches.parseOnlineModules(json, limit = 1).size)
    }

    @Test
    fun parseOnlineModulesInvalidJson() {
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.parseOnlineModules("tohle není json")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.parseOnlineModules("""{"modules": 42}""")
        }
        assertEquals(
            emptyList<RootBranches.CatalogItem>(),
            RootBranches.parseOnlineModules("""{"modules": []}"""),
        )
    }

    @Test
    fun recoveryPlanTwrp() {
        val plan = RootBranches.recoveryPlan("twrp", "beryllium")
        assertTrue(plan.contains("beryllium"))
        assertTrue(plan.contains("https://dl.twrp.me/beryllium/"))
        assertTrue(plan.contains("twrp.me/Devices"))
        assertTrue(plan.contains("SHA-256"))
        assertTrue(plan.contains("fastboot boot"))
        assertTrue(plan.contains("A/B"))
        assertTrue(plan.contains("vbmeta"))
        assertTrue(plan.contains("Šifrování"))
    }

    @Test
    fun recoveryPlanOrangeFoxMagiskRoot() {
        val fox = RootBranches.recoveryPlan("orangefox", "lmi")
        assertTrue(fox.contains("https://orangefox.download/device/lmi"))
        assertTrue(fox.contains("FBE"))
        assertTrue(fox.contains("recovery_ab"))

        val magisk = RootBranches.recoveryPlan("magisk", "husky")
        assertTrue(magisk.contains("init_boot"))
        assertTrue(magisk.contains("magisk_patched"))
        assertTrue(magisk.contains("github.com/topjohnwu/Magisk"))

        val root = RootBranches.recoveryPlan("root", "husky")
        assertTrue(root.contains("KernelSU"))
        assertTrue(root.contains("APatch"))
        assertTrue(root.contains("SuperKey"))
        assertTrue(root.contains("LSPosed"))
        assertTrue(root.contains("Shizuku"))
    }

    @Test
    fun recoveryPlanValidation() {
        // Prázdný codename: plán s varováním, ne pád.
        val plan = RootBranches.recoveryPlan("twrp", "")
        assertTrue(plan.contains("VAROVÁNÍ"))
        assertTrue(plan.contains("<codename>"))
        // Neplatné znaky a neznámá větev vyhazuje českou chybu.
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.recoveryPlan("twrp", "../etc")
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.recoveryPlan("neznama", "husky")
        }
    }

    @Test
    fun moduleIdValidation() {
        assertTrue(RootBranches.isValidModuleId("zygisksu"))
        assertTrue(RootBranches.isValidModuleId("Magisk-Bootloop_Protector.v2"))
        assertFalse(RootBranches.isValidModuleId(""))
        assertFalse(RootBranches.isValidModuleId("../magisk"))
        assertFalse(RootBranches.isValidModuleId("a/b"))
        assertFalse(RootBranches.isValidModuleId("a..b"))
        assertFalse(RootBranches.isValidModuleId("-zacina-pomlckou"))
        assertFalse(RootBranches.isValidModuleId("modul; rm -rf /"))
        // Akce s neplatným ID selže ještě před spuštěním shellu.
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.setModuleEnabledLocal("../magisk", false)
        }
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.removeModuleLocal("a/b")
        }
    }

    @Test
    fun automationScriptsContent() {
        val scripts = RootBranches.automationScripts()
        assertEquals(
            listOf(
                "Záloha modulů", "Seznam modulů", "Vypnutí všech modulů",
                "Obnova modulů ze zálohy", "Odebrání problematického modulu",
            ),
            scripts.map { it.first },
        )
        val byName = scripts.toMap()
        assertTrue(byName.getValue("Záloha modulů").contains("tar -czf"))
        assertTrue(byName.getValue("Záloha modulů").contains("/data/adb"))
        assertTrue(
            byName.getValue("Vypnutí všech modulů")
                .contains("touch \"/data/adb/modules/\$d/disable\"") ||
                byName.getValue("Vypnutí všech modulů").contains("/disable")
        )
        assertTrue(byName.getValue("Obnova modulů ze zálohy").contains("tar -xzf"))
        assertTrue(
            byName.getValue("Odebrání problematického modulu").contains("/remove")
        )
        // Žádný zástupný znak § nesmí v hotových skriptech zůstat.
        scripts.forEach { assertFalse(it.second.contains('§')) }
    }

    @Test
    fun downloadModuleRejectsUnsafe() {
        val dir = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
        fun item(url: String) = RootBranches.CatalogItem("Modul", "popis", url)
        // HTTP místo HTTPS.
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.downloadModule(item("http://github.com/a/b.zip"), dir)
        }
        // Neznámý host.
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.downloadModule(item("https://evil.example.com/b.zip"), dir)
        }
        // Stránka vydání místo přímého souboru.
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.downloadModule(
                item("https://github.com/Dr-TSNG/ZygiskNext/releases"), dir
            )
        }
    }

    @Test
    fun installModuleLocalRejectsMissingOrInvalid() {
        assertThrows(IllegalArgumentException::class.java) {
            RootBranches.installModuleLocal(File("/neexistuje/modul.zip"))
        }
        val notZip = File.createTempFile("modul", ".apk")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                RootBranches.installModuleLocal(notZip)
            }
        } finally {
            notZip.delete()
        }
    }
}
