package cz.acidflash.app.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.util.DisplayMetrics
import android.view.WindowManager
import java.io.File

object DeviceInfo {

    fun summary(context: Context): List<Pair<String, String>> {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (context.getSystemService(Context.WINDOW_SERVICE) as WindowManager)
            .defaultDisplay.getRealMetrics(metrics)
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val storage = StatFs(Environment.getDataDirectory().path)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val health = when (battery?.getIntExtra(BatteryManager.EXTRA_HEALTH, 0)) {
            BatteryManager.BATTERY_HEALTH_GOOD -> "dobré"
            BatteryManager.BATTERY_HEALTH_OVERHEAT -> "přehřívání"
            BatteryManager.BATTERY_HEALTH_DEAD -> "mrtvá"
            BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "přepětí"
            BatteryManager.BATTERY_HEALTH_COLD -> "studená"
            else -> "neznámé"
        }
        fun gb(bytes: Long) = "%.1f GB".format(bytes / 1e9)
        return listOf(
            "Model" to "${Build.MANUFACTURER} ${Build.MODEL}",
            "Codename" to Build.DEVICE,
            "Produkt" to Build.PRODUCT,
            "Čipset" to (Build.SOC_MODEL ?: Build.HARDWARE),
            "Android" to "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "Bezpečnostní záplata" to (Build.VERSION.SECURITY_PATCH ?: "?"),
            "Build" to Build.DISPLAY,
            "Displej" to "${metrics.widthPixels}×${metrics.heightPixels} @ ${metrics.densityDpi} dpi",
            "RAM" to gb(mem.totalMem),
            "Úložiště volné" to "${gb(storage.availableBytes)} z ${gb(storage.totalBytes)}",
            "Baterie" to "$level % (zdraví: $health)",
            "ABI" to Build.SUPPORTED_ABIS.joinToString(),
            "Root" to Shell.rootManager(),
            "Shizuku" to when {
                Shell.shizukuGranted() -> "běží a je povolené"
                Shell.shizukuRunning() -> "běží, čeká na povolení"
                Shell.shizukuInstalled(context) -> "nainstalované, neběží"
                else -> "není nainstalované"
            },
            "Bootloader" to bootloaderState(),
        )
    }

    private fun bootloaderState(): String {
        val locked = Shell.run("getprop ro.boot.verifiedbootstate").output
        val flashLocked = Shell.run("getprop ro.boot.flash.locked").output
        return when {
            locked == "orange" || flashLocked == "0" -> "odemčený"
            locked == "green" || flashLocked == "1" -> "zamčený"
            else -> "neznámý ($locked)"
        }
    }

    fun cpuTemperature(): String {
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            ?: return "nedostupná"
        val temps = zones.mapNotNull { zone ->
            runCatching {
                val raw = File(zone, "temp").readText().trim().toLong()
                if (raw > 1000) raw / 1000.0 else raw.toDouble()
            }.getOrNull()
        }.filter { it in 0.0..120.0 }
        return if (temps.isEmpty()) "nedostupná" else "max %.1f °C".format(temps.max())
    }
}
