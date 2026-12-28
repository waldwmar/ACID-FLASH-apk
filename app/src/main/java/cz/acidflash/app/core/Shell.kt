package cz.acidflash.app.core

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.io.File

/** Spouštění příkazů: běžný shell, root (su) a Shizuku. */
object Shell {

    data class Result(val code: Int, val output: String)

    fun run(command: String, root: Boolean = false): Result {
        return try {
            val process = if (root) {
                ProcessBuilder("su", "-c", command)
            } else {
                ProcessBuilder("sh", "-c", command)
            }.redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText()
            Result(process.waitFor(), output.trim())
        } catch (e: Exception) {
            Result(-1, "Chyba: ${e.message}")
        }
    }

    fun hasRoot(): Boolean =
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/data/adb/magisk/magisk")
            .any { File(it).exists() } || run("su -c id").output.contains("uid=0")

    fun rootManager(): String = when {
        File("/data/adb/magisk").exists() -> "Magisk"
        File("/data/adb/ksu").exists() -> "KernelSU"
        File("/data/adb/ap").exists() -> "APatch"
        hasRoot() -> "Root (neznámý správce)"
        else -> "Bez rootu"
    }

    // --- Shizuku -----------------------------------------------------------
    fun shizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    fun shizukuRunning(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    fun shizukuGranted(): Boolean = try {
        shizukuRunning() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    fun requestShizuku(requestCode: Int = 1001) {
        if (shizukuRunning() && !shizukuGranted()) Shizuku.requestPermission(requestCode)
    }

    /** Příkaz přes Shizuku (shell oprávnění bez rootu). */
    fun runShizuku(command: String): Result {
        if (!shizukuGranted()) return Result(-1, "Shizuku neběží nebo není povolené.")
        return try {
            val process = Shizuku.newProcess(arrayOf("sh", "-c", command), null, null)
            val output = process.inputStream.bufferedReader().readText() +
                process.errorStream.bufferedReader().readText()
            Result(process.waitFor(), output.trim())
        } catch (e: Exception) {
            Result(-1, "Shizuku chyba: ${e.message}")
        }
    }

    /** Nejlepší dostupná cesta: root > Shizuku > běžný shell. */
    fun runPrivileged(command: String): Result = when {
        hasRoot() -> run(command, root = true)
        shizukuGranted() -> runShizuku(command)
        else -> run(command)
    }

    fun logcat(lines: Int = 300): String =
        run("logcat -d -t $lines").output.ifBlank { "Logcat je prázdný nebo nedostupný." }
}
