package cz.acidflash.app.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Kam se plánovaná záloha ukládá. */
enum class BackupTarget(val title: String) {
    PC("Do aktivního PC"),
    SD("Na SD kartu / úložiště"),
    BOTH("Do PC i na úložiště"),
    LOCAL("Jen v telefonu"),
}

data class BackupSchedule(
    val enabled: Boolean = false,
    val hour: Int = 2,
    val minute: Int = 0,
    val daysMask: Int = 0,
    val target: BackupTarget = BackupTarget.PC,
    val contacts: Boolean = true,
    val sms: Boolean = true,
    val calls: Boolean = true,
    val apps: Boolean = true,
    val files: Boolean = false,
    val wifiOnly: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("enabled", enabled).put("hour", hour).put("minute", minute)
        .put("days", daysMask).put("target", target.name)
        .put("contacts", contacts).put("sms", sms).put("calls", calls)
        .put("apps", apps).put("files", files).put("wifiOnly", wifiOnly)

    companion object {
        fun fromJson(o: JSONObject) = BackupSchedule(
            enabled = o.optBoolean("enabled", false),
            hour = o.optInt("hour", 2),
            minute = o.optInt("minute", 0),
            daysMask = o.optInt("days", 0),
            target = runCatching { BackupTarget.valueOf(o.optString("target", "PC")) }
                .getOrDefault(BackupTarget.PC),
            contacts = o.optBoolean("contacts", true),
            sms = o.optBoolean("sms", true),
            calls = o.optBoolean("calls", true),
            apps = o.optBoolean("apps", true),
            files = o.optBoolean("files", false),
            wifiOnly = o.optBoolean("wifiOnly", false),
        )
    }
}

/** Plánované spuštění makra. */
data class ScheduledMacro(
    val id: String,
    val macroId: String,
    val hour: Int,
    val minute: Int,
    val daysMask: Int = 0,
    val enabled: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("macroId", macroId).put("hour", hour)
        .put("minute", minute).put("days", daysMask).put("enabled", enabled)

    companion object {
        fun new(macroId: String, hour: Int, minute: Int, daysMask: Int) =
            ScheduledMacro(UUID.randomUUID().toString(), macroId, hour, minute, daysMask)

        fun fromJson(o: JSONObject) = ScheduledMacro(
            id = o.optString("id", UUID.randomUUID().toString()),
            macroId = o.optString("macroId"),
            hour = o.optInt("hour"), minute = o.optInt("minute"),
            daysMask = o.optInt("days", 0), enabled = o.optBoolean("enabled", true),
        )
    }
}

object ScheduleStore {
    private fun prefs(context: Context) =
        context.getSharedPreferences("expert_schedule", Context.MODE_PRIVATE)

    fun backupSchedule(context: Context): BackupSchedule {
        val raw = prefs(context).getString("backup", null) ?: return BackupSchedule()
        return runCatching { BackupSchedule.fromJson(JSONObject(raw)) }
            .getOrDefault(BackupSchedule())
    }

    fun saveBackupSchedule(context: Context, schedule: BackupSchedule) {
        prefs(context).edit().putString("backup", schedule.toJson().toString()).apply()
        Scheduler.schedule(context)
    }

    fun scheduledMacros(context: Context): List<ScheduledMacro> {
        val arr = JSONArray(prefs(context).getString("macros", "[]") ?: "[]")
        return List(arr.length()) { ScheduledMacro.fromJson(arr.getJSONObject(it)) }
    }

    fun saveScheduledMacro(context: Context, item: ScheduledMacro) {
        val current = scheduledMacros(context).toMutableList()
        val index = current.indexOfFirst { it.id == item.id }
        if (index >= 0) current[index] = item else current += item
        persistMacros(context, current)
    }

    fun removeScheduledMacro(context: Context, item: ScheduledMacro) =
        persistMacros(context, scheduledMacros(context).filterNot { it.id == item.id })

    private fun persistMacros(context: Context, items: List<ScheduledMacro>) {
        val arr = JSONArray()
        items.forEach { arr.put(it.toJson()) }
        prefs(context).edit().putString("macros", arr.toString()).apply()
        Scheduler.schedule(context)
    }

    /** Značka posledního spuštění, aby se úloha nespustila dvakrát. */
    fun lastRun(context: Context, key: String): Long =
        prefs(context).getLong("last_$key", 0L)

    fun markRun(context: Context, key: String, occurrence: Long) =
        prefs(context).edit().putLong("last_$key", occurrence).apply()
}

/**
 * Plánování přes AlarmManager (bez dalších závislostí).
 * Budík je nepřesný (setAndAllowWhileIdle), takže nepotřebuje oprávnění
 * na přesné budíky; Android ho může o pár minut posunout kvůli úspoře baterie.
 */
object Scheduler {
    private const val REQUEST_CODE = 4201

    private fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, ScheduleReceiver::class.java)
        return PendingIntent.getBroadcast(
            context, REQUEST_CODE, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /** Nejbližší naplánované spuštění (záloha nebo makro), nebo null. */
    fun nextTrigger(context: Context, now: Long = System.currentTimeMillis()): Long? {
        val times = mutableListOf<Long>()
        val backup = ScheduleStore.backupSchedule(context)
        if (backup.enabled) {
            times += nextRunMillis(backup.hour, backup.minute, backup.daysMask, now)
        }
        ScheduleStore.scheduledMacros(context).filter { it.enabled }.forEach {
            times += nextRunMillis(it.hour, it.minute, it.daysMask, now)
        }
        return times.minOrNull()
    }

    fun schedule(context: Context) {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val next = nextTrigger(context)
        if (next == null) {
            alarm.cancel(pendingIntent(context))
            return
        }
        alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pendingIntent(context))
    }

    fun formatTime(millis: Long): String =
        SimpleDateFormat("d. M. yyyy HH:mm", Locale("cs", "CZ")).format(Date(millis))
}

/** Po restartu telefonu budíky zmizí – naplánovat znovu. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Scheduler.schedule(context)
    }
}

/** Spustí úlohy, jejichž čas nastal (poslední výskyt do 3 hodin zpět). */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        Thread {
            try {
                runDue(context)
            } catch (e: Exception) {
                Notifications.operation(context, "Plánovaná úloha", "Chyba: ${e.message}")
            } finally {
                Scheduler.schedule(context)
                pending.finish()
            }
        }.start()
    }

    private fun due(context: Context, key: String, hour: Int, minute: Int, mask: Int): Long? {
        val now = System.currentTimeMillis()
        val occurrence = prevRunMillis(hour, minute, mask, now)
        val withinWindow = now - occurrence <= 3L * 60 * 60 * 1000
        return if (withinWindow && ScheduleStore.lastRun(context, key) < occurrence) {
            occurrence
        } else null
    }

    private fun runDue(context: Context) {
        val backup = ScheduleStore.backupSchedule(context)
        if (backup.enabled) {
            due(context, "backup", backup.hour, backup.minute, backup.daysMask)?.let {
                ScheduleStore.markRun(context, "backup", it)
                runScheduledBackup(context, backup)
            }
        }
        val macros = MacroStore.list(context).associateBy { it.id }
        for (item in ScheduleStore.scheduledMacros(context).filter { it.enabled }) {
            val occurrence = due(context, item.id, item.hour, item.minute, item.daysMask)
                ?: continue
            ScheduleStore.markRun(context, item.id, occurrence)
            val macro = macros[item.macroId] ?: continue
            if (macro.confirm) {
                // Makra s potvrzením se bez uživatele nespouští.
                Notifications.operation(
                    context, "Plánované makro ${macro.name}",
                    "Makro vyžaduje potvrzení, automaticky se nespustilo.",
                )
                continue
            }
            val result = MacroRunner.run(context, macro)
            Notifications.operation(
                context, "Plánované makro ${macro.name}",
                if (result.code == 0) "Hotovo." else "Skončilo s kódem ${result.code}.",
            )
        }
    }

    private fun runScheduledBackup(context: Context, schedule: BackupSchedule) {
        if (schedule.wifiOnly && !TransferTools.onWifi(context)) {
            Notifications.operation(
                context, "Plánovaná záloha přeskočena",
                "Bezdrátová záloha je nastavená jen na Wi-Fi a telefon na Wi-Fi není.",
            )
            return
        }
        Notifications.operation(context, "Plánovaná záloha", "Vytvářím zálohu…", 10)
        try {
            val file = Backup.create(
                context,
                Backup.Options(
                    contacts = schedule.contacts, sms = schedule.sms,
                    calls = schedule.calls, apps = schedule.apps, files = schedule.files,
                ),
            ) { }
            val notes = mutableListOf<String>()
            if (schedule.target == BackupTarget.PC || schedule.target == BackupTarget.BOTH) {
                val pc = PairingStore.active(context)
                if (pc == null) {
                    notes += "PC: žádné spárované"
                } else {
                    runCatching { PcClient(pc).uploadBackup(file) }
                        .onSuccess { notes += "PC ${pc.name}: odesláno" }
                        .onFailure { notes += "PC ${pc.name}: ${it.message}" }
                }
            }
            if (schedule.target == BackupTarget.SD || schedule.target == BackupTarget.BOTH) {
                notes += copyToStorage(context, file)
            }
            if (schedule.target == BackupTarget.LOCAL) notes += "uloženo v telefonu"
            val status = notes.joinToString("; ")
            BackupHistory.add(
                context,
                BackupHistoryEntry(
                    System.currentTimeMillis(), file.name, file.length(),
                    "Plánovaná záloha", status,
                ),
            )
            Notifications.operation(context, "Plánovaná záloha hotová", status, 100)
        } catch (e: Exception) {
            BackupHistory.add(
                context,
                BackupHistoryEntry(
                    System.currentTimeMillis(), "", 0, "Plánovaná záloha",
                    "Chyba: ${e.message}",
                ),
            )
            Notifications.operation(context, "Plánovaná záloha selhala", "${e.message}")
        }
    }

    companion object {
        /**
         * Zkopíruje zálohu na sdílené úložiště (SD karta / interní paměť).
         * Bez oprávnění k zápisu do /sdcard použije složku aplikace.
         */
        fun copyToStorage(context: Context, file: File): String {
            val candidates = listOf(
                File("/sdcard/ACID-FLASH/backups"),
                File(context.getExternalFilesDir(null), "backups-export"),
            )
            for (dir in candidates) {
                val ok = runCatching {
                    dir.mkdirs()
                    file.copyTo(File(dir, file.name), overwrite = true)
                }.isSuccess
                if (ok) return "úložiště: ${dir.absolutePath}"
            }
            return "úložiště: kopie selhala"
        }

        /** Android 12+ může budík zpozdit, když je aplikace v úsporném režimu. */
        fun batteryHint(): String =
            if (Build.VERSION.SDK_INT >= 31) {
                "Když se úloha nespustí včas, povol aplikaci neomezenou baterii " +
                    "v Nastavení → Aplikace → ACID FLASH → Baterie."
            } else {
                "Když se úloha nespustí včas, zkontroluj úsporu baterie pro aplikaci."
            }
    }
}
