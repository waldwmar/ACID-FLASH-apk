package cz.acidflash.app.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import cz.acidflash.app.core.Notifications
import cz.acidflash.app.core.PairedPc
import cz.acidflash.app.core.PairingStore
import cz.acidflash.app.core.BackupHistory
import cz.acidflash.app.core.BackupHistoryEntry
import cz.acidflash.app.core.PcClient
import cz.acidflash.app.core.PcFile
import cz.acidflash.app.core.PcHistoryEntry
import cz.acidflash.app.core.PcLink
import cz.acidflash.app.core.Restore
import cz.acidflash.app.core.Updates
import cz.acidflash.app.core.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun PcScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pcs by remember { mutableStateOf(PairingStore.list(context)) }
    var status by remember { mutableStateOf("") }
    var manualCode by remember { mutableStateOf("") }
    var operations by remember { mutableStateOf("") }

    fun pairFromText(text: String) {
        val pc = PairedPc.parseQr(text)
        if (pc == null) {
            status = "Tohle není párovací kód ACID FLASH."
            return
        }
        PairingStore.add(context, pc)
        pcs = PairingStore.list(context)
        scope.launch {
            status = try {
                val client = PcClient(pc)
                val ping = withContext(Dispatchers.IO) { client.ping() }
                withContext(Dispatchers.IO) { client.registerDevice(context) }
                "Spárováno s ${pc.name}: $ping"
            } catch (e: Exception) {
                "Uloženo, ale PC neodpovídá: ${e.message}\n" +
                    "Zkontroluj, že desktop běží a telefon je na stejné Wi-Fi."
            }
        }
    }

    val scanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { pairFromText(it) }
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.PC, phase, "Párování s PC") {
            Text(
                "Na desktopu otevři ACID FLASH a zobraz párovací QR kód. " +
                    "Telefon a PC musí být na stejné Wi-Fi síti."
            )
            AcidButton(Section.PC, phase, "Naskenovat QR kód") {
                scanLauncher.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                        .setPrompt("Namiř na QR kód na monitoru PC")
                        .setBeepEnabled(false)
                )
            }
            OutlinedTextField(
                value = manualCode,
                onValueChange = { manualCode = it },
                label = { Text("Nebo vlož párovací kód ručně") },
                modifier = Modifier.fillMaxWidth(),
            )
            AcidOutlinedButton("Spárovat ručně", onClick = { pairFromText(manualCode.trim()) })
            if (status.isNotEmpty()) Text(status)
        }

        AcidCard(Section.PC, phase, "Spárovaná PC") {
            if (pcs.isEmpty()) Text("Zatím žádné PC.")
            pcs.forEach { pc ->
                InfoRow(
                    pc.name + if (PairingStore.isActive(context, pc)) " (aktivní)" else "",
                    "${pc.host}:${pc.port}",
                )
                Row {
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
                    AcidOutlinedButton("Stav operací", onClick = {
                        scope.launch {
                            operations = try {
                                val ops = withContext(Dispatchers.IO) { PcClient(pc).operations() }
                                if (ops.length() == 0) "Na PC neběží žádná operace."
                                else buildString {
                                    for (i in 0 until ops.length()) {
                                        val op = ops.getJSONObject(i)
                                        appendLine(
                                            "${op.optString("title", op.optString("type"))}: " +
                                                "${op.optString("status")} ${op.optInt("progress")} %"
                                        )
                                        Notifications.operation(
                                            context,
                                            op.optString("title", "Operace z PC"),
                                            op.optString("status"),
                                            op.optInt("progress"),
                                        )
                                    }
                                }
                            } catch (e: Exception) {
                                "Nepodařilo se: ${e.message}"
                            }
                        }
                    })
                    if (!PairingStore.isActive(context, pc)) {
                        AcidOutlinedButton("Nastavit jako aktivní", onClick = {
                            PairingStore.setActive(context, pc)
                            pcs = PairingStore.list(context)
                            status = "Aktivní PC je teď ${pc.name}."
                        })
                    }
                    AcidOutlinedButton("Zrušit párování", onClick = {
                        PairingStore.remove(context, pc)
                        pcs = PairingStore.list(context)
                    })
                }
            }
            if (operations.isNotEmpty()) Text(operations)
        }

        AcidCard(Section.PC, phase, "Vzdálené operace") {
            Text(
                "Z telefonu můžeš požádat PC o zálohu nebo instalaci APK. " +
                    "Citlivé operace (flash, mazání) PC vždy nechá potvrdit tady na telefonu."
            )
            val pc = PairingStore.active(context)
            var pendingRemote by remember { mutableStateOf<Pair<String, String>?>(null) }
            pendingRemote?.let { (type, title) ->
                AlertDialog(
                    onDismissRequest = { pendingRemote = null },
                    title = { Text("Spustit na PC?") },
                    text = { Text("$title\n\nPC operaci provede s připojeným telefonem.") },
                    confirmButton = {
                        TextButton(onClick = {
                            pendingRemote = null
                            if (pc != null) {
                                scope.launch {
                                    status = try {
                                        "Požadavek odeslán: " + withContext(Dispatchers.IO) {
                                            PcClient(pc).startOperation(
                                                type,
                                                JSONObject().put("title", title)
                                                    .put("confirmed_on_phone", true),
                                            )
                                        }
                                    } catch (e: Exception) {
                                        "Nepodařilo se: ${e.message}"
                                    }
                                }
                            }
                        }) { Text("Spustit") }
                    },
                    dismissButton = {
                        TextButton(onClick = { pendingRemote = null }) { Text("Zrušit") }
                    },
                )
            }
            if (pc != null) {
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidButton(Section.PC, phase, "Požádat o zálohu") {
                        scope.launch {
                            status = try {
                                "Požadavek odeslán: " + withContext(Dispatchers.IO) {
                                    PcClient(pc).startOperation("backup", JSONObject())
                                }
                            } catch (e: Exception) {
                                "Nepodařilo se: ${e.message}"
                            }
                        }
                    }
                    AcidOutlinedButton("Instalace z fronty", onClick = {
                        pendingRemote = "install" to "Instalace APK z fronty na PC"
                    })
                    AcidOutlinedButton("Debloat", onClick = {
                        pendingRemote = "debloat" to "Debloat podle uloženého presetu"
                    })
                    AcidOutlinedButton("Restart telefonu", onClick = {
                        pendingRemote = "reboot" to "Restart připojeného telefonu"
                    })
                    AcidOutlinedButton("Restart do recovery", onClick = {
                        pendingRemote = "reboot" to "Restart do recovery"
                    })
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidButton(Section.PC, phase, "Potvrdit čekající") {
                        scope.launch {
                            status = try {
                                val ops = withContext(Dispatchers.IO) { PcClient(pc).operations() }
                                var confirmed = 0
                                for (i in 0 until ops.length()) {
                                    val op = ops.getJSONObject(i)
                                    if (op.optString("status") == "waiting_confirmation") {
                                        withContext(Dispatchers.IO) {
                                            PcClient(pc).confirmOperation(op.optString("id"), true)
                                        }
                                        confirmed++
                                    }
                                }
                                "Potvrzeno operací: $confirmed"
                            } catch (e: Exception) {
                                "Nepodařilo se: ${e.message}"
                            }
                        }
                    }
                }
            } else {
                Text("Nejdřív spáruj PC.")
            }
        }

        PcOperationsCard(phase)
        PcFilesCard(phase)
        PcApkQueueCard(phase)
        PcBackupsCard(phase)
        PcHistoryCard(phase)

        AcidCard(Section.PC, phase, "Bezdrátové ADB") {
            Text(
                "Android 11+: Nastavení → Vývojářské možnosti → Bezdrátové ladění → " +
                    "Spárovat zařízení s párovacím kódem. Kód zadej na desktopu v ACID FLASH. " +
                    "Telefon a PC musí být na stejné Wi-Fi."
            )
        }
    }
}

private fun pcFormatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}

private fun pcFormatTime(millis: Long): String =
    SimpleDateFormat("d. M. HH:mm", Locale("cs", "CZ")).format(Date(millis))

/** Obousměrný přenos souborů s aktivním PC. */
@Composable
private fun PcFilesCard(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<PcFile>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val pc = remember { PairingStore.active(context) }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || pc == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "soubor"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Soubor nejde přečíst.")
                    PcLink.uploadFile(PcClient(pc), temp, name)
                }
                "Soubor $name odeslán do PC ${pc.name}."
            } catch (e: Exception) {
                "Odeslání selhalo: ${e.message}"
            }
        }
    }

    AcidCard(Section.PC, phase, "Soubory PC ↔ telefon") {
        if (pc == null) {
            Text("Nejdřív spáruj PC.")
            return@AcidCard
        }
        Text(
            "Soubory nabízené z PC (${pc.name}) si stáhneš do telefonu; " +
                "z telefonu pošleš libovolný soubor do PC."
        )
        Row {
            AcidButton(Section.PC, phase, "Načíst soubory z PC") {
                scope.launch {
                    try {
                        files = withContext(Dispatchers.IO) {
                            PcLink.listFiles(PcClient(pc))
                        }
                        status = "Na PC je ${files.size} souborů pro telefon."
                    } catch (e: Exception) {
                        status = "Načtení selhalo: ${e.message}"
                    }
                }
            }
            AcidOutlinedButton("Poslat soubor do PC", onClick = {
                uploadLauncher.launch(arrayOf("*/*"))
            })
        }
        files.forEach { file ->
            InfoRow(file.name, pcFormatSize(file.size))
            AcidOutlinedButton("Stáhnout do telefonu", onClick = {
                scope.launch {
                    status = try {
                        val dir = File(context.getExternalFilesDir(null), "pc-soubory")
                        val downloaded = withContext(Dispatchers.IO) {
                            PcLink.downloadFile(PcClient(pc), file.name, dir) { percent ->
                                scope.launch { status = "Stahuju ${file.name}: $percent %" }
                            }
                        }
                        withContext(Dispatchers.IO) {
                            PcLink.addHistory(
                                PcClient(pc), "Soubor ${file.name} stažen do telefonu", "hotovo"
                            )
                        }
                        "Staženo: ${downloaded.absolutePath}"
                    } catch (e: Exception) {
                        "Stažení selhalo: ${e.message}"
                    }
                }
            })
        }
        if (status.isNotEmpty()) Text(status)
    }
}

/** APK fronta z PC: stažení, ověření SHA-256, instalace, hlášení výsledku. */
@Composable
private fun PcApkQueueCard(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var queue by remember { mutableStateOf<List<PcFile>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val pc = remember { PairingStore.active(context) }

    AcidCard(Section.PC, phase, "APK fronta z PC") {
        if (pc == null) {
            Text("Nejdřív spáruj PC.")
            return@AcidCard
        }
        Text(
            "APK připravená na PC k instalaci. Po stažení se ověří SHA-256 " +
                "a instalaci potvrdíš v systémovém instalátoru."
        )
        AcidButton(Section.PC, phase, "Načíst frontu") {
            scope.launch {
                try {
                    queue = withContext(Dispatchers.IO) { PcLink.listApkQueue(PcClient(pc)) }
                    status = "Ve frontě je ${queue.size} APK."
                } catch (e: Exception) {
                    status = "Načtení fronty selhalo: ${e.message}"
                }
            }
        }
        queue.forEach { apk ->
            InfoRow(apk.name, pcFormatSize(apk.size))
            AcidButton(Section.PC, phase, "Stáhnout a nainstalovat") {
                scope.launch {
                    try {
                        val dir = File(context.getExternalFilesDir(null), "apk-fronta")
                        val file = withContext(Dispatchers.IO) {
                            PcLink.downloadApk(PcClient(pc), apk, dir) { percent ->
                                scope.launch { status = "Stahuju ${apk.name}: $percent %" }
                            }
                        }
                        status = "Staženo a ověřeno, spouštím instalaci…"
                        Updates.installApk(context, file)
                        withContext(Dispatchers.IO) {
                            PcLink.reportApkResult(
                                PcClient(pc), apk.name, "installed",
                                "Instalace spuštěna v telefonu",
                            )
                        }
                    } catch (e: Exception) {
                        status = "Instalace z fronty selhala: ${e.message}"
                        withContext(Dispatchers.IO) {
                            PcLink.reportApkResult(
                                PcClient(pc), apk.name, "failed", e.message ?: ""
                            )
                        }
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

/** Zálohy uložené na PC: stažení do telefonu a obnova. */
@Composable
private fun PcBackupsCard(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backups by remember { mutableStateOf<List<PcFile>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var summary by remember { mutableStateOf<Restore.Summary?>(null) }
    var pendingRestore by remember { mutableStateOf(false) }
    val pc = remember { PairingStore.active(context) }

    val contactPermission = rememberPermissionLauncher { granted ->
        status = if (granted) "Oprávnění ke kontaktům povoleno."
        else "Bez oprávnění kontakty obnovit nelze."
    }

    if (pendingRestore && downloaded != null && summary != null) {
        AlertDialog(
            onDismissRequest = { pendingRestore = false },
            title = { Text("Obnovit zálohu?") },
            text = {
                Text(
                    "Záloha z ${summary!!.model} (${summary!!.created}): " +
                        "${summary!!.contacts} kontaktů, ${summary!!.files} souborů. " +
                        "Kontakty se přidají do adresáře, soubory se rozbalí do " +
                        "ACID-FLASH/obnova. SMS a hovory Android bez role výchozí " +
                        "SMS aplikace zapsat nedovolí."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = false
                    val file = downloaded!!
                    scope.launch {
                        status = try {
                            val contacts = withContext(Dispatchers.IO) {
                                Restore.restoreContacts(context, file)
                            }
                            val (files, dir) = withContext(Dispatchers.IO) {
                                Restore.restoreFiles(context, file)
                            }
                            BackupHistory.add(
                                context,
                                BackupHistoryEntry(
                                    System.currentTimeMillis(), file.name, file.length(),
                                    "Obnova z PC", "kontaktů $contacts, souborů $files",
                                ),
                            )
                            if (pc != null) {
                                withContext(Dispatchers.IO) {
                                    PcLink.addHistory(
                                        PcClient(pc), "Záloha ${file.name} obnovena v telefonu",
                                        "kontaktů $contacts, souborů $files",
                                    )
                                }
                            }
                            "Obnoveno: $contacts kontaktů, $files souborů do ${dir.absolutePath}."
                        } catch (e: Exception) {
                            "Obnova selhala: ${e.message}"
                        }
                    }
                }) { Text("Obnovit") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestore = false }) { Text("Zrušit") }
            },
        )
    }

    AcidCard(Section.PC, phase, "Zálohy na PC a obnova") {
        if (pc == null) {
            Text("Nejdřív spáruj PC.")
            return@AcidCard
        }
        Text("Zálohy uložené na PC si stáhneš zpět do telefonu a obnovíš.")
        AcidButton(Section.PC, phase, "Načíst zálohy z PC") {
            scope.launch {
                try {
                    backups = withContext(Dispatchers.IO) { PcLink.listBackups(PcClient(pc)) }
                    status = "Na PC je ${backups.size} záloh."
                } catch (e: Exception) {
                    status = "Načtení záloh selhalo: ${e.message}"
                }
            }
        }
        backups.forEach { backup ->
            InfoRow(backup.name, pcFormatSize(backup.size))
            AcidOutlinedButton("Stáhnout a zkontrolovat", onClick = {
                scope.launch {
                    try {
                        val dir = File(context.getExternalFilesDir(null), "backups")
                        val file = withContext(Dispatchers.IO) {
                            PcLink.downloadBackup(PcClient(pc), backup.name, dir) { percent ->
                                scope.launch { status = "Stahuju ${backup.name}: $percent %" }
                            }
                        }
                        downloaded = file
                        summary = withContext(Dispatchers.IO) { Restore.inspect(file) }
                        val s = summary!!
                        status = "Záloha ${s.model} (${s.created}): ${s.contacts} kontaktů, " +
                            "${s.sms} SMS, ${s.calls} hovorů, ${s.apps} aplikací, " +
                            "${s.files} souborů."
                    } catch (e: Exception) {
                        status = "Stažení zálohy selhalo: ${e.message}"
                    }
                }
            })
        }
        if (downloaded != null && summary != null) {
            if (!hasPermissions(context, Manifest.permission.WRITE_CONTACTS)) {
                AcidOutlinedButton("Povolit zápis kontaktů", onClick = {
                    contactPermission.launch(arrayOf(Manifest.permission.WRITE_CONTACTS))
                })
            }
            AcidButton(Section.PC, phase, "Obnovit staženou zálohu") {
                pendingRestore = true
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

/** Sdílená historie operací a přenosů (telefon + PC). */
@Composable
private fun PcHistoryCard(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<PcHistoryEntry>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val pc = remember { PairingStore.active(context) }

    AcidCard(Section.PC, phase, "Sdílená historie") {
        if (pc == null) {
            Text("Nejdřív spáruj PC.")
            return@AcidCard
        }
        AcidButton(Section.PC, phase, "Načíst historii z PC") {
            scope.launch {
                try {
                    entries = withContext(Dispatchers.IO) { PcLink.history(PcClient(pc)) }
                    status = "Záznamů: ${entries.size}"
                } catch (e: Exception) {
                    status = "Historii se nepodařilo načíst: ${e.message}"
                }
            }
        }
        entries.take(30).forEach { entry ->
            InfoRow(
                "${pcFormatTime(entry.time)} ${entry.title}",
                "${entry.source} · ${entry.status}",
            )
            if (entry.detail.isNotBlank()) Text(entry.detail)
        }
        if (status.isNotEmpty()) Text(status)
    }
}

/** Průběh operací z PC s potvrzením, odmítnutím a zrušením na telefonu. */
@Composable
private fun PcOperationsCard(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var operations by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var status by remember { mutableStateOf("") }
    val pc = remember { PairingStore.active(context) }

    fun refresh() {
        if (pc == null) return
        scope.launch {
            try {
                val array = withContext(Dispatchers.IO) { PcClient(pc).operations() }
                operations = List(array.length()) { array.getJSONObject(it) }
                    .reversed()
                operations.firstOrNull {
                    it.optString("status") == "running" ||
                        it.optString("status") == "waiting_confirmation"
                }?.let { op ->
                    Notifications.operation(
                        context,
                        op.optString("title", "Operace z PC"),
                        op.optString("status"),
                        op.optInt("progress"),
                    )
                }
            } catch (e: Exception) {
                status = "Operace se nepodařilo načíst: ${e.message}"
            }
        }
    }

    AcidCard(Section.PC, phase, "Průběh operací") {
        if (pc == null) {
            Text("Nejdřív spáruj PC.")
            return@AcidCard
        }
        AcidButton(Section.PC, phase, "Obnovit stav operací") { refresh() }
        if (operations.isEmpty()) Text("Žádné operace (nebo zatím nenačteno).")
        operations.take(15).forEach { op ->
            val opStatus = op.optString("status")
            InfoRow(
                op.optString("title", op.optString("type")),
                "$opStatus · ${op.optInt("progress")} %",
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (opStatus == "waiting_confirmation") {
                    AcidButton(Section.PC, phase, "Potvrdit") {
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    PcClient(pc).confirmOperation(op.optString("id"), true)
                                }
                            }
                            refresh()
                        }
                    }
                    AcidOutlinedButton("Odmítnout", onClick = {
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    PcClient(pc).confirmOperation(op.optString("id"), false)
                                }
                            }
                            refresh()
                        }
                    })
                }
                if (opStatus == "running" || opStatus == "waiting_confirmation") {
                    AcidOutlinedButton("Zrušit operaci", onClick = {
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    PcLink.cancelOperation(PcClient(pc), op.optString("id"))
                                }
                            }
                            refresh()
                        }
                    })
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}
