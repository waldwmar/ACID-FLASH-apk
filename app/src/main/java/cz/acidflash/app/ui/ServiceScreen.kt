package cz.acidflash.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cz.acidflash.app.core.BackupHistory
import cz.acidflash.app.core.BackupHistoryEntry
import cz.acidflash.app.core.Catalogs
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.loadUad
import cz.acidflash.app.core.usb.AdbClient
import cz.acidflash.app.core.usb.AdbKey
import cz.acidflash.app.core.usb.DeviceRegistry
import cz.acidflash.app.core.usb.FastbootClient
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import cz.acidflash.app.core.usb.Migration
import cz.acidflash.app.core.usb.RemoteCommand
import cz.acidflash.app.core.usb.RemoteCommandStore
import cz.acidflash.app.core.usb.RemoteTools
import cz.acidflash.app.core.usb.ServiceProtocol
import cz.acidflash.app.core.usb.SocketTransport
import cz.acidflash.app.core.usb.UsbDevices
import cz.acidflash.app.core.usb.UsbMode
import cz.acidflash.app.core.usb.UsbTarget
import cz.acidflash.app.core.usb.WirelessDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/** Aktuální připojení k druhému telefonu (drží se mezi záložkami). */
object ServiceSession {
    var adb: AdbClient? = null
    var description: String = ""
    var info: Migration.DeviceInfo? = null

    fun disconnect() {
        runCatching { adb?.close() }
        adb = null
        description = ""
        info = null
    }
}

private val SERVICE_TABS = listOf(
    "Zařízení", "Shell", "Soubory", "Aplikace", "Recovery/Flash",
    "Diagnostika", "Bezdrátově", "Migrace", "Protokol", "ROM katalogy",
    "Obrazovka", "Zálohy", "Obsah", "Přenos", "Systém", "iDroid",
    "Boot animace", "Klávesnice", "Magisk", "TWRP", "OrangeFox",
    "Root", "BusyBox", "Termux", "Propojení PC", "iPhone a iPad",
    "Databáze Android",
)

/**
 * Telefon jako servisní stanice: druhý telefon přes USB OTG (ADB/fastboot)
 * i bezdrátově, s naprostou kontrolou – shell, soubory, instalace, debloat,
 * reboot, sideload, flash recovery/boot na odemčeném bootloaderu,
 * diagnostika, záloha a migrace. Žádné obcházení zámků účtů/FRP.
 */
@Composable
fun ServiceScreen(phase: Float) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            SERVICE_TABS.forEachIndexed { index, title ->
                FilterChip(
                    selected = tab == index,
                    onClick = { tab = index },
                    label = { Text(title) },
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                )
            }
        }
        if (ServiceSession.adb != null) {
            Text(
                "Připojeno: ${ServiceSession.description}",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF39FF88),
            )
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when (tab) {
                0 -> DeviceTab(phase)
                1 -> ShellTab(phase)
                2 -> FilesTab(phase)
                3 -> AppsTab(phase)
                4 -> RecoveryTab(phase)
                5 -> DiagnosticsTab(phase)
                6 -> WirelessTab(phase)
                7 -> MigrationTab(phase)
                8 -> ProtocolTab(phase)
                9 -> RomCatalogTab(phase)
                10 -> ScreenTab(phase)
                11 -> BackupsTab(phase)
                12 -> ContentTab(phase)
                13 -> TransferTab(phase)
                14 -> SystemTab(phase)
                15 -> IDroidTab(phase)
                16 -> BootAnimTab(phase)
                17 -> RemoteKeyboardTab(phase)
                18 -> RootBranchTab(phase, "magisk")
                19 -> RootBranchTab(phase, "twrp")
                20 -> RootBranchTab(phase, "orangefox")
                21 -> RootBranchTab(phase, "root")
                22 -> BusyBoxTab(phase)
                23 -> TermuxTab(phase)
                24 -> PcConnectionScreen(phase)
                25 -> AppleScreen(phase)
                else -> AndroidDatabaseScreen(phase)
            }
        }
    }
}

@Composable
fun NotConnected() {
    Text(
        "Nejdřív připoj druhý telefon v záložce Zařízení (USB OTG kabel) " +
            "nebo Bezdrátově."
    )
}

@Composable
private fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Zrušit") }
        },
    )
}

// ---------------------------------------------------------------- Zařízení

@Composable
private fun DeviceTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf(UsbDevices.list(context)) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun connectAdb(target: UsbTarget) {
        busy = true
        status = "Připojuju ${target.description}… Na druhém telefonu potvrď ladění USB."
        scope.launch {
            try {
                val client = withContext(Dispatchers.IO) {
                    val transport = UsbDevices.openTransport(context, target)
                    AdbClient(transport, AdbKey.loadOrCreate(context)).apply { connect() }
                }
                ServiceSession.disconnect()
                ServiceSession.adb = client
                ServiceSession.description = target.description
                ServiceSession.info = withContext(Dispatchers.IO) {
                    runCatching { Migration.deviceInfo(client) }.getOrNull()
                }
                val info = ServiceSession.info
                status = "Připojeno: ${info?.manufacturer} ${info?.model} " +
                    "(${info?.codename}), Android ${info?.android}. ${client.banner}"
            } catch (e: Exception) {
                status = "Připojení selhalo: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Druhý telefon přes USB OTG") {
        Text(
            "Připoj druhý telefon USB-C OTG kabelem. Na něm zapni Vývojářské " +
                "možnosti a Ladění USB; při prvním připojení potvrď dialog " +
                "„Povolit ladění USB?“ – bez potvrzení se nepřipojíme a zámky " +
                "účtů/FRP neobcházíme."
        )
        Row {
            AcidButton(Section.SERVICE, phase, "Hledat zařízení") {
                targets = UsbDevices.list(context)
                status = "Nalezeno zařízení: ${targets.size}"
            }
            if (ServiceSession.adb != null) {
                AcidOutlinedButton("Odpojit", onClick = {
                    ServiceSession.disconnect()
                    status = "Odpojeno."
                })
            }
        }
        if (targets.isEmpty()) {
            Text("Žádné USB zařízení. Zkontroluj OTG kabel a režim připojení.")
        }
        targets.forEach { target ->
            InfoRow(target.vendorName, target.mode.title)
            Text(
                target.description,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF9FB8AA),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                when (target.mode) {
                    UsbMode.ADB -> AcidButton(
                        Section.SERVICE, phase,
                        if (busy) "Připojuju…" else "Připojit přes ADB",
                    ) {
                        if (!busy) {
                            if (UsbDevices.hasPermission(context, target.device)) {
                                connectAdb(target)
                            } else {
                                UsbDevices.requestPermission(context, target.device) { granted ->
                                    if (granted) connectAdb(target)
                                    else status = "Oprávnění k USB zařízení nebylo uděleno."
                                }
                            }
                        }
                    }
                    UsbMode.FASTBOOT -> Text(
                        "Fastboot režim – ovládání v záložce Recovery/Flash.",
                        color = Color(0xFF39FF88),
                    )
                    UsbMode.OTHER -> Text(
                        "Bez ADB/fastboot rozhraní. Zapni ladění USB, nebo zařízení " +
                            "přepni do bootloaderu/recovery.",
                        color = Color(0xFF9FB8AA),
                    )
                }
            }
        }
        ServiceSession.info?.let { info ->
            InfoRow("Model", "${info.manufacturer} ${info.model} (${info.codename})")
            InfoRow("Android", "${info.android} (SDK ${info.sdk})")
            InfoRow("Sériové číslo", info.serial.ifBlank { "?" })
            InfoRow("Aplikací", info.packages.toString())
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Rychlé akce na druhém telefonu") {
        val client = ServiceSession.adb
        if (client == null) {
            NotConnected()
        } else {
            var pendingReboot by remember { mutableStateOf<String?>(null) }
            pendingReboot?.let { mode ->
                ConfirmDialog(
                    title = "Restartovat druhý telefon?",
                    text = when (mode) {
                        "recovery" -> "Restart do recovery."
                        "bootloader" -> "Restart do bootloaderu (fastboot)."
                        else -> "Běžný restart."
                    },
                    confirmLabel = "Restartovat",
                    onConfirm = {
                        pendingReboot = null
                        scope.launch {
                            withContext(Dispatchers.IO) { client.reboot(mode) }
                            ServiceSession.disconnect()
                            status = "Příkaz k restartu odeslán, spojení ukončeno."
                        }
                    },
                    onDismiss = { pendingReboot = null },
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Restart", onClick = { pendingReboot = "" })
                AcidOutlinedButton("Recovery", onClick = { pendingReboot = "recovery" })
                AcidOutlinedButton("Bootloader", onClick = { pendingReboot = "bootloader" })
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Ovládání a informace o druhém telefonu") {
        val client = ServiceSession.adb
        if (client == null) {
            NotConnected()
        } else {
            var details by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
            var controlStatus by remember { mutableStateOf("") }
            fun run(label: String, command: String) {
                scope.launch {
                    controlStatus = try {
                        val result = withContext(Dispatchers.IO) { client.shell(command) }
                        "$label: ${result.ifBlank { "hotovo" }}"
                    } catch (e: Exception) { "$label selhalo: ${e.message}" }
                }
            }
            Text("Otočení displeje:")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf(0 to "0°", 1 to "90°", 2 to "180°", 3 to "270°").forEach { (rot, label) ->
                    AcidOutlinedButton(label, onClick = {
                        run("Otočení $label", RemoteTools.rotationCommand(rot))
                    })
                }
                AcidOutlinedButton("Automatické", onClick = {
                    run("Automatické otáčení", RemoteTools.autoRotationCommand())
                })
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Ukončit aplikace na pozadí", onClick = {
                    run("Ukončení aplikací", "am kill-all; echo hotovo")
                })
                AcidOutlinedButton("Zamknout obrazovku", onClick = {
                    run("Zamknutí", "input keyevent 26")
                })
                AcidOutlinedButton("Domů", onClick = { run("Domů", "input keyevent 3") })
                AcidOutlinedButton("Zpět", onClick = { run("Zpět", "input keyevent 4") })
            }
            AcidButton(Section.SERVICE, phase, "Podrobné informace (Android, CPU, ABI, displej, baterie)") {
                scope.launch {
                    try {
                        details = withContext(Dispatchers.IO) { RemoteTools.deviceDetails(client) }
                    } catch (e: Exception) {
                        controlStatus = "Informace selhaly: ${e.message}"
                    }
                }
            }
            details.forEach { (name, value) -> InfoRow(name, value) }
            if (controlStatus.isNotEmpty()) Text(controlStatus)
        }
    }
}


// ---------------------------------------------------------------- Shell

@Composable
private fun ShellTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var command by remember { mutableStateOf("getprop ro.product.model") }
    var output by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var interactive by remember { mutableStateOf<AdbClient.InteractiveShell?>(null) }
    var commands by remember { mutableStateOf(RemoteCommandStore.list(context)) }
    var cmdName by remember { mutableStateOf("") }
    var logQuery by remember { mutableStateOf("") }
    var logLevel by remember { mutableStateOf('V') }
    var logLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val client = ServiceSession.adb

    fun runScript(script: String) {
        if (client == null || busy) return
        busy = true
        scope.launch {
            output = try {
                withContext(Dispatchers.IO) {
                    script.lineSequence().map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith("#") }
                        .joinToString("\n") { line ->
                            "$ $line\n" + client.shell(line)
                        }
                }.ifBlank { "(bez výstupu)" }
            } catch (e: Exception) {
                "Chyba: ${e.message}"
            } finally { busy = false }
        }
    }

    AcidCard(Section.SERVICE, phase, "Interaktivní shell druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        Text("Trvalé spojení bez limitu příkazů. Jednorázový příkaz i skript (více řádků) spustíš tlačítkem Spustit.")
        OutlinedTextField(
            value = command, onValueChange = { command = it },
            label = { Text("Příkaz / skript") }, modifier = Modifier.fillMaxWidth(),
            minLines = 2,
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, if (busy) "Běžím…" else "Spustit") {
                runScript(command)
            }
            if (interactive == null) {
                AcidOutlinedButton("Otevřít interaktivní shell", onClick = {
                    scope.launch {
                        try {
                            val shell = withContext(Dispatchers.IO) { client.interactiveShell() }
                            interactive = shell
                            output = ""
                            shell.start { text -> scope.launch { output += text } }
                            status = "Interaktivní shell otevřený."
                        } catch (e: Exception) { status = "Shell selhal: ${e.message}" }
                    }
                })
            } else {
                AcidOutlinedButton("Poslat do shellu", onClick = {
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) {
                                command.lineSequence().forEach { interactive?.send(it) }
                            }
                        } catch (e: Exception) { status = "Odeslání selhalo: ${e.message}" }
                    }
                })
                AcidOutlinedButton("Zavřít shell", onClick = {
                    interactive?.close(); interactive = null; status = "Shell zavřený."
                })
            }
            AcidOutlinedButton("Vymazat výstup", onClick = { output = "" })
        }
        if (output.isNotEmpty()) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(output, style = MaterialTheme.typography.bodyMedium)
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Vlastní příkazy a skripty (bez omezení)") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        OutlinedTextField(
            value = cmdName, onValueChange = { cmdName = it },
            label = { Text("Název příkazu") }, modifier = Modifier.fillMaxWidth(),
        )
        AcidOutlinedButton("Uložit aktuální příkaz/skript", onClick = {
            if (cmdName.isBlank() || command.isBlank()) {
                status = "Vyplň název i příkaz."
            } else {
                commands = commands + RemoteCommand(cmdName.trim(), command)
                RemoteCommandStore.save(context, commands)
                cmdName = ""
                status = "Uloženo. Celkem příkazů: ${commands.size}"
            }
        })
        commands.forEach { saved ->
            InfoRow(saved.name, saved.script.lineSequence().firstOrNull() ?: "")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Spustit", onClick = { runScript(saved.script) })
                AcidOutlinedButton("Načíst", onClick = { command = saved.script })
                AcidOutlinedButton("Smazat", onClick = {
                    commands = commands - saved
                    RemoteCommandStore.save(context, commands)
                })
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Logcat druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        OutlinedTextField(
            value = logQuery, onValueChange = { logQuery = it },
            label = { Text("Filtr textu (tag / zpráva)") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            "VDIWEF".forEach { level ->
                FilterChip(
                    selected = logLevel == level,
                    onClick = { logLevel = level },
                    label = { Text("od $level") },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        val visible = RemoteTools.filterLogcat(logLines, logQuery, logLevel)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Načíst logcat (1000 řádků)") {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            logLines = withContext(Dispatchers.IO) {
                                client.shell("logcat -d -t 1000").lines()
                            }
                            status = "Logcat: ${logLines.size} řádků, po filtru ${visible.size}."
                        } catch (e: Exception) {
                            status = "Logcat selhal: ${e.message}"
                        } finally { busy = false }
                    }
                }
            }
            AcidOutlinedButton("Exportovat filtrovaný log", onClick = {
                scope.launch {
                    status = try {
                        val file = withContext(Dispatchers.IO) {
                            val dir = File(context.getExternalFilesDir(null), "logy")
                                .apply { mkdirs() }
                            File(dir, "logcat-${System.currentTimeMillis()}.txt").apply {
                                writeText(visible.joinToString("\n"))
                            }
                        }
                        "Log uložen: ${file.absolutePath} (${visible.size} řádků)"
                    } catch (e: Exception) { "Export selhal: ${e.message}" }
                }
            })
            AcidOutlinedButton("Vymazat log na zařízení", onClick = {
                scope.launch {
                    runCatching { withContext(Dispatchers.IO) { client.shell("logcat -c") } }
                    logLines = emptyList()
                    status = "Log na druhém telefonu vymazán."
                }
            })
        }
        if (visible.isNotEmpty()) {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(visible.joinToString("\n"), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

// ---------------------------------------------------------------- Soubory

@Composable
private fun FilesTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by remember { mutableStateOf("/sdcard") }
    var entries by remember { mutableStateOf<List<AdbClient.RemoteFile>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<AdbClient.RemoteFile?>(null) }
    var chmodEntry by remember { mutableStateOf<AdbClient.RemoteFile?>(null) }
    var chmodMode by remember { mutableStateOf("644") }
    var chmodRecursive by remember { mutableStateOf(false) }
    val client = ServiceSession.adb

    fun load() {
        if (client == null) return
        scope.launch {
            try {
                entries = withContext(Dispatchers.IO) { client.listFiles(path) }
                status = "$path: ${entries.size} položek"
            } catch (e: Exception) {
                status = "Výpis selhal: ${e.message}"
            }
        }
    }

    val pushLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || client == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "soubor"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Soubor nejde přečíst.")
                    client.pushFile(temp, "$path/$name")
                }
                load()
                "Nahráno do $path/$name"
            } catch (e: Exception) {
                "Nahrání selhalo: ${e.message}"
            }
        }
    }

    pendingDelete?.let { entry ->
        ConfirmDialog(
            title = "Smazat na druhém telefonu?",
            text = "$path/${entry.name} se nenávratně smaže.",
            confirmLabel = "Smazat",
            onConfirm = {
                pendingDelete = null
                if (client != null) {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                client.shell("rm -rf \"$path/${entry.name}\"")
                            }
                            load()
                            "Smazáno: ${entry.name}"
                        } catch (e: Exception) {
                            "Mazání selhalo: ${e.message}"
                        }
                    }
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }

    chmodEntry?.let { entry ->
        AlertDialog(
            onDismissRequest = { chmodEntry = null },
            title = { Text("Oprávnění: ${entry.name}") },
            text = {
                Column {
                    Text("Aktuálně: ${entry.mode.toString(8)} (oktalově). Zadej nová oprávnění, např. 644 pro soubor, 755 pro složku/spustitelný soubor.")
                    OutlinedTextField(
                        value = chmodMode,
                        onValueChange = { chmodMode = it.filter { c -> c in '0'..'7' }.take(4) },
                        label = { Text("Oprávnění (oktalově)") },
                    )
                    Row {
                        Checkbox(chmodRecursive, { chmodRecursive = it })
                        Text("Rekurzivně (i obsah složky)", Modifier.padding(top = 12.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val target = "$path/${entry.name}"
                    chmodEntry = null
                    if (client != null) {
                        scope.launch {
                            status = try {
                                val result = withContext(Dispatchers.IO) {
                                    client.shell(RemoteTools.chmodCommand(target, chmodMode, chmodRecursive))
                                }
                                load()
                                "Oprávnění $target nastavena na $chmodMode. $result"
                            } catch (e: Exception) { "Chmod selhal: ${e.message}" }
                        }
                    }
                }) { Text("Nastavit") }
            },
            dismissButton = {
                TextButton(onClick = { chmodEntry = null }) { Text("Zrušit") }
            },
        )
    }

    AcidCard(Section.SERVICE, phase, "Soubory druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        OutlinedTextField(
            value = path, onValueChange = { path = it },
            label = { Text("Cesta na druhém telefonu") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Zobrazit") { load() }
            AcidOutlinedButton("Nahoru", onClick = {
                path = path.trimEnd('/').substringBeforeLast('/', "/sdcard")
                    .ifBlank { "/sdcard" }
                load()
            })
            AcidOutlinedButton("Nahrát soubor sem", onClick = {
                pushLauncher.launch(arrayOf("*/*"))
            })
        }
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            entries.forEach { entry ->
                InfoRow(
                    (if (entry.isDirectory) "📁 " else "") + entry.name,
                    if (entry.isDirectory) "složka · ${entry.mode.toString(8)}" else "${entry.size / 1024} KB · ${entry.mode.toString(8)}",
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (entry.isDirectory) {
                        AcidOutlinedButton("Otevřít", onClick = {
                            path = "$path/${entry.name}"
                            load()
                        })
                    } else {
                        AcidOutlinedButton("Stáhnout sem", onClick = {
                            scope.launch {
                                status = try {
                                    val dir = File(
                                        context.getExternalFilesDir(null), "druhy-telefon"
                                    )
                                    val target = File(dir, entry.name)
                                    withContext(Dispatchers.IO) {
                                        client.pullFile("$path/${entry.name}", target)
                                    }
                                    "Staženo: ${target.absolutePath}"
                                } catch (e: Exception) {
                                    "Stažení selhalo: ${e.message}"
                                }
                            }
                        })
                    }
                    AcidOutlinedButton("Oprávnění", onClick = {
                        chmodMode = if (entry.isDirectory) "755" else "644"
                        chmodEntry = entry
                    })
                    AcidOutlinedButton("Smazat", onClick = { pendingDelete = entry })
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Aplikace

@Composable
private fun AppsTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var filter by remember { mutableStateOf("") }
    var packages by remember { mutableStateOf<List<String>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var pendingAction by remember { mutableStateOf<Pair<String, String>?>(null) }
    var detailPkg by remember { mutableStateOf<String?>(null) }
    var detailRows by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    val client = ServiceSession.adb
    val uad = remember { runCatching { loadUad(context) }.getOrDefault(emptyMap()) }

    fun load() {
        if (client == null) return
        scope.launch {
            try {
                packages = withContext(Dispatchers.IO) {
                    client.shell("pm list packages")
                        .lineSequence()
                        .map { it.removePrefix("package:").trim() }
                        .filter { it.isNotEmpty() }
                        .sorted()
                        .toList()
                }
                status = "Aplikací na druhém telefonu: ${packages.size}"
            } catch (e: Exception) {
                status = "Seznam aplikací selhal: ${e.message}"
            }
        }
    }

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || client == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "app.apk"
                val temp = File(context.cacheDir, name)
                val result = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("APK nejde přečíst.")
                    client.installApk(temp) { msg -> scope.launch { status = msg } }
                }
                load()
                "Instalace hotová: $result"
            } catch (e: Exception) {
                "Instalace selhala: ${e.message}"
            }
        }
    }

    pendingAction?.let { (action, pkg) ->
        ConfirmDialog(
            title = when (action) {
                "disable" -> "Zakázat aplikaci?"
                "uninstall" -> "Odinstalovat pro uživatele?"
                "uninstall-full" -> "Úplně odinstalovat?"
                "clear" -> "Vymazat data aplikace?"
                else -> "Provést akci?"
            },
            text = "$pkg na druhém telefonu. Zakázání jde vrátit povolením, " +
                "odinstalace pro uživatele jde vrátit přes install-existing.",
            confirmLabel = "Provést",
            onConfirm = {
                pendingAction = null
                if (client != null) {
                    scope.launch {
                        status = try {
                            val command = when (action) {
                                "disable" -> "pm disable-user --user 0 $pkg"
                                "enable" -> "pm enable $pkg"
                                "uninstall" -> "pm uninstall --user 0 $pkg"
                                "restore" -> "cmd package install-existing $pkg"
                                "forcestop" -> "am force-stop $pkg"
                                "uninstall-full" -> "pm uninstall $pkg"
                                "clear" -> "pm clear $pkg"
                                else -> "true"
                            }
                            val result = withContext(Dispatchers.IO) { client.shell(command) }
                            load()
                            "$pkg: $result"
                        } catch (e: Exception) {
                            "Akce selhala: ${e.message}"
                        }
                    }
                }
            },
            onDismiss = { pendingAction = null },
        )
    }

    AcidCard(Section.SERVICE, phase, "Aplikace a debloat druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        Row {
            AcidButton(Section.SERVICE, phase, "Načíst aplikace") { load() }
            AcidOutlinedButton("Nainstalovat APK", onClick = {
                installLauncher.launch(
                    arrayOf("application/vnd.android.package-archive", "*/*")
                )
            })
        }
        OutlinedTextField(
            value = filter, onValueChange = { filter = it },
            label = { Text("Hledat balíček") }, modifier = Modifier.fillMaxWidth(),
        )
        val visible = packages.filter { filter.isBlank() || it.contains(filter, true) }
        Text("Zobrazeno ${visible.size} z ${packages.size}", color = Color(0xFF9FB8AA))
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            visible.take(150).forEach { pkg ->
                val recommendation = uad[pkg]?.second
                InfoRow(pkg, recommendation?.let { "UAD: $it" } ?: "")
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidOutlinedButton("Zakázat", onClick = {
                        pendingAction = "disable" to pkg
                    })
                    AcidOutlinedButton("Povolit", onClick = {
                        pendingAction = "enable" to pkg
                    })
                    AcidOutlinedButton("Odinstalovat (user)", onClick = {
                        pendingAction = "uninstall" to pkg
                    })
                    AcidOutlinedButton("Vrátit", onClick = {
                        pendingAction = "restore" to pkg
                    })
                    AcidOutlinedButton("Detaily", onClick = {
                        detailPkg = pkg
                        detailRows = emptyList()
                        scope.launch {
                            detailRows = try {
                                withContext(Dispatchers.IO) {
                                    RemoteTools.parsePackageDetails(
                                        client.shell("dumpsys package $pkg")
                                    ) + ("Oprávnění" to client.shell(
                                        "dumpsys package $pkg | grep -A 30 'runtime permissions'"
                                    ).take(800))
                                }
                            } catch (e: Exception) {
                                listOf("Chyba" to (e.message ?: ""))
                            }
                        }
                    })
                    AcidOutlinedButton("Ukončit", onClick = {
                        pendingAction = "forcestop" to pkg
                    })
                    AcidOutlinedButton("Vymazat data", onClick = {
                        pendingAction = "clear" to pkg
                    })
                    AcidOutlinedButton("Odinstalovat úplně", onClick = {
                        pendingAction = "uninstall-full" to pkg
                    })
                }
            }
        }
        detailPkg?.let { pkg ->
            Text("Detaily: $pkg", style = MaterialTheme.typography.titleLarge)
            if (detailRows.isEmpty()) Text("Načítám…")
            detailRows.forEach { (name, value) -> InfoRow(name, value) }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Recovery/Flash

@Composable
private fun RecoveryTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var targets by remember { mutableStateOf(UsbDevices.list(context)) }
    var status by remember { mutableStateOf("") }
    var variables by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var partition by remember { mutableStateOf("recovery") }
    var pendingFlash by remember { mutableStateOf<File?>(null) }
    var pendingBoot by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }

    fun fastbootTarget(): UsbTarget? =
        targets.firstOrNull { it.mode == UsbMode.FASTBOOT }

    fun withFastboot(block: (FastbootClient) -> String) {
        val target = fastbootTarget()
        if (target == null) {
            status = "Žádné zařízení ve fastboot režimu. Restartuj druhý telefon " +
                "do bootloaderu a připoj OTG kabelem."
            return
        }
        if (!UsbDevices.hasPermission(context, target.device)) {
            UsbDevices.requestPermission(context, target.device) { granted ->
                if (granted) withFastboot(block)
                else status = "Oprávnění k USB zařízení nebylo uděleno."
            }
            return
        }
        busy = true
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    val transport = UsbDevices.openTransport(context, target)
                    val client = FastbootClient(transport as cz.acidflash.app.core.usb.UsbBulkTransport)
                    try {
                        block(client)
                    } finally {
                        client.close()
                    }
                }
            } catch (e: Exception) {
                "Fastboot chyba: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    val flashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "image.img"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Image nejde přečíst.")
                }
                pendingFlash = temp
            } catch (e: Exception) {
                status = "Image nejde načíst: ${e.message}"
            }
        }
    }

    val bootLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "boot.img"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Image nejde přečíst.")
                }
                pendingBoot = temp
            } catch (e: Exception) {
                status = "Image nejde načíst: ${e.message}"
            }
        }
    }

    val sideloadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val client = ServiceSession.adb
        if (client == null) {
            status = "Sideload potřebuje ADB spojení v recovery (Apply update from ADB). " +
                "Připoj zařízení v záložce Zařízení."
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            status = try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "update.zip"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("ZIP nejde přečíst.")
                    client.sideload(temp) { percent ->
                        scope.launch { status = "Sideload $name: $percent %" }
                    }
                }
            } catch (e: Exception) {
                "Sideload selhal: ${e.message}"
            }
        }
    }

    pendingFlash?.let { image ->
        ConfirmDialog(
            title = "Naflashovat oddíl $partition?",
            text = "${image.name} (${image.length() / 1024} KB) se zapíše do oddílu " +
                "$partition druhého telefonu. Jen na odemčeném bootloaderu; " +
                "špatný image může zařízení znefunkčnit. Máš zálohu?",
            confirmLabel = "Flashnout",
            onConfirm = {
                pendingFlash = null
                withFastboot { client ->
                    client.flash(partition, image) { msg ->
                        scope.launch { status = msg }
                    }
                }
            },
            onDismiss = { pendingFlash = null },
        )
    }

    pendingBoot?.let { image ->
        ConfirmDialog(
            title = "Dočasně nabootovat image?",
            text = "${image.name} se nabootuje bez zápisu do zařízení. " +
                "Jen na odemčeném bootloaderu.",
            confirmLabel = "Bootovat",
            onConfirm = {
                pendingBoot = null
                withFastboot { client ->
                    client.bootImage(image) { msg -> scope.launch { status = msg } }
                }
            },
            onDismiss = { pendingBoot = null },
        )
    }

    AcidCard(Section.SERVICE, phase, "Fastboot a flash") {
        Text(
            "Flash recovery/boot jen na odemčeném bootloaderu a s potvrzením. " +
                "Zamčený bootloader ani zámky účtů neobcházíme."
        )
        Row {
            AcidButton(Section.SERVICE, phase, "Hledat fastboot zařízení") {
                targets = UsbDevices.list(context)
                val target = fastbootTarget()
                status = if (target == null) {
                    "Fastboot zařízení nenalezeno."
                } else {
                    "Fastboot: ${target.description}"
                }
            }
            AcidOutlinedButton("Proměnné zařízení", onClick = {
                withFastboot { client ->
                    variables = client.variables()
                    "Načteno ${variables.size} proměnných. " +
                        "Odemčeno: ${if (client.isUnlocked()) "ano" else "ne"}"
                }
            })
        }
        variables.forEach { (name, value) -> InfoRow(name, value) }
        Text("Oddíl k flashi:")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            FastbootClient.ALLOWED_PARTITIONS.forEach { name ->
                FilterChip(
                    selected = partition == name,
                    onClick = { partition = name },
                    label = { Text(name) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Vybrat image a flashnout") {
                flashLauncher.launch(arrayOf("*/*"))
            }
            AcidOutlinedButton("Dočasný boot image", onClick = {
                bootLauncher.launch(arrayOf("*/*"))
            })
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidOutlinedButton("Restart", onClick = {
                withFastboot { it.reboot(); "Restart odeslán." }
            })
            AcidOutlinedButton("Restart do recovery", onClick = {
                withFastboot { it.rebootRecovery(); "Restart do recovery odeslán." }
            })
            AcidOutlinedButton("Restart do bootloaderu", onClick = {
                withFastboot { it.rebootBootloader(); "Restart do bootloaderu odeslán." }
            })
            AcidOutlinedButton("Pokračovat v bootu", onClick = {
                withFastboot { it.continueBoot(); "Continue odesláno." }
            })
        }
        if (busy) Text("Pracuju…")
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Sideload v recovery") {
        Text(
            "Na druhém telefonu v recovery zvol Apply update → Apply update from ADB, " +
                "připoj ho v záložce Zařízení a vyber ZIP balíček."
        )
        AcidButton(Section.SERVICE, phase, "Vybrat ZIP a sideloadovat") {
            sideloadLauncher.launch(arrayOf("application/zip", "*/*"))
        }
    }
}

// ---------------------------------------------------------------- Diagnostika

@Composable
private fun DiagnosticsTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val client = ServiceSession.adb

    AcidCard(Section.SERVICE, phase, "Diagnostika druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        AcidButton(Section.SERVICE, phase, if (busy) "Diagnostikuju…" else "Spustit diagnostiku") {
            if (!busy) {
                busy = true
                scope.launch {
                    report = try {
                        withContext(Dispatchers.IO) {
                            val info = Migration.deviceInfo(client)
                            ServiceSession.info = info
                            buildString {
                                appendLine("Model: ${info.manufacturer} ${info.model} (${info.codename})")
                                appendLine("Android: ${info.android} (SDK ${info.sdk})")
                                appendLine("Sériové číslo: ${info.serial}")
                                appendLine("Baterie: ${info.battery}")
                                appendLine("Úložiště /data: ${info.storage}")
                                appendLine("Aplikací: ${info.packages}")
                                appendLine()
                                appendLine("Bezpečnostní záplata: " +
                                    client.shell("getprop ro.build.version.security_patch"))
                                appendLine("Bootloader: " +
                                    client.shell("getprop ro.boot.flash.locked") +
                                    " (1 = zamčený)")
                                appendLine("SELinux: " + client.shell("getenforce"))
                                appendLine("Uptime: " + client.shell("uptime"))
                                appendLine("Paměť: " + client.shell("free -m | head -n 2"))
                                appendLine("Wi-Fi: " +
                                    client.shell("dumpsys wifi | grep -m 1 'mWifiInfo'"))
                            }
                        }
                    } catch (e: Exception) {
                        "Diagnostika selhala: ${e.message}"
                    } finally {
                        busy = false
                    }
                }
            }
        }
        if (report.isNotEmpty()) Text(report)
    }

    AcidCard(Section.SERVICE, phase, "Záloha druhého telefonu sem") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        var status by remember { mutableStateOf("") }
        Text(
            "Stáhne soubory ze sdíleného úložiště, seznam aplikací a nastavení " +
                "do zálohovacího balíčku v tomto telefonu. Soukromá data aplikací " +
                "bez rootu sandbox nepustí."
        )
        AcidButton(Section.SERVICE, phase, "Zálohovat druhý telefon") {
            scope.launch {
                status = try {
                    val file = withContext(Dispatchers.IO) {
                        Migration.backupOtherPhone(context, client) { msg ->
                            scope.launch { status = msg }
                        }
                    }
                    BackupHistory.add(
                        context,
                        BackupHistoryEntry(
                            System.currentTimeMillis(), file.name, file.length(),
                            "Druhý telefon", "záloha do hostitele",
                        ),
                    )
                    "Záloha hotová: ${file.absolutePath}"
                } catch (e: Exception) {
                    "Záloha selhala: ${e.message}"
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Bezdrátově

@Composable
private fun WirelessTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var devices by remember { mutableStateOf(DeviceRegistry.wireless(context)) }
    var name by remember { mutableStateOf("Druhý telefon") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("5555") }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    fun connect(device: WirelessDevice) {
        busy = true
        status = "Připojuju ${device.host}:${device.port}…"
        scope.launch {
            try {
                val client = withContext(Dispatchers.IO) {
                    AdbClient(
                        SocketTransport(device.host, device.port),
                        AdbKey.loadOrCreate(context),
                    ).apply { connect() }
                }
                ServiceSession.disconnect()
                ServiceSession.adb = client
                ServiceSession.description = "${device.name} (${device.host}:${device.port})"
                ServiceSession.info = withContext(Dispatchers.IO) {
                    runCatching { Migration.deviceInfo(client) }.getOrNull()
                }
                val info = ServiceSession.info
                status = "Připojeno bezdrátově: ${info?.manufacturer} ${info?.model} " +
                    "(${info?.codename}), Android ${info?.android}."
            } catch (e: Exception) {
                status = "Bezdrátové připojení selhalo: ${e.message}\n" +
                    "Zkontroluj, že druhý telefon má adbd v TCP režimu (port 5555) " +
                    "a oba telefony jsou na stejné Wi-Fi."
            } finally {
                busy = false
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Bezdrátové ADB telefon–telefon") {
        Text(
            "Druhý telefon musí mít adbd v TCP režimu. Jednou ho přepneš přes USB: " +
                "připoj ho OTG kabelem a v záložce Shell spusť příkaz níže, " +
                "nebo na něm (s rootem/Shizuku) zapni bezdrátové ladění a přepni " +
                "adbd na port 5555. Pak už kabel nepotřebuješ. Párování přes " +
                "kód/QR z Androidu 11 (TLS) zatím neumíme – TCP režim po USB " +
                "přepnutí je spolehlivá cesta."
        )
        var tcpPort by remember { mutableStateOf("5555") }
        OutlinedTextField(
            value = tcpPort, onValueChange = { tcpPort = it.filter { c -> c.isDigit() }.take(5) },
            label = { Text("TCP port adbd (libovolný, výchozí 5555)") },
            modifier = Modifier.fillMaxWidth(),
        )
        AcidOutlinedButton("Přepnout připojený telefon na TCP port", onClick = {
            val client = ServiceSession.adb
            if (client == null) {
                status = "Nejdřív připoj druhý telefon přes USB v záložce Zařízení."
            } else {
                scope.launch {
                    status = try {
                        withContext(Dispatchers.IO) {
                            val chosen = tcpPort.toIntOrNull()?.takeIf { it in 1024..65535 }
                                ?: throw IllegalStateException("Port musí být 1024–65535.")
                            client.shell(
                                "setprop service.adb.tcp.port $chosen; stop adbd; start adbd"
                            )
                        }
                        port = tcpPort
                        "adbd přepnuto na zvolený port. Odpoj kabel, zjisti IP druhého " +
                            "telefonu (Nastavení → O telefonu → Stav) a připoj se níže."
                    } catch (e: Exception) {
                        "Přepnutí selhalo: ${e.message}"
                    }
                }
            }
        })
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Název zařízení") }, modifier = Modifier.fillMaxWidth(),
        )
        Row {
            OutlinedTextField(
                value = host, onValueChange = { host = it },
                label = { Text("IP adresa") },
                modifier = Modifier.weight(2f).padding(end = 8.dp),
            )
            OutlinedTextField(
                value = port, onValueChange = { port = it.filter { c -> c.isDigit() } },
                label = { Text("Port") },
                modifier = Modifier.weight(1f),
            )
        }
        Row {
            AcidButton(Section.SERVICE, phase, if (busy) "Připojuju…" else "Připojit") {
                val portNumber = port.toIntOrNull()
                if (host.isBlank() || portNumber == null) {
                    status = "Zadej IP adresu a port."
                } else if (!busy) {
                    val device = WirelessDevice(name.ifBlank { "Telefon" }, host.trim(), portNumber)
                    DeviceRegistry.addWireless(context, device)
                    devices = DeviceRegistry.wireless(context)
                    connect(device)
                }
            }
        }
        if (devices.isNotEmpty()) {
            Text("Uložená zařízení:", style = MaterialTheme.typography.titleLarge)
            devices.forEach { device ->
                InfoRow(device.name, "${device.host}:${device.port}")
                Row {
                    AcidOutlinedButton("Připojit", onClick = { if (!busy) connect(device) })
                    AcidOutlinedButton("Smazat", onClick = {
                        DeviceRegistry.removeWireless(context, device)
                        devices = DeviceRegistry.wireless(context)
                    })
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Migrace

@Composable
private fun MigrationTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val client = ServiceSession.adb

    val pushLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || client == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            status = try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "zaloha.zip"
                val temp = File(context.cacheDir, name)
                val count = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Balíček nejde přečíst.")
                    Migration.pushBackupFiles(client, temp) { msg ->
                        scope.launch { status = "Migruju: $msg" }
                    }
                }
                "Migrace hotová: $count souborů nahráno do druhého telefonu."
            } catch (e: Exception) {
                "Migrace selhala: ${e.message}"
            } finally {
                busy = false
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Migrace telefon→telefon") {
        Text(
            "Postup: 1) Připoj zdrojový telefon a v záložce Diagnostika ho " +
                "zálohuj sem. 2) Připoj cílový telefon (USB nebo bezdrátově). " +
                "3) Vyber zálohovací balíček a nahraj soubory do cíle. " +
                "Kontakty obnovíš v cíli přes záložku PC (obnova zálohy) " +
                "nebo desktop."
        )
        if (client == null) {
            NotConnected()
        } else {
            InfoRow("Cíl migrace", ServiceSession.description)
            AcidButton(
                Section.SERVICE, phase,
                if (busy) "Migruju…" else "Vybrat balíček a migrovat sem",
            ) {
                if (!busy) pushLauncher.launch(arrayOf("application/zip", "*/*"))
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Protokol

@Composable
private fun ProtocolTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var customer by remember { mutableStateOf("") }
    var fault by remember { mutableStateOf("") }
    var work by remember { mutableStateOf("") }
    var checks by remember { mutableStateOf(mapOf<String, Boolean>()) }
    var status by remember { mutableStateOf("") }
    val info = ServiceSession.info

    val checkItems = listOf(
        "Displej a dotyk", "Baterie a nabíjení", "Reproduktor a mikrofon",
        "Kamery", "Wi-Fi a mobilní síť", "Tlačítka a vibrace",
        "USB konektor", "Senzory",
    )

    fun buildProtocol(): JSONObject {
        val checksJson = JSONObject()
        checkItems.forEach { checksJson.put(it, checks[it] == true) }
        return JSONObject()
            .put("format", "acid-flash-service-protocol")
            .put("created", System.currentTimeMillis())
            .put("customer", customer)
            .put("fault", fault)
            .put("work", work)
            .put("checks", checksJson)
            .put("device", JSONObject()
                .put("model", info?.model ?: "")
                .put("manufacturer", info?.manufacturer ?: "")
                .put("codename", info?.codename ?: "")
                .put("android", info?.android ?: "")
                .put("serial", info?.serial ?: ""))
    }

    AcidCard(Section.SERVICE, phase, "Servisní režim a protokol") {
        if (info != null) {
            InfoRow("Zařízení", "${info.manufacturer} ${info.model} (${info.codename})")
            InfoRow("Android", info.android)
            InfoRow("Sériové číslo", info.serial.ifBlank { "?" })
        } else {
            Text("Připoj druhý telefon, údaje se vyplní samy.")
        }
        OutlinedTextField(
            value = customer, onValueChange = { customer = it },
            label = { Text("Zákazník") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = fault, onValueChange = { fault = it },
            label = { Text("Popis závady") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = work, onValueChange = { work = it },
            label = { Text("Provedená práce") }, modifier = Modifier.fillMaxWidth(),
        )
        Text("Kontrola funkcí:", style = MaterialTheme.typography.titleLarge)
        checkItems.forEach { item ->
            Row {
                Checkbox(
                    checked = checks[item] == true,
                    onCheckedChange = { checks = checks + (item to it) },
                )
                Text(item, Modifier.padding(top = 12.dp))
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Uložit protokol") {
                ServiceProtocol.save(context, buildProtocol())
                status = "Protokol uložen."
            }
            AcidOutlinedButton("Sdílet protokol", onClick = {
                val protocol = buildProtocol()
                ServiceProtocol.save(context, protocol)
                val text = buildString {
                    appendLine("SERVISNÍ PROTOKOL ACID FLASH")
                    appendLine("Zařízení: ${info?.manufacturer} ${info?.model} (${info?.codename})")
                    appendLine("Android: ${info?.android}, sériové číslo: ${info?.serial}")
                    appendLine("Zákazník: $customer")
                    appendLine("Závada: $fault")
                    appendLine("Práce: $work")
                    appendLine("Kontrola:")
                    checkItems.forEach {
                        appendLine("  ${if (checks[it] == true) "[x]" else "[ ]"} $it")
                    }
                }
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "Servisní protokol ACID FLASH")
                    putExtra(Intent.EXTRA_TEXT, text)
                }
                runCatching {
                    context.startActivity(Intent.createChooser(intent, "Sdílet protokol"))
                }
            })
            AcidOutlinedButton("Načíst poslední", onClick = {
                val last = ServiceProtocol.last(context)
                if (last == null) {
                    status = "Žádný uložený protokol."
                } else {
                    customer = last.optString("customer")
                    fault = last.optString("fault")
                    work = last.optString("work")
                    val savedChecks = last.optJSONObject("checks")
                    checks = checkItems.associateWith {
                        savedChecks?.optBoolean(it, false) == true
                    }
                    status = "Poslední protokol načten."
                }
            })
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- ROM katalogy

@Composable
private fun RomCatalogTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var codename by remember { mutableStateOf(ServiceSession.info?.codename ?: "") }
    var result by remember { mutableStateOf("") }
    var links by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    fun search() {
        val query = codename.trim().lowercase()
        if (query.isEmpty()) {
            result = "Zadej codename zařízení (např. z připojeného telefonu)."
            return
        }
        scope.launch {
            val found = mutableListOf<Pair<String, String>>()
            val text = StringBuilder()
            withContext(Dispatchers.IO) {
                // ROM zdroje (rom_sources.json: sources[] s homepage a url_patterns)
                runCatching {
                    val rom = Catalogs.json(context, "rom_sources.json")
                    val sources = rom.optJSONArray("sources")
                    text.appendLine("ROM zdroje pro $query:")
                    if (sources != null) {
                        for (i in 0 until sources.length()) {
                            val source = sources.getJSONObject(i)
                            val name = source.optString("name")
                            val homepage = source.optString("homepage")
                            if (homepage.isNotBlank()) {
                                found += "$name (ROM)" to homepage
                            }
                            val patterns = source.optJSONArray("url_patterns")
                            if (patterns != null) {
                                for (j in 0 until patterns.length()) {
                                    val pattern = patterns.optString(j)
                                    if (pattern.contains("{codename}")) {
                                        found += "$name buildy pro $query" to
                                            pattern.replace("{codename}", query)
                                                .replace("{branch}", "14.0")
                                    }
                                }
                            }
                            text.appendLine("• $name")
                        }
                    }
                }
                // Recovery a root nástroje (recovery_catalog.json: tools{...device_page})
                runCatching {
                    val recovery = Catalogs.json(context, "recovery_catalog.json")
                    val tools = recovery.optJSONObject("tools")
                    text.appendLine()
                    text.appendLine("Recovery a root:")
                    if (tools != null) {
                        for (key in tools.keys()) {
                            val tool = tools.optJSONObject(key) ?: continue
                            val name = tool.optString("name", key)
                            val devicePage = tool.optString("device_page")
                            if (devicePage.isNotBlank()) {
                                found += "$name pro $query" to
                                    devicePage.replace("{codename}", query)
                            }
                            text.appendLine("• $name")
                        }
                    }
                }
            }
            links = found.distinctBy { it.second }.take(40)
            result = text.toString().ifBlank { "V offline katalozích nic pro $query." } +
                "\nOdkazy se otevírají v prohlížeči; stahuj jen EU/Global verze " +
                "a ověřuj hashe jako na desktopu."
        }
    }

    AcidCard(Section.SERVICE, phase, "ROM a recovery podle zařízení") {
        ServiceSession.info?.let { info ->
            InfoRow("Připojené zařízení", "${info.model} (${info.codename})")
        }
        OutlinedTextField(
            value = codename, onValueChange = { codename = it },
            label = { Text("Codename zařízení") }, modifier = Modifier.fillMaxWidth(),
        )
        AcidButton(Section.SERVICE, phase, "Hledat v offline katalozích") { search() }
        links.forEach { (name, url) ->
            AcidOutlinedButton(name, onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }
            })
            Text(url, style = MaterialTheme.typography.bodyMedium, color = Color(0xFF9FB8AA))
        }
        if (result.isNotEmpty()) Text(result)
    }
}

// ---------------------------------------------------------------- Obrazovka

@Composable
private fun ScreenTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var live by remember { mutableStateOf(false) }
    var recordSeconds by remember { mutableStateOf("30") }
    var shots by remember { mutableStateOf(0) }
    val client = ServiceSession.adb

    fun saveShot(png: ByteArray): File {
        val dir = File(context.getExternalFilesDir(null), "snimky").apply { mkdirs() }
        return File(dir, "snimek-${System.currentTimeMillis()}.png").apply { writeBytes(png) }
    }

    AcidCard(Section.SERVICE, phase, "Snímky obrazovky druhého telefonu") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        Text("Bez limitu počtu. Snímky se ukládají do tohoto telefonu (složka snimky).")
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Pořídit snímek") {
                scope.launch {
                    status = try {
                        val file = withContext(Dispatchers.IO) { saveShot(client.screenshotPng()) }
                        frame = BitmapFactory.decodeFile(file.absolutePath)
                        shots++
                        "Snímek $shots uložen: ${file.absolutePath}"
                    } catch (e: Exception) { "Snímek selhal: ${e.message}" }
                }
            }
            if (!live) {
                AcidOutlinedButton("Živý screencast", onClick = {
                    live = true
                    scope.launch {
                        while (live) {
                            try {
                                val png = withContext(Dispatchers.IO) { client.screenshotPng() }
                                frame = BitmapFactory.decodeByteArray(png, 0, png.size)
                            } catch (e: Exception) {
                                status = "Screencast přerušen: ${e.message}"
                                live = false
                            }
                            kotlinx.coroutines.delay(700)
                        }
                    }
                })
            } else {
                AcidOutlinedButton("Zastavit screencast", onClick = { live = false })
            }
        }
        frame?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = "Obrazovka druhého telefonu",
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp),
                contentScale = ContentScale.Fit,
            )
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Záznam obrazovky do videa") {
        if (client == null) {
            NotConnected()
            return@AcidCard
        }
        OutlinedTextField(
            value = recordSeconds,
            onValueChange = { recordSeconds = it.filter { c -> c.isDigit() }.take(3) },
            label = { Text("Délka záznamu (sekund, max 180)") },
            modifier = Modifier.fillMaxWidth(),
        )
        AcidButton(Section.SERVICE, phase, "Nahrát video z druhého telefonu") {
            val seconds = recordSeconds.toIntOrNull()?.coerceIn(1, 180) ?: 30
            scope.launch {
                status = try {
                    status = "Nahrávám $seconds s na druhém telefonu…"
                    val file = withContext(Dispatchers.IO) {
                        val remote = "/sdcard/acid-zaznam-${System.currentTimeMillis()}.mp4"
                        client.shell("screenrecord --time-limit $seconds \"$remote\"")
                        val dir = File(context.getExternalFilesDir(null), "videa")
                            .apply { mkdirs() }
                        val target = File(dir, remote.substringAfterLast('/'))
                        client.pullFile(remote, target)
                        runCatching { client.shell("rm \"$remote\"") }
                        target
                    }
                    "Video uloženo: ${file.absolutePath} (${file.length() / 1024} KB)"
                } catch (e: Exception) { "Záznam selhal: ${e.message}" }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ---------------------------------------------------------------- Zálohy

@Composable
private fun BackupsTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var entries by remember { mutableStateOf<List<RemoteTools.BackupEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<File?>(null) }
    val client = ServiceSession.adb

    fun inspect(file: File) {
        selected = file
        scope.launch {
            try {
                entries = withContext(Dispatchers.IO) { RemoteTools.inspectBackup(file) }
                status = "${file.name}: ${entries.size} položek, ${file.length() / 1024} KB"
            } catch (e: Exception) {
                entries = emptyList()
                status = "Zálohu nejde prohlédnout: ${e.message}"
            }
        }
    }

    val pickLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "zaloha.zip"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Soubor nejde přečíst.")
                }
                inspect(temp)
            } catch (e: Exception) { status = "Načtení zálohy selhalo: ${e.message}" }
        }
    }

    AcidCard(Section.SERVICE, phase, "Záloha druhého telefonu") {
        if (client == null) {
            NotConnected()
        } else {
            Text(
                "Vytvoří zálohovací balíček (soubory ze sdíleného úložiště, " +
                    "seznam aplikací, nastavení) v tomto telefonu."
            )
            AcidButton(Section.SERVICE, phase, if (busy) "Zálohuju…" else "Vytvořit zálohu") {
                if (!busy) {
                    busy = true
                    scope.launch {
                        try {
                            val file = withContext(Dispatchers.IO) {
                                Migration.backupOtherPhone(context, client) { msg ->
                                    scope.launch { status = msg }
                                }
                            }
                            BackupHistory.add(
                                context,
                                BackupHistoryEntry(
                                    System.currentTimeMillis(), file.name, file.length(),
                                    "Druhý telefon", "záloha do hostitele",
                                ),
                            )
                            inspect(file)
                            status = "Záloha hotová: ${file.absolutePath}"
                        } catch (e: Exception) {
                            status = "Záloha selhala: ${e.message}"
                        } finally { busy = false }
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Prohlížení, rozbalení a obnova zálohy") {
        AcidOutlinedButton("Vybrat zálohovací balíček (ZIP)", onClick = {
            pickLauncher.launch(arrayOf("application/zip", "*/*"))
        })
        selected?.let { file ->
            InfoRow("Balíček", file.name)
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Rozbalit sem", onClick = {
                    scope.launch {
                        status = try {
                            val dir = File(
                                context.getExternalFilesDir(null),
                                "rozbalene-zalohy/${file.nameWithoutExtension}",
                            )
                            val count = withContext(Dispatchers.IO) {
                                RemoteTools.extractBackup(file, dir)
                            }
                            "Rozbaleno $count souborů do ${dir.absolutePath}"
                        } catch (e: Exception) { "Rozbalení selhalo: ${e.message}" }
                    }
                })
                if (client != null) {
                    AcidOutlinedButton("Obnovit soubory do druhého telefonu", onClick = {
                        if (!busy) {
                            busy = true
                            scope.launch {
                                status = try {
                                    val count = withContext(Dispatchers.IO) {
                                        Migration.pushBackupFiles(client, file) { msg ->
                                            scope.launch { status = "Obnovuju: $msg" }
                                        }
                                    }
                                    "Obnova hotová: $count souborů nahráno do druhého telefonu."
                                } catch (e: Exception) {
                                    "Obnova selhala: ${e.message}"
                                } finally { busy = false }
                            }
                        }
                    })
                }
            }
        }
        if (entries.isNotEmpty()) {
            Text("Obsah balíčku (${entries.size}):", style = MaterialTheme.typography.titleLarge)
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                entries.take(300).forEach { entry ->
                    InfoRow(
                        entry.name,
                        if (entry.isDirectory) "složka" else "${entry.size / 1024} KB",
                    )
                }
                if (entries.size > 300) Text("… a dalších ${entries.size - 300} položek")
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}
