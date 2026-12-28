package cz.acidflash.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import cz.acidflash.app.core.AppEntry
import cz.acidflash.app.core.AppPermissions
import cz.acidflash.app.core.AppTrackers
import cz.acidflash.app.core.BackupHistory
import cz.acidflash.app.core.BackupSchedule
import cz.acidflash.app.core.BackupTarget
import cz.acidflash.app.core.Catalogs
import cz.acidflash.app.core.DAY_NAMES
import cz.acidflash.app.core.Macro
import cz.acidflash.app.core.MacroMode
import cz.acidflash.app.core.MacroRunner
import cz.acidflash.app.core.MacroStore
import cz.acidflash.app.core.PairingStore
import cz.acidflash.app.core.PcClient
import cz.acidflash.app.core.PermState
import cz.acidflash.app.core.ReleaseInfo
import cz.acidflash.app.core.ScheduleReceiver
import cz.acidflash.app.core.ScheduleStore
import cz.acidflash.app.core.ScheduledMacro
import cz.acidflash.app.core.Scheduler
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.SettingsBackup
import cz.acidflash.app.core.Shell
import cz.acidflash.app.core.TRACKERS
import cz.acidflash.app.core.TrackerScan
import cz.acidflash.app.core.Updates
import cz.acidflash.app.core.daysLabel
import cz.acidflash.app.core.nextRunMillis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val EXPERT_TABS = listOf(
    "Makra", "Plánování", "Oprávnění", "Trackery", "Aktualizace", "PC a zálohy", "Nastavení",
)

private fun formatDateTime(millis: Long): String =
    SimpleDateFormat("d. M. HH:mm", Locale("cs", "CZ")).format(Date(millis))

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

/** Expertní sekce: makra, plánování, oprávnění, trackery, aktualizace, PC, nastavení. */
@Composable
fun ExpertScreen(phase: Float) {
    var tab by remember { mutableStateOf(0) }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            EXPERT_TABS.forEachIndexed { index, title ->
                FilterChip(
                    selected = tab == index,
                    onClick = { tab = index },
                    label = { Text(title) },
                    modifier = Modifier.padding(end = 8.dp, bottom = 4.dp),
                )
            }
        }
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when (tab) {
                0 -> MacrosTab(phase)
                1 -> ScheduleTab(phase)
                2 -> PermissionsTab(phase)
                3 -> TrackersTab(phase)
                4 -> UpdatesTab(phase)
                5 -> PcBackupTab(phase)
                else -> SettingsTab(phase)
            }
        }
    }
}

@Composable
private fun CheckRowExpert(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, Modifier.padding(top = 12.dp))
    }
}

@Composable
private fun DayChips(mask: Int, onChange: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState())) {
        DAY_NAMES.forEachIndexed { index, name ->
            FilterChip(
                selected = mask == 0 || mask and (1 shl index) != 0,
                onClick = {
                    val current = if (mask == 0) 0x7F else mask
                    onChange(current xor (1 shl index))
                },
                label = { Text(name) },
                modifier = Modifier.padding(end = 6.dp),
            )
        }
    }
    Text(
        "Dny: ${daysLabel(mask)}",
        style = MaterialTheme.typography.bodyMedium,
        color = Color(0xFF9FB8AA),
    )
}

@Composable
private fun TimeFields(
    hour: String,
    minute: String,
    onHour: (String) -> Unit,
    onMinute: (String) -> Unit,
) {
    Row {
        OutlinedTextField(
            value = hour,
            onValueChange = { onHour(it.filter { c -> c.isDigit() }.take(2)) },
            label = { Text("Hodina") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        OutlinedTextField(
            value = minute,
            onValueChange = { onMinute(it.filter { c -> c.isDigit() }.take(2)) },
            label = { Text("Minuta") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.weight(1f),
        )
    }
}

// ---------------------------------------------------------------- Makra

@Composable
private fun MacrosTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var macros by remember { mutableStateOf(MacroStore.list(context)) }
    var history by remember { mutableStateOf(MacroStore.history(context)) }
    var output by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<Macro?>(null) }
    var name by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(MacroMode.AUTO) }
    var confirm by remember { mutableStateOf(false) }
    var pendingRun by remember { mutableStateOf<Macro?>(null) }

    fun runMacro(macro: Macro) {
        output = "Spouštím ${macro.name}…"
        scope.launch {
            val result = withContext(Dispatchers.IO) { MacroRunner.run(context, macro) }
            history = MacroStore.history(context)
            output = "${macro.name} (kód ${result.code}):\n" +
                result.output.ifBlank { "(bez výstupu)" }
        }
    }

    pendingRun?.let { macro ->
        AlertDialog(
            onDismissRequest = { pendingRun = null },
            title = { Text("Spustit makro?") },
            text = { Text("${macro.name}\n\n${macro.command}") },
            confirmButton = {
                TextButton(onClick = { pendingRun = null; runMacro(macro) }) {
                    Text("Spustit")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRun = null }) { Text("Zrušit") }
            },
        )
    }

    AcidCard(Section.EXPERT, phase, "Vlastní příkazy a makra") {
        Text(
            "Ulož si shell příkazy pro běžný shell, Shizuku nebo root a spouštěj " +
                "je jedním kliknutím. Makra jdou i naplánovat v záložce Plánování."
        )
        if (macros.isEmpty()) Text("Zatím žádná makra.")
        macros.forEach { macro ->
            InfoRow(macro.name, "${macro.mode.title}${if (macro.confirm) " · s potvrzením" else ""}")
            Text(
                macro.command,
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF9FB8AA),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.EXPERT, phase, "Spustit") {
                    if (macro.confirm) pendingRun = macro else runMacro(macro)
                }
                AcidOutlinedButton("Upravit", onClick = {
                    editing = macro
                    name = macro.name
                    command = macro.command
                    mode = macro.mode
                    confirm = macro.confirm
                })
                AcidOutlinedButton("Smazat", onClick = {
                    MacroStore.remove(context, macro)
                    macros = MacroStore.list(context)
                })
            }
        }
        if (output.isNotEmpty()) Text(output)
    }

    AcidCard(Section.EXPERT, phase, if (editing == null) "Nové makro" else "Upravit makro") {
        OutlinedTextField(
            value = name, onValueChange = { name = it },
            label = { Text("Název makra") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = command, onValueChange = { command = it },
            label = { Text("Příkaz") }, modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            MacroMode.entries.forEach { item ->
                FilterChip(
                    selected = mode == item,
                    onClick = { mode = item },
                    label = { Text(item.title) },
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        CheckRowExpert("Před spuštěním se zeptat", confirm) { confirm = it }
        Row {
            AcidButton(Section.EXPERT, phase, "Uložit makro") {
                if (name.isBlank() || command.isBlank()) {
                    output = "Vyplň název i příkaz."
                } else {
                    val macro = editing?.copy(
                        name = name.trim(), command = command.trim(),
                        mode = mode, confirm = confirm,
                    ) ?: Macro.new(name.trim(), command.trim(), mode, confirm)
                    MacroStore.save(context, macro)
                    macros = MacroStore.list(context)
                    editing = null
                    name = ""
                    command = ""
                    confirm = false
                    output = "Makro uloženo."
                }
            }
            if (editing != null) {
                AcidOutlinedButton("Zrušit úpravu", onClick = {
                    editing = null
                    name = ""
                    command = ""
                })
            }
        }
        AcidOutlinedButton("Přidat předvolená makra", onClick = {
            val existing = macros.map { it.name }.toSet()
            MacroStore.PRESETS.filter { it.name !in existing }.forEach {
                MacroStore.save(context, it.copy(id = java.util.UUID.randomUUID().toString()))
            }
            macros = MacroStore.list(context)
            output = "Předvolby přidány."
        })
    }

    AcidCard(Section.EXPERT, phase, "Historie spuštění") {
        if (history.isEmpty()) Text("Zatím nic neběželo.")
        history.take(15).forEach { entry ->
            InfoRow(
                "${formatDateTime(entry.time)} ${entry.name}",
                "kód ${entry.code} · ${entry.mode.title}",
            )
            if (entry.output.isNotBlank()) {
                Text(
                    entry.output.take(300),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF9FB8AA),
                )
            }
        }
        if (history.isNotEmpty()) {
            AcidOutlinedButton("Vymazat historii", onClick = {
                MacroStore.clearHistory(context)
                history = emptyList()
            })
        }
    }
}

// ---------------------------------------------------------------- Plánování

@Composable
private fun ScheduleTab(phase: Float) {
    val context = LocalContext.current
    var schedule by remember { mutableStateOf(ScheduleStore.backupSchedule(context)) }
    var hour by remember { mutableStateOf(schedule.hour.toString()) }
    var minute by remember { mutableStateOf("%02d".format(schedule.minute)) }
    var status by remember { mutableStateOf("") }
    var scheduled by remember { mutableStateOf(ScheduleStore.scheduledMacros(context)) }
    val macros = remember { MacroStore.list(context) }
    var selectedMacroId by remember { mutableStateOf(macros.firstOrNull()?.id ?: "") }
    var macroHour by remember { mutableStateOf("3") }
    var macroMinute by remember { mutableStateOf("00") }
    var macroDays by remember { mutableStateOf(0) }

    fun nextText(): String {
        val next = Scheduler.nextTrigger(context)
        return if (next == null) "Nic není naplánováno."
        else "Příští úloha: ${Scheduler.formatTime(next)}"
    }
    var nextInfo by remember { mutableStateOf(nextText()) }

    AcidCard(Section.EXPERT, phase, "Automatická záloha") {
        Text(
            "Záloha se vytvoří sama v nastavený čas a odešle do aktivního PC " +
                "nebo uloží na úložiště. Budík je nepřesný, Android ho může kvůli " +
                "úspoře baterie o pár minut posunout."
        )
        Row {
            Text("Zapnuto", Modifier.padding(top = 12.dp, end = 12.dp))
            Switch(
                checked = schedule.enabled,
                onCheckedChange = { schedule = schedule.copy(enabled = it) },
            )
        }
        TimeFields(hour, minute, { hour = it }, { minute = it })
        DayChips(schedule.daysMask) { schedule = schedule.copy(daysMask = it) }
        Text("Cíl zálohy:", style = MaterialTheme.typography.bodyMedium)
        BackupTarget.entries.forEach { target ->
            Row {
                RadioButton(
                    selected = schedule.target == target,
                    onClick = { schedule = schedule.copy(target = target) },
                )
                Text(target.title, Modifier.padding(top = 12.dp))
            }
        }
        CheckRowExpert("Kontakty", schedule.contacts) {
            schedule = schedule.copy(contacts = it)
        }
        CheckRowExpert("SMS", schedule.sms) { schedule = schedule.copy(sms = it) }
        CheckRowExpert("Historie hovorů", schedule.calls) {
            schedule = schedule.copy(calls = it)
        }
        CheckRowExpert("Seznam aplikací", schedule.apps) {
            schedule = schedule.copy(apps = it)
        }
        CheckRowExpert("Soubory (DCIM, Download, Documents)", schedule.files) {
            schedule = schedule.copy(files = it)
        }
        AcidButton(Section.EXPERT, phase, "Uložit plán zálohy") {
            val h = hour.toIntOrNull()
            val m = minute.toIntOrNull()
            if (h == null || h !in 0..23 || m == null || m !in 0..59) {
                status = "Zadej platný čas (hodina 0–23, minuta 0–59)."
            } else {
                schedule = schedule.copy(hour = h, minute = m)
                ScheduleStore.saveBackupSchedule(context, schedule)
                nextInfo = nextText()
                status = if (schedule.enabled) {
                    "Plán uložen. Příští záloha: " + Scheduler.formatTime(
                        nextRunMillis(h, m, schedule.daysMask, System.currentTimeMillis())
                    )
                } else {
                    "Automatická záloha je vypnutá."
                }
            }
        }
        Text(ScheduleReceiver.batteryHint(), color = Color(0xFF9FB8AA))
        AcidOutlinedButton("Nastavení baterie aplikace", onClick = {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:${context.packageName}"),
                    )
                )
            }
        })
        if (status.isNotEmpty()) Text(status)
        Text(nextInfo, color = Color(0xFF9FB8AA))
    }

    AcidCard(Section.EXPERT, phase, "Plánovaná makra") {
        if (macros.isEmpty()) {
            Text("Nejdřív si vytvoř makro v záložce Makra.")
        } else {
            Text("Makro:")
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                macros.forEach { macro ->
                    FilterChip(
                        selected = selectedMacroId == macro.id,
                        onClick = { selectedMacroId = macro.id },
                        label = { Text(macro.name) },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                }
            }
            TimeFields(macroHour, macroMinute, { macroHour = it }, { macroMinute = it })
            DayChips(macroDays) { macroDays = it }
            AcidButton(Section.EXPERT, phase, "Naplánovat makro") {
                val h = macroHour.toIntOrNull()
                val m = macroMinute.toIntOrNull()
                if (selectedMacroId.isEmpty() || h == null || h !in 0..23 ||
                    m == null || m !in 0..59
                ) {
                    status = "Vyber makro a zadej platný čas."
                } else {
                    ScheduleStore.saveScheduledMacro(
                        context, ScheduledMacro.new(selectedMacroId, h, m, macroDays)
                    )
                    scheduled = ScheduleStore.scheduledMacros(context)
                    nextInfo = nextText()
                    status = "Makro naplánováno."
                }
            }
            Text(
                "Makra s potvrzením se automaticky nespustí, jen přijde notifikace.",
                color = Color(0xFF9FB8AA),
            )
        }
        scheduled.forEach { item ->
            val macroName = macros.firstOrNull { it.id == item.macroId }?.name ?: "(smazané makro)"
            InfoRow(
                macroName,
                "%02d:%02d · %s".format(item.hour, item.minute, daysLabel(item.daysMask)),
            )
            Row {
                Switch(
                    checked = item.enabled,
                    onCheckedChange = { enabled ->
                        ScheduleStore.saveScheduledMacro(context, item.copy(enabled = enabled))
                        scheduled = ScheduleStore.scheduledMacros(context)
                        nextInfo = nextText()
                    },
                )
                AcidOutlinedButton("Smazat", onClick = {
                    ScheduleStore.removeScheduledMacro(context, item)
                    scheduled = ScheduleStore.scheduledMacros(context)
                    nextInfo = nextText()
                })
            }
        }
    }
}

// ---------------------------------------------------------------- Oprávnění

@Composable
private fun PermissionsTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var includeSystem by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var apps by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    var selected by remember { mutableStateOf<AppEntry?>(null) }
    var permissions by remember { mutableStateOf<List<PermState>>(emptyList()) }
    var appOps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val canModify = remember { AppPermissions.canModify() }

    fun loadApps() {
        scope.launch {
            apps = withContext(Dispatchers.IO) {
                AppPermissions.listApps(context, includeSystem)
            }
        }
    }
    remember { loadApps(); true }

    fun selectApp(app: AppEntry) {
        selected = app
        appOps = emptyList()
        scope.launch {
            permissions = withContext(Dispatchers.IO) {
                AppPermissions.permissionsOf(context, app.packageName)
            }
        }
    }

    AcidCard(Section.EXPERT, phase, "Oprávnění aplikací") {
        Text(
            if (canModify) {
                "Shizuku/root je dostupné – oprávnění a App Ops jdou měnit přímo tady."
            } else {
                "Bez Shizuku/rootu jde jen přehled; změnu uděláš v nastavení aplikace. " +
                    "Shizuku zapneš v záložce Nástroje."
            }
        )
        OutlinedTextField(
            value = filter, onValueChange = { filter = it },
            label = { Text("Hledat aplikaci") }, modifier = Modifier.fillMaxWidth(),
        )
        CheckRowExpert("Zobrazit i systémové aplikace", includeSystem) {
            includeSystem = it
            loadApps()
        }
        val visible = apps.filter {
            filter.isBlank() || it.label.contains(filter, true) ||
                it.packageName.contains(filter, true)
        }
        Text("Aplikací: ${visible.size}", color = Color(0xFF9FB8AA))
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            visible.take(150).forEach { app ->
                Row(Modifier.fillMaxWidth()) {
                    AcidOutlinedButton(
                        app.label,
                        modifier = Modifier.weight(1f),
                        onClick = { selectApp(app) },
                    )
                }
                Text(
                    app.packageName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF9FB8AA),
                )
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    selected?.let { app ->
        AcidCard(Section.EXPERT, phase, app.label) {
            InfoRow("Balíček", app.packageName)
            AcidOutlinedButton("Otevřít nastavení aplikace", onClick = {
                runCatching {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${app.packageName}"),
                        )
                    )
                }
            })
            Text(
                "Oprávnění (${permissions.size}), nebezpečná nahoře:",
                style = MaterialTheme.typography.titleLarge,
            )
            if (permissions.isEmpty()) Text("Aplikace žádná oprávnění nežádá.")
            permissions.forEach { perm ->
                InfoRow(
                    perm.name.removePrefix("android.permission."),
                    (if (perm.granted) "povoleno" else "zakázáno") +
                        if (perm.dangerous) " · nebezpečné" else "",
                )
                if (canModify && perm.dangerous) {
                    Row {
                        AcidOutlinedButton("Povolit", onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    AppPermissions.setPermission(
                                        app.packageName, perm.name, grant = true
                                    )
                                }
                                status = "Povolit ${perm.name}: kód ${result.code} ${result.output}"
                                selectApp(app)
                            }
                        })
                        AcidOutlinedButton("Odebrat", onClick = {
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    AppPermissions.setPermission(
                                        app.packageName, perm.name, grant = false
                                    )
                                }
                                status = "Odebrat ${perm.name}: kód ${result.code} ${result.output}"
                                selectApp(app)
                            }
                        })
                    }
                }
            }

            Text("App Ops", style = MaterialTheme.typography.titleLarge)
            AcidButton(Section.EXPERT, phase, "Načíst App Ops") {
                scope.launch {
                    val (ops, raw) = withContext(Dispatchers.IO) {
                        AppPermissions.appOps(app.packageName)
                    }
                    appOps = ops
                    status = if (ops.isEmpty()) {
                        "App Ops se nepodařilo přečíst (potřeba Shizuku/root).\n$raw"
                    } else {
                        "Načteno ${ops.size} operací."
                    }
                }
            }
            appOps.forEach { (op, opMode) ->
                InfoRow(op, opMode)
                if (canModify) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf("allow", "ignore", "deny", "default").forEach { newMode ->
                            AcidOutlinedButton(newMode, onClick = {
                                scope.launch {
                                    val result = withContext(Dispatchers.IO) {
                                        AppPermissions.setAppOp(app.packageName, op, newMode)
                                    }
                                    status = "AppOp $op → $newMode: kód ${result.code} ${result.output}"
                                    val (ops, _) = withContext(Dispatchers.IO) {
                                        AppPermissions.appOps(app.packageName)
                                    }
                                    appOps = ops
                                }
                            })
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Trackery

@Composable
private fun TrackersTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf(TrackerScan.cachedResults(context)) }
    var includeSystem by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<AppTrackers?>(null) }

    AcidCard(Section.EXPERT, phase, "Trackery v aplikacích") {
        Text(
            "Offline detekce ${TRACKERS.size} známých sledovačů (reklama, analytika, " +
                "atribuce, pády…) podle signatur SDK přímo v kódu aplikací. " +
                "Nic se nikam neposílá. Sken může chvíli trvat."
        )
        CheckRowExpert("Skenovat i systémové aplikace", includeSystem) {
            includeSystem = it
        }
        AcidButton(
            Section.EXPERT, phase,
            if (scanning) "Skenuju…" else "Naskenovat aplikace",
        ) {
            if (!scanning) {
                scanning = true
                scope.launch {
                    try {
                        results = withContext(Dispatchers.IO) {
                            TrackerScan.scanAll(context, includeSystem) { done, total, label ->
                                scope.launch {
                                    status = "Skenuju $done/$total: $label"
                                }
                            }
                        }
                        val withTrackers = results.count { it.trackers.isNotEmpty() }
                        status = "Hotovo: ${results.size} aplikací, " +
                            "$withTrackers obsahuje aspoň jeden tracker."
                    } catch (e: Exception) {
                        status = "Sken selhal: ${e.message}"
                    } finally {
                        scanning = false
                    }
                }
            }
        }
        OutlinedTextField(
            value = filter, onValueChange = { filter = it },
            label = { Text("Hledat aplikaci nebo tracker") },
            modifier = Modifier.fillMaxWidth(),
        )
        if (status.isNotEmpty()) Text(status)
        val visible = results.filter { app ->
            filter.isBlank() || app.label.contains(filter, true) ||
                app.packageName.contains(filter, true) ||
                app.trackers.any { it.name.contains(filter, true) }
        }
        if (results.isEmpty()) {
            Text("Zatím žádné výsledky – spusť sken.")
        } else {
            Text(
                "Zobrazeno ${visible.size} z ${results.size}, řazeno podle počtu trackerů.",
                color = Color(0xFF9FB8AA),
            )
        }
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            visible.take(200).forEach { app ->
                Row(Modifier.fillMaxWidth()) {
                    AcidOutlinedButton(
                        "${app.label} · ${app.trackers.size} trackerů",
                        modifier = Modifier.weight(1f),
                        onClick = { selected = app },
                    )
                }
                if (app.trackers.isNotEmpty()) {
                    Text(
                        app.trackers.joinToString(", ") { it.name },
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF9FB8AA),
                    )
                }
            }
        }
    }

    selected?.let { app ->
        AcidCard(Section.EXPERT, phase, app.label) {
            InfoRow("Balíček", app.packageName)
            InfoRow("Naskenováno", formatDateTime(app.scannedAt))
            if (app.trackers.isEmpty()) {
                Text("Žádný známý tracker nenalezen.")
            } else {
                app.trackers.forEach { tracker ->
                    InfoRow(tracker.name, "${tracker.company} · ${tracker.category}")
                }
                Text(
                    "Tracker v kódu neznamená, že určitě sbírá data – záleží na " +
                        "nastavení aplikace a tvém souhlasu. Pomůže odebrání oprávnění " +
                        "v záložce Oprávnění nebo firewall z desktopu.",
                    color = Color(0xFF9FB8AA),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- Aktualizace

@Composable
private fun UpdatesTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var appRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var desktopRelease by remember { mutableStateOf<ReleaseInfo?>(null) }
    var downloading by remember { mutableStateOf(false) }
    val current = remember { Updates.currentVersion(context) }

    AcidCard(Section.EXPERT, phase, "Aktualizace aplikace") {
        InfoRow("Nainstalovaná verze", current)
        AcidButton(Section.EXPERT, phase, "Zkontrolovat aktualizace") {
            status = "Kontroluju GitHub…"
            scope.launch {
                try {
                    appRelease = withContext(Dispatchers.IO) {
                        Updates.latestRelease(Updates.APP_REPO)
                    }
                    desktopRelease = runCatching {
                        withContext(Dispatchers.IO) {
                            Updates.latestRelease(Updates.DESKTOP_REPO)
                        }
                    }.getOrNull()
                    val release = appRelease!!
                    status = if (Updates.isNewer(release, current)) {
                        "Je dostupná nová verze ${release.tag}."
                    } else {
                        "Máš nejnovější verzi."
                    }
                } catch (e: Exception) {
                    status = "Kontrola selhala: ${e.message}"
                }
            }
        }
        appRelease?.let { release ->
            InfoRow("Nejnovější verze aplikace", release.tag)
            if (release.apkName != null) {
                InfoRow("APK", "${release.apkName} (${formatSize(release.apkSize)})")
            }
            if (release.notes.isNotBlank()) {
                Text(
                    release.notes.take(800),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF9FB8AA),
                )
            }
            if (release.apkUrl != null) {
                AcidButton(
                    Section.EXPERT, phase,
                    if (downloading) "Stahuju…" else "Stáhnout a nainstalovat",
                ) {
                    if (!downloading) {
                        downloading = true
                        scope.launch {
                            try {
                                val file = withContext(Dispatchers.IO) {
                                    Updates.downloadApk(context, release) { percent ->
                                        scope.launch { status = "Stahuju APK: $percent %" }
                                    }
                                }
                                status = "Staženo, spouštím instalaci…"
                                Updates.installApk(context, file)
                            } catch (e: Exception) {
                                status = "Aktualizace selhala: ${e.message}"
                            } finally {
                                downloading = false
                            }
                        }
                    }
                }
                Text(
                    "Instalaci potvrdíš v systémovém instalátoru. Když Android " +
                        "instalaci z aplikace zakáže, povol ji v nastavení.",
                    color = Color(0xFF9FB8AA),
                )
            }
        }
        desktopRelease?.let { release ->
            InfoRow("Nejnovější desktop ACID FLASH", release.tag)
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.EXPERT, phase, "Aktualizace katalogů") {
        Text(
            "Stáhne nejnovější offline katalogy (návody, retro kódy, nástroje, " +
                "recovery, ROM zdroje) z desktopového repozitáře na GitHubu."
        )
        AcidButton(Section.EXPERT, phase, "Aktualizovat katalogy") {
            status = "Stahuju katalogy…"
            scope.launch {
                status = try {
                    withContext(Dispatchers.IO) { Catalogs.updateFromGitHub(context) }
                } catch (e: Exception) {
                    "Aktualizace katalogů selhala: ${e.message}"
                }
            }
        }
    }
}

// ---------------------------------------------------------------- PC a zálohy

@Composable
private fun PcBackupTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pcs by remember { mutableStateOf(PairingStore.list(context)) }
    var history by remember { mutableStateOf(BackupHistory.list(context)) }
    var status by remember { mutableStateOf("") }

    AcidCard(Section.EXPERT, phase, "Spárovaná PC") {
        Text(
            "Aktivní PC se používá pro zálohy, plánované zálohy a vzdálené operace. " +
                "Nové PC spáruješ v záložce PC."
        )
        if (pcs.isEmpty()) Text("Zatím žádné PC.")
        pcs.forEach { pc ->
            Row {
                RadioButton(
                    selected = PairingStore.isActive(context, pc),
                    onClick = {
                        PairingStore.setActive(context, pc)
                        pcs = PairingStore.list(context)
                        status = "Aktivní PC je teď ${pc.name}."
                    },
                )
                Column(Modifier.padding(top = 8.dp)) {
                    Text(pc.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${pc.host}:${pc.port}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF9FB8AA),
                    )
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Ověřit spojení", onClick = {
                    scope.launch {
                        status = try {
                            "PC ${pc.name}: " + withContext(Dispatchers.IO) {
                                PcClient(pc).ping()
                            }
                        } catch (e: Exception) {
                            "PC ${pc.name} neodpovídá: ${e.message}"
                        }
                    }
                })
                AcidOutlinedButton("Zrušit párování", onClick = {
                    PairingStore.remove(context, pc)
                    pcs = PairingStore.list(context)
                    status = "Párování s ${pc.name} zrušeno."
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.EXPERT, phase, "Historie záloh") {
        if (history.isEmpty()) Text("Zatím žádná záloha.")
        history.take(30).forEach { entry ->
            InfoRow(
                "${formatDateTime(entry.time)} ${entry.target}",
                formatSize(entry.sizeBytes),
            )
            Text(
                "${entry.fileName} – ${entry.status}",
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFF9FB8AA),
            )
        }
        if (history.isNotEmpty()) {
            AcidOutlinedButton("Vymazat historii záloh", onClick = {
                BackupHistory.clear(context)
                history = emptyList()
            })
        }
    }
}

// ---------------------------------------------------------------- Nastavení

@Composable
private fun SettingsTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var pendingImport by remember { mutableStateOf<JSONObject?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) {
                    val json = SettingsBackup.export(context).toString(1)
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray())
                    } ?: throw IllegalStateException("Soubor nejde otevřít k zápisu.")
                }
                "Nastavení exportováno."
            } catch (e: Exception) {
                "Export selhal: ${e.message}"
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.readText()
                        ?: throw IllegalStateException("Soubor nejde přečíst.")
                }
                pendingImport = JSONObject(text)
            } catch (e: Exception) {
                status = "Soubor nejde načíst: ${e.message}"
            }
        }
    }

    pendingImport?.let { json ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Obnovit nastavení?") },
            text = {
                Text(
                    "Současné nastavení, spárovaná PC, makra i plánování se " +
                        "přepíšou zálohou z ${formatDateTime(json.optLong("exportedAt"))}."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    scope.launch {
                        status = try {
                            val count = withContext(Dispatchers.IO) {
                                SettingsBackup.import(context, json)
                            }
                            "Obnoveno $count položek. Pro jistotu aplikaci restartuj."
                        } catch (e: Exception) {
                            "Obnova selhala: ${e.message}"
                        }
                    }
                }) { Text("Obnovit") }
            },
            dismissButton = {
                TextButton(onClick = { pendingImport = null }) { Text("Zrušit") }
            },
        )
    }

    AcidCard(Section.EXPERT, phase, "Záloha nastavení aplikace") {
        Text(
            "Exportuje vzhled, spárovaná PC, makra, plánování, historii záloh " +
                "a výsledky skenu trackerů do jednoho JSON souboru. " +
                "Pozor: soubor obsahuje i párovací tokeny k PC, nikomu ho neposílej."
        )
        AcidButton(Section.EXPERT, phase, "Exportovat nastavení") {
            exportLauncher.launch("acid-flash-nastaveni.json")
        }
        AcidOutlinedButton("Importovat nastavení", onClick = {
            importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
        })
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.EXPERT, phase, "O expertní sekci") {
        Text(
            "Makra a plánování běží přes shell/Shizuku/root podle tvého nastavení. " +
                "Oprávnění a App Ops jdou měnit jen se Shizuku nebo rootem. " +
                "Detekce trackerů je offline. Aktualizace se stahují z GitHubu " +
                "a instalují přes systém."
        )
        InfoRow("Shell", if (Shell.hasRoot()) "root dostupný" else "bez rootu")
        InfoRow(
            "Shizuku",
            when {
                Shell.shizukuGranted() -> "běží a je povolené"
                Shell.shizukuRunning() -> "běží, čeká na povolení"
                Shell.shizukuInstalled(context) -> "nainstalované, neběží"
                else -> "není nainstalované"
            },
        )
    }
}
