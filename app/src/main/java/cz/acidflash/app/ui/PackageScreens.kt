package cz.acidflash.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import cz.acidflash.app.core.BackupHistory
import cz.acidflash.app.core.BackupHistoryEntry
import cz.acidflash.app.core.ContentTools
import cz.acidflash.app.core.IDroid
import cz.acidflash.app.core.ScheduleStore
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.SystemTools
import cz.acidflash.app.core.TransferTools
import cz.acidflash.app.core.usb.ContentRemote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private fun err(e: Exception) = "Chyba: ${e.message}"

// ============================================================ Balíček 1
@Composable
fun ContentTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var processes by remember { mutableStateOf<List<ContentTools.ProcessInfo>>(emptyList()) }
    var contacts by remember { mutableStateOf<List<ContentTools.ContactEntry>>(emptyList()) }
    var sms by remember { mutableStateOf<List<ContentTools.SmsEntry>>(emptyList()) }
    var media by remember { mutableStateOf<List<ContentRemote.RemoteMedia>>(emptyList()) }
    var localMedia by remember { mutableStateOf<List<ContentTools.LocalMedia>>(emptyList()) }
    var mediaKind by remember { mutableStateOf(ContentTools.MediaKind.PHOTO) }
    var smsNumber by remember { mutableStateOf("") }
    var smsText by remember { mutableStateOf("") }
    var packageName by remember { mutableStateOf("") }
    var large by remember { mutableStateOf<List<ContentRemote.RemoteMedia>>(emptyList()) }
    val client = ServiceSession.adb

    val vcfLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val text = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)
                        ?.bufferedReader()?.readText() ?: ""
                }
                val parsed = ContentTools.parseVCard(text)
                contacts = parsed
                val dupes = ContentTools.findDuplicates(parsed)
                "Načteno ${parsed.size} kontaktů z vCard, duplicitních skupin: ${dupes.size}." +
                    if (client != null) " Tlačítkem níže je pošleš do druhého telefonu." else ""
            } catch (e: Exception) { err(e) }
        }
    }

    AcidCard(Section.SERVICE, phase, "Procesy druhého telefonu") {
        if (client == null) {
            NotConnected()
        } else {
            AcidButton(Section.SERVICE, phase, "Načíst procesy") {
                scope.launch {
                    try {
                        processes = withContext(Dispatchers.IO) { ContentRemote.processes(client) }
                        status = "Procesů: ${processes.size} (řazeno podle CPU)"
                    } catch (e: Exception) { status = err(e) }
                }
            }
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                processes.take(80).forEach { process ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(
                            "${process.pid} · ${process.name} · CPU ${process.cpuPercent} % · MEM ${process.memPercent} %",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        AcidOutlinedButton("Ukončit", onClick = {
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        ContentRemote.killProcess(client, process.pid, false)
                                    }
                                    "Proces ${process.pid} (${process.name}) ukončen."
                                } catch (e: Exception) { err(e) }
                            }
                        })
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Kontakty a duplicity") {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (client != null) {
                AcidButton(Section.SERVICE, phase, "Kontakty druhého telefonu") {
                    scope.launch {
                        try {
                            contacts = withContext(Dispatchers.IO) { ContentRemote.contacts(client) }
                            val dupes = ContentTools.findDuplicates(contacts)
                            status = "Kontaktů: ${contacts.size}, duplicitních skupin: ${dupes.size}"
                        } catch (e: Exception) { status = err(e) }
                    }
                }
            }
            AcidOutlinedButton("Import vCard (soubor)", onClick = {
                vcfLauncher.launch(arrayOf("text/x-vcard", "text/vcard", "*/*"))
            })
            if (client != null && contacts.isNotEmpty()) {
                AcidOutlinedButton("Poslat kontakty do druhého telefonu", onClick = {
                    scope.launch {
                        status = try {
                            val file = File(context.cacheDir, "acid-kontakty.vcf")
                            file.writeText(ContentTools.toVCard(contacts))
                            withContext(Dispatchers.IO) { ContentRemote.importVCard(client, file) }
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        val duplicates = remember(contacts) { ContentTools.findDuplicates(contacts) }
        if (duplicates.isNotEmpty()) {
            Text("Pravděpodobné duplicity:", style = MaterialTheme.typography.titleLarge)
            duplicates.take(20).forEach { group ->
                Text("• " + group.joinToString(" | ") {
                    "${it.name} (${it.phones.joinToString()})"
                })
            }
        }
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            contacts.take(100).forEach { contact ->
                InfoRow(contact.name, contact.phones.joinToString())
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "SMS správa a odesílání") {
        if (client != null) {
            AcidButton(Section.SERVICE, phase, "Načíst SMS druhého telefonu") {
                scope.launch {
                    try {
                        sms = withContext(Dispatchers.IO) { ContentRemote.smsList(client) }
                        status = "SMS načteno: ${sms.size}"
                    } catch (e: Exception) { status = err(e) }
                }
            }
        }
        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
            sms.take(50).forEach { entry ->
                InfoRow(entry.address, entry.body.take(80))
            }
        }
        OutlinedTextField(
            value = smsNumber, onValueChange = { smsNumber = it },
            label = { Text("Číslo") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = smsText, onValueChange = { smsText = it },
            label = { Text("Text zprávy") }, modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Odeslat z tohoto telefonu") {
                val granted = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.SEND_SMS,
                ) == PackageManager.PERMISSION_GRANTED
                status = if (!granted) {
                    "Nejdřív povol oprávnění SMS v Nastavení → Aplikace → ACID FLASH → Oprávnění."
                } else {
                    try { ContentTools.sendSms(context, smsNumber, smsText) }
                    catch (e: Exception) { err(e) }
                }
            }
            if (client != null) {
                AcidOutlinedButton("Napsat na druhém telefonu", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                ContentRemote.composeSms(client, smsNumber, smsText)
                            }
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Galerie, hudba, vyzvánění a tapety") {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            ContentTools.MediaKind.values().forEach { kind ->
                FilterChip(
                    selected = mediaKind == kind,
                    onClick = { mediaKind = kind },
                    label = { Text(kind.title) },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (client != null) {
                AcidButton(Section.SERVICE, phase, "Média druhého telefonu") {
                    scope.launch {
                        try {
                            media = withContext(Dispatchers.IO) {
                                ContentRemote.media(client, mediaKind)
                            }
                            status = "${mediaKind.title}: ${media.size} souborů"
                        } catch (e: Exception) { status = err(e) }
                    }
                }
            }
            AcidOutlinedButton("Média tohoto telefonu", onClick = {
                scope.launch {
                    try {
                        localMedia = withContext(Dispatchers.IO) {
                            ContentTools.localMedia(context, mediaKind)
                        }
                        status = "${mediaKind.title} (tento telefon): ${localMedia.size}"
                    } catch (e: Exception) { status = err(e) }
                }
            })
        }
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            media.take(60).forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "${item.path.substringAfterLast('/')} · ${ContentTools.formatSize(item.size)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (client != null) {
                        AcidOutlinedButton("Stáhnout", onClick = {
                            scope.launch {
                                status = try {
                                    val dir = File(context.getExternalFilesDir(null), "media")
                                    val file = withContext(Dispatchers.IO) {
                                        ContentRemote.pullMedia(client, item.path, dir)
                                    }
                                    "Staženo: ${file.absolutePath}"
                                } catch (e: Exception) { err(e) }
                            }
                        })
                        if (item.kind == ContentTools.MediaKind.RINGTONE ||
                            item.kind == ContentTools.MediaKind.MUSIC
                        ) {
                            AcidOutlinedButton("Vyzvánění", onClick = {
                                scope.launch {
                                    status = try {
                                        withContext(Dispatchers.IO) {
                                            ContentRemote.setRingtone(client, item.path)
                                        }
                                    } catch (e: Exception) { err(e) }
                                }
                            })
                        }
                    }
                }
            }
            localMedia.take(60).forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "${item.name} · ${ContentTools.formatSize(item.size)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (item.kind == ContentTools.MediaKind.PHOTO ||
                        item.kind == ContentTools.MediaKind.WALLPAPER
                    ) {
                        AcidOutlinedButton("Tapeta", onClick = {
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        ContentTools.setWallpaper(context, File(item.path))
                                    }
                                } catch (e: Exception) { err(e) }
                            }
                        })
                        if (client != null) {
                            AcidOutlinedButton("Tapeta tam", onClick = {
                                scope.launch {
                                    status = try {
                                        withContext(Dispatchers.IO) {
                                            ContentRemote.setWallpaper(client, File(item.path))
                                        }
                                    } catch (e: Exception) { err(e) }
                                }
                            })
                        }
                    }
                    if (item.kind == ContentTools.MediaKind.MUSIC ||
                        item.kind == ContentTools.MediaKind.RINGTONE
                    ) {
                        AcidOutlinedButton("Vyzvánění", onClick = {
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        ContentTools.setRingtone(context, File(item.path))
                                    }
                                } catch (e: Exception) { err(e) }
                            }
                        })
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Přesun aplikací na SD kartu") {
        if (client == null) {
            NotConnected()
        } else {
            OutlinedTextField(
                value = packageName, onValueChange = { packageName = it.trim() },
                label = { Text("Balíček (např. com.example.app)") },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(Section.SERVICE, phase, "Přesunout na SD") {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                ContentRemote.movePackage(client, packageName, true)
                            }
                        } catch (e: Exception) { err(e) }
                    }
                }
                AcidOutlinedButton("Přesunout do interní", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                ContentRemote.movePackage(client, packageName, false)
                            }
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
            Text("Novější Androidy přesun na SD často zakazují a aplikace ho musí podporovat.")
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Čištění místa a velké soubory") {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (client != null) {
                AcidButton(Section.SERVICE, phase, "Velké soubory druhého telefonu") {
                    scope.launch {
                        try {
                            large = withContext(Dispatchers.IO) { ContentRemote.largeFiles(client) }
                            status = "Velkých souborů (100 MB+): ${large.size}"
                        } catch (e: Exception) { status = err(e) }
                    }
                }
                AcidOutlinedButton("Vyčistit cache druhého telefonu", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) { ContentRemote.cleanJunk(client) }
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
            AcidOutlinedButton("Sken tohoto telefonu", onClick = {
                scope.launch {
                    status = try {
                        val (largeLocal, junk) = withContext(Dispatchers.IO) {
                            ContentTools.scanStorage(File("/sdcard"))
                        }
                        "Tento telefon: velkých souborů ${largeLocal.size}, " +
                            "odpadu ${junk.size} (${ContentTools.formatSize(junk.sumOf { it.size })}). " +
                            "Největší: " + largeLocal.take(5).joinToString {
                            "${it.path.substringAfterLast('/')} ${ContentTools.formatSize(it.size)}"
                        }
                    } catch (e: Exception) { err(e) }
                }
            })
        }
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            large.take(50).forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "${item.path} · ${ContentTools.formatSize(item.size)}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (client != null) {
                        AcidOutlinedButton("Smazat", onClick = {
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        ContentRemote.deleteRemoteFile(client, item.path)
                                    }
                                    large = large.filter { it.path != item.path }
                                    "Smazáno: ${item.path}"
                                } catch (e: Exception) { err(e) }
                            }
                        })
                    }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Převod médií") {
        Text(ContentTools.MEDIA_CONVERT_GUIDE)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            ContentTools.ImageFormat.values().forEach { format ->
                AcidOutlinedButton("První fotku na ${format.extension.uppercase()}", onClick = {
                    scope.launch {
                        status = try {
                            val photo = withContext(Dispatchers.IO) {
                                ContentTools.localMedia(context, ContentTools.MediaKind.PHOTO, 1)
                                    .firstOrNull()
                            } ?: throw IllegalStateException("Žádná fotka v telefonu.")
                            val converted = withContext(Dispatchers.IO) {
                                ContentTools.convertImage(File(photo.path), format)
                            }
                            "Převedeno: ${converted.absolutePath} " +
                                "(${ContentTools.formatSize(converted.length())})"
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ============================================================ Balíček 2
@Composable
fun TransferTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var selected by remember {
        mutableStateOf(TransferTools.Category.values().toSet())
    }
    var deleted by remember { mutableStateOf<List<TransferTools.DeletedItem>>(emptyList()) }
    var wipeTyped by remember { mutableStateOf("") }
    var backupFile by remember { mutableStateOf<File?>(null) }
    val client = ServiceSession.adb

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val name = uri.lastPathSegment?.substringAfterLast('/') ?: "zaloha.zip"
                val temp = File(context.cacheDir, name)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Soubor nejde přečíst.")
                }
                backupFile = temp
                status = "Balíček načten: ${temp.name}"
            } catch (e: Exception) { status = err(e) }
        }
    }

    AcidCard(Section.SERVICE, phase, "Kategorie přenosu a zálohy") {
        TransferTools.Category.values().forEach { category ->
            Row(Modifier.fillMaxWidth()) {
                Checkbox(
                    checked = category in selected,
                    onCheckedChange = { checked ->
                        selected = if (checked) selected + category else selected - category
                    },
                )
                Text(category.title, modifier = Modifier.padding(top = 12.dp))
            }
        }
    }

    AcidCard(Section.SERVICE, phase, "Přenos telefon–telefon jedním kliknutím") {
        if (client == null) {
            NotConnected()
        } else {
            Text(
                "Včetně WhatsAppu a chatů (jako soubory zálohy). Kontakty a " +
                    "soubory se obnoví rovnou, SMS zůstávají v balíčku jako JSON."
            )
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidButton(
                    Section.SERVICE, phase,
                    if (busy) "Přenáším…" else "Druhý telefon → tento",
                ) {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            status = try {
                                withContext(Dispatchers.IO) {
                                    TransferTools.transferFromOther(context, client, selected) {
                                        scope.launch { status = it }
                                    }
                                }
                            } catch (e: Exception) { err(e) } finally { busy = false }
                        }
                    }
                }
                AcidOutlinedButton("Tento → druhý telefon", onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            status = try {
                                withContext(Dispatchers.IO) {
                                    TransferTools.transferToOther(context, client, selected) {
                                        scope.launch { status = it }
                                    }
                                }
                            } catch (e: Exception) { err(e) } finally { busy = false }
                        }
                    }
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Selektivní záloha a obnova po kategoriích") {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Zálohovat vybrané kategorie") {
                if (!busy) {
                    busy = true
                    scope.launch {
                        status = try {
                            val file = withContext(Dispatchers.IO) {
                                TransferTools.selectiveBackup(context, selected) {
                                    scope.launch { status = it }
                                }
                            }
                            BackupHistory.add(
                                context,
                                BackupHistoryEntry(
                                    System.currentTimeMillis(), file.name, file.length(),
                                    "Selektivní záloha",
                                    selected.joinToString { it.title },
                                ),
                            )
                            backupFile = file
                            "Záloha hotová: ${file.absolutePath}"
                        } catch (e: Exception) { err(e) } finally { busy = false }
                    }
                }
            }
            AcidOutlinedButton("Vybrat balíček", onClick = {
                backupLauncher.launch(arrayOf("application/zip", "*/*"))
            })
            if (backupFile != null) {
                AcidOutlinedButton("Obnovit vybrané kategorie", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                TransferTools.selectiveRestore(context, backupFile!!, selected)
                            }
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        backupFile?.let { InfoRow("Balíček", it.name) }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Obnova smazaných dat") {
        Text(
            "Sken koše médií a košů v úložišti. Definitivně smazaná data " +
                "bez zálohy obnovit nejdou – Android je přepisuje."
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Skenovat smazaná data") {
                scope.launch {
                    try {
                        deleted = withContext(Dispatchers.IO) {
                            TransferTools.scanDeleted(context)
                        }
                        status = "V koši nalezeno: ${deleted.size} položek"
                    } catch (e: Exception) { status = err(e) }
                }
            }
            if (backupFile != null) {
                AcidOutlinedButton("Chybějící ze zálohy", onClick = {
                    scope.launch {
                        try {
                            deleted = withContext(Dispatchers.IO) {
                                TransferTools.deletedFromBackup(backupFile!!)
                            }
                            status = "V záloze navíc oproti telefonu: ${deleted.size} souborů"
                        } catch (e: Exception) { status = err(e) }
                    }
                })
            }
        }
        Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
            deleted.take(60).forEach { item ->
                Row(Modifier.fillMaxWidth()) {
                    Text(
                        "${item.name} · ${ContentTools.formatSize(item.size)} · ${item.source}",
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    AcidOutlinedButton("Obnovit", onClick = {
                        scope.launch {
                            status = try {
                                withContext(Dispatchers.IO) {
                                    if (item.source.startsWith("záloha") && backupFile != null) {
                                        TransferTools.recoverFromBackup(context, backupFile!!, item)
                                    } else {
                                        TransferTools.recoverDeleted(context, item)
                                    }
                                }
                            } catch (e: Exception) { err(e) }
                        }
                    })
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Bezpečné vymazání dat před prodejem") {
        Text(TransferTools.saleWipeGuide())
        OutlinedTextField(
            value = wipeTyped, onValueChange = { wipeTyped = it },
            label = { Text("Pro vymazání napiš ${TransferTools.WIPE_PHRASE}") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Vymazat složku ACID-FLASH/obnovene") {
                if (!TransferTools.wipeConfirmed(wipeTyped)) {
                    status = "Nejdřív napiš ${TransferTools.WIPE_PHRASE}."
                } else {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                TransferTools.secureEraseFolder(File("/sdcard/ACID-FLASH/obnovene"))
                            }
                        } catch (e: Exception) { err(e) }
                    }
                }
            }
            if (client != null) {
                AcidOutlinedButton("Factory reset druhého telefonu", onClick = {
                    if (!TransferTools.wipeConfirmed(wipeTyped)) {
                        status = "Nejdřív napiš ${TransferTools.WIPE_PHRASE}."
                    } else {
                        scope.launch {
                            status = try {
                                withContext(Dispatchers.IO) {
                                    client.shell(TransferTools.wipeOtherPhoneCommand())
                                }
                                "Příkaz k vymazání odeslán – druhý telefon se restartuje " +
                                    "do recovery a smaže data. Po resetu může chtít původní účet."
                            } catch (e: Exception) { err(e) }
                        }
                    }
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Bezdrátová záloha podle plánu") {
        val schedule = remember { ScheduleStore.backupSchedule(context) }
        Text(TransferTools.wirelessPlanSummary(schedule))
        Text(
            "Telefon je právě " +
                if (TransferTools.onWifi(context)) "na Wi-Fi." else "mimo Wi-Fi."
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(
                Section.SERVICE, phase,
                if (schedule.wifiOnly) "Zálohovat i mimo Wi-Fi" else "Zálohovat jen na Wi-Fi",
            ) {
                val updated = schedule.copy(wifiOnly = !schedule.wifiOnly)
                ScheduleStore.saveBackupSchedule(context, updated)
                status = TransferTools.wirelessPlanSummary(updated)
            }
        }
        Text("Čas a cíl plánu nastavíš v sekci Expert → Plánování.")
        if (status.isNotEmpty()) Text(status)
    }
}

// ============================================================ Balíček 3
@Composable
fun SystemTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var info by remember { mutableStateOf(SystemTools.localSystemInfo()) }
    var frame by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var deviceSize by remember { mutableStateOf(1080 to 2400) }
    var inputText by remember { mutableStateOf("") }
    var latitude by remember { mutableStateOf("50.0755") }
    var longitude by remember { mutableStateOf("14.4378") }
    var passwords by remember { mutableStateOf<List<SystemTools.PasswordEntry>>(emptyList()) }
    val client = ServiceSession.adb

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            status = try {
                val temp = File(context.cacheDir, "hesla-zaloha.zip")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        temp.outputStream().use { input.copyTo(it) }
                    } ?: throw IllegalStateException("Soubor nejde přečíst.")
                }
                passwords = withContext(Dispatchers.IO) { SystemTools.passwordEntries(temp) }
                "V balíčku nalezeno ${passwords.size} hesel (maskovaně)."
            } catch (e: Exception) { err(e) }
        }
    }

    AcidCard(Section.SERVICE, phase, "Aktualizace systému a návrat verze") {
        InfoRow("Android", "${info.android} (SDK ${info.sdk})")
        InfoRow("Záplata", info.securityPatch)
        InfoRow("Codename", info.codename)
        InfoRow("Bootloader", info.bootloader)
        if (info.slot.isNotBlank()) InfoRow("Slot", info.slot)
        if (info.verifiedBoot.isNotBlank()) InfoRow("Verified Boot", info.verifiedBoot)
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            if (client != null) {
                AcidButton(Section.SERVICE, phase, "Info druhého telefonu") {
                    scope.launch {
                        try {
                            info = withContext(Dispatchers.IO) {
                                SystemTools.remoteSystemInfo(client)
                            }
                            status = "Načteno z druhého telefonu."
                        } catch (e: Exception) { status = err(e) }
                    }
                }
                AcidOutlinedButton("Otevřít aktualizace tam", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                client.shell(SystemTools.checkUpdateCommand())
                            }
                            "Aktualizace systému otevřeny na druhém telefonu."
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        Text(SystemTools.updateGuide(info))
        Text(SystemTools.downgradeGuide(info))
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Oprava systému a nebootující telefon") {
        Text(SystemTools.repairGuide())
        if (client != null) {
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                SystemTools.recoveryCommands().forEach { (label, command) ->
                    AcidOutlinedButton(label, onClick = {
                        scope.launch {
                            status = try {
                                withContext(Dispatchers.IO) { client.shell(command) }
                                "Odesláno: $label"
                            } catch (e: Exception) { err(e) }
                        }
                    })
                }
            }
            Text("OTA balíček nahraješ přes sideload v záložce Recovery/Flash.")
        } else {
            NotConnected()
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Zrcadlení obrazovky s ovládáním") {
        if (client == null) {
            NotConnected()
        } else {
            Text("Klepni do náhledu – dotyk se pošle na druhý telefon.")
            AcidButton(Section.SERVICE, phase, "Načíst obrazovku") {
                scope.launch {
                    status = try {
                        val png = withContext(Dispatchers.IO) { client.screenshotPng() }
                        deviceSize = withContext(Dispatchers.IO) {
                            SystemTools.displaySize(client)
                        }
                        frame = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size)
                        "Obrazovka načtena (${deviceSize.first}×${deviceSize.second})."
                    } catch (e: Exception) { err(e) }
                }
            }
            frame?.let { bitmap ->
                Image(
                    bitmap = bitmap.asImageBitmap(),
                    contentDescription = "Zrcadlení druhého telefonu",
                    modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp)
                        .onSizeChanged { viewSize = it }
                        .pointerInput(deviceSize) {
                            detectTapGestures { offset ->
                                val (x, y) = SystemTools.mapTouch(
                                    offset.x, offset.y,
                                    viewSize.width, viewSize.height,
                                    deviceSize.first, deviceSize.second,
                                )
                                scope.launch {
                                    status = try {
                                        withContext(Dispatchers.IO) {
                                            client.shell(SystemTools.tapCommand(x, y))
                                        }
                                        "Dotyk odeslán: $x, $y"
                                    } catch (e: Exception) { err(e) }
                                }
                            }
                        },
                    contentScale = ContentScale.Fit,
                )
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                listOf("Domů", "Zpět", "Nedávné", "Napájení", "Hlasitost+", "Hlasitost-")
                    .forEach { key ->
                        AcidOutlinedButton(key, onClick = {
                            scope.launch {
                                status = try {
                                    withContext(Dispatchers.IO) {
                                        client.shell(SystemTools.keyCommand(key))
                                    }
                                    "Klávesa odeslána: $key"
                                } catch (e: Exception) { err(e) }
                            }
                        })
                    }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                AcidOutlinedButton("Swipe nahoru", onClick = {
                    scope.launch {
                        status = try {
                            val (w, h) = deviceSize
                            withContext(Dispatchers.IO) {
                                client.shell(
                                    SystemTools.swipeCommand(w / 2, h * 3 / 4, w / 2, h / 4)
                                )
                            }
                            "Swipe odeslán."
                        } catch (e: Exception) { err(e) }
                    }
                })
                AcidOutlinedButton("Swipe dolů", onClick = {
                    scope.launch {
                        status = try {
                            val (w, h) = deviceSize
                            withContext(Dispatchers.IO) {
                                client.shell(
                                    SystemTools.swipeCommand(w / 2, h / 4, w / 2, h * 3 / 4)
                                )
                            }
                            "Swipe odeslán."
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
            OutlinedTextField(
                value = inputText, onValueChange = { inputText = it },
                label = { Text("Text k napsání na druhém telefonu") },
                modifier = Modifier.fillMaxWidth(),
            )
            AcidButton(Section.SERVICE, phase, "Napsat text") {
                scope.launch {
                    status = try {
                        withContext(Dispatchers.IO) {
                            client.shell(SystemTools.textCommand(inputText))
                        }
                        "Text odeslán."
                    } catch (e: Exception) { err(e) }
                }
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Virtuální poloha") {
        Text(SystemTools.mockLocationGuide())
        OutlinedTextField(
            value = latitude, onValueChange = { latitude = it },
            label = { Text("Zeměpisná šířka") }, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = longitude, onValueChange = { longitude = it },
            label = { Text("Zeměpisná délka") }, modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(Section.SERVICE, phase, "Nastavit polohu") {
                status = try {
                    SystemTools.setMockLocation(
                        context,
                        latitude.toDoubleOrNull()
                            ?: throw IllegalArgumentException("Neplatná šířka."),
                        longitude.toDoubleOrNull()
                            ?: throw IllegalArgumentException("Neplatná délka."),
                    )
                } catch (e: Exception) { err(e) }
            }
            AcidOutlinedButton("Vypnout polohu", onClick = {
                status = SystemTools.clearMockLocation(context)
            })
            if (client != null) {
                AcidOutlinedButton("Povolit na druhém telefonu", onClick = {
                    scope.launch {
                        status = try {
                            withContext(Dispatchers.IO) {
                                client.shell(SystemTools.mockLocationRemoteCommand())
                            }
                            "Mock location povolena pro ACID FLASH na druhém telefonu " +
                                "(stále je potřeba ji vybrat ve Vývojářských možnostech)."
                        } catch (e: Exception) { err(e) }
                    }
                })
            }
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Správce hesel ze zálohy") {
        Text(SystemTools.passwordGuide())
        AcidButton(Section.SERVICE, phase, "Vybrat zálohovací balíček") {
            backupLauncher.launch(arrayOf("application/zip", "*/*"))
        }
        Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
            passwords.forEach { entry ->
                InfoRow(
                    entry.label,
                    listOf(entry.username, entry.masked)
                        .filter { it.isNotBlank() }.joinToString(" · "),
                )
            }
        }
        if (status.isNotEmpty()) Text(status)
    }
}

// ================================================================ iDroid
@Composable
fun IDroidTab(phase: Float) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var requirements by remember { mutableStateOf<List<IDroid.Requirement>>(emptyList()) }
    var release by remember { mutableStateOf<IDroid.ReleaseApk?>(null) }
    var downloaded by remember { mutableStateOf<File?>(null) }
    var busy by remember { mutableStateOf(false) }

    AcidCard(Section.SERVICE, phase, "iDroid – iOS na Androidu") {
        Text(IDroid.guide())
        val installed = remember { IDroid.installedPackage(context) }
        if (installed != null) {
            Text("iDroid je v tomto telefonu nainstalovaný ($installed).")
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidOutlinedButton("Oficiální GitHub", onClick = {
                IDroid.openUrl(context, IDroid.GITHUB_URL)
            })
            AcidOutlinedButton("Releases", onClick = {
                IDroid.openUrl(context, IDroid.RELEASES_URL)
            })
            AcidOutlinedButton("Web idroid.run", onClick = {
                IDroid.openUrl(context, IDroid.WEBSITE_URL)
            })
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Kontrola požadavků") {
        AcidButton(Section.SERVICE, phase, "Zkontrolovat tento telefon") {
            requirements = IDroid.checkRequirements(context)
            val ok = requirements.count { it.ok }
            status = "Splněno $ok z ${requirements.size} požadavků."
        }
        requirements.forEach { requirement ->
            InfoRow(
                (if (requirement.ok) "✓ " else "✗ ") + requirement.name,
                requirement.detail,
            )
        }
        if (status.isNotEmpty()) Text(status)
    }

    AcidCard(Section.SERVICE, phase, "Stažení oficiálního iDroid APK") {
        Text(
            "Stahuje se jen oficiální release z github.com/tiann/idroid " +
                "(GPL-3.0) a ověří se velikost a SHA-256 z GitHub API. " +
                "Firmware iOS si pak iDroid stáhne sám ze serverů Apple."
        )
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            AcidButton(
                Section.SERVICE, phase,
                if (busy) "Pracuju…" else "Zjistit nejnovější verzi",
            ) {
                if (!busy) {
                    busy = true
                    scope.launch {
                        status = try {
                            release = withContext(Dispatchers.IO) { IDroid.latestRelease() }
                            "Nejnovější: ${release!!.version} · ${release!!.name} · " +
                                ContentTools.formatSize(release!!.size)
                        } catch (e: Exception) { err(e) } finally { busy = false }
                    }
                }
            }
            if (release != null) {
                AcidOutlinedButton("Stáhnout a ověřit", onClick = {
                    if (!busy) {
                        busy = true
                        scope.launch {
                            status = try {
                                downloaded = withContext(Dispatchers.IO) {
                                    IDroid.downloadApk(context, release!!) {
                                        scope.launch { status = it }
                                    }
                                }
                                "Staženo a ověřeno: ${downloaded!!.absolutePath}"
                            } catch (e: Exception) { err(e) } finally { busy = false }
                        }
                    }
                })
            }
            if (downloaded != null) {
                AcidOutlinedButton("Nainstalovat iDroid", onClick = {
                    status = try {
                        IDroid.installApk(context, downloaded!!)
                        "Instalace spuštěna – potvrď ji v systému."
                    } catch (e: Exception) { err(e) }
                })
            }
        }
        release?.let {
            InfoRow("Verze", it.version)
            InfoRow("Soubor", it.name)
            InfoRow("SHA-256", it.sha256.ifBlank { "release neuvádí" })
        }
        if (status.isNotEmpty()) Text(status)
    }
}
