package cz.acidflash.app.core

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Movie
import android.graphics.Paint
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import cz.acidflash.app.core.usb.AdbClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Boot animace: galerie 25 přibalených animací, převod vlastního média,
 * validace, Magisk/KernelSU/APatch modul, Xiaomi .mtz, Samsung QMG export
 * snímků a instalace lokálně i na druhý telefon přes ADB.
 *
 * Logika (ideální parametry, klasifikace výkonu, mapování cest modulu,
 * validace) odpovídá desktopové ACID FLASH (boot_animation.py).
 * Samsung QMG se negeneruje – viz [SAMSUNG_QMG_GUIDE].
 */
object BootAnimation {

    data class Entry(
        val id: String,
        val title: String,
        val description: String,
        val previewAsset: String,
        val zipAsset: String,
        val sizeBytes: Long,
        val sha256: String,
        val introFrames: Int,
        val loopFrames: Int,
    )

    data class Profile(
        val width: Int,
        val height: Int,
        val ramGb: Double,
        val soc: String,
        val manufacturer: String,
        val brand: String,
        val model: String,
        val existingPath: String,
        val existingFormat: String,
        val rootManager: String,
    )

    data class Params(
        val canvasWidth: Int,
        val canvasHeight: Int,
        val fps: Int,
        val introFrames: Int,
        val loopFrames: Int,
        val performanceClass: String,
        val targetSizeBytes: Long,
    )

    data class Suggestion(val entry: Entry, val reason: String, val params: Params)

    data class Validation(
        val valid: Boolean,
        val errors: List<String>,
        val warnings: List<String>,
        val width: Int,
        val height: Int,
        val fps: Int,
    )

    const val MODULE_ID = "acid_flash_bootanim"

    const val SAMSUNG_QMG_GUIDE: String =
        "Samsung telefony bootanimation.zip ignorují – používají proprietární " +
            "formát QMG (bootsamsung.qmg + bootsamsungloop.qmg v /system/media). " +
            "Formát QMG Samsung nikdy nezdokumentoval a neexistuje spolehlivý " +
            "enkodér, proto ACID FLASH QMG soubory negeneruje: vadný nebo " +
            "chybějící loop soubor může způsobit bootloop.\n\n" +
            "Bezpečná cesta přes Samsung Theme Designer:\n" +
            "1. Exportuj snímky (exportSamsungFrames) – vzniknou složky " +
            "bootsamsung/ a bootsamsungloop/ s PNG sekvencemi.\n" +
            "2. V Samsung Theme Designeru vytvoř nový projekt a u animovaného " +
            "pozadí (Idle Background) nastav počet snímků a vlož PNG ze " +
            "složky bootsamsung/.\n" +
            "3. Exportuj téma (.smt), přejmenuj na .zip, rozbal a soubor " +
            "IdleBgAnimObj.qmg přejmenuj na bootsamsung.qmg.\n" +
            "4. Totéž zopakuj se snímky ze složky bootsamsungloop/ a výsledek " +
            "pojmenuj bootsamsungloop.qmg.\n" +
            "5. Oba soubory patří do /system/media s právy 0644. Původní QMG " +
            "soubory si předem zálohuj a měj připravenou cestu k obnově " +
            "(TWRP / Odin)."

    // Kandidátní cesty v pořadí priority AOSP BootAnimation.
    private val ZIP_CANDIDATES = listOf(
        "/apex/com.android.bootanimation/etc/bootanimation.zip",
        "/apex/product/media/bootanimation.zip",
        "/product/media/bootanimation.zip",
        "/my_product/media/bootanimation.zip",
        "/oem/media/bootanimation.zip",
        "/system_ext/media/bootanimation.zip",
        "/vendor/media/bootanimation.zip",
        "/system/media/bootanimation.zip",
    )
    private val QMG_CANDIDATES = listOf(
        "/system/media/bootsamsung.qmg",
        "/product/media/bootsamsung.qmg",
    )

    // ------------------------------------------------------------------ //
    // Galerie
    // ------------------------------------------------------------------ //

    /** Načte galerii z assets/boot_previews/manifest.json. */
    fun loadGallery(context: Context): List<Entry> {
        val text = context.assets.open("boot_previews/manifest.json")
            .bufferedReader().use { it.readText() }
        val animations = JSONObject(text).optJSONArray("animations")
            ?: return emptyList()
        return (0 until animations.length()).mapNotNull { i ->
            val item = animations.optJSONObject(i) ?: return@mapNotNull null
            val file = item.optString("file")
            if (file.isBlank()) return@mapNotNull null
            Entry(
                id = item.optString("id", file.removeSuffix(".zip")),
                title = item.optString("name", item.optString("id")),
                description = item.optString("description"),
                previewAsset = "boot_previews/" + item.optString("preview"),
                zipAsset = "boot_animations/$file",
                sizeBytes = item.optLong("size_bytes"),
                sha256 = item.optString("sha256"),
                introFrames = item.optInt("intro_frames"),
                loopFrames = item.optInt("loop_frames"),
            )
        }
    }

    // ------------------------------------------------------------------ //
    // Profil zařízení
    // ------------------------------------------------------------------ //

    fun localProfile(context: Context): Profile {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        runCatching {
            (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
                .defaultDisplay.getRealMetrics(metrics)
        }
        if (metrics.widthPixels <= 0) {
            val dm = context.resources.displayMetrics
            metrics.widthPixels = dm.widthPixels
            metrics.heightPixels = dm.heightPixels
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val soc = if (Build.VERSION.SDK_INT >= 31) {
            Build.SOC_MODEL?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
                ?: Build.HARDWARE.orEmpty()
        } else {
            Build.HARDWARE.orEmpty()
        }
        val zipPath = ZIP_CANDIDATES.firstOrNull { File(it).exists() }.orEmpty()
        val qmgPath = QMG_CANDIDATES.firstOrNull { File(it).exists() }.orEmpty()
        val isSamsung = Build.MANUFACTURER.equals("samsung", true) ||
            Build.BRAND.equals("samsung", true)
        val (existingPath, existingFormat) = when {
            qmgPath.isNotEmpty() && (isSamsung || zipPath.isEmpty()) ->
                qmgPath to "samsung_qmg"
            zipPath.isNotEmpty() -> zipPath to "zip"
            qmgPath.isNotEmpty() -> qmgPath to "samsung_qmg"
            else -> "" to "none"
        }
        return Profile(
            width = metrics.widthPixels,
            height = metrics.heightPixels,
            ramGb = if (mem.totalMem > 0) mem.totalMem / (1024.0 * 1024 * 1024) else 0.0,
            soc = soc,
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            model = Build.MODEL.orEmpty(),
            existingPath = existingPath,
            existingFormat = existingFormat,
            rootManager = detectLocalRootManager(),
        )
    }

    /** Detekce root správce bez vyvolání su promptu. */
    private fun detectLocalRootManager(): String {
        val paths = Shell.run(
            "ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap 2>/dev/null; " +
                "command -v magisk ksud apd su 2>/dev/null",
        ).output
        return when {
            "/data/adb/magisk" in paths || paths.lineSequence().any { it.endsWith("/magisk") } ->
                "Magisk"
            "/data/adb/ksu" in paths || paths.lineSequence().any { it.endsWith("/ksud") } ->
                "KernelSU"
            "/data/adb/ap" in paths || paths.lineSequence().any { it.endsWith("/apd") } ->
                "APatch"
            paths.lineSequence().any { it.endsWith("/su") } ||
                listOf("/system/bin/su", "/system/xbin/su", "/sbin/su")
                    .any { File(it).exists() } -> "Root (neznámý správce)"
            else -> "Bez rootu"
        }
    }

    fun remoteProfile(client: AdbClient): Profile {
        val sizeText = runCatching { client.shell("wm size") }.getOrDefault("")
        val override = Regex("""Override size:\s*(\d+)x(\d+)""").find(sizeText)
        val physical = Regex("""Physical size:\s*(\d+)x(\d+)""").find(sizeText)
            ?: Regex("""(\d+)x(\d+)""").find(sizeText)
        val size = override ?: physical
        val props = parseGetprop(runCatching { client.shell("getprop") }.getOrDefault(""))
        val meminfo = runCatching { client.shell("cat /proc/meminfo") }.getOrDefault("")
        val ramKb = Regex("""MemTotal:\s*(\d+)\s*kB""").find(meminfo)
            ?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        val candidates = (ZIP_CANDIDATES + QMG_CANDIDATES).joinToString(" ")
        val found = runCatching {
            client.shell("for p in $candidates; do [ -f \"\$p\" ] && echo \"\$p\"; done")
        }.getOrDefault("").lineSequence().map { it.trim() }
            .filter { it.startsWith("/") }.toList()
        val zipPath = ZIP_CANDIDATES.firstOrNull { it in found }.orEmpty()
        val qmgPath = QMG_CANDIDATES.firstOrNull { it in found }.orEmpty()
        val manufacturer = props["ro.product.manufacturer"].orEmpty()
        val brand = props["ro.product.brand"].orEmpty()
        val isSamsung = manufacturer.equals("samsung", true) ||
            brand.equals("samsung", true)
        val (existingPath, existingFormat) = when {
            qmgPath.isNotEmpty() && (isSamsung || zipPath.isEmpty()) ->
                qmgPath to "samsung_qmg"
            zipPath.isNotEmpty() -> zipPath to "zip"
            qmgPath.isNotEmpty() -> qmgPath to "samsung_qmg"
            else -> "" to "none"
        }
        return Profile(
            width = size?.groupValues?.get(1)?.toIntOrNull() ?: 0,
            height = size?.groupValues?.get(2)?.toIntOrNull() ?: 0,
            ramGb = if (ramKb > 0) ramKb * 1024.0 / (1024.0 * 1024 * 1024) else 0.0,
            soc = props["ro.soc.model"]?.takeIf { it.isNotBlank() }
                ?: props["ro.board.platform"].orEmpty(),
            manufacturer = manufacturer,
            brand = brand,
            model = props["ro.product.model"].orEmpty(),
            existingPath = existingPath,
            existingFormat = existingFormat,
            rootManager = detectRemoteRootManager(client),
        )
    }

    private fun parseGetprop(text: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val line = Regex("""^\[(.+?)\]:\s*\[(.*)\]$""")
        text.lineSequence().forEach { raw ->
            line.find(raw.trim())?.let { result[it.groupValues[1]] = it.groupValues[2] }
        }
        return result
    }

    private fun detectRemoteRootManager(client: AdbClient): String {
        val suOut = runCatching {
            client.shell(
                "su -c 'id; ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap " +
                    "2>/dev/null; command -v magisk ksud apd'",
            )
        }.getOrDefault("")
        val plain = if ("uid=0" in suOut) suOut else runCatching {
            client.shell("command -v magisk ksud apd su")
        }.getOrDefault("")
        return when {
            "/data/adb/magisk" in plain ||
                plain.lineSequence().any { it.trim().endsWith("/magisk") } -> "Magisk"
            "/data/adb/ksu" in plain ||
                plain.lineSequence().any { it.trim().endsWith("/ksud") } -> "KernelSU"
            "/data/adb/ap" in plain ||
                plain.lineSequence().any { it.trim().endsWith("/apd") } -> "APatch"
            "uid=0" in suOut -> "Root (neznámý správce)"
            plain.lineSequence().any { it.trim().endsWith("/su") } ->
                "Root (neznámý správce)"
            else -> "Bez rootu"
        }
    }

    // ------------------------------------------------------------------ //
    // Ideální parametry a doporučení (jako desktop)
    // ------------------------------------------------------------------ //

    private val HIGH_SOC = listOf(
        "snapdragon 8", "snapdragon8", "sm8", "dimensity 9", "dimensity9",
        "exynos 2", "exynos2", "tensor g3", "tensor g4", "tensor g5",
        "apple a1", "apple a2", "kirin 9", "kirin9",
    )
    private val LOW_SOC = listOf(
        "unisoc", "spreadtrum", "helio a", "helio p2", "helio p3", "helio g3",
        "helio g25", "helio g35", "snapdragon 4", "snapdragon 2", "sm4",
        "exynos 850", "exynos 961", "mt676", "mt673", "sc9863", "ums512",
    )
    private val MID_SOC = listOf(
        "snapdragon 6", "snapdragon 7", "sm6", "sm7", "dimensity 6",
        "dimensity 7", "dimensity 8", "helio g8", "helio g9", "helio g99",
        "exynos 1", "tensor g", "kirin 8",
    )

    private fun classifyPerformance(ramGb: Double, soc: String): String {
        val name = soc.trim().lowercase()
        var score = 0
        if (name.isNotEmpty()) {
            when {
                HIGH_SOC.any { it in name } -> score += 2
                LOW_SOC.any { it in name } -> score -= 2
                MID_SOC.any { it in name } -> Unit
            }
        }
        if (ramGb > 0) {
            when {
                ramGb <= 4 -> score -= 2
                ramGb <= 6 -> score -= 1
                ramGb >= 12 -> score += 2
                ramGb >= 8 -> score += 1
            }
        }
        return when {
            score <= -2 -> "low"
            score >= 2 -> "high"
            else -> "mid"
        }
    }

    private fun even(value: Double): Int = max(2, (value / 2.0).roundToInt() * 2)

    /**
     * Ideální parametry jako desktop: fps 24 pro low, jinak 30;
     * šablona = čtverec min(kratší strana × 0,62, strop 480/640/720);
     * vlastní médium = téměř celé rozlišení se stropem šířky 720/1080/1440;
     * intro = loop = 2 × fps snímků.
     */
    fun idealParams(profile: Profile, media: Boolean = false): Params {
        require(profile.width > 0 && profile.height > 0) {
            "Rozlišení zařízení musí být kladné."
        }
        val perf = classifyPerformance(profile.ramGb, profile.soc)
        val fps = if (perf == "low") 24 else 30
        val canvasWidth: Int
        val canvasHeight: Int
        val targetMb: Int
        if (!media) {
            val cap = when (perf) { "low" -> 480; "high" -> 720; else -> 640 }
            val side = even(min(min(profile.width, profile.height) * 0.62, cap.toDouble()))
            canvasWidth = side
            canvasHeight = side
            targetMb = when (perf) { "low" -> 2; "high" -> 4; else -> 3 }
        } else {
            val capW = when (perf) { "low" -> 720; "high" -> 1440; else -> 1080 }
            val scale = min(1.0, capW.toDouble() / profile.width)
            canvasWidth = even(profile.width * scale)
            canvasHeight = even(profile.height * scale)
            targetMb = when (perf) { "low" -> 6; "high" -> 15; else -> 10 }
        }
        return Params(
            canvasWidth = canvasWidth,
            canvasHeight = canvasHeight,
            fps = fps,
            introFrames = fps * 2,
            loopFrames = fps * 2,
            performanceClass = perf,
            targetSizeBytes = targetMb.toLong() * 1024 * 1024,
        )
    }

    fun suggest(profile: Profile, gallery: List<Entry>): Suggestion? {
        if (gallery.isEmpty()) return null
        val params = runCatching { idealParams(profile) }.getOrNull() ?: return null
        val brand = (profile.brand + " " + profile.manufacturer).lowercase()
        val byId = gallery.associateBy { it.id }
        fun pick(vararg ids: String): Entry? = ids.firstNotNullOfOrNull { byId[it] }

        val (entry, reason) = when {
            profile.existingFormat == "samsung_qmg" ||
                "samsung" in brand -> pick("minimal_dot", "pulse_circle")
                ?.let {
                    it to "Samsung používá QMG a ZIP ignoruje; doporučuji " +
                        "jednoduchou animaci a export snímků pro Theme Designer."
                }
            params.performanceClass == "low" ->
                pick("minimal_dot", "progress_bar", "spinner_arc", "pulse_circle")
                    ?.let {
                        it to "Slabší zařízení (nízký výkon): lehká animace " +
                            "s malým plátnem a 24 fps nezdrží start."
                    }
            "xiaomi" in brand || "redmi" in brand || "poco" in brand ->
                pick("gradient_wave", "pulse_circle", "acid_flash_logo")?.let {
                    it to "Xiaomi/Redmi/POCO: barevná vlna sedí k MIUI/HyperOS " +
                        "a jde nasadit i bez rootu přes .mtz téma."
                }
            "google" in brand || "pixel" in profile.model.lowercase() ->
                pick("minimal_dot", "pulse_circle", "orbit_dots")?.let {
                    it to "Google Pixel: minimalistická animace ve stylu " +
                        "čistého Androidu."
                }
            params.performanceClass == "high" ->
                pick("matrix_rain", "neon_grid", "particles", "acid_flash_logo")
                    ?.let {
                        it to "Výkonné zařízení zvládne bohatší animaci " +
                            "v plném plátnu 720×720 při 30 fps."
                    }
            else -> pick("acid_flash_logo", "pulse_circle")?.let {
                it to "Vyvážená volba pro střední výkon: logo ACID FLASH " +
                    "v plátnu ${params.canvasWidth}×${params.canvasHeight}."
            }
        } ?: (gallery.minByOrNull { it.sizeBytes }!! to
            "Doporučuji nejmenší animaci z galerie, šetří čas startu.")
        return Suggestion(entry, reason, params)
    }

    // ------------------------------------------------------------------ //
    // Sestavení bootanimation.zip
    // ------------------------------------------------------------------ //

    /** Adaptuje animaci z galerie na parametry zařízení. */
    fun buildFromGallery(
        context: Context,
        entry: Entry,
        params: Params,
        outFile: File,
    ): File {
        val bytes = context.assets.open(entry.zipAsset).use { it.readBytes() }
        val (intro, loop) = readZipFrames(bytes)
        return packFrames(intro, loop, params, outFile)
    }

    /**
     * Vytvoří bootanimation.zip z vlastního souboru: obrázek / GIF / WebP /
     * APNG (ImageDecoder od API 28, jinak BitmapFactory; animovaný GIF přes
     * Movie), video (snímky přes MediaMetadataRetriever) nebo existující
     * bootanimation.zip (adaptace). Statický obrázek dostane fade-in intro
     * a pulzující loop.
     */
    fun buildFromFile(
        context: Context,
        input: File,
        params: Params,
        outFile: File,
    ): File {
        require(input.isFile) { "Soubor neexistuje: ${input.path}" }
        val ext = input.extension.lowercase()
        val mediaParams = params
        when (ext) {
            "zip" -> {
                val (intro, loop) = readZipFrames(input.readBytes())
                return packFrames(intro, loop, mediaParams, outFile)
            }
            "mp4", "m4v", "mkv", "webm", "mov", "3gp", "avi" -> {
                val frames = videoFrames(input, params.introFrames + params.loopFrames)
                if (frames.isEmpty()) {
                    throw IllegalArgumentException(
                        "Z videa ${input.name} se nepodařilo získat žádné snímky.",
                    )
                }
                val intro = frames.take(params.introFrames)
                val loop = frames.drop(params.introFrames)
                    .ifEmpty { intro }
                return packFrames(intro, loop, params, outFile)
            }
            "gif" -> {
                val frames = gifFrames(input, params.introFrames + params.loopFrames)
                if (frames.size > 1) {
                    val intro = frames.take(params.introFrames)
                    val loop = frames.drop(params.introFrames).ifEmpty { intro }
                    return packFrames(intro, loop, params, outFile)
                }
                // Statický GIF spadne do obrázkové cesty níže.
            }
            "png", "jpg", "jpeg", "webp", "apng", "bmp", "heic", "heif", "avif" -> Unit
            else -> throw IllegalArgumentException(
                "Nepodporovaný formát „.$ext“. Podporováno: obrázek " +
                    "(PNG/JPG/WebP/APNG/BMP/HEIC), GIF, video " +
                    "(MP4/MKV/WebM/MOV/3GP) a bootanimation.zip.",
            )
        }
        val bitmap = decodeImage(input)
            ?: throw IllegalArgumentException(
                "Soubor ${input.name} se nepodařilo dekódovat jako obrázek.",
            )
        val fitted = fitOnCanvas(bitmap, params.canvasWidth, params.canvasHeight)
        val intro = (0 until params.introFrames).map { i ->
            blendWithBlack(fitted, (i + 1).toFloat() / params.introFrames)
        }
        val loop = (0 until params.loopFrames).map { i ->
            val factor = 1.0 + 0.035 * sin(2 * Math.PI * i / params.loopFrames)
            brightness(fitted, factor.toFloat())
        }
        return packFrames(intro, loop, params, outFile, alreadyFitted = true)
    }

    private fun decodeImage(input: File): Bitmap? {
        if (Build.VERSION.SDK_INT >= 28) {
            runCatching {
                val source = ImageDecoder.createSource(input)
                val drawable = ImageDecoder.decodeDrawable(source)
                // Animovaný WebP/APNG: veřejné API neumí extrahovat snímky,
                // použije se první snímek jako statický obrázek.
                if (drawable is BitmapDrawable) return drawable.bitmap
                val w = max(1, drawable.intrinsicWidth)
                val h = max(1, drawable.intrinsicHeight)
                val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, w, h)
                drawable.draw(Canvas(bitmap))
                return bitmap
            }
        }
        return BitmapFactory.decodeFile(input.path)
    }

    @Suppress("DEPRECATION")
    private fun gifFrames(input: File, count: Int): List<Bitmap> {
        val movie = runCatching { Movie.decodeFile(input.path) }.getOrNull()
            ?: return emptyList()
        val duration = movie.duration()
        if (duration <= 0 || movie.width() <= 0 || movie.height() <= 0) {
            return emptyList()
        }
        return (0 until count).map { i ->
            val time = (duration.toLong() * i / count).toInt()
            movie.setTime(time)
            val bitmap = Bitmap.createBitmap(
                movie.width(), movie.height(), Bitmap.Config.ARGB_8888,
            )
            movie.draw(Canvas(bitmap), 0f, 0f)
            bitmap
        }
    }

    private fun videoFrames(input: File, count: Int): List<Bitmap> {
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(input.path)
            val durationMs = retriever
                .extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            if (durationMs <= 0) {
                return listOfNotNull(
                    retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST),
                )
            }
            return (0 until count).mapNotNull { i ->
                val timeUs = durationMs * 1000 * i / count
                retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST)
            }
        } finally {
            runCatching { retriever.release() }
        }
    }

    /** Přečte (intro, loop) snímky z bootanimation.zip podle desc.txt. */
    private fun readZipFrames(bytes: ByteArray): Pair<List<Bitmap>, List<Bitmap>> {
        val entries = mutableMapOf<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) entries[entry.name] = zip.readBytes()
                entry = zip.nextEntry
            }
        }
        val desc = entries["desc.txt"]?.decodeToString()
            ?: throw IllegalArgumentException("ZIP neobsahuje desc.txt – není to bootanimation.zip.")
        val parts = parseDescParts(desc)
        if (parts.isEmpty()) {
            throw IllegalArgumentException("desc.txt neobsahuje žádnou část animace.")
        }
        fun framesOf(part: String): List<Bitmap> = entries.keys
            .filter { it.startsWith("$part/") && it.lowercase().endsWith(".png") }
            .sorted()
            .mapNotNull { BitmapFactory.decodeByteArray(entries[it], 0, entries[it]!!.size) }
        val intro = framesOf(parts[0])
        val loop = if (parts.size > 1) framesOf(parts[1]) else intro
        if (intro.isEmpty() || loop.isEmpty()) {
            throw IllegalArgumentException("V ZIPu chybí PNG snímky animace.")
        }
        return intro to loop
    }

    private fun parseDescParts(desc: String): List<String> =
        desc.replace("\r\n", "\n").lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .drop(1)
            .mapNotNull { line ->
                val fields = line.split(Regex("\\s+"))
                if (fields.size >= 4 && (fields[0] == "c" || fields[0] == "p")) {
                    fields[3]
                } else {
                    null
                }
            }
            .toList()

    private fun resample(frames: List<Bitmap>, count: Int): List<Bitmap> {
        if (frames.isEmpty() || count <= 0) return emptyList()
        if (count == 1) return listOf(frames.first())
        return (0 until count).map { i ->
            val index = (i.toDouble() * (frames.size - 1) / (count - 1)).roundToInt()
            frames[index.coerceIn(0, frames.size - 1)]
        }
    }

    /** Vloží bitmapu doprostřed černého plátna se zachováním poměru stran. */
    private fun fitOnCanvas(source: Bitmap, width: Int, height: Int): Bitmap {
        if (source.width == width && source.height == height) return source
        val scale = min(
            width.toFloat() / source.width,
            height.toFloat() / source.height,
        )
        val scaledW = max(1, (source.width * scale).roundToInt())
        val scaledH = max(1, (source.height * scale).roundToInt())
        val scaled = Bitmap.createScaledBitmap(source, scaledW, scaledH, true)
        val canvasBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.BLACK)
        canvas.drawBitmap(
            scaled,
            (width - scaledW) / 2f,
            (height - scaledH) / 2f,
            Paint(Paint.FILTER_BITMAP_FLAG),
        )
        return canvasBitmap
    }

    private fun blendWithBlack(source: Bitmap, alpha: Float): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.BLACK)
        val paint = Paint().apply { this.alpha = (alpha.coerceIn(0f, 1f) * 255).roundToInt() }
        canvas.drawBitmap(source, 0f, 0f, paint)
        return out
    }

    private fun brightness(source: Bitmap, factor: Float): Bitmap {
        if (kotlin.math.abs(factor - 1f) < 0.001f) return source
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val matrix = ColorMatrix(
            floatArrayOf(
                factor, 0f, 0f, 0f, 0f,
                0f, factor, 0f, 0f, 0f,
                0f, 0f, factor, 0f, 0f,
                0f, 0f, 0f, 1f, 0f,
            ),
        )
        val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
        Canvas(out).drawBitmap(source, 0f, 0f, paint)
        return out
    }

    /**
     * Zabali snímky do bootanimation.zip: všechny položky STORED,
     * desc.txt s LF konci řádků, part0 = intro (c 1 0), part1 = loop (p 0 0).
     */
    private fun packFrames(
        intro: List<Bitmap>,
        loop: List<Bitmap>,
        params: Params,
        outFile: File,
        alreadyFitted: Boolean = false,
    ): File {
        require(intro.isNotEmpty() && loop.isNotEmpty()) {
            "Animace musí mít intro i loop snímky."
        }
        val introFrames = resample(intro, params.introFrames)
        val loopFrames = resample(loop, params.loopFrames)
        outFile.parentFile?.mkdirs()
        ZipOutputStream(outFile.outputStream().buffered()).use { zip ->
            val desc = "${params.canvasWidth} ${params.canvasHeight} ${params.fps}\n" +
                "c 1 0 part0 #000000\n" +
                "p 0 0 part1\n"
            writeStored(zip, "desc.txt", desc.toByteArray(Charsets.UTF_8))
            fun writePart(name: String, frames: List<Bitmap>) {
                frames.forEachIndexed { index, frame ->
                    val fitted = if (alreadyFitted) {
                        frame
                    } else {
                        fitOnCanvas(frame, params.canvasWidth, params.canvasHeight)
                    }
                    val png = ByteArrayOutputStream().also { out ->
                        fitted.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }.toByteArray()
                    writeStored(zip, "$name/%05d.png".format(index), png)
                }
            }
            writePart("part0", introFrames)
            writePart("part1", loopFrames)
        }
        return outFile
    }

    private fun writeStored(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    // ------------------------------------------------------------------ //
    // Validace (čistá JVM logika, bez Android frameworku)
    // ------------------------------------------------------------------ //

    fun validate(file: File): Validation {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        if (!file.isFile) {
            return Validation(false, listOf("Soubor neexistuje: ${file.path}"),
                warnings, 0, 0, 0)
        }
        val zip = try {
            ZipFile(file)
        } catch (e: Exception) {
            return Validation(false, listOf("Soubor není platný ZIP archiv."),
                warnings, 0, 0, 0)
        }
        var width = 0
        var height = 0
        var fps = 0
        zip.use { archive ->
            val infos = archive.entries().toList()
            val names = infos.map { it.name }
            val compressed = infos.filter {
                !it.isDirectory && it.method != ZipEntry.STORED
            }.map { it.name }
            if (compressed.isNotEmpty()) {
                errors += "Položky ZIP musí být STORED (bez komprese), " +
                    "komprimované: " + compressed.take(5).joinToString(", ")
            }
            val descEntry = archive.getEntry("desc.txt")
            if (descEntry == null) {
                errors += "Chybí desc.txt."
                return@use
            }
            val rawDesc = archive.getInputStream(descEntry).use { it.readBytes() }
            if (rawDesc.decodeToString().contains("\r\n")) {
                warnings += "desc.txt má CRLF konce řádků; některé " +
                    "přehrávače vyžadují LF."
            }
            val lines = rawDesc.decodeToString().replace("\r\n", "\n")
                .lineSequence().map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }.toList()
            val head = lines.firstOrNull()?.split(Regex("\\s+")).orEmpty()
            width = head.getOrNull(0)?.toIntOrNull() ?: 0
            height = head.getOrNull(1)?.toIntOrNull() ?: 0
            fps = head.getOrNull(2)?.toIntOrNull() ?: 0
            if (width <= 0 || height <= 0 || fps <= 0) {
                errors += "Neplatný první řádek desc.txt: ${lines.firstOrNull()}"
                return@use
            }
            if (fps !in 1..60) warnings += "Neobvyklé FPS v desc.txt: $fps."
            val parts = parseDescParts(rawDesc.decodeToString())
            if (parts.isEmpty()) {
                errors += "desc.txt neobsahuje žádnou část animace."
                return@use
            }
            for (part in parts) {
                val frames = names.filter {
                    it.startsWith("$part/") && it.lowercase().endsWith(".png")
                }.sorted()
                if (frames.isEmpty()) {
                    errors += "Část $part nemá žádné PNG snímky."
                    continue
                }
                val expected = frames.indices.map { "$part/%05d.png".format(it) }
                if (frames != expected) {
                    warnings += "Snímky v $part nejsou číslované souvisle od 00000."
                }
                for (name in frames) {
                    val header = archive.getInputStream(archive.getEntry(name))
                        .use { stream ->
                            val buffer = ByteArray(24)
                            var read = 0
                            while (read < buffer.size) {
                                val n = stream.read(buffer, read, buffer.size - read)
                                if (n < 0) break
                                read += n
                            }
                            buffer.copyOf(read)
                        }
                    val dims = pngDimensions(header)
                    if (dims == null) {
                        errors += "Snímek $name není platné PNG."
                        break
                    }
                    if (dims.first != width || dims.second != height) {
                        errors += "Snímek $name má rozměr " +
                            "${dims.first}×${dims.second}, desc.txt uvádí " +
                            "$width×$height."
                        break
                    }
                }
            }
            if ("audio.wav" in names) {
                warnings += "Animace obsahuje audio.wav; podpora zvuku je " +
                    "mezi výrobci nejednotná a mnoho přehrávačů ho ignoruje."
            }
        }
        if (file.length() > 25L * 1024 * 1024) {
            warnings += "Animace je velká " +
                "(${"%.1f".format(file.length() / 1048576.0)} MB); může " +
                "zpomalit start zařízení."
        }
        return Validation(errors.isEmpty(), errors, warnings, width, height, fps)
    }

    /** Rozměry PNG z hlavičky IHDR, nebo null když to není PNG. */
    private fun pngDimensions(header: ByteArray): Pair<Int, Int>? {
        if (header.size < 24) return null
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        if (!header.copyOfRange(0, 8).contentEquals(signature)) return null
        if (header.copyOfRange(12, 16).decodeToString() != "IHDR") return null
        fun intAt(offset: Int): Int =
            ((header[offset].toInt() and 0xFF) shl 24) or
                ((header[offset + 1].toInt() and 0xFF) shl 16) or
                ((header[offset + 2].toInt() and 0xFF) shl 8) or
                (header[offset + 3].toInt() and 0xFF)
        return intAt(16) to intAt(20)
    }

    // ------------------------------------------------------------------ //
    // Exporty: Magisk modul, Xiaomi .mtz, Samsung snímky
    // ------------------------------------------------------------------ //

    // Cesta na zařízení -> cesta uvnitř modulu (jako desktop).
    private val MAGISK_PREFIXES = listOf(
        "/system/product/" to "system/product/",
        "/product/" to "system/product/",
        "/system/system_ext/" to "system/system_ext/",
        "/system_ext/" to "system/system_ext/",
        "/oem/" to "system/oem/",
        "/system/" to "system/",
    )

    private fun magiskModulePath(targetPath: String): String {
        val normalized = "/" + targetPath.trim().trimStart('/')
        for ((prefix, replacement) in MAGISK_PREFIXES) {
            if (normalized.startsWith(prefix)) {
                return replacement + normalized.removePrefix(prefix)
            }
        }
        throw IllegalArgumentException(
            "Cíl $targetPath nelze namapovat do Magisk modulu " +
                "(podporováno: /system, /product, /system_ext, /oem). " +
                "OEM cesty jako /my_product nebo /apex overlay modulu " +
                "nepřekryje.",
        )
    }

    fun buildMagiskModule(bootZip: File, targetPath: String, outFile: File): File {
        require(bootZip.isFile) { "Soubor neexistuje: ${bootZip.path}" }
        val modulePath = magiskModulePath(targetPath)
        val moduleProp = "id=$MODULE_ID\n" +
            "name=ACID FLASH Boot Animation\n" +
            "version=v1.0\n" +
            "versionCode=1\n" +
            "author=ACID FLASH\n" +
            "description=Boot animace vytvořená v ACID FLASH (cíl: $targetPath).\n"
        val customize = "#!/system/bin/sh\n" +
            "ui_print \"- ACID FLASH boot animace\"\n" +
            "ui_print \"- Cíl: $targetPath\"\n" +
            "set_perm \"\$MODPATH/$modulePath\" 0 0 0644\n"
        val updateBinary = "#!/sbin/sh\n" +
            "# Magisk module installer stub (standard Magisk template behaviour).\n" +
            "umask 022\n" +
            "ui_print() { echo \"\$1\"; }\n" +
            "require_new_magisk() {\n" +
            "  ui_print \"*******************************\"\n" +
            "  ui_print \" Please install Magisk v20.4+! \"\n" +
            "  ui_print \"*******************************\"\n" +
            "  exit 1\n" +
            "}\n" +
            "OUTFD=\$2\n" +
            "ZIPFILE=\$3\n" +
            "mount /data 2>/dev/null\n" +
            "[ -f /data/adb/magisk/util_functions.sh ] || require_new_magisk\n" +
            ". /data/adb/magisk/util_functions.sh\n" +
            "[ \$MAGISK_VER_CODE -lt 20400 ] && require_new_magisk\n" +
            "install_module\n" +
            "exit 0\n"
        outFile.parentFile?.mkdirs()
        ZipOutputStream(outFile.outputStream().buffered()).use { zip ->
            fun add(name: String, bytes: ByteArray) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
            add("module.prop", moduleProp.toByteArray(Charsets.UTF_8))
            add("customize.sh", customize.toByteArray(Charsets.UTF_8))
            add(
                "META-INF/com/google/android/update-binary",
                updateBinary.toByteArray(Charsets.UTF_8),
            )
            add(
                "META-INF/com/google/android/updater-script",
                "#MAGISK\n".toByteArray(Charsets.UTF_8),
            )
            add(modulePath, bootZip.readBytes())
        }
        return outFile
    }

    fun buildXiaomiMtz(
        bootZip: File,
        outFile: File,
        title: String = "ACID FLASH Boot Animation",
    ): File {
        require(bootZip.isFile) { "Soubor neexistuje: ${bootZip.path}" }
        fun escape(text: String) = text
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
            .replace("\"", "&quot;")
        val description = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<theme>\n" +
            "    <title>${escape(title)}</title>\n" +
            "    <author>ACID FLASH</author>\n" +
            "    <version>1.0</version>\n" +
            "    <description>Boot animace vytvořená v ACID FLASH.</description>\n" +
            "</theme>\n"
        outFile.parentFile?.mkdirs()
        ZipOutputStream(outFile.outputStream().buffered()).use { zip ->
            zip.putNextEntry(ZipEntry("description.xml"))
            zip.write(description.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("bootanimation.zip"))
            zip.write(bootZip.readBytes())
            zip.closeEntry()
        }
        return outFile
    }

    /**
     * Exportuje PNG sekvence pro Samsung Theme Designer:
     * outDir/bootsamsung/ (intro PNG), outDir/bootsamsungloop/ (loop PNG)
     * a README-QMG.txt. Vrací všechny vytvořené soubory (README poslední).
     * QMG se negeneruje – viz [SAMSUNG_QMG_GUIDE].
     */
    fun exportSamsungFrames(bootZip: File, outDir: File): List<File> {
        require(bootZip.isFile) { "Soubor neexistuje: ${bootZip.path}" }
        val created = mutableListOf<File>()
        ZipFile(bootZip).use { archive ->
            val desc = archive.getEntry("desc.txt")
                ?.let { archive.getInputStream(it).use { s -> s.readBytes() } }
                ?.decodeToString()
                ?: throw IllegalArgumentException(
                    "ZIP neobsahuje desc.txt – není to bootanimation.zip.",
                )
            val parts = parseDescParts(desc)
            if (parts.isEmpty()) {
                throw IllegalArgumentException("desc.txt neobsahuje žádnou část animace.")
            }
            val folders = listOf("bootsamsung", "bootsamsungloop")
            parts.take(2).forEachIndexed { partIndex, part ->
                val folder = File(outDir, folders[partIndex]).apply { mkdirs() }
                val frames = archive.entries().toList()
                    .filter {
                        it.name.startsWith("$part/") &&
                            it.name.lowercase().endsWith(".png")
                    }
                    .sortedBy { it.name }
                if (frames.isEmpty()) {
                    throw IllegalArgumentException("Část $part nemá žádné PNG snímky.")
                }
                frames.forEachIndexed { index, entry ->
                    val target = File(folder, "%05d.png".format(index))
                    archive.getInputStream(entry).use { input ->
                        target.outputStream().use { input.copyTo(it) }
                    }
                    created += target
                }
            }
            if (parts.size == 1) {
                // Chybějící loop by na Samsungu riskoval bootloop; zopakuj intro.
                val loopFolder = File(outDir, "bootsamsungloop").apply { mkdirs() }
                created.toList().forEach { source ->
                    val target = File(loopFolder, source.name)
                    source.copyTo(target, overwrite = true)
                    created += target
                }
            }
        }
        val readme = File(outDir.apply { mkdirs() }, "README-QMG.txt")
        readme.writeText(
            "Samsung QMG boot animace – postup\n" +
                "==================================\n\n" +
                SAMSUNG_QMG_GUIDE + "\n",
            Charsets.UTF_8,
        )
        created += readme
        return created
    }

    // ------------------------------------------------------------------ //
    // Instalace a obnova
    // ------------------------------------------------------------------ //

    private fun shellQuote(path: String): String =
        "'" + path.replace("'", "'\\''") + "'"

    private fun installCommand(rootManager: String, modulePath: String): String =
        when {
            "Magisk" in rootManager -> "magisk --install-module ${shellQuote(modulePath)}"
            "KernelSU" in rootManager -> "ksud module install ${shellQuote(modulePath)}"
            "APatch" in rootManager -> "apd module install ${shellQuote(modulePath)}"
            else ->
                "if command -v magisk >/dev/null; then " +
                    "magisk --install-module ${shellQuote(modulePath)}; " +
                    "elif command -v ksud >/dev/null; then " +
                    "ksud module install ${shellQuote(modulePath)}; " +
                    "elif command -v apd >/dev/null; then " +
                    "apd module install ${shellQuote(modulePath)}; " +
                    "else echo 'Nenalezen Magisk/KernelSU/APatch.'; exit 1; fi"
        }

    private fun checkInstallable(bootZip: File, profile: Profile): String {
        if (profile.existingFormat == "samsung_qmg") {
            throw IllegalStateException(
                "Zařízení používá Samsung QMG a bootanimation.zip ignoruje, " +
                    "instalace ZIP modulu se odmítá (riziko bootloopu).\n\n" +
                    SAMSUNG_QMG_GUIDE,
            )
        }
        val validation = validate(bootZip)
        if (!validation.valid) {
            throw IllegalArgumentException(
                "Boot animace není platná: " + validation.errors.joinToString("; "),
            )
        }
        val target = profile.existingPath.ifBlank { "/system/media/bootanimation.zip" }
        // Ověří mapovatelnost (vyhodí českou chybu pro /my_product, /apex…).
        magiskModulePath(target)
        return target
    }

    private fun noRootMessage(profile: Profile): String {
        val xiaomi = listOf("xiaomi", "redmi", "poco").any {
            it in profile.brand.lowercase() || it in profile.manufacturer.lowercase()
        }
        return "Bez rootu boot animaci nainstalovat nelze. Nainstaluj " +
            "Magisk, KernelSU nebo APatch a zkus to znovu" +
            if (xiaomi) {
                ", nebo na Xiaomi použij export .mtz tématu (bez rootu)."
            } else {
                "."
            }
    }

    /**
     * Nainstaluje animaci na tomto telefonu jako systemless modul.
     * Původní animaci předem zálohuje do externalFiles/bootanim-backups
     * (bez zálohy se neinstaluje). Bez rootu vyhodí výjimku s návodem.
     */
    fun installLocal(context: Context, bootZip: File, profile: Profile): String {
        val target = checkInstallable(bootZip, profile)
        if (!Shell.hasRoot()) throw IllegalStateException(noRootMessage(profile))

        val backupDir = File(
            context.getExternalFilesDir(null) ?: context.filesDir,
            "bootanim-backups",
        ).apply { mkdirs() }
        var backupNote = "Původní animace na zařízení nebyla, záloha není potřeba."
        if (profile.existingPath.isNotBlank()) {
            val stamp = System.currentTimeMillis()
            val backup = File(
                backupDir,
                "local-$stamp-${File(profile.existingPath).name}",
            )
            val result = Shell.run(
                "cp ${shellQuote(profile.existingPath)} ${shellQuote(backup.path)} " +
                    "&& chmod 644 ${shellQuote(backup.path)}",
                root = true,
            )
            if (result.code != 0 || !backup.isFile || backup.length() == 0L) {
                throw IllegalStateException(
                    "Záloha původní animace selhala (${result.output}), " +
                        "instalace se ruší.",
                )
            }
            backupNote = "Původní animace zálohována do ${backup.path}."
        }

        val module = buildMagiskModule(
            bootZip, target,
            File(context.cacheDir, "acid_flash_bootanim_module.zip"),
        )
        val install = Shell.run(
            installCommand(profile.rootManager, module.path), root = true,
        )
        val verify = Shell.run(
            "test -d /data/adb/modules/$MODULE_ID && echo OK", root = true,
        )
        if (install.code != 0 || "OK" !in verify.output) {
            throw IllegalStateException(
                "Instalace modulu selhala: ${install.output.ifBlank { "neznámá chyba" }}",
            )
        }
        return "Boot animace nainstalována jako modul $MODULE_ID " +
            "(${profile.rootManager}, cíl $target). $backupNote " +
            "Restartuj telefon, nová animace naběhne při startu. " +
            "Obnova: odeber modul a restartuj."
    }

    /** Odebere modul na tomto telefonu; původní animace se vrátí po restartu. */
    fun restoreLocal(context: Context): String {
        if (!Shell.hasRoot()) {
            throw IllegalStateException(
                "Bez rootu modul odebrat nelze. Odeber modul $MODULE_ID " +
                    "v aplikaci Magisk/KernelSU/APatch a restartuj telefon.",
            )
        }
        val exists = Shell.run(
            "test -d /data/adb/modules/$MODULE_ID && echo OK", root = true,
        )
        if ("OK" !in exists.output) {
            return "Modul $MODULE_ID není nainstalovaný, původní animace " +
                "už je aktivní (po restartu)."
        }
        val result = Shell.run(
            "touch /data/adb/modules/$MODULE_ID/remove; " +
                "rm -rf /data/adb/modules_update/$MODULE_ID",
            root = true,
        )
        if (result.code != 0) {
            throw IllegalStateException(
                "Odebrání modulu selhalo: ${result.output}",
            )
        }
        val backupDir = File(
            context.getExternalFilesDir(null) ?: context.filesDir,
            "bootanim-backups",
        )
        val latest = backupDir.listFiles()?.maxByOrNull { it.lastModified() }
        return "Modul $MODULE_ID je označený k odebrání. Restartuj telefon, " +
            "původní boot animace se vrátí." +
            (latest?.let { " Záloha původní animace: ${it.path}." } ?: "")
    }

    /**
     * Nainstaluje animaci na druhý telefon přes ADB: záloha původní (pull),
     * push modulu do /data/local/tmp, instalace přes su a ověření.
     */
    fun installRemote(
        context: Context,
        client: AdbClient,
        bootZip: File,
        profile: Profile,
    ): String {
        val target = checkInstallable(bootZip, profile)
        if (profile.rootManager == "Bez rootu") {
            throw IllegalStateException(noRootMessage(profile))
        }
        val backupDir = File(
            context.getExternalFilesDir(null) ?: context.filesDir,
            "bootanim-backups",
        ).apply { mkdirs() }
        var backupNote = "Původní animace na zařízení nebyla, záloha není potřeba."
        if (profile.existingPath.isNotBlank()) {
            val backup = File(
                backupDir,
                "remote-${System.currentTimeMillis()}-" +
                    File(profile.existingPath).name,
            )
            try {
                client.pullFile(profile.existingPath, backup)
            } catch (e: Exception) {
                throw IllegalStateException(
                    "Záloha původní animace z druhého telefonu selhala " +
                        "(${e.message}), instalace se ruší.",
                )
            }
            if (!backup.isFile || backup.length() == 0L) {
                throw IllegalStateException(
                    "Záloha původní animace je prázdná, instalace se ruší.",
                )
            }
            backupNote = "Původní animace zálohována do ${backup.path}."
        }

        val module = buildMagiskModule(
            bootZip, target,
            File(context.cacheDir, "acid_flash_bootanim_module.zip"),
        )
        val remoteModule = "/data/local/tmp/acid_flash_bootanim_module.zip"
        client.pushFile(module, remoteModule)
        val installOut = client.shell(
            "su -c ${shellQuote(installCommand(profile.rootManager, remoteModule))}",
        )
        val verify = client.shell(
            "su -c 'test -d /data/adb/modules/$MODULE_ID && echo OK'",
        )
        runCatching { client.shell("rm -f $remoteModule") }
        if ("OK" !in verify) {
            throw IllegalStateException(
                "Instalace modulu na druhém telefonu selhala: " +
                    installOut.ifBlank { "neznámá chyba (potvrď root na telefonu)" },
            )
        }
        return "Boot animace nainstalována na druhý telefon jako modul " +
            "$MODULE_ID (${profile.rootManager}, cíl $target). $backupNote " +
            "Restartuj druhý telefon, nová animace naběhne při startu. " +
            "Obnova: odeber modul a restartuj."
    }

    /** Odebere modul na druhém telefonu; původní animace se vrátí po restartu. */
    fun restoreRemote(client: AdbClient): String {
        val exists = client.shell(
            "su -c 'test -d /data/adb/modules/$MODULE_ID && echo OK'",
        )
        if ("OK" !in exists) {
            return "Modul $MODULE_ID na druhém telefonu není nainstalovaný " +
                "(nebo chybí root), původní animace už je aktivní po restartu."
        }
        client.shell(
            "su -c 'touch /data/adb/modules/$MODULE_ID/remove; " +
                "rm -rf /data/adb/modules_update/$MODULE_ID'",
        )
        val verify = client.shell(
            "su -c 'test -f /data/adb/modules/$MODULE_ID/remove && echo OK'",
        )
        if ("OK" !in verify) {
            throw IllegalStateException(
                "Odebrání modulu na druhém telefonu selhalo (potvrď root " +
                    "na telefonu a zkus to znovu).",
            )
        }
        return "Modul $MODULE_ID je na druhém telefonu označený k odebrání. " +
            "Restartuj ho, původní boot animace se vrátí."
    }
}
