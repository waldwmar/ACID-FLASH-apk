package cz.acidflash.app.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.StatFs
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * iDroid (projekt tiann/iDroid, GPL-3.0) – průvodce spuštěním iOS na
 * Androidu. Nepřebíráme cizí kód: jen kontrola požadavků, odkaz na
 * oficiální GitHub a stažení oficiálního release APK s ověřením SHA-256
 * (digest z GitHub API, pokud ho release uvádí). Firmware si iDroid
 * stahuje sám přímo ze serverů Apple.
 */
object IDroid {

    const val GITHUB_URL = "https://github.com/tiann/idroid"
    const val RELEASES_URL = "https://github.com/tiann/idroid/releases"
    const val WEBSITE_URL = "https://idroid.run"
    private const val API_LATEST =
        "https://api.github.com/repos/tiann/idroid/releases/latest"

    data class Requirement(val name: String, val ok: Boolean, val detail: String)

    /** Kontrola požadavků tohoto telefonu (arm64, Android, RAM, místo). */
    fun checkRequirements(context: Context): List<Requirement> {
        val abis = Build.SUPPORTED_ABIS.toList()
        val arm64 = abis.any { it.contains("arm64") }
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo()
        activityManager?.getMemoryInfo(memory)
        val ramGb = memory.totalMem / 1e9
        val stat = StatFs(context.getExternalFilesDir(null)?.absolutePath ?: "/sdcard")
        val freeGb = stat.availableBytes / 1e9
        val kernel = System.getProperty("os.version") ?: ""
        return listOf(
            Requirement(
                "Procesor arm64", arm64,
                "ABI: ${abis.joinToString()} (iDroid běží nativně, bez emulace)",
            ),
            Requirement(
                "Android 11+", Build.VERSION.SDK_INT >= 30,
                "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            ),
            Requirement(
                "RAM aspoň 6 GB (doporučeno 8 GB)", ramGb >= 5.5,
                "%.1f GB".format(ramGb),
            ),
            Requirement(
                "Volné místo 50 GB pro iOS", freeGb >= 50,
                "%.1f GB volných (firmware ke stažení ~11 GB)".format(freeGb),
            ),
            Requirement(
                "Kernel Linux 5.13+", kernelOk(kernel),
                "kernel: ${kernel.ifBlank { "nezjištěno" }}",
            ),
        )
    }

    fun kernelOk(version: String): Boolean {
        val match = Regex("""(\d+)\.(\d+)""").find(version) ?: return false
        val major = match.groupValues[1].toInt()
        val minor = match.groupValues[2].toInt()
        return major > 5 || (major == 5 && minor >= 13)
    }

    fun guide(): String =
        "iDroid spouští neupravený iOS nativně na arm64 Androidu uvnitř " +
            "běžné aplikace – bez rootu a bez flashování. Android i data " +
            "zůstanou nedotčené.\n\n" +
            "⚠ Work in progress: počítej s chybami a chybějícími funkcemi. " +
            "Aplikace z App Store nefungují (jsou šifrované), instalovat " +
            "jdou jen nešifrované .ipa soubory.\n\n" +
            "Postup:\n" +
            "1. Zkontroluj požadavky výše (arm64, Android 11+, RAM, " +
            "50 GB volného místa).\n" +
            "2. Stáhni oficiální iDroid APK z GitHub Releases tlačítkem " +
            "níže (ověří se SHA-256) a nainstaluj ho.\n" +
            "3. Otevři iDroid – firmware (~11 GB) si sám stáhne přímo " +
            "ze serverů Apple. Žádný Apple software není součástí " +
            "iDroidu ani ACID FLASH; licence Apple je na tobě.\n" +
            "4. První spuštění naběhne na plochu iOS (může trvat minuty).\n" +
            "5. Instalace .ipa: soubor sdílej do iDroidu nebo ho v něm " +
            "otevři (jen nešifrované .ipa/.tipa).\n" +
            "6. Sdílená složka: v nastavení iDroidu zvol Shared Android " +
            "folder a povol čtení; v iOS pak v aplikaci Soubory zapni " +
            "iDroid (Procházet → … → Upravit).\n" +
            "7. Android 13+: ve Vývojářských možnostech může být potřeba " +
            "zvednout limit podřízených procesů, jinak iOS padá.\n\n" +
            "Licence iDroidu je GPL-3.0 (kompatibilní s ACID FLASH), " +
            "název a ikona jsou ochranná známka projektu."

    data class ReleaseApk(
        val version: String, val name: String, val url: String,
        val size: Long, val sha256: String,
    )

    /** Najde nejnovější oficiální release APK přes GitHub API. */
    fun latestRelease(): ReleaseApk {
        val connection = URL(API_LATEST).openConnection() as HttpURLConnection
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "ACID-FLASH")
        connection.connectTimeout = 15000
        connection.readTimeout = 15000
        val text = connection.inputStream.bufferedReader().readText()
        val json = JSONObject(text)
        val assets = json.optJSONArray("assets")
            ?: throw IllegalStateException("Release nemá žádné soubory.")
        for (i in 0 until assets.length()) {
            val asset = assets.getJSONObject(i)
            val name = asset.optString("name")
            if (!name.endsWith(".apk", ignoreCase = true)) continue
            val url = asset.optString("browser_download_url")
            require(url.startsWith("https://github.com/tiann/idroid/")) {
                "Neočekávaná adresa stažení: $url"
            }
            val digest = asset.optString("digest")
                .removePrefix("sha256:").trim()
            return ReleaseApk(
                version = json.optString("tag_name"),
                name = name,
                url = url,
                size = asset.optLong("size"),
                sha256 = digest,
            )
        }
        throw IllegalStateException("V nejnovějším release není APK.")
    }

    /** Stažení oficiálního APK s ověřením velikosti a SHA-256. */
    fun downloadApk(
        context: Context,
        release: ReleaseApk,
        onProgress: (String) -> Unit = {},
    ): File {
        val dir = File(context.getExternalFilesDir(null), "idroid").apply { mkdirs() }
        val target = File(dir, release.name)
        onProgress("Stahuju ${release.name} (${ContentTools.formatSize(release.size)})…")
        val connection = URL(release.url).openConnection() as HttpURLConnection
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("User-Agent", "ACID-FLASH")
        connection.connectTimeout = 15000
        connection.readTimeout = 60000
        connection.inputStream.use { input ->
            target.outputStream().use { output -> input.copyTo(output) }
        }
        if (release.size > 0 && target.length() != release.size) {
            target.delete()
            throw IllegalStateException(
                "Stažený soubor má jinou velikost (${target.length()} B " +
                    "místo ${release.size} B) – smazán."
            )
        }
        if (release.sha256.isNotBlank()) {
            onProgress("Ověřuju SHA-256…")
            val actual = sha256(target)
            if (!actual.equals(release.sha256, ignoreCase = true)) {
                target.delete()
                throw IllegalStateException(
                    "SHA-256 nesouhlasí s oficiálním release – soubor smazán."
                )
            }
            onProgress("SHA-256 ověřen.")
        } else {
            onProgress("Release neuvádí SHA-256, ověřena jen velikost.")
        }
        return target
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Spustí systémovou instalaci staženého iDroid APK. */
    fun installApk(context: Context, file: File) {
        val uri = ContentTools.fileUri(context, file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    fun openUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    /** Je iDroid už nainstalovaný? (balíček podle oficiálního projektu) */
    fun installedPackage(context: Context): String? =
        listOf("io.github.tiann.idroid", "com.tiann.idroid", "io.tiann.idroid")
            .firstOrNull { pkg ->
                runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
            }
}
