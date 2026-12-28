package cz.acidflash.app.ui

import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import cz.acidflash.app.core.Catalogs
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.Shell
import cz.acidflash.app.core.loadUad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun ToolsScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var output by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("getprop ro.product.model") }
    var appFilter by remember { mutableStateOf("") }
    var appsText by remember { mutableStateOf("") }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.TOOLS, phase, "Shizuku") {
            Text(
                "Stav: " + when {
                    Shell.shizukuGranted() -> "běží a je povolené"
                    Shell.shizukuRunning() -> "běží, čeká na povolení"
                    Shell.shizukuInstalled(context) -> "nainstalované, neběží"
                    else -> "není nainstalované"
                }
            )
            Text(
                "Shizuku dává shell oprávnění bez rootu. Spustíš ho přes bezdrátové ladění " +
                    "nebo z desktopu jedním kliknutím (záložka Shizuku)."
            )
            Row {
                AcidButton(Section.TOOLS, phase, "Povolit Shizuku") { Shell.requestShizuku() }
                AcidOutlinedButton("Otevřít Shizuku", onClick = {
                    context.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                        ?.let { context.startActivity(it) }
                        ?: run { output = "Shizuku není nainstalované." }
                })
            }
        }

        AcidCard(Section.TOOLS, phase, "Terminál a logcat") {
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                label = { Text("Příkaz (shell / Shizuku / root)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidButton(Section.TOOLS, phase, "Spustit") {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) { Shell.runPrivileged(command) }
                        output = "[${result.code}]\n${result.output}"
                    }
                }
                AcidOutlinedButton("Logcat", onClick = {
                    scope.launch { output = withContext(Dispatchers.IO) { Shell.logcat(200) } }
                })
            }
            if (output.isNotEmpty()) {
                Text(output, Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
            }
        }

        AcidCard(Section.TOOLS, phase, "Aplikace a debloat") {
            Text(
                "Seznam aplikací s doporučením z offline UAD katalogu (stejný jako na desktopu). " +
                    "Zakázání přes Shizuku/root, jinak ručně v nastavení."
            )
            OutlinedTextField(
                value = appFilter,
                onValueChange = { appFilter = it },
                label = { Text("Filtr (název nebo balíček)") },
                modifier = Modifier.fillMaxWidth(),
            )
            AcidButton(Section.TOOLS, phase, "Načíst aplikace") {
                scope.launch {
                    appsText = withContext(Dispatchers.IO) {
                        val uad = loadUad(context)
                        val pm = context.packageManager
                        pm.getInstalledApplications(0)
                            .filter { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 }
                            .map { app ->
                                val label = pm.getApplicationLabel(app).toString()
                                val rec = uad[app.packageName]?.second ?: ""
                                Triple(label, app.packageName, rec)
                            }
                            .filter {
                                appFilter.isBlank() ||
                                    it.first.contains(appFilter, true) ||
                                    it.second.contains(appFilter, true)
                            }
                            .sortedBy { it.first.lowercase() }
                            .take(120)
                            .joinToString("\n") { (label, pkg, rec) ->
                                "$label\n  $pkg" + if (rec.isNotEmpty()) "  [$rec]" else ""
                            }
                            .ifBlank { "Nic nenalezeno." }
                    }
                }
            }
            if (appsText.isNotEmpty()) {
                Text(appsText, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
            }
            AcidOutlinedButton("Nastavení aplikací", onClick = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_SETTINGS))
            })
        }

        AcidCard(Section.TOOLS, phase, "Root moduly (Magisk / KernelSU / APatch)") {
            var modules by remember { mutableStateOf("") }
            Text("Správce: ${Shell.rootManager()}")
            AcidButton(Section.TOOLS, phase, "Načíst moduly") {
                scope.launch {
                    modules = withContext(Dispatchers.IO) {
                        if (!Shell.hasRoot()) {
                            "Bez rootu moduly spravovat nelze."
                        } else {
                            val dirs = listOf("/data/adb/modules", "/data/adb/ksu/modules")
                            val listing = dirs.joinToString("\n") { dir ->
                                Shell.run("ls $dir 2>/dev/null", root = true).output
                            }.trim()
                            if (listing.isBlank()) "Žádné moduly." else listing
                        }
                    }
                }
            }
            if (modules.isNotEmpty()) Text(modules)
            Text(
                "Zapnutí/vypnutí modulu: vytvoř/smaž soubor disable v jeho složce a restartuj. " +
                    "Instalaci ZIPu nech na desktop nebo správce rootu – je to zásah do systému."
            )
        }

        AcidCard(Section.TOOLS, phase, "Servisní protokol") {
            ServiceProtocol(phase)
        }

        AcidCard(Section.TOOLS, phase, "Katalogy") {
            AcidOutlinedButton("Aktualizovat katalogy z GitHubu", onClick = {
                scope.launch {
                    output = withContext(Dispatchers.IO) { Catalogs.updateFromGitHub(context) }
                }
            })
        }
    }
}

@Composable
private fun ServiceProtocol(phase: Float) {
    val context = LocalContext.current
    var note by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    OutlinedTextField(
        value = note,
        onValueChange = { note = it },
        label = { Text("Poznámka k případu (zákazník, závada, IMEI…)") },
        modifier = Modifier.fillMaxWidth(),
    )
    Row {
        AcidButton(Section.TOOLS, phase, "Uložit protokol") {
            val dir = File(context.getExternalFilesDir(null), "service").apply { mkdirs() }
            val file = File(dir, "protokol-${System.currentTimeMillis()}.txt")
            file.writeText(note)
            saved = "Uloženo: ${file.name}. Odešli do PC přes zálohu nebo USB."
        }
        AcidOutlinedButton("Fotoaparát", onClick = {
            runCatching {
                context.startActivity(Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE))
            }
        })
    }
    if (saved.isNotEmpty()) Text(saved)
    Text("QR štítek případu vygeneruje desktop; tady ho naskenuješ v sekci PC.")
    // Odkaz na desktopové vydání
    AcidOutlinedButton("ACID FLASH na GitHubu", onClick = {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/waldwmar/ACID-FLASH-app"))
        )
    })
}
