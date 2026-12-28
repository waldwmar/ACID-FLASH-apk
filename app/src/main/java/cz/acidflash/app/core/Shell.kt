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

    /**
     * Příkaz přes Shizuku (shell oprávnění bez rootu).
     *
     * Veřejné Shizuku API (13.x) nenabízí přímé spuštění procesu –
     * `Shizuku.newProcess` je privátní, oficiální cesta je UserService.
     * Pro jednoduchý shell příkaz proto metodu voláme reflexí (stejný
     * postup používají např. aShell a další Shizuku terminály); když
     * reflexe v dané verzi Shizuku selže, vrátíme srozumitelnou hlášku
     * místo pádu aplikace.
     */
    fun runShizuku(command: String): Result {
        if (!shizukuGranted()) return Result(-1, "Shizuku neběží nebo není povolené.")
        return try {
            val newProcess = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java,
            ).apply { isAccessible = true }
            val process = newProcess.invoke(
                null,
                arrayOf<Any?>(arrayOf("sh", "-c", command), null, null),
            ) as Process
            // stdin zavřít, aby příkaz nečekal na vstup; stdout a stderr
            // číst souběžně, jinak hrozí deadlock při plném bufferu.
            runCatching { process.outputStream.close() }
            val stdout = StringBuilder()
            val stderr = StringBuilder()
            val outThread = Thread {
                runCatching { stdout.append(process.inputStream.bufferedReader().readText()) }
            }
            val errThread = Thread {
                runCatching { stderr.append(process.errorStream.bufferedReader().readText()) }
            }
            outThread.start()
            errThread.start()
            val code = process.waitFor()
            outThread.join()
            errThread.join()
            Result(code, (stdout.toString() + stderr.toString()).trim())
        } catch (e: Exception) {
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            Result(
                -1,
                "Shizuku shell se nepodařilo spustit (${cause.message}). " +
                    "Zkus příkaz přes root, nebo Shizuku restartuj a znovu povol.",
            )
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
