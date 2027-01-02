package cz.acidflash.app.core

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Vydání z GitHubu (aplikace nebo desktop). */
data class ReleaseInfo(
    val tag: String,
    val name: String,
    val notes: String,
    val pageUrl: String,
    val apkUrl: String?,
    val apkName: String?,
    val apkSize: Long,
)

/**
 * Aktualizace jedním kliknutím: kontrola posledního vydání na GitHubu,
 * stažení APK a instalace přes systémový instalátor.
 * Katalogy aktualizuje [Catalogs.updateFromGitHub].
 */
object Updates {
    const val APP_REPO = "waldwmar/ACID-FLASH-apk"
    const val DESKTOP_REPO = "waldwmar/ACID-FLASH-app"

    fun currentVersion(context: Context): String =
        runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        }.getOrDefault("?")

    fun latestRelease(repo: String): ReleaseInfo {
        val conn = URL("https://api.github.com/repos/$repo/releases/latest")
            .openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 15000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "ACID-FLASH-APK")
        val code = conn.responseCode
        val text = (if (code in 200..299) conn.inputStream else conn.errorStream)
            ?.bufferedReader()?.readText() ?: "{}"
        if (code !in 200..299) throw IllegalStateException("GitHub odpověděl $code")
        val root = JSONObject(text)
        val assets = root.optJSONArray("assets")
        // Release obsahuje APK podle architektury (arm64-v8a, armeabi-v7a,
        // x86_64) plus univerzální. Vyber variantu pro tento telefon,
        // ne prostě první .apk v seznamu.
        val apkAssets = mutableListOf<Triple<String, String, Long>>()
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (name.endsWith(".apk", ignoreCase = true)) {
                    apkAssets += Triple(
                        name,
                        asset.optString("browser_download_url"),
                        asset.optLong("size"),
                    )
                }
            }
        }
        val chosen = pickApkAsset(apkAssets, Build.SUPPORTED_ABIS.toList(), Build.VERSION.SDK_INT)
        val apkUrl = chosen?.second
        val apkName = chosen?.first
        val apkSize = chosen?.third ?: 0L
        return ReleaseInfo(
            tag = root.optString("tag_name"),
            name = root.optString("name"),
            notes = root.optString("body"),
            pageUrl = root.optString("html_url"),
            apkUrl = apkUrl,
            apkName = apkName,
            apkSize = apkSize,
        )
    }

    /**
     * Z APK assetů vydání vybere přesnou variantu pro tento telefon:
     * nejdřív podle verze Androidu (legacy 6–7 / standard 8–15 /
     * modern 16–17), pak podle architektury, jinak univerzální téže
     * řady, jinak starší vydání bez rozlišení Androidu.
     */
    fun pickApkAsset(
        apkAssets: List<Triple<String, String, Long>>,
        supportedAbis: List<String>,
        sdkInt: Int = 35,
    ): Triple<String, String, Long>? {
        val range = when {
            sdkInt <= 25 -> "android6-7-legacy"
            sdkInt >= 36 -> "android16-17-modern"
            else -> "android8-15-standard"
        }
        val inRange = apkAssets.filter { it.first.contains(range, ignoreCase = true) }
        val pool = inRange.ifEmpty { apkAssets }
        for (abi in supportedAbis) {
            pool.firstOrNull { it.first.contains("-$abi.apk", ignoreCase = true) }
                ?.let { return it }
        }
        return pool.firstOrNull { it.first.contains("-universal.apk", ignoreCase = true) }
            ?: pool.firstOrNull()
    }

    fun isNewer(release: ReleaseInfo, currentVersion: String): Boolean =
        compareVersions(release.tag, currentVersion) > 0

    /** Stáhne APK vydání do složky aplikace a vrátí soubor. */
    fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (percent: Int) -> Unit,
    ): File {
        val url = release.apkUrl ?: throw IllegalStateException("Vydání neobsahuje APK.")
        val dir = File(context.getExternalFilesDir(null), "updates").apply { mkdirs() }
        val target = File(dir, release.apkName ?: "acid-flash-update.apk")
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 60000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "ACID-FLASH-APK")
        val total = conn.contentLengthLong
        conn.inputStream.use { input ->
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (total > 0) onProgress((done * 100 / total).toInt())
                }
            }
        }
        if (release.apkSize > 0 && target.length() != release.apkSize) {
            throw IllegalStateException(
                "Stažený soubor má jinou velikost (${target.length()} B místo ${release.apkSize} B)."
            )
        }
        return target
    }

    /** Spustí systémovou instalaci staženého APK. */
    fun installApk(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", file
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
