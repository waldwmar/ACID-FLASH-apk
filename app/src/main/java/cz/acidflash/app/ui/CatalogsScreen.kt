package cz.acidflash.app.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import coil.compose.AsyncImage
import coil.request.ImageRequest
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.loadBootAnimations
import cz.acidflash.app.core.loadGuides
import cz.acidflash.app.core.loadRetroCodes
import cz.acidflash.app.core.loadRetroModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun CatalogsScreen(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var selectedAnim by remember { mutableStateOf("") }
    val animations = remember { runCatching { loadBootAnimations(context) }.getOrDefault(emptyList()) }

    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        AcidCard(Section.CATALOGS, phase, "České návody offline") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Hledat návod, retro kód nebo model") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidButton(Section.CATALOGS, phase, "Návody") {
                    scope.launch {
                        result = withContext(Dispatchers.IO) {
                            loadGuides(context)
                                .filter {
                                    query.isBlank() || it.name.contains(query, true) ||
                                        it.description.contains(query, true)
                                }
                                .take(20)
                                .joinToString("\n\n") { g ->
                                    "${g.name}\n${g.description}\n" +
                                        g.steps.joinToString("\n") { "• $it" } +
                                        if (g.troubleshooting.isNotEmpty())
                                            "\nProblémy: ${g.troubleshooting}" else ""
                                }
                                .ifBlank { "Žádný návod nenalezen." }
                        }
                    }
                }
                AcidButton(Section.CATALOGS, phase, "Retro kódy") {
                    scope.launch {
                        result = withContext(Dispatchers.IO) {
                            loadRetroCodes(context)
                                .filter {
                                    query.isBlank() || it.brand.contains(query, true) ||
                                        it.title.contains(query, true) || it.code.contains(query)
                                }
                                .take(60)
                                .joinToString("\n") {
                                    "${it.brand}: ${it.code} – ${it.title} (riziko ${it.risk})"
                                }
                                .ifBlank { "Žádný kód nenalezen." }
                        }
                    }
                }
                AcidButton(Section.CATALOGS, phase, "Retro modely") {
                    scope.launch {
                        result = withContext(Dispatchers.IO) {
                            loadRetroModels(context)
                                .filter {
                                    query.isBlank() ||
                                        it.optString("brand").contains(query, true) ||
                                        it.optString("model").contains(query, true)
                                }
                                .take(60)
                                .joinToString("\n") {
                                    "${it.optString("brand")} ${it.optString("model")} " +
                                        "(${it.optInt("year")}, ${it.optString("platform")}, " +
                                        "${it.optString("connector")})"
                                }
                                .ifBlank { "Žádný model nenalezen." }
                        }
                    }
                }
            }
            if (result.isNotEmpty()) {
                Text(result, Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()))
            }
        }

        AcidCard(Section.CATALOGS, phase, "Boot animace") {
            Text("Náhledy jako na desktopu. Instalaci na tento i druhý telefon najdeš v Servis → Boot animace.")
            LazyRow {
                items(animations) { anim ->
                    Column(Modifier.padding(end = 10.dp)) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data("file:///android_asset/${anim.previewAsset}")
                                .build(),
                            contentDescription = anim.title,
                            modifier = Modifier.height(150.dp),
                        )
                        AcidOutlinedButton(anim.title, onClick = { selectedAnim = anim.id })
                    }
                }
            }
            if (selectedAnim.isNotEmpty()) {
                Text("Vybráno: $selectedAnim – nainstaluj ji v Servis → Boot animace.")
            }
        }

        AcidCard(Section.CATALOGS, phase, "ROM pro tento telefon") {
            Text("Model: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
            Text(
                "Nabídku ROM (EU/Global, oficiální i upravené) sestaví desktop podle codename. " +
                    "Tady jsou přímé zdroje:"
            )
            Row {
                AcidOutlinedButton("LineageOS", onClick = {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://download.lineageos.org/devices/${Build.DEVICE}")
                        )
                    )
                })
                AcidOutlinedButton("TWRP", onClick = {
                    context.startActivity(
                        Intent(
                            Intent.ACTION_VIEW,
                            Uri.parse("https://twrp.me/Devices/")
                        )
                    )
                })
                AcidOutlinedButton("OrangeFox", onClick = {
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW, Uri.parse("https://orangefox.download/"))
                    )
                })
            }
        }
    }
}
