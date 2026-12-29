package cz.acidflash.app.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cz.acidflash.app.core.AdbUsbGuide
import cz.acidflash.app.core.BatteryReader
import cz.acidflash.app.core.MirrorStatus
import cz.acidflash.app.core.OperationProgress
import cz.acidflash.app.core.PairingStore
import cz.acidflash.app.core.PcAddress
import cz.acidflash.app.core.PcBluetooth
import cz.acidflash.app.core.PcBluetoothClient
import cz.acidflash.app.core.PcBluetoothDevice
import cz.acidflash.app.core.PcBluetoothServer
import cz.acidflash.app.core.PcConnectionClient
import cz.acidflash.app.core.PcControlCommand
import cz.acidflash.app.core.PcEndpoint
import cz.acidflash.app.core.PcFile
import cz.acidflash.app.core.PcIncomingCommand
import cz.acidflash.app.core.PcMessage
import cz.acidflash.app.core.PcQrPayload
import cz.acidflash.app.core.PcRemoteGuides
import cz.acidflash.app.core.PcTransport
import cz.acidflash.app.core.PhoneClipboard
import cz.acidflash.app.core.PhoneRing
import cz.acidflash.app.core.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Obrazovka „Propojení“ (Balíček 1): USB přes adb, Wi-Fi LAN, Bluetooth,
 * internet/VPN, QR párování a funkce nad spojením (soubory, schránka,
 * notifikace/SMS do PC, ovládání PC, zrcadlení, záloha, operace, ring,
 * baterie, příkazy z PC). Integraci do navigace dělá koordinátor:
 * `PcConnectionScreen(phase)`.
 */
@Composable
fun PcConnectionScreen(phase: Float = 0f) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val activePc = remember { PairingStore.active(context) }

    var status by remember { mutableStateOf("") }
    var transport by remember { mutableStateOf(PcTransport.WIFI_LAN) }
    var pcName by remember { mutableStateOf(activePc?.name ?: "PC") }
    var host by remember { mutableStateOf(activePc?.host ?: "") }
    var portText by remember { mutableStateOf((activePc?.port ?: PcEndpoint.DEFAULT_PORT).toString()) }
    var token by remember { mutableStateOf(activePc?.token ?: "") }
    var internetAddress by remember { mutableStateOf("") }
    var qrText by remember { mutableStateOf("") }
    var generatedQr by remember { mutableStateOf("") }
    var clipboardText by remember { mutableStateOf("") }
    var smsSender by remember { mutableStateOf("") }
    var smsText by remember { mutableStateOf("") }
    var files by remember { mutableStateOf<List<PcFile>>(emptyList()) }
    var operations by remember { mutableStateOf<List<OperationProgress>>(emptyList()) }
    var mirror by remember { mutableStateOf<MirrorStatus?>(null) }
    var commands by remember { mutableStateOf<List<PcIncomingCommand>>(emptyList()) }
    var btDevices by remember { mutableStateOf<List<PcBluetoothDevice>>(emptyList()) }
    var btSelected by remember { mutableStateOf<PcBluetoothDevice?>(null) }
    var btServerRunning by remember { mutableStateOf(false) }
    var btServer by remember { mutableStateOf<PcBluetoothServer?>(null) }
    var openGuideId by remember { mutableStateOf<String?>(null) }
    var pendingControl by remember { mutableStateOf<PcControlCommand?>(null) }
    var pendingCommand by remember { mutableStateOf<PcIncomingCommand?>(null) }
    var uploadAsBackup by remember { mutableStateOf(false) }

    fun endpoint(): PcEndpoint? = when (transport) {
        PcTransport.USB_ADB -> AdbUsbGuide.endpoint(token.trim(), pcName.ifBlank { "PC (USB)" })
        PcTransport.WIFI_LAN -> PcEndpoint(
            name = pcName.ifBlank { "PC" },
            host = host.trim(),
            port = portText.toIntOrNull() ?: PcEndpoint.DEFAULT_PORT,
            token = token.trim(),
            transport = PcTransport.WIFI_LAN,
        )
        PcTransport.INTERNET -> PcAddress.parseAddressInput(
            internetAddress, token, pcName, PcTransport.INTERNET,
        )
        PcTransport.BLUETOOTH -> btSelected?.let {
            PcEndpoint(it.name, it.address, PcEndpoint.DEFAULT_PORT, token.trim(),
                PcTransport.BLUETOOTH)
        }
    }

    fun httpClient(): PcConnectionClient? {
        val ep = endpoint()
        if (ep == null) {
            status = "Nejdřív vyplň adresu a token (u Bluetooth vyber zařízení)."
            return null
        }
        if (ep.transport == PcTransport.BLUETOOTH) {
            status = "Tahle funkce jede přes HTTP – přepni na USB, Wi-Fi nebo internet."
            return null
        }
        val errors = ep.validate()
        if (errors.isNotEmpty()) {
            status = errors.joinToString("\n")
            return null
        }
        return PcConnectionClient(ep)
    }

    /** Spustí blokující práci na IO a výsledek/chybu ukáže ve stavu. */
    fun runIo(block: () -> String) {
        scope.launch {
            status = try {
                withContext(Dispatchers.IO) { block() }
            } catch (e: Exception) {
                "Nepodařilo se: ${e.message}"
            }
        }
    }

    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        val client = httpClient()
        if (uri == null || client == null) return@rememberLauncherForActivityResult
        val asBackup = uploadAsBackup
        runIo {
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "soubor"
            val temp = File(context.cacheDir, name)
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { input.copyTo(it) }
            } ?: throw IllegalStateException("Soubor nejde přečíst.")
            if (asBackup) {
                client.uploadBackup(temp)
                "Záloha $name odeslána do PC ${client.endpoint.name}."
            } else {
                client.uploadFile(temp, name)
                "Soubor $name odeslán do PC ${client.endpoint.name}."
            }
        }
    }

    val bluetoothPermission = rememberPermissionLauncher { granted ->
        status = if (granted) {
            "Oprávnění Bluetooth povoleno. Načti spárovaná zařízení."
        } else {
            "Bez oprávnění Bluetooth spojení nepůjde. Povol ho v nastavení aplikace."
        }
    }

    pendingControl?.let { command ->
        AlertDialog(
            onDismissRequest = { pendingControl = null },
            title = { Text("Opravdu provést na PC?") },
            text = { Text("Příkaz: ${command.labelCs}\n\nPC ho provede hned po odeslání.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingControl = null
                    httpClient()?.let { client ->
                        runIo {
                            client.control(command, confirmedByUser = true)
                            "Na PC odesláno: ${command.labelCs}."
                        }
                    }
                }) { Text("Provést") }
            },
            dismissButton = {
                TextButton(onClick = { pendingControl = null }) { Text("Zrušit") }
            },
        )
    }

    pendingCommand?.let { command ->
        AlertDialog(
            onDismissRequest = { pendingCommand = null },
            title = { Text("Provést příkaz z PC?") },
            text = {
                Text(
                    "${command.type?.labelCs ?: command.rawType}\n\n" +
                        "Citlivý příkaz se provede jen po tvém potvrzení.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingCommand = null
                    httpClient()?.let { client ->
                        runIo {
                            val result = client.executeIncoming(
                                context, command, confirmedByUser = true,
                            )
                            runCatching { client.ackCommand(command.id, true, result) }
                            result
                        }
                    }
                }) { Text("Provést") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCommand = null }) { Text("Zrušit") }
            },
        )
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        AcidCard(Section.PC, phase, "Propojení s PC") {
            Text(
                "Vyber způsob spojení. Token najdeš v desktopové ACID FLASH " +
                    "u párování; bez tokenu PC nic neprovede.",
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                PcTransport.entries.forEach { item ->
                    if (item == transport) {
                        AcidButton(Section.PC, phase, item.labelCs) { transport = item }
                    } else {
                        AcidOutlinedButton(item.labelCs, onClick = { transport = item })
                    }
                }
            }
            Text(transport.descriptionCs)
            OutlinedTextField(
                value = pcName, onValueChange = { pcName = it },
                label = { Text("Název PC") }, modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token, onValueChange = { token = it },
                label = { Text("Párovací token z desktopu") },
                modifier = Modifier.fillMaxWidth(),
            )
            if (status.isNotEmpty()) Text(status)
        }

        when (transport) {
            PcTransport.USB_ADB -> AcidCard(Section.PC, phase, "USB kabel přes adb") {
                AdbUsbGuide.stepsCs.forEach { step -> Text("• $step") }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidButton(Section.PC, phase, "Ověřit USB spojení") {
                        runIo { AdbUsbGuide.checkStatus(token.trim()).detailCs }
                    }
                    AcidOutlinedButton("Kopírovat adb příkaz", onClick = {
                        PhoneClipboard.write(context, AdbUsbGuide.reverseCommand, "adb příkaz")
                        status = "Příkaz zkopírován: ${AdbUsbGuide.reverseCommand}"
                    })
                }
            }

            PcTransport.WIFI_LAN -> AcidCard(Section.PC, phase, "Wi-Fi v místní síti") {
                Text("Telefon a PC musí být na stejné Wi-Fi. Adresu PC ukáže desktop u QR kódu.")
                OutlinedTextField(
                    value = host, onValueChange = { host = it },
                    label = { Text("IP adresa nebo název PC") },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = portText, onValueChange = { portText = it },
                    label = { Text("Port (obvykle 8766)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidButton(Section.PC, phase, "Ověřit a uložit PC") {
                        val client = httpClient() ?: return@AcidButton
                        runIo {
                            val check = client.checkConnection()
                            if (check.reachable) {
                                PairingStore.add(context, client.endpoint.toPairedPc())
                                client.registerDevice(context)
                                check.detailCs + " Uloženo jako spárované PC."
                            } else {
                                check.detailCs
                            }
                        }
                    }
                }
            }

            PcTransport.BLUETOOTH -> AcidCard(Section.PC, phase, "Bluetooth (RFCOMM)") {
                Text(
                    "PC musí být s telefonem spárované v nastavení Bluetooth " +
                        "a na PC musí běžet ACID FLASH Bluetooth server. " +
                        "Hodí se na příkazy, schránku a notifikace, ne na velké soubory.",
                )
                InfoRow(
                    "Bluetooth",
                    when {
                        !PcBluetooth.isSupported(context) -> "telefon ho nemá"
                        !PcBluetooth.isEnabled(context) -> "vypnuté"
                        !PcBluetooth.hasPermission(context) -> "chybí oprávnění"
                        else -> "zapnuté"
                    },
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        !PcBluetooth.hasPermission(context)
                    ) {
                        AcidButton(Section.PC, phase, "Povolit Bluetooth") {
                            bluetoothPermission.launch(
                                arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
                            )
                        }
                    }
                    AcidButton(Section.PC, phase, "Načíst spárovaná zařízení") {
                        status = try {
                            btDevices = PcBluetooth.bondedDevices(context)
                            "Spárovaných zařízení: ${btDevices.size}. Vyber PC."
                        } catch (e: Exception) {
                            "Nepodařilo se: ${e.message}"
                        }
                    }
                }
                btDevices.forEach { device ->
                    InfoRow(device.name, device.address)
                    AcidOutlinedButton(
                        if (btSelected?.address == device.address) "Vybráno" else "Vybrat",
                        onClick = { btSelected = device },
                    )
                }
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    AcidButton(Section.PC, phase, "Ping přes Bluetooth") {
                        val device = btSelected
                        if (device == null) {
                            status = "Nejdřív vyber spárované PC."
                        } else {
                            runIo {
                                PcBluetoothClient(context, device.address).use { client ->
                                    val reply = client.ping()
                                    "PC ${device.name} odpovědělo přes Bluetooth: " +
                                        "${reply.type} ${reply.fields}"
                                }
                            }
                        }
                    }
                    AcidOutlinedButton("Poslat schránku přes Bluetooth", onClick = {
                        val device = btSelected
                        val text = PhoneClipboard.read(context)
                        when {
                            device == null -> status = "Nejdřív vyber spárované PC."
                            text.isNullOrEmpty() -> status = "Schránka telefonu je prázdná."
                            else -> runIo {
                                PcBluetoothClient(context, device.address).use {
                                    it.connect(); it.sendClipboard(text)
                                }
                                "Schránka odeslána přes Bluetooth do ${device.name}."
                            }
                        }
                    })
                }
                Text(
                    "Server v telefonu: PC se může připojit sem a poslat příkaz " +
                        "(ping, rozzvonění). Citlivé příkazy server sám neprovádí.",
                )
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    if (!btServerRunning) {
                        AcidButton(Section.PC, phase, "Spustit Bluetooth server") {
                            val server = PcBluetoothServer(context)
                            btServer = server
                            btServerRunning = true
                            status = "Bluetooth server čeká na připojení PC…"
                            scope.launch {
                                status = try {
                                    val message = withContext(Dispatchers.IO) {
                                        server.acceptOne { incoming ->
                                            when (incoming.type) {
                                                "ping" -> PcMessage(
                                                    type = "pong",
                                                    fields = mapOf("source" to "phone"),
                                                )
                                                "ring" -> {
                                                    PhoneRing.start(context)
                                                    PcMessage(type = "ok",
                                                        fields = mapOf("detail" to "zvoní"))
                                                }
                                                "stop_ring" -> {
                                                    PhoneRing.stop()
                                                    PcMessage(type = "ok",
                                                        fields = mapOf("detail" to "ticho"))
                                                }
                                                else -> PcMessage(
                                                    type = "error",
                                                    fields = mapOf(
                                                        "detail" to
                                                            "Příkaz vyžaduje potvrzení v aplikaci.",
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                    "Bluetooth: přijato ${message?.type ?: "nic"}."
                                } catch (e: Exception) {
                                    "Bluetooth server skončil: ${e.message}"
                                } finally {
                                    btServerRunning = false
                                    btServer = null
                                }
                            }
                        }
                    } else {
                        AcidOutlinedButton("Zastavit Bluetooth server", onClick = {
                            btServer?.close()
                            btServerRunning = false
                            status = "Bluetooth server zastaven."
                        })
                    }
                }
            }

            PcTransport.INTERNET -> AcidCard(Section.PC, phase, "Vzdáleně přes internet / VPN") {
                Text(
                    "Zadej adresu PC: Tailscale 100.x.y.z, VPN adresu, nebo " +
                        "https://doména/cesta. Holé HTTP na veřejnou adresu aplikace odmítne.",
                )
                OutlinedTextField(
                    value = internetAddress, onValueChange = { internetAddress = it },
                    label = { Text("Adresa PC (např. 100.101.102.103 nebo https://…)") },
                    modifier = Modifier.fillMaxWidth(),
                )
                AcidButton(Section.PC, phase, "Ověřit vzdálené spojení") {
                    val client = httpClient() ?: return@AcidButton
                    runIo {
                        val check = client.checkConnection()
                        if (check.reachable) {
                            client.registerDevice(context)
                            check.detailCs + " Latence ${check.latencyMs} ms."
                        } else {
                            check.detailCs
                        }
                    }
                }
                PcRemoteGuides.all.forEach { guide ->
                    AcidOutlinedButton(guide.titleCs, onClick = {
                        openGuideId = if (openGuideId == guide.id) null else guide.id
                    })
                    if (openGuideId == guide.id) {
                        Text(guide.summaryCs)
                        guide.stepsCs.forEachIndexed { index, step ->
                            Text("${index + 1}. $step")
                        }
                        guide.warningsCs.forEach { warning -> Text("⚠ $warning") }
                    }
                }
            }
        }

        AcidCard(Section.PC, phase, "QR párování") {
            Text(
                "Vlož obsah QR kódu z desktopu (nebo ho naskenuj v záložce PC), " +
                    "případně vygeneruj payload pro aktuální nastavení a předej ho PC.",
            )
            OutlinedTextField(
                value = qrText, onValueChange = { qrText = it },
                label = { Text("Párovací kód acidflash://pair?…") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Použít párovací kód") {
                    val ep = PcQrPayload.parse(qrText)
                    if (ep == null) {
                        status = "Tohle není platný párovací kód ACID FLASH."
                    } else {
                        transport = ep.transport
                        pcName = ep.name
                        token = ep.token
                        when (ep.transport) {
                            PcTransport.BLUETOOTH ->
                                btSelected = PcBluetoothDevice(ep.name, ep.host)
                            PcTransport.INTERNET -> internetAddress = ep.baseUrl
                            else -> {
                                host = ep.host
                                portText = ep.port.toString()
                            }
                        }
                        if (ep.transport != PcTransport.BLUETOOTH && !ep.useHttps) {
                            PairingStore.add(context, ep.toPairedPc())
                        }
                        status = "Párovací kód načten: ${ep.name}, ${ep.transport.labelCs}."
                    }
                }
                AcidOutlinedButton("Vygenerovat payload", onClick = {
                    val ep = endpoint()
                    if (ep == null) {
                        status = "Nejdřív vyplň adresu a token."
                    } else {
                        generatedQr = PcQrPayload.generate(ep)
                        status = "Payload vygenerován. Zkopíruj ho, nebo z něj udělej QR kód."
                    }
                })
            }
            if (generatedQr.isNotEmpty()) {
                Text(generatedQr)
                AcidOutlinedButton("Kopírovat payload", onClick = {
                    PhoneClipboard.write(context, generatedQr, "Párovací kód ACID FLASH")
                    status = "Párovací payload zkopírován do schránky."
                })
            }
        }

        AcidCard(Section.PC, phase, "Soubory a záloha do PC") {
            Text(
                "Soubory nabízené z PC si stáhneš do telefonu, z telefonu pošleš " +
                    "libovolný soubor nebo zálohovací ZIP do PC.",
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Načíst soubory z PC") {
                    val client = httpClient() ?: return@AcidButton
                    scope.launch {
                        try {
                            files = withContext(Dispatchers.IO) { client.listFiles() }
                            status = "Na PC je ${files.size} souborů pro telefon."
                        } catch (e: Exception) {
                            status = "Načtení selhalo: ${e.message}"
                        }
                    }
                }
                AcidOutlinedButton("Poslat soubor do PC", onClick = {
                    uploadAsBackup = false
                    uploadLauncher.launch(arrayOf("*/*"))
                })
                AcidOutlinedButton("Poslat zálohu (ZIP) do PC", onClick = {
                    uploadAsBackup = true
                    uploadLauncher.launch(arrayOf("*/*"))
                })
            }
            files.forEach { file ->
                InfoRow(file.name, pcConnectionFormatSize(file.size))
                AcidOutlinedButton("Stáhnout do telefonu", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        val dir = File(context.getExternalFilesDir(null), "pc-soubory")
                        val downloaded = client.downloadFile(file.name, dir)
                        "Staženo: ${downloaded.absolutePath}"
                    }
                })
            }
        }

        AcidCard(Section.PC, phase, "Schránka oběma směry") {
            OutlinedTextField(
                value = clipboardText, onValueChange = { clipboardText = it },
                label = { Text("Text pro PC (prázdné = schránka telefonu)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Poslat do PC") {
                    val client = httpClient() ?: return@AcidButton
                    runIo {
                        val text = clipboardText.ifBlank {
                            PhoneClipboard.read(context)
                                ?: throw IllegalStateException("Schránka telefonu je prázdná.")
                        }
                        client.sendClipboard(text)
                        "Text odeslán do schránky PC (${text.length} znaků)."
                    }
                }
                AcidOutlinedButton("Načíst z PC do telefonu", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        val text = client.pullClipboardToPhone(context)
                        clipboardText = text
                        "Schránka z PC vložena do telefonu (${text.length} znaků)."
                    }
                })
            }
        }

        AcidCard(Section.PC, phase, "Notifikace a SMS do PC") {
            Text(
                "Ručně odešleš zprávu na PC. Automatické předávání notifikací " +
                    "vyžaduje oprávnění přístupu k notifikacím a u SMS oprávnění " +
                    "čtení SMS – zapojí se v nastavení aplikace.",
            )
            OutlinedTextField(
                value = smsSender, onValueChange = { smsSender = it },
                label = { Text("Odesílatel / aplikace") },
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = smsText, onValueChange = { smsText = it },
                label = { Text("Text zprávy") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Poslat jako notifikaci") {
                    val client = httpClient() ?: return@AcidButton
                    runIo {
                        client.forwardNotification(
                            smsSender.ifBlank { "ACID FLASH" }, "Z telefonu", smsText,
                        )
                        "Notifikace odeslána na PC."
                    }
                }
                AcidOutlinedButton("Poslat jako SMS", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        client.forwardSms(smsSender.ifBlank { "neznámé číslo" }, smsText)
                        "SMS předána na PC."
                    }
                })
            }
        }

        AcidCard(Section.PC, phase, "Ovládání PC") {
            Text("Citlivé příkazy (uspání, vypnutí, restart) se ptají na potvrzení.")
            PcControlCommand.entries.chunked(3).forEach { rowCommands ->
                Row(Modifier.horizontalScroll(rememberScrollState())) {
                    rowCommands.forEach { command ->
                        AcidOutlinedButton(command.labelCs, onClick = {
                            if (command.sensitive) {
                                pendingControl = command
                            } else {
                                httpClient()?.let { client ->
                                    runIo {
                                        client.control(command)
                                        "Na PC odesláno: ${command.labelCs}."
                                    }
                                }
                            }
                        })
                    }
                }
            }
        }

        AcidCard(Section.PC, phase, "Zrcadlení a průběh operací") {
            Text(
                "Samotné zrcadlení obrazovky dělá desktop (např. scrcpy přes USB " +
                    "nebo Wi-Fi); tady vidíš jeho stav a můžeš ho vyžádat či zastavit.",
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Stav zrcadlení") {
                    val client = httpClient() ?: return@AcidButton
                    scope.launch {
                        try {
                            mirror = withContext(Dispatchers.IO) { client.mirrorStatus() }
                            status = "Zrcadlení: ${mirror?.detailCs}"
                        } catch (e: Exception) {
                            status = "Stav zrcadlení se nepodařilo načíst: ${e.message}"
                        }
                    }
                }
                AcidOutlinedButton("Spustit zrcadlení", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        client.startMirror()
                        "Požadavek na zrcadlení odeslán na PC."
                    }
                })
                AcidOutlinedButton("Zastavit zrcadlení", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        client.stopMirror()
                        "Zrcadlení zastaveno."
                    }
                })
            }
            mirror?.let {
                InfoRow("Zrcadlení", if (it.active) "běží" else "neběží")
                it.resolution?.let { res -> InfoRow("Rozlišení", res) }
                it.fps?.let { fps -> InfoRow("FPS", fps.toString()) }
            }
            AcidButton(Section.PC, phase, "Načíst průběh operací") {
                val client = httpClient() ?: return@AcidButton
                scope.launch {
                    try {
                        operations = withContext(Dispatchers.IO) { client.operations() }
                        status = if (operations.isEmpty()) {
                            "Na PC neběží žádná operace."
                        } else {
                            "Operací: ${operations.size}"
                        }
                    } catch (e: Exception) {
                        status = "Operace se nepodařilo načíst: ${e.message}"
                    }
                }
            }
            operations.take(15).forEach { operation ->
                InfoRow(operation.title, "${operation.status} · ${operation.progressPercent} %")
                if (!operation.isFinished && operation.id.isNotEmpty()) {
                    Row(Modifier.horizontalScroll(rememberScrollState())) {
                        if (operation.status == "waiting_confirmation") {
                            AcidButton(Section.PC, phase, "Potvrdit operaci") {
                                val client = httpClient() ?: return@AcidButton
                                runIo {
                                    client.confirmOperation(operation.id, true)
                                    "Operace potvrzena."
                                }
                            }
                            AcidOutlinedButton("Odmítnout", onClick = {
                                val client = httpClient() ?: return@AcidOutlinedButton
                                runIo {
                                    client.confirmOperation(operation.id, false)
                                    "Operace odmítnuta."
                                }
                            })
                        }
                        AcidOutlinedButton("Zrušit operaci", onClick = {
                            val client = httpClient() ?: return@AcidOutlinedButton
                            runIo {
                                client.cancelOperation(operation.id)
                                "Operace zrušena."
                            }
                        })
                    }
                }
            }
        }

        AcidCard(Section.PC, phase, "Najít telefon, baterie a příkazy z PC") {
            InfoRow("Baterie", BatteryReader.read(context).summaryCs())
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.PC, phase, "Rozzvonit telefon") {
                    PhoneRing.start(context)
                    status = "Telefon zvoní. Zastavíš ho tlačítkem níže."
                }
                AcidOutlinedButton("Zastavit zvonění", onClick = {
                    PhoneRing.stop()
                    status = "Zvonění zastaveno."
                })
                AcidOutlinedButton("Odeslat baterii a stav do PC", onClick = {
                    val client = httpClient() ?: return@AcidOutlinedButton
                    runIo {
                        client.sendDeviceStatus(context)
                        BatteryReader.read(context).summaryCs() + " Odesláno do PC."
                    }
                })
            }
            Text(
                "Příkazy z PC se provádí jen z povoleného seznamu; citlivé " +
                    "(schránka, záloha) až po tvém potvrzení.",
            )
            AcidButton(Section.PC, phase, "Načíst příkazy z PC") {
                val client = httpClient() ?: return@AcidButton
                scope.launch {
                    try {
                        commands = withContext(Dispatchers.IO) { client.pollCommands() }
                        status = if (commands.isEmpty()) {
                            "Žádné čekající příkazy z PC."
                        } else {
                            "Čekajících příkazů: ${commands.size}"
                        }
                    } catch (e: Exception) {
                        status = "Příkazy se nepodařilo načíst: ${e.message}"
                    }
                }
            }
            commands.forEach { command ->
                InfoRow(
                    command.type?.labelCs ?: "Neznámý příkaz (${command.rawType})",
                    if (command.requiresConfirmation) "vyžaduje potvrzení" else "povolený",
                )
                if (command.isAllowed) {
                    AcidOutlinedButton("Provést", onClick = {
                        if (command.requiresConfirmation) {
                            pendingCommand = command
                        } else {
                            httpClient()?.let { client ->
                                runIo {
                                    val result = client.executeIncoming(context, command)
                                    runCatching {
                                        client.ackCommand(command.id, true, result)
                                    }
                                    result
                                }
                            }
                        }
                    })
                }
            }
        }
    }
}

private fun pcConnectionFormatSize(bytes: Long): String = when {
    bytes >= 1024 * 1024 -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    bytes >= 1024 -> "${bytes / 1024} KB"
    else -> "$bytes B"
}
