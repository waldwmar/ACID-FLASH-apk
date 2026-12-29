package cz.acidflash.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cz.acidflash.app.core.AndroidDatabase
import cz.acidflash.app.core.AndroidDevice
import cz.acidflash.app.core.DeviceProfile
import cz.acidflash.app.core.DeviceSpecs
import cz.acidflash.app.core.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Záložka „Databáze Android“ – offline databáze zařízení sdílená s desktopem:
 * hledání modelů a specifikací, detail zařízení s ROM/recovery odkazy,
 * USB VID/PID a Android režimy, TAC z IMEI a ověřená aktualizace dat
 * z GitHubu. Vše kromě aktualizace a otevření odkazů běží offline.
 *
 * Zapojení do navigace (MainActivity) řeší rodičovský úkol – obrazovka
 * používá existující sekci [Section.CATALOGS] a podpis jako ostatní
 * obrazovky: `AndroidDatabaseScreen(phase)`.
 */
@Composable
fun AndroidDatabaseScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val db = remember { AndroidDatabase.get(context) }

    var overview by remember { mutableStateOf("Načítám přehled databáze…") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    var query by remember { mutableStateOf("") }
    var devices by remember { mutableStateOf<List<AndroidDevice>>(emptyList()) }
    var specs by remember { mutableStateOf<List<DeviceSpecs>>(emptyList()) }
    var searchMessage by remember { mutableStateOf("") }
    var profile by remember { mutableStateOf<DeviceProfile?>(null) }

    var usbQuery by remember { mutableStateOf("") }
    var usbResult by remember { mutableStateOf("") }

    var tacQuery by remember { mutableStateOf("") }
    var tacResult by remember { mutableStateOf("") }

    fun openUrl(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure { status = "Odkaz se nepodařilo otevřít: $url" }
    }

    fun loadOverview() {
        scope.launch {
            overview = withContext(Dispatchers.IO) {
                runCatching {
                    val stats = db.stats()
                    val meta = db.meta()
                    buildString {
                        appendLine("Snapshot dat: ${stats.snapshotDate.ifBlank { "neznámý" }}")
                        appendLine("Zařízení Google Play: ${formatCount(stats.google)}")
                        appendLine("Specifikace LineageOS: ${formatCount(stats.lineage)}")
                        appendLine("ROM záznamy: ${formatCount(stats.rom)} · " +
                            "iOS identifikátory: ${formatCount(stats.ios)}")
                        appendLine("USB výrobci: ${formatCount(stats.usbVendors)} · " +
                            "produkty: ${formatCount(stats.usbProducts)} · " +
                            "Android režimy: ${formatCount(stats.usbAndroidModes)}")
                        appendLine("TAC kódy: ${formatCount(stats.tac)}")
                        if (meta.sources.isNotEmpty()) {
                            appendLine()
                            appendLine("Zdroje dat:")
                            meta.sources.forEach { (name, url) ->
                                appendLine("• $name: $url")
                            }
                        }
                    }.trim()
                }.getOrElse { "Přehled se nepodařilo načíst: ${it.message}" }
            }
        }
    }

    LaunchedEffect(Unit) { loadOverview() }

    fun showProfile(codename: String, brand: String = "") {
        scope.launch {
            busy = true
            try {
                profile = withContext(Dispatchers.IO) { db.profileFor(codename, brand) }
            } catch (e: Exception) {
                status = "Detail zařízení se nepodařilo načíst: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        AcidCard(Section.CATALOGS, phase, "Databáze Android (offline)") {
            Text(overview)
            Spacer(Modifier.height(8.dp))
            Text(
                "Stejná data jako desktop ACID FLASH, přibalená v aplikaci. " +
                    "Hledání, USB i TAC fungují bez internetu; online je jen " +
                    "aktualizace dat a otevření odkazů.",
            )
            Row {
                AcidButton(Section.CATALOGS, phase, "Aktualizovat z GitHubu") {
                    if (busy) return@AcidButton
                    busy = true
                    status = "Stahuji a ověřuji data z GitHubu…"
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            AndroidDatabase.updateFromGitHub(context)
                        }
                        status = result.message
                        busy = false
                        if (result.success) loadOverview()
                    }
                }
                AcidOutlinedButton("Ověřit SHA-256") {
                    if (busy) return@AcidOutlinedButton
                    busy = true
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            AndroidDatabase.verifyInstalled(context)
                        }
                        status = result.message
                        busy = false
                    }
                }
            }
            if (status.isNotEmpty()) Text(status)
        }

        AcidCard(Section.CATALOGS, phase, "Hledání zařízení") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Značka, název, codename nebo model") },
                placeholder = { Text("např. Redmi Note 11, spes, 2201117TG") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row {
                AcidButton(Section.CATALOGS, phase, "Hledat") {
                    if (busy) return@AcidButton
                    busy = true
                    searchMessage = "Hledám…"
                    scope.launch {
                        try {
                            val (foundDevices, foundSpecs) = withContext(Dispatchers.IO) {
                                db.searchDevices(query, limit = 40) to
                                    db.searchSpecs(query, limit = 20)
                            }
                            devices = foundDevices
                            specs = foundSpecs
                            searchMessage = when {
                                query.isBlank() -> "Zadej hledaný text."
                                foundDevices.isEmpty() && foundSpecs.isEmpty() ->
                                    "Nic nenalezeno. Zkus codename nebo část názvu modelu."
                                else -> "Nalezeno ${foundDevices.size} záznamů Google" +
                                    if (foundSpecs.isNotEmpty())
                                        " a ${foundSpecs.size} specifikací LineageOS." else "."
                            }
                        } catch (e: Exception) {
                            searchMessage = "Hledání selhalo: ${e.message}"
                        } finally {
                            busy = false
                        }
                    }
                }
                AcidOutlinedButton("Moje zařízení") {
                    query = Build.DEVICE ?: ""
                    showProfile(Build.DEVICE ?: "", Build.MANUFACTURER ?: "")
                }
            }
            if (searchMessage.isNotEmpty()) Text(searchMessage)
            devices.forEach { device ->
                AcidOutlinedButton(
                    "${device.title} · ${device.codename} · ${device.model}",
                    modifier = Modifier.fillMaxWidth(),
                ) { showProfile(device.codename, device.brand) }
            }
            specs.forEach { spec ->
                AcidOutlinedButton(
                    "Specifikace: ${spec.vendor} ${spec.name} (${spec.codename})",
                    modifier = Modifier.fillMaxWidth(),
                ) { showProfile(spec.codename, spec.vendor) }
            }
        }

        profile?.let { detail ->
            AcidCard(Section.CATALOGS, phase, "Detail: ${detail.codename}") {
                if (detail.devices.isEmpty() && detail.specs == null &&
                    detail.romInfo == null
                ) {
                    Text(
                        "Codename ${detail.codename} v offline databázi není. " +
                            "Odkazy níže jsou obecné – podporu ověř na webech zdrojů.",
                    )
                }
                detail.devices.take(12).forEach { device ->
                    Text("• ${device.title} – model ${device.model}")
                }
                if (detail.devices.size > 12) {
                    Text("… a dalších ${detail.devices.size - 12} regionálních variant.")
                }
                detail.specs?.let { spec ->
                    Spacer(Modifier.height(8.dp))
                    Text("Specifikace (LineageOS): ${spec.vendor} ${spec.name}")
                    Text("Typ: ${spec.type} · vydání: ${spec.release}")
                    Text("Čipset: ${spec.soc}")
                    Text("RAM: ${spec.ram} · úložiště: ${spec.storage}")
                    Text("Displej: ${spec.display}")
                    Text("Baterie: ${spec.battery}")
                    if (spec.models.isNotEmpty()) {
                        Text("Modely: ${spec.models.joinToString(", ")}")
                    }
                    if (spec.romNote.isNotBlank()) Text(spec.romNote)
                }
                detail.romInfo?.let { rom ->
                    Spacer(Modifier.height(8.dp))
                    Text("ROM databáze: ${rom.brand} ${rom.name} (${rom.released})")
                    if (rom.soc.isNotBlank()) Text("Čipset: ${rom.soc}")
                    if (rom.aliases.isNotEmpty()) {
                        Text("Aliasy: ${rom.aliases.joinToString(", ")}")
                    }
                    if (rom.note.isNotBlank()) Text(rom.note)
                }

                Spacer(Modifier.height(10.dp))
                Text("ROM zdroje pro tento codename:")
                detail.romLinks.forEach { link ->
                    AcidOutlinedButton(
                        link.name,
                        modifier = Modifier.fillMaxWidth(),
                    ) { openUrl(link.url) }
                    Text(link.relevance)
                    Text(link.url)
                }

                Spacer(Modifier.height(10.dp))
                Text("Recovery a root:")
                detail.recoveryLinks.forEach { link ->
                    AcidOutlinedButton(
                        link.name,
                        modifier = Modifier.fillMaxWidth(),
                    ) { openUrl(link.url) }
                    if (link.description.isNotBlank()) Text(link.description)
                    Text(link.note)
                    Text(link.url)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Před flashem vždy ověř, že soubor je přesně pro codename " +
                        "${detail.codename} a tvůj region/model. Odemčení bootloaderu " +
                        "obvykle smaže data.",
                )
            }
        }

        AcidCard(Section.CATALOGS, phase, "USB VID/PID a Android režimy") {
            OutlinedTextField(
                value = usbQuery,
                onValueChange = { usbQuery = it },
                label = { Text("VID:PID, název výrobce/produktu nebo režim") },
                placeholder = { Text("např. 18d1:4ee7, VID_04E8&PID_6860, fastboot") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row {
                AcidButton(Section.CATALOGS, phase, "Zjistit USB") {
                    if (busy) return@AcidButton
                    busy = true
                    scope.launch {
                        usbResult = withContext(Dispatchers.IO) {
                            runCatching { usbLookupText(db, usbQuery) }
                                .getOrElse { "USB dotaz selhal: ${it.message}" }
                        }
                        busy = false
                    }
                }
                AcidOutlinedButton("Všechny Android režimy") {
                    if (busy) return@AcidOutlinedButton
                    busy = true
                    scope.launch {
                        usbResult = withContext(Dispatchers.IO) {
                            runCatching {
                                val modes = db.usbAndroidModes(usbQuery, limit = 80)
                                if (modes.isEmpty()) "Žádný Android USB režim neodpovídá filtru."
                                else modes.joinToString("\n") { entry ->
                                    "${entry.vid}:${entry.pid} " +
                                        "${entry.vendor ?: "?"} ${entry.product ?: ""} – " +
                                        entry.modes.joinToString(", ")
                                }
                            }.getOrElse { "Načtení režimů selhalo: ${it.message}" }
                        }
                        busy = false
                    }
                }
            }
            if (usbResult.isNotEmpty()) {
                Text(
                    usbResult,
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                )
            }
        }

        AcidCard(Section.CATALOGS, phase, "TAC z IMEI") {
            OutlinedTextField(
                value = tacQuery,
                onValueChange = { tacQuery = it },
                label = { Text("IMEI nebo 8místný TAC, případně název modelu") },
                placeholder = { Text("např. 86302407… nebo Redmi Note 14") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            Row {
                AcidButton(Section.CATALOGS, phase, "Zjistit TAC") {
                    if (busy) return@AcidButton
                    busy = true
                    scope.launch {
                        tacResult = withContext(Dispatchers.IO) {
                            runCatching { tacLookupText(db, tacQuery) }
                                .getOrElse { "TAC dotaz selhal: ${it.message}" }
                        }
                        busy = false
                    }
                }
            }
            Text(
                "Použije se jen prvních 8 číslic IMEI (TAC) a jen lokálně " +
                    "v offline databázi – IMEI se nikam neposílá ani neukládá.",
            )
            if (tacResult.isNotEmpty()) {
                Text(
                    tacResult,
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                )
            }
        }

        Spacer(Modifier.height(24.dp))
    }
}

private fun usbLookupText(db: AndroidDatabase, input: String): String {
    val parsed = AndroidDatabase.parseVidPid(input)
    if (parsed != null) {
        val (vid, pid) = parsed
        val info = db.lookupUsb(vid, pid)
        return buildString {
            appendLine("USB ${info.idLabel}")
            appendLine("Výrobce: ${info.vendor ?: "neznámý (VID není v databázi)"}")
            if (pid != null) {
                appendLine("Produkt: ${info.product ?: "neznámý (PID není v databázi)"}")
            }
            if (info.modes.isEmpty()) {
                appendLine(
                    if (pid == null)
                        "Pro samotné VID se režimy neurčují – zadej i PID."
                    else
                        "Tato kombinace není mezi známými Android režimy.",
                )
            } else {
                appendLine("Android režimy: ${info.modes.joinToString(", ")}")
                info.modes.forEach { mode ->
                    appendLine("• ${AndroidDatabase.modeDescription(mode)}")
                }
            }
        }.trim()
    }
    val found = db.searchUsb(input, limit = 40)
    if (found.isEmpty()) {
        return "Nic nenalezeno. Zadej VID:PID (např. 18d1:4ee7) nebo část názvu."
    }
    return found.joinToString("\n") { entry ->
        "${entry.vid}:${entry.pid} ${entry.vendor ?: "?"} ${entry.product ?: ""}" +
            if (entry.modes.isEmpty()) "" else " – ${entry.modes.joinToString(", ")}"
    }
}

private fun tacLookupText(db: AndroidDatabase, input: String): String {
    val tac = AndroidDatabase.extractTac(input)
    if (tac != null && input.count { it.isDigit() } >= 8 &&
        input.none { it.isLetter() }
    ) {
        val info = db.lookupTac(input)
            ?: return "TAC $tac v offline databázi není. Zkontroluj prvních 8 číslic IMEI."
        return "TAC ${info.tac}\nZnačka: ${info.brand}\nModel: ${info.model}"
    }
    val found = db.searchTac(input, limit = 40)
    if (found.isEmpty()) {
        return "Nic nenalezeno. Zadej IMEI/TAC (aspoň 8 číslic) nebo část názvu modelu."
    }
    return found.joinToString("\n") { "TAC ${it.tac} – ${it.brand}: ${it.model}" }
}

/** Počet s mezerou jako oddělovačem tisíců (55 193). */
private fun formatCount(value: Int): String =
    value.toString().reversed().chunked(3).joinToString(" ").reversed()
