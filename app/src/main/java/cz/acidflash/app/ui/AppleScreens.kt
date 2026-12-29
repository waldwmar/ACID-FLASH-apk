package cz.acidflash.app.ui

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
import cz.acidflash.app.core.AppleDatabase
import cz.acidflash.app.core.AppleFamily
import cz.acidflash.app.core.AppleGuides
import cz.acidflash.app.core.ApplePhotos
import cz.acidflash.app.core.AppleUsb
import cz.acidflash.app.core.Lockdown
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.UsbmuxClient
import cz.acidflash.app.core.UsbmuxFraming
import cz.acidflash.app.core.usb.UsbDevices
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Záložka „iPhone a iPad“ (Balíček 2). Zatím není zapojená do navigace –
 * MainActivity se v tomto balíčku nemění; stačí přidat položku volající
 * AppleScreen(phase).
 */
@Composable
fun AppleScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var deviceText by remember { mutableStateOf("Zatím nezkontrolováno. Připoj iPhone/iPad přes USB OTG.") }
    var infoText by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("") }
    var family by remember { mutableStateOf<AppleFamily?>(null) }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.SERVICE, phase, "iPhone a iPad přes USB OTG") {
            Text(
                "Detekce Apple zařízení (VID 05AC), režim normální / recovery / DFU, " +
                    "informace přes vlastní usbmuxd + lockdownd klient a fotky přes PTP. " +
                    "Vše jen po odemčení a potvrzení „Důvěřovat“ na zařízení vlastníka."
            )
            Text(deviceText)
            Row {
                AcidButton(Section.SERVICE, phase, "Zkontrolovat připojení") {
                    val devices = AppleUsb.attachedAppleDevices(context)
                    deviceText = if (devices.isEmpty()) {
                        "Žádné Apple zařízení nenalezeno. Zkontroluj OTG adaptér a kabel " +
                            "(USB-C/Lightning) a odemkni zařízení."
                    } else devices.joinToString("\n\n") { AppleUsb.describe(it) }
                }
            }
            Row {
                AcidButton(Section.SERVICE, phase, "Informace (lockdownd)") {
                    val device = AppleUsb.attachedAppleDevices(context).firstOrNull()
                    if (device == null) {
                        infoText = "Nejdřív připoj Apple zařízení."
                    } else {
                        UsbDevices.requestPermission(context, device) { granted ->
                            if (!granted) {
                                infoText = "Oprávnění k USB nebylo uděleno."
                            } else scope.launch {
                                infoText = withContext(Dispatchers.IO) {
                                    val client = UsbmuxClient.open(context, device)
                                        ?: return@withContext "usbmux rozhraní není dostupné " +
                                            "(zařízení možná není v normálním režimu)."
                                    try {
                                        client.connectService(UsbmuxFraming.LOCKDOWN_PORT)
                                            ?.let { return@withContext it }
                                        val type = client.lockdownQuery(Lockdown.queryType())
                                        val info = client.lockdownQuery(Lockdown.getValue())
                                        buildString {
                                            type?.get("Type")?.let { append("Služba: ").append(it).append('\n') }
                                            if (info == null) {
                                                append("GetValue neodpovědělo – odemkni zařízení a potvrď „Důvěřovat“.")
                                            } else append(Lockdown.describeInfo(info))
                                        }
                                    } finally {
                                        client.close()
                                    }
                                }
                            }
                        }
                    }
                }
                AcidOutlinedButton("Fotky (PTP)") {
                    val device = AppleUsb.attachedAppleDevices(context).firstOrNull()
                    if (device == null) {
                        infoText = "Nejdřív připoj Apple zařízení."
                    } else {
                        UsbDevices.requestPermission(context, device) { granted ->
                            if (!granted) infoText = "Oprávnění k USB nebylo uděleno."
                            else scope.launch {
                                infoText = withContext(Dispatchers.IO) {
                                    ApplePhotos.listStorage(context, device)
                                }
                            }
                        }
                    }
                }
            }
            if (infoText.isNotEmpty()) {
                Text(infoText, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()))
            }
        }

        AcidCard(Section.SERVICE, phase, "Spárování – Důvěřovat") {
            Text(AppleGuides.trustSteps)
        }

        AcidCard(Section.SERVICE, phase, "Databáze modelů (${AppleDatabase.models.size})") {
            OutlinedTextField(
                value = filter,
                onValueChange = { filter = it },
                label = { Text("Hledat model, identifikátor, čip, rok") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidOutlinedButton("Vše") { family = null }
                AcidOutlinedButton("iPhone") { family = AppleFamily.IPHONE }
                AcidOutlinedButton("iPad") { family = AppleFamily.IPAD }
            }
            val shown = AppleDatabase.search(filter)
                .filter { family == null || it.family == family }
            Text("Zobrazeno: ${shown.size}")
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                for (model in shown) {
                    Text(
                        "${model.name} · ${model.identifier} · ${model.chip} · ${model.year} · ${model.display}" +
                            if (model.note.isNotEmpty()) " · ${model.note}" else ""
                    )
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Záloha") { Text(AppleGuides.backupGuide) }
        AcidCard(Section.SERVICE, phase, "Aplikace") { Text(AppleGuides.appsGuide) }
        AcidCard(Section.SERVICE, phase, "Zrcadlení obrazovky") { Text(AppleGuides.mirroringGuide) }
        AcidCard(Section.SERVICE, phase, "Recovery a DFU") {
            Text(AppleGuides.recoveryGuide)
            Text(AppleGuides.activationLockNote)
        }
    }
}
