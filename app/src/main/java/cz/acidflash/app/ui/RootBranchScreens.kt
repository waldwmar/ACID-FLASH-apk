package cz.acidflash.app.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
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
import cz.acidflash.app.core.RootBranches
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.TermuxBusyBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun openUrl(context: android.content.Context, url: String) {
    if (url.startsWith("https://")) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }
}

/**
 * Větve Magisk / TWRP / OrangeFox / Root: funkce, databáze (offline
 * katalogy), všechny dostupné moduly (offline + online Alt Repo),
 * automatizace a české návody. Pro tento i druhý telefon.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RootBranchTab(phase: Float, branchId: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var codename by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var modules by remember { mutableStateOf(RootBranches.bundledModules()) }
    var installed by remember { mutableStateOf<List<RootBranches.ModuleInfo>>(emptyList()) }
    val branch = RootBranches.branches().firstOrNull { it.id == branchId }
    val catalog = remember(branchId) {
        runCatching { RootBranches.catalogItems(context, branchId) }
            .getOrDefault(emptyList())
    }
    val guides = remember(branchId) {
        runCatching { RootBranches.guides(context, branchId) }.getOrDefault(emptyList())
    }

    fun runIO(block: () -> String) {
        scope.launch {
            status = "Pracuju…"
            status = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "Chyba: ${it.message}" }
        }
    }

    val moduleZip = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runIO {
            val file = File(context.cacheDir, "modul.zip")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("ZIP se nepodařilo otevřít.")
            RootBranches.installModuleLocal(file)
        }
    }

    Column {
        AcidCard(Section.SERVICE, phase, branch?.title ?: branchId) {
            Text(branch?.description ?: "")
            Row {
                AcidOutlinedButton("Oficiální web", onClick = {
                    branch?.let { openUrl(context, it.officialUrl) }
                })
                AcidOutlinedButton("Stažení / verze", onClick = {
                    branch?.let { openUrl(context, it.downloadUrl) }
                })
            }
            Row {
                AcidButton(Section.SERVICE, phase, "Stav (tento telefon)") {
                    runIO { RootBranches.rootStatusLocal() }
                }
                AcidButton(Section.SERVICE, phase, "Stav (druhý telefon)") {
                    val client = ServiceSession.adb
                    if (client == null) status = "Druhý telefon není připojený."
                    else runIO { RootBranches.rootStatusRemote(client) }
                }
            }
        }

        if (branchId == "twrp" || branchId == "orangefox" || branchId == "magisk") {
            AcidCard(Section.SERVICE, phase, "Automatizovaný plán instalace") {
                OutlinedTextField(
                    value = codename,
                    onValueChange = { codename = it },
                    label = { Text("Codename zařízení (např. sweet, cheetah)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                AcidButton(Section.SERVICE, phase, "Sestavit plán") {
                    runIO { RootBranches.recoveryPlan(branchId, codename.trim()) }
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Databáze: verze a doplňky") {
            catalog.take(30).forEach { item ->
                Text("• ${item.name} – ${item.description}")
                if (item.url.startsWith("https://")) {
                    AcidOutlinedButton("Otevřít: ${item.name.take(28)}", onClick = {
                        openUrl(context, item.url)
                    })
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Moduly – všechny dostupné") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Hledat modul") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Načíst online katalog") {
                    scope.launch {
                        status = "Stahuju katalog modulů…"
                        runCatching {
                            withContext(Dispatchers.IO) {
                                RootBranches.fetchOnlineModules()
                            }
                        }.onSuccess {
                            modules = it
                            status = "Online katalog: ${it.size} modulů."
                        }.onFailure { status = "Chyba: ${it.message}" }
                    }
                }
                AcidOutlinedButton("Instalovat ZIP…", onClick = {
                    moduleZip.launch(arrayOf("*/*"))
                })
            }
            modules.filter {
                query.isBlank() || it.name.contains(query, true) ||
                    it.description.contains(query, true)
            }.take(25).forEach { item ->
                Text("• ${item.name} – ${item.description}")
                Row {
                    AcidOutlinedButton("Stáhnout a instalovat sem", onClick = {
                        runIO {
                            val dir = File(
                                context.getExternalFilesDir(null), "modules",
                            ).apply { mkdirs() }
                            val file = RootBranches.downloadModule(item, dir)
                            RootBranches.installModuleLocal(file)
                        }
                    })
                    AcidOutlinedButton("Do druhého telefonu", onClick = {
                        val client = ServiceSession.adb
                        if (client == null) status = "Druhý telefon není připojený."
                        else runIO {
                            val dir = File(
                                context.getExternalFilesDir(null), "modules",
                            ).apply { mkdirs() }
                            val file = RootBranches.downloadModule(item, dir)
                            RootBranches.installModuleRemote(client, file)
                        }
                    })
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Nainstalované moduly") {
            Row {
                AcidButton(Section.SERVICE, phase, "Načíst (tento)") {
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                RootBranches.listLocalModules()
                            }
                        }.onSuccess {
                            installed = it
                            status = "Modulů: ${it.size}"
                        }.onFailure { status = "Chyba: ${it.message}" }
                    }
                }
                AcidButton(Section.SERVICE, phase, "Načíst (druhý)") {
                    val client = ServiceSession.adb
                    if (client == null) status = "Druhý telefon není připojený."
                    else scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                RootBranches.listRemoteModules(client)
                            }
                        }.onSuccess {
                            installed = it
                            status = "Modulů na druhém telefonu: ${it.size}"
                        }.onFailure { status = "Chyba: ${it.message}" }
                    }
                }
            }
            installed.forEach { module ->
                Text(
                    "• ${module.name} (${module.id}) ${module.version} – " +
                        when {
                            module.removePending -> "čeká na odebrání"
                            module.enabled -> "zapnutý"
                            else -> "vypnutý"
                        }
                )
                Row {
                    AcidOutlinedButton(
                        if (module.enabled) "Vypnout" else "Zapnout",
                        onClick = {
                            runIO {
                                RootBranches.setModuleEnabledLocal(
                                    module.id, !module.enabled,
                                )
                            }
                        },
                    )
                    AcidOutlinedButton("Odebrat", onClick = {
                        runIO { RootBranches.removeModuleLocal(module.id) }
                    })
                }
            }
            Text("Změny modulů se projeví po restartu telefonu.")
        }

        AcidCard(Section.SERVICE, phase, "Automatizace") {
            RootBranches.automationScripts().forEach { (name, script) ->
                AcidOutlinedButton(name, onClick = { status = script })
            }
        }

        AcidCard(Section.SERVICE, phase, "České návody") {
            guides.forEach { guide ->
                AcidOutlinedButton(guide.title, onClick = {
                    status = "${guide.title}\n${guide.body}"
                })
            }
        }
        if (status.isNotEmpty()) {
            Text(
                status,
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}

/** Větev BusyBox: applety, spuštění, instalace, automatizace, návody. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BusyBoxTab(phase: Float) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var args by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf("ls") }

    fun runIO(block: () -> String) {
        scope.launch {
            status = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "Chyba: ${it.message}" }
        }
    }

    Column {
        AcidCard(Section.SERVICE, phase, "BusyBox – stav") {
            Text(
                "BusyBox = stovky unixových nástrojů v jedné binárce. " +
                    "Katalog má ${TermuxBusyBox.BUSYBOX_APPLETS.size} appletů."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Stav (tento)") {
                    runIO { TermuxBusyBox.busyBoxStatusLocal() }
                }
                AcidButton(Section.SERVICE, phase, "Stav (druhý)") {
                    val client = ServiceSession.adb
                    if (client == null) status = "Druhý telefon není připojený."
                    else runIO { TermuxBusyBox.busyBoxStatusRemote(client) }
                }
            }
            AcidOutlinedButton("Návod na instalaci BusyBoxu", onClick = {
                status = TermuxBusyBox.busyBoxInstallGuide()
            })
        }
        AcidCard(Section.SERVICE, phase, "Applety") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Hledat applet") },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow {
                TermuxBusyBox.BUSYBOX_APPLETS.filter {
                    query.isBlank() || it.contains(query, true)
                }.take(60).forEach { applet ->
                    FilterChip(
                        selected = selected == applet,
                        onClick = { selected = applet },
                        label = { Text(applet) },
                        modifier = Modifier.padding(end = 6.dp, bottom = 4.dp),
                    )
                }
            }
            val info = TermuxBusyBox.appletInfo(selected)
            Text("${info.name}: ${info.description}\nPříklad: ${info.example}")
            OutlinedTextField(
                value = args,
                onValueChange = { args = it },
                label = { Text("Argumenty") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Spustit sem") {
                    runIO { TermuxBusyBox.runBusyBoxLocal(selected, args) }
                }
                AcidButton(Section.SERVICE, phase, "Spustit na druhém") {
                    val client = ServiceSession.adb
                    if (client == null) status = "Druhý telefon není připojený."
                    else runIO { TermuxBusyBox.runBusyBoxRemote(client, selected, args) }
                }
            }
        }
        AcidCard(Section.SERVICE, phase, "Automatizace BusyBox") {
            TermuxBusyBox.busyBoxAutomation().forEach { (name, script) ->
                AcidOutlinedButton(name, onClick = { status = script })
            }
        }
        if (status.isNotEmpty()) {
            Text(
                status,
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}

/**
 * Větev Termux pečlivě: balíčky, příkazy, automatizace, addony,
 * spuštění příkazů přes RUN_COMMAND, české návody.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TermuxTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var command by remember { mutableStateOf("pkg update && pkg upgrade -y") }
    val packages = remember { TermuxBusyBox.termuxPackages() }
    val categories = remember { packages.map { it.category }.distinct() }
    var selectedPkgs by remember { mutableStateOf<Set<String>>(emptySet()) }

    fun runIO(block: () -> String) {
        scope.launch {
            status = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "Chyba: ${it.message}" }
        }
    }

    Column {
        AcidCard(Section.SERVICE, phase, "Termux – stav") {
            Text(
                "Linuxové prostředí v telefonu: ${packages.size} balíčků " +
                    "v katalogu, příkazy, skripty a automatizace."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Zjistit stav") {
                    runIO { TermuxBusyBox.termuxStatus(context) }
                }
                AcidOutlinedButton("Otevřít Termux", onClick = {
                    context.packageManager.getLaunchIntentForPackage("com.termux")
                        ?.let { context.startActivity(it) }
                        ?: run {
                            status = "Termux není nainstalovaný. Instaluj jen " +
                                "z F-Droidu nebo GitHubu, ne z Google Play."
                        }
                })
            }
            OutlinedTextField(
                value = command,
                onValueChange = { command = it },
                label = { Text("Příkaz pro Termux") },
                modifier = Modifier.fillMaxWidth(),
            )
            AcidButton(Section.SERVICE, phase, "Spustit v Termuxu") {
                runIO { TermuxBusyBox.runInTermux(context, command) }
            }
        }

        AcidCard(Section.SERVICE, phase, "Balíčky Termuxu") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Hledat balíček") },
                modifier = Modifier.fillMaxWidth(),
            )
            FlowRow {
                FilterChip(
                    selected = category.isEmpty(),
                    onClick = { category = "" },
                    label = { Text("Vše") },
                    modifier = Modifier.padding(end = 6.dp, bottom = 4.dp),
                )
                categories.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat) },
                        modifier = Modifier.padding(end = 6.dp, bottom = 4.dp),
                    )
                }
            }
            packages.filter {
                (category.isEmpty() || it.category == category) &&
                    (query.isBlank() || it.name.contains(query, true) ||
                        it.description.contains(query, true))
            }.take(40).forEach { pkg ->
                Row {
                    FilterChip(
                        selected = pkg.name in selectedPkgs,
                        onClick = {
                            selectedPkgs = if (pkg.name in selectedPkgs) {
                                selectedPkgs - pkg.name
                            } else {
                                selectedPkgs + pkg.name
                            }
                        },
                        label = { Text(pkg.name) },
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text("${pkg.category}: ${pkg.description}")
                }
            }
            if (selectedPkgs.isNotEmpty()) {
                Text("Vybráno: ${selectedPkgs.joinToString(", ")}")
                AcidButton(Section.SERVICE, phase, "Nainstalovat vybrané v Termuxu") {
                    runIO {
                        val cmd = TermuxBusyBox.installPackagesCommand(
                            selectedPkgs.toList(),
                        )
                        TermuxBusyBox.runInTermux(context, cmd)
                    }
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Příkazy Termuxu") {
            TermuxBusyBox.termuxCommands().take(54).forEach { (name, cmd) ->
                AcidOutlinedButton(name, onClick = {
                    command = cmd
                    status = "$name\n$cmd"
                })
            }
        }

        AcidCard(Section.SERVICE, phase, "Automatizace Termuxu") {
            TermuxBusyBox.termuxAutomation().forEach { (name, script) ->
                Row {
                    AcidOutlinedButton(name, onClick = { status = script })
                    AcidOutlinedButton("Uložit skript", onClick = {
                        runIO {
                            val file = TermuxBusyBox.saveScript(context, name, script)
                            "Uloženo: ${file.absolutePath}. Zkopíruj do " +
                                "~/.termux/boot nebo ~/.shortcuts podle návodu v souboru."
                        }
                    })
                    AcidOutlinedButton("Spustit", onClick = {
                        runIO { TermuxBusyBox.runInTermux(context, script) }
                    })
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "České návody Termux") {
            TermuxBusyBox.termuxGuides().forEach { (name, guide) ->
                AcidOutlinedButton(name, onClick = { status = "$name\n$guide" })
            }
        }
        if (status.isNotEmpty()) {
            Text(
                status,
                Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            )
        }
    }
}
