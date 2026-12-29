package cz.acidflash.app

import cz.acidflash.app.core.TermuxBusyBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TermuxBusyBoxTest {

    // --- BusyBox applety ---

    @Test
    fun appletsAtLeast150AndUnique() {
        val applets = TermuxBusyBox.BUSYBOX_APPLETS
        assertTrue("appletů je ${applets.size}, čekám aspoň 150", applets.size >= 150)
        assertEquals(applets.size, applets.toSet().size)
        assertTrue(applets.all { it.isNotBlank() && it == it.trim() })
    }

    @Test
    fun appletsContainCoreTools() {
        val applets = TermuxBusyBox.BUSYBOX_APPLETS
        listOf(
            "ls", "cp", "mv", "rm", "cat", "grep", "sed", "awk", "tar", "dd",
            "mount", "ps", "top", "ping", "wget", "sha256sum", "find", "chmod",
            "busybox", "sh", "vi", "nc", "ip", "df", "du", "free", "dmesg",
        ).forEach { assertTrue("chybí applet $it", it in applets) }
    }

    @Test
    fun appletInfoKnownAndFallback() {
        val tar = TermuxBusyBox.appletInfo("tar")
        assertEquals("tar", tar.name)
        assertTrue(tar.description.isNotBlank())
        assertTrue(tar.example.contains("tar"))

        // Velká písmena a mezery se normalizují.
        assertEquals("grep", TermuxBusyBox.appletInfo("  GREP ").name)

        // Applet z katalogu bez vlastního popisu dostane generický fallback.
        val generic = TermuxBusyBox.appletInfo("zcip")
        assertEquals("zcip", generic.name)
        assertTrue(generic.description.contains("zcip"))
        assertTrue(generic.example.contains("--help"))

        // Neznámý applet nespadne, jen vysvětlí.
        val unknown = TermuxBusyBox.appletInfo("neexistuje123")
        assertTrue(unknown.description.contains("není v katalogu"))
        assertTrue(unknown.example.contains("--list"))
    }

    @Test
    fun busyBoxInstallGuideCoversAllPaths() {
        val guide = TermuxBusyBox.busyBoxInstallGuide()
        assertTrue(guide.contains("Magisk"))
        assertTrue(guide.contains("BusyBox for Android NDK"))
        assertTrue(guide.contains("pkg install -y busybox"))
        assertTrue(guide.contains("symlink", ignoreCase = true))
        assertTrue(guide.contains("VAROVÁNÍ"))
    }

    @Test
    fun busyBoxAutomationScriptsNonEmpty() {
        val scripts = TermuxBusyBox.busyBoxAutomation()
        assertTrue(scripts.size >= 5)
        assertEquals(scripts.size, scripts.map { it.first }.toSet().size)
        scripts.forEach { (name, script) ->
            assertTrue(name.isNotBlank())
            assertTrue("skript $name je prázdný", script.isNotBlank())
            assertTrue("skript $name nepoužívá busybox", script.contains("busybox"))
        }
        val names = scripts.joinToString(" ") { it.first }.lowercase()
        assertTrue(names.contains("záloha"))
        assertTrue(names.contains("čištění"))
        assertTrue(names.contains("síť"))
        assertTrue(names.contains("hash"))
    }

    // --- Termux balíčky ---

    @Test
    fun termuxPackagesAtLeast80UniqueWithCategories() {
        val packages = TermuxBusyBox.termuxPackages()
        assertTrue("balíčků je ${packages.size}, čekám aspoň 80", packages.size >= 80)
        assertEquals(packages.size, packages.map { it.name }.toSet().size)
        packages.forEach {
            assertTrue(it.name.isNotBlank())
            assertTrue(it.category.isNotBlank())
            assertTrue(it.description.isNotBlank())
            assertTrue(it.installCommand.isNotBlank())
        }
        val categories = packages.map { it.category }.toSet()
        listOf(
            "Základ", "Vývoj", "Síť", "Bezpečnost", "Média", "Databáze",
            "Text", "Systém", "Jazyky", "Addony",
        ).forEach { assertTrue("chybí kategorie $it", it in categories) }
    }

    @Test
    fun termuxPackagesContainKeyTools() {
        val names = TermuxBusyBox.termuxPackages().map { it.name }.toSet()
        listOf(
            "git", "openssh", "ffmpeg", "imagemagick", "nmap", "python",
            "nodejs", "golang", "rust", "php", "ruby", "openjdk-17",
            "termux-api", "termux-boot", "termux-widget", "termux-styling",
            "termux-tasker", "proot-distro", "tsu", "root-repo", "x11-repo",
            "busybox", "sqlite", "curl", "wget", "tmux", "yt-dlp",
        ).forEach { assertTrue("chybí balíček $it", it in names) }
    }

    @Test
    fun termuxPackageInstallCommandsValid() {
        val nameRegex = Regex("[a-z0-9][a-z0-9+._-]*")
        TermuxBusyBox.termuxPackages().forEach { pkg ->
            assertTrue("neplatný název ${pkg.name}", pkg.name.matches(nameRegex))
            if (pkg.category != "Addony") {
                assertEquals("pkg install -y ${pkg.name}", pkg.installCommand)
            } else {
                assertTrue(pkg.installCommand.contains("F-Droid"))
            }
        }
    }

    @Test
    fun installPackagesCommandBuildsAndValidates() {
        assertEquals(
            "pkg update && pkg install -y git curl",
            TermuxBusyBox.installPackagesCommand(listOf("git", "curl")),
        )
        // Normalizace a deduplikace.
        assertEquals(
            "pkg update && pkg install -y git",
            TermuxBusyBox.installPackagesCommand(listOf(" Git ", "git", "")),
        )
        // Všechny katalogové balíčky (mimo addony) projdou validací.
        val catalogNames = TermuxBusyBox.termuxPackages()
            .filter { it.category != "Addony" }.map { it.name }
        assertTrue(
            TermuxBusyBox.installPackagesCommand(catalogNames)
                .startsWith("pkg update && pkg install -y "),
        )
        // Neplatné názvy a prázdný seznam vyhodí výjimku.
        listOf(
            emptyList(),
            listOf("git; rm -rf /"),
            listOf("git curl"),
            listOf("-y"),
            listOf("balíček"),
        ).forEach { invalid ->
            try {
                TermuxBusyBox.installPackagesCommand(invalid)
                fail("čekal jsem výjimku pro $invalid")
            } catch (expected: IllegalArgumentException) {
                assertTrue(expected.message!!.isNotBlank())
            }
        }
    }

    // --- Termux příkazy, automatizace, návody ---

    @Test
    fun termuxCommandsCatalog() {
        val commands = TermuxBusyBox.termuxCommands()
        assertTrue(commands.size >= 30)
        commands.forEach { (command, description) ->
            assertTrue(command.isNotBlank())
            assertTrue(description.isNotBlank())
        }
        val all = commands.joinToString("\n") { it.first }
        listOf(
            "pkg update", "pkg install", "apt", "termux-setup-storage",
            "termux-battery-status", "termux-camera-photo", "termux-clipboard-get",
            "termux-location", "termux-notification", "termux-sms-list",
            "termux-toast", "termux-vibrate", "termux-wifi-connectioninfo",
            "proot-distro", "sshd", "crontab", "tar -czf",
        ).forEach { assertTrue("chybí příkaz $it", all.contains(it)) }
    }

    @Test
    fun termuxAutomationScriptsNonEmpty() {
        val scripts = TermuxBusyBox.termuxAutomation()
        assertTrue(scripts.size >= 8)
        assertEquals(scripts.size, scripts.map { it.first }.toSet().size)
        scripts.forEach { (name, script) ->
            assertTrue(name.isNotBlank())
            assertTrue("skript $name je prázdný", script.isNotBlank())
            assertTrue(
                "skript $name nemá shebang Termuxu",
                script.startsWith("#!/data/data/com.termux/files/usr/bin/bash"),
            )
        }
        val names = scripts.joinToString(" ") { it.first }.lowercase()
        listOf("nastavení", "vývoj", "záloha", "ssh", "cron", "boot", "widget", "aktualizace", "python", "sít")
            .forEach { assertTrue("chybí automatizace: $it", names.contains(it)) }
    }

    @Test
    fun termuxGuidesCoverKeyTopics() {
        val guides = TermuxBusyBox.termuxGuides()
        assertTrue(guides.size >= 8)
        assertEquals(guides.size, guides.map { it.first }.toSet().size)
        guides.forEach { (name, text) ->
            assertTrue(name.isNotBlank())
            assertTrue("návod $name je prázdný", text.isNotBlank())
        }
        val all = guides.joinToString("\n") { it.first + " " + it.second }
        assertTrue(all.contains("F-Droid"))
        assertTrue(all.contains("Google Play"))
        assertTrue(all.contains("allow-external-apps"))
        assertTrue(all.contains("termux-setup-storage"))
        assertTrue(all.contains("tsu"))
        assertTrue(all.contains("sshd"))
    }
}
