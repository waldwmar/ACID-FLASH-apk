package cz.acidflash.app.core

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import cz.acidflash.app.core.usb.AdbClient
import java.io.File

/**
 * Balíček 3 – systém a zrcadlení (vlastní implementace podle vzoru
 * HiSuite/Dr.Fone/MoboPlay): aktualizace a návrat verze oficiální cestou,
 * oprava systému, zrcadlení s ovládáním, virtuální poloha, správce hesel.
 * Žádné obcházení zámků/FRP/MDM – jen oficiální OTA/sideload/fastboot.
 */
object SystemTools {

    data class SystemInfo(
        val fingerprint: String, val android: String, val sdk: String,
        val securityPatch: String, val bootloader: String, val codename: String,
        val slot: String, val verifiedBoot: String,
    )

    fun localSystemInfo(): SystemInfo = SystemInfo(
        fingerprint = Build.FINGERPRINT,
        android = Build.VERSION.RELEASE,
        sdk = Build.VERSION.SDK_INT.toString(),
        securityPatch = Build.VERSION.SECURITY_PATCH ?: "",
        bootloader = Build.BOOTLOADER,
        codename = Build.DEVICE,
        slot = "",
        verifiedBoot = "",
    )

    fun remoteSystemInfo(client: AdbClient): SystemInfo {
        fun prop(name: String) = runCatching { client.shell("getprop $name") }
            .getOrDefault("").trim()
        return SystemInfo(
            fingerprint = prop("ro.build.fingerprint"),
            android = prop("ro.build.version.release"),
            sdk = prop("ro.build.version.sdk"),
            securityPatch = prop("ro.build.version.security_patch"),
            bootloader = prop("ro.bootloader"),
            codename = prop("ro.product.device"),
            slot = prop("ro.boot.slot_suffix"),
            verifiedBoot = prop("ro.boot.verifiedbootstate"),
        )
    }

    /** Kontrola OTA aktualizace na druhém telefonu (oficiální mechanismus). */
    fun checkUpdateCommand(): String =
        "am start -a android.settings.SYSTEM_UPDATE_SETTINGS; echo EXIT:\$?"

    fun updateGuide(info: SystemInfo): String =
        "Aktuální systém: Android ${info.android} (SDK ${info.sdk}), " +
            "záplata ${info.securityPatch}, codename ${info.codename}.\n" +
            "1. Aktualizace OTA: Nastavení → Systém → Aktualizace systému " +
            "(tlačítko výše ji na druhém telefonu otevře).\n" +
            "2. Ruční OTA balíček: stáhni oficiální OTA ZIP pro přesný model " +
            "a region, v recovery zvol Apply update → Apply from ADB a " +
            "v záložce Recovery/Flash spusť sideload.\n" +
            "3. Před aktualizací zálohuj a nabij nad 50 %."

    /**
     * Návrat na starší verzi: jen oficiální cestou a s varováním
     * anti-rollback. Downgrade obvykle maže data.
     */
    fun downgradeGuide(info: SystemInfo): String =
        "Návrat na starší verzi (downgrade) z Androidu ${info.android}:\n" +
            "• Použij jen oficiální firmware pro přesný model/region " +
            "(${info.codename}) od výrobce.\n" +
            "• Anti-rollback: některé telefony (Xiaomi, Samsung…) starší " +
            "verzi odmítnou nebo se po flashnutí nespustí – zkontroluj " +
            "index anti-rollbacku v názvu balíčku.\n" +
            "• Downgrade zpravidla vyžaduje factory reset (smaže data) " +
            "a odemčený bootloader, pokud výrobce nenabízí oficiální " +
            "rollback v HiSuite/OTA.\n" +
            "• Postup: záloha → oficiální balíček → recovery sideload " +
            "(OTA) nebo fastboot flash podle návodu výrobce → wipe data.\n" +
            "• Nikdy neflashuj cizí model ani balíček z neověřeného zdroje."

    /** Oprava systému / nebootující telefon oficiální cestou. */
    fun repairGuide(): String =
        "Telefon nebootuje / bootloop – oficiální oprava:\n" +
            "1. Nabij telefon a zkus vynucený restart (Power + Volume Down " +
            "10 s, podle výrobce).\n" +
            "2. Recovery (Power + Volume Up): Wipe cache partition, pak " +
            "Restart. Data zůstanou.\n" +
            "3. Apply update from ADB: oficiální OTA balíček přes sideload " +
            "v záložce Recovery/Flash – opraví systém bez mazání dat.\n" +
            "4. Fastboot: oficiální factory image od výrobce, flash jen " +
            "na odemčeném bootloaderu a bez -w, pokud chceš zachovat data.\n" +
            "5. Poslední možnost: Wipe data/factory reset v recovery " +
            "(smaže vše, po resetu může chtít původní účet – FRP).\n" +
            "6. Huawei/Honor: HiSuite → System Recovery; Samsung: Odin " +
            "s oficiálním firmware; Xiaomi: MiFlash s oficiální ROM."

    fun recoveryCommands(): List<Pair<String, String>> = listOf(
        "Restart do recovery" to "reboot recovery",
        "Restart do bootloaderu" to "reboot bootloader",
        "Restart do fastbootd" to "reboot fastboot",
        "Normální restart" to "reboot",
    )

    // ------------------------------------------------ zrcadlení + ovládání
    /** Přepočet dotyku z náhledu na souřadnice displeje druhého telefonu. */
    fun mapTouch(
        tapX: Float, tapY: Float, viewWidth: Int, viewHeight: Int,
        deviceWidth: Int, deviceHeight: Int,
    ): Pair<Int, Int> {
        require(viewWidth > 0 && viewHeight > 0 && deviceWidth > 0 && deviceHeight > 0) {
            "Neplatné rozměry pro přepočet dotyku."
        }
        val x = (tapX / viewWidth * deviceWidth).toInt().coerceIn(0, deviceWidth - 1)
        val y = (tapY / viewHeight * deviceHeight).toInt().coerceIn(0, deviceHeight - 1)
        return x to y
    }

    fun tapCommand(x: Int, y: Int): String = "input tap $x $y"

    fun swipeCommand(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 300): String =
        "input swipe $x1 $y1 $x2 $y2 ${durationMs.coerceIn(50, 5000)}"

    fun keyCommand(key: String): String {
        val code = when (key.lowercase()) {
            "home", "domů", "domu" -> 3
            "back", "zpět", "zpet" -> 4
            "recents", "nedávné", "nedavne" -> 187
            "power", "napájení" -> 26
            "volume_up", "hlasitost+" -> 24
            "volume_down", "hlasitost-" -> 25
            "enter" -> 66
            "delete", "mazat" -> 67
            else -> key.toIntOrNull() ?: throw IllegalArgumentException("Neznámá klávesa: $key")
        }
        return "input keyevent $code"
    }

    /** Text do druhého telefonu (input text, mezery jako %s). */
    fun textCommand(text: String): String {
        val escaped = text.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace(" ", "%s").replace("&", "\\&").replace(";", "\\;")
            .replace("(", "\\(").replace(")", "\\)").replace("<", "\\<")
            .replace(">", "\\>").replace("|", "\\|").replace("'", "\\'")
        return "input text \"$escaped\""
    }

    fun displaySize(client: AdbClient): Pair<Int, Int> {
        val output = runCatching { client.shell("wm size") }.getOrDefault("")
        val match = Regex("""(\d+)x(\d+)""").findAll(output).lastOrNull()
        val width = match?.groupValues?.get(1)?.toIntOrNull() ?: 1080
        val height = match?.groupValues?.get(2)?.toIntOrNull() ?: 2400
        return width to height
    }

    // ---------------------------------------------------- virtuální poloha
    fun mockLocationGuide(): String =
        "Virtuální poloha (mock location):\n" +
            "1. Zapni Vývojářské možnosti (7× klepni na Číslo sestavení).\n" +
            "2. Vývojářské možnosti → Vybrat aplikaci pro simulaci polohy " +
            "→ ACID FLASH.\n" +
            "3. Zadej souřadnice a spusť simulaci tlačítkem níže.\n" +
            "Pozor: některé aplikace simulovanou polohu poznají a mohou ji " +
            "odmítnout. Nepoužívej k obcházení pravidel služeb."

    /** Nastaví simulovanou polohu tohoto telefonu (test provider). */
    fun setMockLocation(context: Context, latitude: Double, longitude: Double): String {
        require(latitude in -90.0..90.0 && longitude in -180.0..180.0) {
            "Souřadnice mimo rozsah."
        }
        val manager = context.getSystemService(LocationManager::class.java)
            ?: throw IllegalStateException("LocationManager není dostupný.")
        val provider = LocationManager.GPS_PROVIDER
        runCatching { manager.removeTestProvider(provider) }
        manager.addTestProvider(
            provider, false, false, false, false, true, true, true,
            android.location.Criteria.POWER_LOW, android.location.Criteria.ACCURACY_FINE,
        )
        manager.setTestProviderEnabled(provider, true)
        val location = Location(provider).apply {
            this.latitude = latitude
            this.longitude = longitude
            accuracy = 5f
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
        manager.setTestProviderLocation(provider, location)
        return "Simulovaná poloha nastavena: $latitude, $longitude. " +
            "Pokud ji aplikace nevidí, zkontroluj výběr aplikace pro simulaci polohy."
    }

    fun clearMockLocation(context: Context): String {
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return "LocationManager není dostupný."
        runCatching {
            manager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, false)
            manager.removeTestProvider(LocationManager.GPS_PROVIDER)
        }
        return "Simulovaná poloha vypnuta."
    }

    /** AppOps pro simulaci polohy na druhém telefonu (návod + příkaz). */
    fun mockLocationRemoteCommand(packageName: String = "cz.acidflash.app"): String =
        "appops set $packageName android:mock_location allow; echo EXIT:\$?"

    // ----------------------------------------------------- správce hesel
    data class PasswordEntry(val label: String, val username: String, val masked: String)

    /**
     * Správce hesel ze zálohy: přečte passwords.json/hesla.json/wifi.json
     * z balíčku a ukáže maskovaný přehled. Hesla se nikam neposílají.
     */
    fun passwordEntries(backup: File): List<PasswordEntry> {
        val result = mutableListOf<PasswordEntry>()
        java.util.zip.ZipFile(backup).use { zip ->
            for (name in listOf("passwords.json", "hesla.json", "wifi.json")) {
                val entry = zip.getEntry(name) ?: continue
                val text = zip.getInputStream(entry).bufferedReader().readText()
                TransferTools.parseJsonObjects(text).forEachIndexed { i, obj ->
                    val label = (obj["site"] ?: "").ifBlank { obj["name"] ?: "" }
                        .ifBlank { obj["ssid"] ?: "" }
                        .ifBlank { "položka ${i + 1}" }
                    val username = (obj["username"] ?: "").ifBlank { obj["user"] ?: "" }
                        .ifBlank { obj["email"] ?: "" }
                    val secret = (obj["password"] ?: "").ifBlank { obj["heslo"] ?: "" }
                    result += PasswordEntry(
                        label, username, TransferTools.maskSecret(secret),
                    )
                }
            }
        }
        return result
    }

    fun passwordGuide(): String =
        "Hesla se zálohují z desktopu ACID FLASH (záložka Zálohování " +
            "telefonu → Hesla a authenticator) nebo z root zálohy Wi-Fi. " +
            "Tady je jen maskovaný přehled ze zálohovacího balíčku – " +
            "plná hesla zůstávají v balíčku a nikam se neposílají. " +
            "Pro správce hesel doporučujeme Bitwarden/KeePass a zálohu " +
            "authenticatoru (Aegis) zvlášť."
}
