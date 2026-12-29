package cz.acidflash.app.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import cz.acidflash.app.core.BootAnimation
import cz.acidflash.app.core.RemoteKeyboard
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.SystemTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun copyUriToCache(context: android.content.Context, uri: Uri, name: String): File {
    val out = File(context.cacheDir, name)
    context.contentResolver.openInputStream(uri)?.use { input ->
        out.outputStream().use { input.copyTo(it) }
    } ?: throw IllegalStateException("Soubor se nepodařilo otevřít.")
    return out
}

/**
 * Boot animace totožná s desktopem: galerie 25 animací s náhledy,
 * vlastní soubor, automatický návrh podle zařízení, instalace na tento
 * i druhý telefon (Magisk modul se zálohou), Xiaomi .mtz, Samsung QMG návod.
 */
@Composable
fun BootAnimTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var profileText by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<BootAnimation.Entry?>(null) }
    var builtPath by remember { mutableStateOf("") }
    val gallery = remember {
        runCatching { BootAnimation.loadGallery(context) }.getOrDefault(emptyList())
    }

    fun outDir(): File =
        File(context.getExternalFilesDir(null), "bootanim").apply { mkdirs() }

    fun runIO(block: () -> String) {
        scope.launch {
            status = "Pracuju…"
            status = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "Chyba: ${it.message}" }
        }
    }

    val ownFile = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runIO {
            val input = copyUriToCache(context, uri, "bootanim-vlastni")
            val profile = BootAnimation.localProfile(context)
            val params = BootAnimation.idealParams(profile, media = true)
            val out = File(outDir(), "bootanimation-vlastni.zip")
            BootAnimation.buildFromFile(context, input, params, out)
            builtPath = out.absolutePath
            val v = BootAnimation.validate(out)
            "Vytvořeno z vlastního souboru: ${out.name} " +
                "(${v.width}×${v.height}, ${v.fps} fps, platné: ${v.valid}). " +
                (v.errors + v.warnings).joinToString(" ")
        }
    }

    Column {
        AcidCard(Section.SERVICE, phase, "Boot animace – zařízení a návrh") {
            Text(
                "Stejná galerie a parametry jako na desktopu. Aplikace sama " +
                    "navrhne animaci podle rozlišení, RAM a čipu zařízení."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Tento telefon") {
                    runIO {
                        val profile = BootAnimation.localProfile(context)
                        val suggestion = BootAnimation.suggest(profile, gallery)
                        selected = suggestion?.entry
                        profileText = "${profile.manufacturer} ${profile.model}, " +
                            "${profile.width}×${profile.height}, RAM " +
                            "${profile.ramGb} GB, ${profile.soc}, root: " +
                            "${profile.rootManager}, stávající: " +
                            "${profile.existingPath.ifBlank { "nenalezena" }} " +
                            "(${profile.existingFormat})"
                        "Návrh: ${suggestion?.entry?.title} – ${suggestion?.reason}"
                    }
                }
                AcidButton(Section.SERVICE, phase, "Druhý telefon") {
                    val client = ServiceSession.adb
                    if (client == null) {
                        status = "Nejdřív připoj druhý telefon (Zařízení/Bezdrátově)."
                    } else runIO {
                        val profile = BootAnimation.remoteProfile(client)
                        val suggestion = BootAnimation.suggest(profile, gallery)
                        selected = suggestion?.entry
                        profileText = "${profile.manufacturer} ${profile.model}, " +
                            "${profile.width}×${profile.height}, RAM " +
                            "${profile.ramGb} GB, ${profile.soc}, root: " +
                            "${profile.rootManager}, stávající: " +
                            "${profile.existingPath.ifBlank { "nenalezena" }} " +
                            "(${profile.existingFormat})"
                        "Návrh pro druhý telefon: ${suggestion?.entry?.title} – " +
                            "${suggestion?.reason}"
                    }
                }
            }
            if (profileText.isNotEmpty()) Text(profileText)
        }

        AcidCard(Section.SERVICE, phase, "Galerie 25 animací") {
            LazyRow {
                items(gallery) { entry ->
                    Column(Modifier.padding(end = 10.dp)) {
                        AsyncImage(
                            model = ImageRequest.Builder(context)
                                .data("file:///android_asset/${entry.previewAsset}")
                                .build(),
                            contentDescription = entry.title,
                            modifier = Modifier.height(150.dp),
                        )
                        FilterChip(
                            selected = selected?.id == entry.id,
                            onClick = { selected = entry },
                            label = { Text(entry.title) },
                        )
                    }
                }
            }
            selected?.let { Text("${it.title}: ${it.description}") }
            Row {
                AcidButton(Section.SERVICE, phase, "Vytvořit vybranou") {
                    val entry = selected
                    if (entry == null) {
                        status = "Nejdřív vyber animaci z galerie."
                    } else runIO {
                        val profile = BootAnimation.localProfile(context)
                        val params = BootAnimation.idealParams(profile)
                        val out = File(outDir(), "bootanimation-${entry.id}.zip")
                        BootAnimation.buildFromGallery(context, entry, params, out)
                        builtPath = out.absolutePath
                        val v = BootAnimation.validate(out)
                        "Vytvořeno: ${out.name} (${v.width}×${v.height}, " +
                            "${v.fps} fps, platné: ${v.valid})."
                    }
                }
                AcidOutlinedButton("Vlastní soubor…", onClick = {
                    ownFile.launch(arrayOf("*/*"))
                })
            }
            if (builtPath.isNotEmpty()) Text("Připraveno: $builtPath")
        }

        AcidCard(Section.SERVICE, phase, "Instalace a export") {
            Text(
                "Instalace je systemless přes Magisk/KernelSU/APatch modul " +
                    "se zálohou původní animace. Obnova = odebrání modulu a restart."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Instalovat sem") {
                    if (builtPath.isEmpty()) {
                        status = "Nejdřív vytvoř animaci."
                    } else runIO {
                        BootAnimation.installLocal(
                            context, File(builtPath),
                            BootAnimation.localProfile(context),
                        )
                    }
                }
                AcidButton(Section.SERVICE, phase, "Instalovat do druhého") {
                    val client = ServiceSession.adb
                    when {
                        builtPath.isEmpty() -> status = "Nejdřív vytvoř animaci."
                        client == null ->
                            status = "Nejdřív připoj druhý telefon (Zařízení/Bezdrátově)."
                        else -> runIO {
                            BootAnimation.installRemote(
                                context, client, File(builtPath),
                                BootAnimation.remoteProfile(client),
                            )
                        }
                    }
                }
            }
            Row {
                AcidOutlinedButton("Obnovit původní (sem)", onClick = {
                    runIO { BootAnimation.restoreLocal(context) }
                })
                AcidOutlinedButton("Obnovit původní (druhý)", onClick = {
                    val client = ServiceSession.adb
                    if (client == null) status = "Druhý telefon není připojený."
                    else runIO { BootAnimation.restoreRemote(client) }
                })
            }
            Row {
                AcidOutlinedButton("Export Xiaomi .mtz", onClick = {
                    if (builtPath.isEmpty()) status = "Nejdřív vytvoř animaci."
                    else runIO {
                        val out = File(outDir(), "acid-bootanim.mtz")
                        BootAnimation.buildXiaomiMtz(File(builtPath), out)
                        "Xiaomi téma uloženo: ${out.absolutePath}. " +
                            "Importuj ho v aplikaci Témata (experimentální)."
                    }
                })
                AcidOutlinedButton("Export Magisk modul", onClick = {
                    if (builtPath.isEmpty()) status = "Nejdřív vytvoř animaci."
                    else runIO {
                        val out = File(outDir(), "acid-flash-bootanim-module.zip")
                        BootAnimation.buildMagiskModule(
                            File(builtPath), "/system/media/bootanimation.zip", out,
                        )
                        "Magisk modul uložen: ${out.absolutePath}"
                    }
                })
            }
            AcidOutlinedButton("Samsung QMG – návod a export snímků", onClick = {
                if (builtPath.isEmpty()) {
                    status = BootAnimation.SAMSUNG_QMG_GUIDE
                } else runIO {
                    val dir = File(outDir(), "samsung-qmg").apply { mkdirs() }
                    val files = BootAnimation.exportSamsungFrames(File(builtPath), dir)
                    BootAnimation.SAMSUNG_QMG_GUIDE +
                        "\nExportováno ${files.size} souborů do ${dir.absolutePath}"
                }
            })
            if (status.isNotEmpty()) Text(status)
        }
    }
}

/**
 * Vzdálená bezdrátová klávesnice a myš: ovládání vstupu připojeného
 * zařízení z tohoto telefonu přes ADB (OTG i Wi-Fi), pomocná IME aplikace
 * pro diakritiku a LAN server pro psaní z prohlížeče jiného zařízení.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RemoteKeyboardTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var text by remember { mutableStateOf("") }
    var meta by remember { mutableStateOf(0) }
    var lanUrl by remember { mutableStateOf("") }
    val server = remember { RemoteKeyboard.LanServer() }

    DisposableEffect(Unit) {
        onDispose { runCatching { server.stop() } }
    }

    fun runIO(block: () -> String) {
        scope.launch {
            status = runCatching { withContext(Dispatchers.IO) { block() } }
                .getOrElse { "Chyba: ${it.message}" }
        }
    }

    fun withClient(block: (cz.acidflash.app.core.usb.AdbClient) -> String) {
        val client = ServiceSession.adb
        if (client == null) {
            status = "Nejdřív připoj druhý telefon (Zařízení/Bezdrátově)."
        } else runIO { block(client) }
    }

    val helperApk = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        withClient { client ->
            val apk = copyUriToCache(context, uri, "helper-ime.apk")
            RemoteKeyboard.installHelper(client, apk)
        }
    }

    Column {
        AcidCard(Section.SERVICE, phase, "Vzdálená klávesnice – text") {
            Text(
                "Piš na tomto telefonu, text se odešle do připojeného zařízení " +
                    "(USB OTG i bezdrátově). Diakritiku přenese pomocná aplikace."
            )
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Text pro druhé zařízení") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Odeslat text") {
                    withClient { RemoteKeyboard.sendText(it, text) }
                }
                AcidOutlinedButton("Odeslat + Enter", onClick = {
                    withClient { client ->
                        RemoteKeyboard.sendText(client, text) + "\n" +
                            RemoteKeyboard.sendKey(client, 66)
                    }
                })
            }
        }

        AcidCard(Section.SERVICE, phase, "Klávesy a modifikátory") {
            FlowRow {
                RemoteKeyboard.MODIFIERS.forEach { mod ->
                    val bit = RemoteKeyboard.metaStateFor(mod.code)
                    FilterChip(
                        selected = meta and bit != 0,
                        onClick = { meta = meta xor bit },
                        label = { Text(mod.label) },
                        modifier = Modifier.padding(end = 6.dp, bottom = 4.dp),
                    )
                }
            }
            FlowRow {
                RemoteKeyboard.KEYS.forEach { key ->
                    AcidOutlinedButton(key.label, onClick = {
                        withClient { RemoteKeyboard.sendKey(it, key.code, meta) }
                    })
                }
            }
        }

        AcidCard(Section.SERVICE, phase, "Myš / dotyková plocha") {
            Text("Klepni nebo táhni prstem – pohyb se přepočítá na displej druhého telefonu.")
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(Color(0xFF0B120E))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val client = ServiceSession.adb
                            if (client == null) {
                                status = "Druhý telefon není připojený."
                            } else scope.launch {
                                status = runCatching {
                                    withContext(Dispatchers.IO) {
                                        val (dw, dh) = SystemTools.displaySize(client)
                                        val (x, y) = SystemTools.mapTouch(
                                            offset.x, offset.y, size.width, size.height, dw, dh,
                                        )
                                        RemoteKeyboard.sendMouse(client, "tap", x, y)
                                    }
                                }.getOrElse { "Chyba: ${it.message}" }
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        var startX = 0f
                        var startY = 0f
                        detectDragGestures(
                            onDragStart = { startX = it.x; startY = it.y },
                            onDragEnd = {
                                // koncová pozice se řeší v onDrag níže přes poslední bod
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                val client = ServiceSession.adb ?: return@detectDragGestures
                                val endX = change.position.x
                                val endY = change.position.y
                                if (kotlin.math.abs(endX - startX) > 60 ||
                                    kotlin.math.abs(endY - startY) > 60
                                ) {
                                    val sx = startX
                                    val sy = startY
                                    startX = endX
                                    startY = endY
                                    scope.launch {
                                        runCatching {
                                            withContext(Dispatchers.IO) {
                                                val (dw, dh) = SystemTools.displaySize(client)
                                                val (x1, y1) = SystemTools.mapTouch(
                                                    sx, sy, size.width, size.height, dw, dh,
                                                )
                                                val (x2, y2) = SystemTools.mapTouch(
                                                    endX, endY, size.width, size.height, dw, dh,
                                                )
                                                client.shell(
                                                    SystemTools.swipeCommand(x1, y1, x2, y2)
                                                )
                                            }
                                        }
                                    }
                                }
                            },
                        )
                    }
            )
            Row {
                AcidOutlinedButton("Scroll nahoru", onClick = {
                    withClient { client ->
                        val (dw, dh) = SystemTools.displaySize(client)
                        RemoteKeyboard.sendMouse(client, "scroll_up", dw / 2, dh / 2)
                    }
                })
                AcidOutlinedButton("Scroll dolů", onClick = {
                    withClient { client ->
                        val (dw, dh) = SystemTools.displaySize(client)
                        RemoteKeyboard.sendMouse(client, "scroll", dw / 2, dh / 2)
                    }
                })
            }
        }

        AcidCard(Section.SERVICE, phase, "Pomocná aplikace (IME) do druhého zařízení") {
            Text(
                "Pro diakritiku a unicode nainstaluje aplikace do připojeného " +
                    "zařízení pomocnou klávesnici a přepne na ni vstup."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Nainstalovat helper APK…") {
                    helperApk.launch(arrayOf("*/*"))
                }
                AcidOutlinedButton("Stav helperu", onClick = {
                    withClient { client ->
                        if (RemoteKeyboard.helperInstalled(client)) {
                            "Helper je nainstalovaný, aktuální IME: " +
                                RemoteKeyboard.currentIme(client)
                        } else {
                            "Helper není nainstalovaný.\n" + RemoteKeyboard.helperGuide()
                        }
                    }
                })
            }
        }

        AcidCard(Section.SERVICE, phase, "Bezdrátová klávesnice přes LAN") {
            Text(
                "Spustí server v tomto telefonu. Z prohlížeče počítače nebo " +
                    "jiného zařízení v stejné Wi-Fi pak píšeš a vstup jde do " +
                    "připojeného telefonu."
            )
            Row {
                AcidButton(Section.SERVICE, phase, "Spustit LAN server") {
                    runIO {
                        lanUrl = server.start(
                            onText = { received ->
                                ServiceSession.adb?.let { client ->
                                    scope.launch(Dispatchers.IO) {
                                        runCatching {
                                            RemoteKeyboard.sendText(client, received)
                                        }
                                    }
                                }
                                status = "Přijato z LAN: $received"
                            },
                            onKey = { code ->
                                ServiceSession.adb?.let { client ->
                                    scope.launch(Dispatchers.IO) {
                                        runCatching {
                                            RemoteKeyboard.sendKey(client, code)
                                        }
                                    }
                                }
                                status = "Přijata klávesa z LAN: $code"
                            },
                        )
                        "Server běží: $lanUrl\n" + RemoteKeyboard.lanGuide()
                    }
                }
                AcidOutlinedButton("Zastavit", onClick = {
                    server.stop()
                    lanUrl = ""
                    status = "LAN server zastaven."
                })
            }
            if (lanUrl.isNotEmpty()) Text("Adresa: $lanUrl")
            if (status.isNotEmpty()) Text(status)
        }
    }
}
