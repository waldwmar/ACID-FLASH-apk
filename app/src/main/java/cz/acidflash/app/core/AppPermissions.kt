package cz.acidflash.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo

/** Oprávnění jedné aplikace a jeho stav. */
data class PermState(
    val name: String,
    val granted: Boolean,
    val dangerous: Boolean,
)

data class AppEntry(
    val packageName: String,
    val label: String,
    val system: Boolean,
)

/**
 * Správa oprávnění aplikací a App Ops.
 * Přehled jde vždy; změna oprávnění a App Ops potřebuje Shizuku nebo root
 * (jinak odkazujeme do systémového nastavení aplikace).
 */
object AppPermissions {

    fun listApps(context: Context, includeSystem: Boolean): List<AppEntry> {
        val pm = context.packageManager
        return pm.getInstalledApplications(0)
            .filter { includeSystem || (it.flags and ApplicationInfo.FLAG_SYSTEM) == 0 }
            .map {
                AppEntry(
                    packageName = it.packageName,
                    label = pm.getApplicationLabel(it).toString(),
                    system = (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    fun permissionsOf(context: Context, packageName: String): List<PermState> {
        val pm = context.packageManager
        val info = runCatching {
            pm.getPackageInfo(packageName, PackageManager.GET_PERMISSIONS)
        }.getOrNull() ?: return emptyList()
        val requested = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags
        return requested.mapIndexed { i, name ->
            val granted = flags != null && i < flags.size &&
                flags[i] and android.content.pm.PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            val dangerous = runCatching {
                val perm = pm.getPermissionInfo(name, 0)
                @Suppress("DEPRECATION")
                perm.protectionLevel and PermissionInfo.PROTECTION_MASK_BASE ==
                    PermissionInfo.PROTECTION_DANGEROUS
            }.getOrDefault(false)
            PermState(name, granted, dangerous)
        }.sortedWith(compareByDescending<PermState> { it.dangerous }.thenBy { it.name })
    }

    fun canModify(): Boolean = Shell.hasRoot() || Shell.shizukuGranted()

    private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+$")
    private val PERMISSION_REGEX = Regex("^[A-Za-z][A-Za-z0-9_.]+$")
    private val OP_REGEX = Regex("^[A-Z0-9_]+$")

    /** Udělí/odebere runtime oprávnění přes pm (Shizuku/root). */
    fun setPermission(packageName: String, permission: String, grant: Boolean): Shell.Result {
        if (!PACKAGE_REGEX.matches(packageName) || !PERMISSION_REGEX.matches(permission)) {
            return Shell.Result(-1, "Neplatný název balíčku nebo oprávnění.")
        }
        val verb = if (grant) "grant" else "revoke"
        return Shell.runPrivileged("pm $verb $packageName $permission")
    }

    /** App Ops aplikace: seznam dvojic (operace, režim) + surový výstup. */
    fun appOps(packageName: String): Pair<List<Pair<String, String>>, String> {
        if (!PACKAGE_REGEX.matches(packageName)) return emptyList<Pair<String, String>>() to ""
        val result = Shell.runPrivileged("appops get $packageName")
        val ops = result.output.lineSequence().mapNotNull { line ->
            // Formát: "CAMERA: allow; time=+1h2m3s ago" nebo "Uid mode: ..."
            val match = Regex("^\\s*([A-Z0-9_]+):\\s*(allow|ignore|deny|default|foreground)")
                .find(line) ?: return@mapNotNull null
            match.groupValues[1] to match.groupValues[2]
        }.toList()
        return ops to result.output
    }

    /** Nastaví režim App Op: allow / ignore / deny / default. */
    fun setAppOp(packageName: String, op: String, mode: String): Shell.Result {
        if (!PACKAGE_REGEX.matches(packageName) || !OP_REGEX.matches(op) ||
            mode !in setOf("allow", "ignore", "deny", "default")
        ) {
            return Shell.Result(-1, "Neplatný balíček, operace nebo režim.")
        }
        return Shell.runPrivileged("appops set $packageName $op $mode")
    }
}
