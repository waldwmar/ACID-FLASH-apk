package cz.acidflash.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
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
import cz.acidflash.app.core.PcClient
import cz.acidflash.app.core.Section
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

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
                InfoRow(pc.name, "${pc.host}:${pc.port}")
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
            val pc = pcs.firstOrNull()
            if (pc != null) {
                Row {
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

        AcidCard(Section.PC, phase, "Bezdrátové ADB") {
            Text(
                "Android 11+: Nastavení → Vývojářské možnosti → Bezdrátové ladění → " +
                    "Spárovat zařízení s párovacím kódem. Kód zadej na desktopu v ACID FLASH. " +
                    "Telefon a PC musí být na stejné Wi-Fi."
            )
        }
    }
}
