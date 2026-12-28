package cz.acidflash.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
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
import cz.acidflash.app.core.Backup
import cz.acidflash.app.core.BackupHistory
import cz.acidflash.app.core.BackupHistoryEntry
import cz.acidflash.app.core.PairingStore
import cz.acidflash.app.core.PcClient
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.Shell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun BackupScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var contacts by remember { mutableStateOf(true) }
    var sms by remember { mutableStateOf(true) }
    var calls by remember { mutableStateOf(true) }
    var apps by remember { mutableStateOf(true) }
    var files by remember { mutableStateOf(false) }
    var wifi by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var lastBackup by remember { mutableStateOf<File?>(null) }
    val root = remember { Shell.hasRoot() }

    val permissionLauncher = rememberPermissionLauncher { granted ->
        status = if (granted) "Oprávnění povolena, můžeš zálohovat."
        else "Bez oprávnění kontakty/SMS/hovory zálohovat nelze."
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.BACKUP, phase, "Záloha bez rootu") {
            Text(
                "Kontakty, SMS, hovory, seznam aplikací a soubory jdou zálohovat bez rootu. " +
                    "Soukromá data aplikací Android bez rootu nepustí – ta řeší desktop s rootem " +
                    "nebo Neo Backup."
            )
            CheckRow("Kontakty", contacts) { contacts = it }
            CheckRow("SMS", sms) { sms = it }
            CheckRow("Historie hovorů", calls) { calls = it }
            CheckRow("Seznam aplikací", apps) { apps = it }
            CheckRow("Soubory (DCIM, Download, Documents)", files) { files = it }
            if (root) {
                CheckRow("Wi-Fi hesla (root)", wifi) { wifi = it }
            } else {
                Text("Wi-Fi hesla a data aplikací: potřeba root (nebo QR sdílení sítě v nastavení).")
            }
            if (!hasPermissions(context, *BACKUP_PERMISSIONS)) {
                AcidButton(Section.BACKUP, phase, "Povolit oprávnění") {
                    permissionLauncher.launch(BACKUP_PERMISSIONS)
                }
            }
            AcidButton(Section.BACKUP, phase, "Vytvořit zálohu") {
                scope.launch {
                    try {
                        lastBackup = withContext(Dispatchers.IO) {
                            Backup.create(
                                context,
                                Backup.Options(
                                    contacts = contacts, sms = sms, calls = calls,
                                    apps = apps, files = files, wifiRoot = wifi,
                                ),
                            ) { msg -> scope.launch { status = msg } }
                        }
                        lastBackup?.let { file ->
                            BackupHistory.add(
                                context,
                                BackupHistoryEntry(
                                    System.currentTimeMillis(), file.name,
                                    file.length(), "Ruční záloha", "vytvořeno v telefonu",
                                ),
                            )
                        }
                        status = "Záloha hotová: ${lastBackup?.name}"
                    } catch (e: Exception) {
                        status = "Chyba zálohy: ${e.message}"
                    }
                }
            }
            val activePc = remember { PairingStore.active(context) }
            if (lastBackup != null && activePc != null) {
                AcidButton(Section.BACKUP, phase, "Odeslat zálohu do PC (${activePc.name})") {
                    scope.launch {
                        status = try {
                            val result = withContext(Dispatchers.IO) {
                                PcClient(activePc).uploadBackup(lastBackup!!)
                            }
                            BackupHistory.add(
                                context,
                                BackupHistoryEntry(
                                    System.currentTimeMillis(), lastBackup!!.name,
                                    lastBackup!!.length(), "PC ${activePc.name}", "odesláno",
                                ),
                            )
                            "Odesláno do PC: $result"
                        } catch (e: Exception) {
                            "Odeslání selhalo: ${e.message}"
                        }
                    }
                }
            }
            if (status.isNotEmpty()) Text(status)
        }

        AcidCard(Section.BACKUP, phase, "Přenos do jiného telefonu") {
            Text(
                "1. Vytvoř zálohu a odešli ji do PC (nebo ji zkopíruj přes USB).\n" +
                    "2. Na desktopu otevři Zálohování telefonu a balíček ověř.\n" +
                    "3. Nový telefon připoj k PC a obnov z balíčku.\n" +
                    "Účty a tokeny se přenést nedají – na novém telefonu se přihlas znovu."
            )
        }
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Text(label, Modifier.padding(top = 12.dp))
    }
}
