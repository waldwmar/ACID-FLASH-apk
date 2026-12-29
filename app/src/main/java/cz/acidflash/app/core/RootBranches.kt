package cz.acidflash.app.core

import android.content.Context
import cz.acidflash.app.core.usb.AdbClient
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.zip.ZipFile

/**
 * Jádro větví MAGISK / TWRP / ORANGEFOX / ROOT (bez UI).
 *
 * Data pocházejí z offline katalogů sdílených s desktopem
 * (assets/catalogs/recovery_catalog.json a tool_catalog.json), online
 * katalog modulů z Magisk Modules Alt Repo. Správa modulů běží lokálně
 * přes root shell ([Shell]) a na druhém telefonu přes [AdbClient]
 * (su na vzdáleném zařízení). Změny modulů se projeví po restartu.
 */
object RootBranches {

    data class Branch(
        val id: String,
        val title: String,
        val description: String,
        val officialUrl: String,
        val downloadUrl: String,
    )

    data class CatalogItem(val name: String, val description: String, val url: String)

    data class Guide(val title: String, val body: String)

    data class ModuleInfo(
        val id: String,
        val name: String,
        val version: String,
        val enabled: Boolean,
        val removePending: Boolean,
    )

    const val ALT_REPO_INDEX =
        "https://magisk-modules-alt-repo.github.io/json-v2/json/modules.json"
    const val LSPOSED_INDEX = "https://modules.lsposed.org/module.json"

    private const val MODULES_DIR = "/data/adb/modules"
    private const val MAX_DOWNLOAD_BYTES = 512L * 1024 * 1024
    private val MODULE_ID_REGEX = Regex("^[A-Za-z0-9][A-Za-z0-9._-]*$")
    private val CODENAME_REGEX = Regex("^[a-z0-9][a-z0-9_+.-]*$")

    /** Hosty, ze kterých smí [downloadModule] stahovat (oficiální/známé). */
    private val ALLOWED_HOSTS = setOf(
        "github.com", "objects.githubusercontent.com",
        "release-assets.githubusercontent.com", "raw.githubusercontent.com",
        "magisk-modules-alt-repo.github.io", "modules.lsposed.org",
        "twrp.me", "dl.twrp.me", "eu.dl.twrp.me",
        "orangefox.download", "orangefox.tech", "wiki.orangefox.tech",
        "kernelsu.org", "apatch.dev", "shizuku.rikka.app",
        "sourceforge.net", "downloads.sourceforge.net",
    )

    fun branches(): List<Branch> = listOf(
        Branch(
            id = "magisk",
            title = "Magisk",
            description = "Systemless root, moduly, Zygisk a DenyList. " +
                "Instaluje se patchováním boot/init_boot obrazu.",
            officialUrl = "https://github.com/topjohnwu/Magisk",
            downloadUrl = "https://github.com/topjohnwu/Magisk/releases",
        ),
        Branch(
            id = "twrp",
            title = "TWRP",
            description = "Team Win Recovery Project – dotykové custom recovery " +
                "pro zálohy, instalaci ZIPů a opravy systému.",
            officialUrl = "https://twrp.me/",
            downloadUrl = "https://twrp.me/Devices/",
        ),
        Branch(
            id = "orangefox",
            title = "OrangeFox",
            description = "Custom recovery postavené na TWRP s vlastním rozhraním, " +
                "správcem souborů a nástroji pro MIUI/custom ROM.",
            officialUrl = "https://orangefox.tech/",
            downloadUrl = "https://orangefox.download/",
        ),
        Branch(
            id = "root",
            title = "Root (KernelSU / APatch / LSPosed / Shizuku)",
            description = "Alternativní root správci KernelSU a APatch, Xposed " +
                "framework LSPosed přes Zygisk a Shizuku pro systémové API bez rootu.",
            officialUrl = "https://kernelsu.org/",
            downloadUrl = "https://github.com/tiann/KernelSU/releases",
        ),
    )

    // ------------------------------------------------------------------ //
    // Offline katalogy z assets
    // ------------------------------------------------------------------ //

    /** Nástroje větve ROOT v tool_catalog.json. */
    private val ROOT_TOOLS = listOf("kernelsu", "apatch", "lsposed", "shizuku")

    private fun toolItems(tool: JSONObject, prefix: String): List<CatalogItem> {
        val items = mutableListOf<CatalogItem>()
        fun addArray(key: String, label: (JSONObject) -> String) {
            val arr: JSONArray = tool.optJSONArray(key) ?: return
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = label(o)
                if (name.isBlank()) continue
                items += CatalogItem(
                    name = if (prefix.isEmpty()) name else "$prefix – $name",
                    description = o.optString("description", o.optString("note")),
                    url = o.optString("url", tool.optString("official")),
                )
            }
        }
        // Verze ke stažení + položky katalogu + doplňky + repozitáře modulů.
        addArray("versions") { it.optString("version") }
        addArray("items") { it.optString("name") }
        addArray("addons") { it.optString("name") }
        addArray("module_repos") { it.optString("name") }
        addArray("settings") { "Nastavení: " + it.optString("name") }
        return items
    }

    /**
     * Položky katalogu větve (verze + items/addons/module_repos/settings
     * z offline JSON). Větev root spojuje KernelSU+APatch+LSPosed+Shizuku.
     * Neznámá větev vrací prázdný seznam.
     */
    fun catalogItems(context: Context, branchId: String): List<CatalogItem> =
        runCatching {
            when (branchId) {
                "magisk", "twrp", "orangefox" -> {
                    val tools = Catalogs.json(context, "recovery_catalog.json")
                        .optJSONObject("tools") ?: return@runCatching emptyList()
                    val tool = tools.optJSONObject(branchId)
                        ?: return@runCatching emptyList()
                    toolItems(tool, prefix = "")
                }
                "root" -> {
                    val tools = Catalogs.json(context, "tool_catalog.json")
                        .optJSONObject("tools") ?: return@runCatching emptyList()
                    ROOT_TOOLS.flatMap { id ->
                        val tool = tools.optJSONObject(id) ?: return@flatMap emptyList()
                        toolItems(tool, prefix = tool.optString("name", id))
                    }
                }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())

    private fun jsonGuides(context: Context, file: String, key: String): List<Guide> {
        val arr = Catalogs.json(context, file)
            .optJSONObject("guides")?.optJSONArray(key) ?: return emptyList()
        return List(arr.length()) { i ->
            val o = arr.optJSONObject(i) ?: JSONObject()
            Guide(o.optString("title"), o.optString("body"))
        }.filter { it.title.isNotBlank() }
    }

    /** Návody z offline JSON + vlastní české návody automatizace/bezpečnosti. */
    fun guides(context: Context, branchId: String): List<Guide> {
        val fromJson = runCatching {
            when (branchId) {
                "magisk", "twrp", "orangefox" ->
                    jsonGuides(context, "recovery_catalog.json", branchId)
                "root" -> ROOT_TOOLS.flatMap { id ->
                    val title = id.replaceFirstChar { it.uppercase() }
                    jsonGuides(context, "tool_catalog.json", id)
                        .map { it.copy(title = "[$title] ${it.title}") }
                }
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
        return fromJson + ownGuides(branchId)
    }

    private fun ownGuides(branchId: String): List<Guide> = when (branchId) {
        "magisk" -> listOf(
            Guide(
                "Automatizace modulů v ACID FLASH",
                "Moduly lze spravovat i bez otevírání Magisku: seznam, zapnutí/" +
                    "vypnutí a odebrání běží přes root shell (soubory disable/remove " +
                    "v /data/adb/modules/<id>), instalace ZIPu přes magisk " +
                    "--install-module. Totéž umí ACID FLASH na druhém telefonu přes " +
                    "ADB. Před hromadnými změnami použij skript „Záloha modulů“ " +
                    "z automatizačních skriptů a po změnách telefon restartuj – " +
                    "bez restartu se zapnutí/vypnutí ani odebrání neprojeví.",
            ),
            Guide(
                "Bezpečnost modulů",
                "Modul běží s rootem a může telefon znefunkčnit. Instaluj jen " +
                    "z oficiálních vydání autora nebo Alt Repo, před instalací " +
                    "zkontroluj module.prop a skripty v ZIPu (post-fs-data.sh, " +
                    "service.sh) a měj zálohu stock boot/init_boot obrazu. Při " +
                    "bootloopu pomůže safe mode, odebrání modulu z recovery nebo " +
                    "skript „Vypnutí všech modulů“. Skrývací moduly (Shamiko apod.) " +
                    "nejsou zárukou pro bankovní aplikace a Play Integrity.",
            ),
        )
        "twrp", "orangefox" -> listOf(
            Guide(
                "Automatizační plán instalace",
                "ACID FLASH umí sestavit plán pro konkrétní codename " +
                    "(recoveryPlan): stažení jen buildu pro dané zařízení, ověření " +
                    "SHA-256, nejdřív dočasný boot přes fastboot, teprve pak trvalý " +
                    "flash. Na A/B zařízeních bez samostatného recovery oddílu se " +
                    "recovery instaluje přes boot obraz a instalační ZIP – nikdy " +
                    "neflashuj recovery.img do boot naslepo.",
            ),
            Guide(
                "Bezpečnost a zálohy před flashem",
                "Před zásahem zálohuj boot, vendor_boot, vbmeta a případně " +
                    "recovery z přesného firmwaru telefonu a měj stažený stock " +
                    "firmware pro obnovu. Šifrování /data (FBEv1/FBEv2) musí build " +
                    "recovery umět, jinak neuvidí interní úložiště – data neformátuj, " +
                    "dokud nemáš zálohu mimo telefon. Vypínání verity/verification " +
                    "ve vbmeta snižuje zabezpečení a může rozbít OTA aktualizace.",
            ),
        )
        "root" -> listOf(
            Guide(
                "Automatizace KernelSU/APatch modulů",
                "Moduly mají stejný formát jako Magisk a leží v /data/adb/modules, " +
                    "takže seznam, zapnutí/vypnutí i odebrání fungují stejně. " +
                    "Instalace ZIPu běží přes ksud module install (KernelSU) nebo " +
                    "apd module install (APatch). ACID FLASH správce pozná podle " +
                    "/data/adb/ksu, resp. /data/adb/ap, a zvolí správný příkaz " +
                    "lokálně i přes ADB na druhém telefonu.",
            ),
            Guide(
                "Bezpečnost: SuperKey, Zygisk a LSPosed",
                "U APatch si bezpečně ulož SuperKey – bez něj se do správy " +
                    "nedostaneš. LSPosed vyžaduje Zygisk: u Magisku vestavěný, " +
                    "u KernelSU/APatch modul Zygisk Next (oba Zygisky najednou " +
                    "nezapínej). LSPosed modulům nastavuj scope jen na aplikace, " +
                    "které opravdu potřebují; modul s rootem i Xposed hookingem " +
                    "je nejrizikovější kombinace. Shizuku root nenahrazuje, dává " +
                    "jen shell oprávnění přes ADB/wireless debugging.",
            ),
        )
        else -> emptyList()
    }

    // ------------------------------------------------------------------ //
    // Katalog modulů: offline známé + online Alt Repo
    // ------------------------------------------------------------------ //

    /** Offline seznam známých modulů (jen katalog, nic se nepřibaluje). */
    fun bundledModules(): List<CatalogItem> = listOf(
        CatalogItem(
            "Zygisk Next",
            "Samostatná implementace Zygisk pro Magisk/KernelSU/APatch; " +
                "závislost pro LSPosed mimo vestavěný Zygisk Magisku.",
            "https://github.com/Dr-TSNG/ZygiskNext/releases",
        ),
        CatalogItem(
            "LSPosed",
            "Xposed framework přes Zygisk; vyžaduje Zygisk nebo Zygisk Next.",
            "https://github.com/LSPosed/LSPosed/releases",
        ),
        CatalogItem(
            "Shamiko",
            "VAROVÁNÍ: skrývací Zygisk modul – stahuj jen oficiální vydání " +
                "autora, falešné kopie bývají škodlivé. Není zárukou pro " +
                "bankovní aplikace ani Play Integrity.",
            "https://github.com/LSPosed/LSPosed.github.io/releases",
        ),
        CatalogItem(
            "BusyBox (vestavěný v Magisku)",
            "Symlinky na busybox z Magisku; lehká alternativa plného BusyBox modulu.",
            "https://github.com/Magisk-Modules-Alt-Repo/BuiltIn-BusyBox/releases",
        ),
        CatalogItem(
            "Systemless Hosts",
            "Vestavěný modul Magisku (Nastavení → Systemless hosts) pro " +
                "blokování reklam přes /etc/hosts bez zásahu do systému.",
            "https://github.com/topjohnwu/Magisk/releases",
        ),
        CatalogItem(
            "Universal SafetyNet Fix",
            "NEDOPORUČENO, jen katalog: starší modul pro SafetyNet, funkčnost " +
                "se mění podle Googlu a může rozbít atestaci.",
            "https://github.com/kdrag0n/safetynet-fix/releases",
        ),
        CatalogItem(
            "Play Integrity Fix",
            "NEDOPORUČENO, jen katalog: modul pro Play Integrity; funkčnost " +
                "není zaručená a sleduj jen oficiální vydání autora.",
            "https://github.com/chiteroman/PlayIntegrityFix/releases",
        ),
        CatalogItem(
            "Advanced Charging Controller (ACC)",
            "Řízení nabíjení baterie (limity, teplota) přes root; ověř podporu " +
                "svého zařízení a čti dokumentaci autora.",
            "https://github.com/VR-25/acc/releases",
        ),
        CatalogItem(
            "Dolby Atmos moduly",
            "Zvukové mody Dolby – jen katalog Alt Repo; kompatibilita závisí " +
                "na zařízení a ROM, hrozí bootloop, zálohuj před instalací.",
            "https://magisk-modules-alt-repo.github.io/",
        ),
        CatalogItem(
            "ViPER4Android moduly",
            "Zvukové efekty ViPER – jen katalog Alt Repo; vyžadují úpravu " +
                "audio policy a nemusí fungovat na novějším Androidu.",
            "https://magisk-modules-alt-repo.github.io/",
        ),
        CatalogItem(
            "Font manager moduly",
            "Systemless výměna písem – hledej v Alt Repo; špatné písmo může " +
                "rozbít vykreslování, měj cestu k odebrání modulu.",
            "https://magisk-modules-alt-repo.github.io/",
        ),
        CatalogItem(
            "Debloater moduly",
            "Odebírání systémových aplikací systemless cestou – hledej " +
                "v Alt Repo; v ACID FLASH je i vlastní Debloater s katalogem UAD.",
            "https://magisk-modules-alt-repo.github.io/",
        ),
        CatalogItem(
            "Magisk Bootloop Protector",
            "Hlídá start a při bootloopu vypne moduly – pojistka před " +
                "špatným modulem; hledej aktuální vydání v Alt Repo.",
            "https://magisk-modules-alt-repo.github.io/",
        ),
        CatalogItem(
            "MMRL (správce modulů a repozitářů)",
            "Aplikace pro procházení Alt Repo a instalaci modulů přímo " +
                "v telefonu (Magisk/KernelSU/APatch).",
            "https://github.com/DerGoogler/MMRL/releases",
        ),
        CatalogItem(
            "Katalog modulů Alt Repo (online)",
            "Komunitní katalog modulů; ACID FLASH ho umí stáhnout a procházet.",
            ALT_REPO_INDEX,
        ),
        CatalogItem(
            "Katalog modulů LSPosed (online)",
            "Index LSPosed modulů; instalace probíhá jako APK modul do LSPosed.",
            LSPOSED_INDEX,
        ),
    )

    /**
     * Stáhne online katalog modulů z Alt Repo a vrátí nejvýš [limit] položek.
     * Chyby vyhazuje jako [IllegalStateException] s českou hláškou.
     */
    fun fetchOnlineModules(limit: Int = 300): List<CatalogItem> {
        val text = try {
            val conn = URL(ALT_REPO_INDEX).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "ACID-FLASH-APK")
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException(
                    "Katalog modulů Alt Repo odpověděl HTTP $code. Zkus to později."
                )
            }
            conn.inputStream.bufferedReader().readText()
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "Katalog modulů se nepodařilo stáhnout (${e.message}). " +
                    "Zkontroluj připojení k internetu."
            )
        }
        return parseOnlineModules(text, limit)
    }

    /**
     * Čisté parsování Alt Repo JSON (testovatelné bez Androidu):
     * { "modules": [ {id,name,version,author,description,
     *                  versions:[{version,versionCode,zipUrl}]} ] }.
     * URL položky je zipUrl verze odpovídající poli version, jinak verze
     * s nejvyšším versionCode.
     */
    fun parseOnlineModules(json: String, limit: Int = 300): List<CatalogItem> {
        val root = MiniJson.parse(json) as? Map<*, *>
            ?: throw IllegalArgumentException(
                "Neplatný katalog modulů: kořen JSON není objekt."
            )
        val modules = root["modules"] as? List<*>
            ?: throw IllegalArgumentException(
                "Neplatný katalog modulů: chybí seznam „modules“."
            )
        val result = mutableListOf<CatalogItem>()
        for (entry in modules) {
            if (result.size >= limit) break
            val module = entry as? Map<*, *> ?: continue
            val name = (module["name"] as? String)?.takeIf { it.isNotBlank() }
                ?: (module["id"] as? String)?.takeIf { it.isNotBlank() }
                ?: continue
            val version = module["version"] as? String ?: ""
            val versions = (module["versions"] as? List<*>)
                ?.filterIsInstance<Map<*, *>>().orEmpty()
            val chosen = versions.firstOrNull { it["version"] == version }
                ?: versions.maxByOrNull {
                    (it["versionCode"] as? Number)?.toLong() ?: Long.MIN_VALUE
                }
            val zipUrl = (chosen?.get("zipUrl") as? String)?.takeIf { it.isNotBlank() }
                ?: continue
            val author = module["author"] as? String ?: ""
            val description = module["description"] as? String ?: ""
            val meta = listOf(
                if (version.isNotBlank()) "Verze $version" else "",
                if (author.isNotBlank()) "autor $author" else "",
            ).filter { it.isNotEmpty() }.joinToString(", ")
            result += CatalogItem(
                name = name,
                description = listOf(meta, description)
                    .filter { it.isNotBlank() }.joinToString(" – "),
                url = zipUrl,
            )
        }
        return result
    }

    // ------------------------------------------------------------------ //
    // Nainstalované moduly
    // ------------------------------------------------------------------ //

    fun isValidModuleId(id: String): Boolean =
        id.length in 1..128 && MODULE_ID_REGEX.matches(id) && ".." !in id

    private fun requireValidId(id: String) {
        if (!isValidModuleId(id)) {
            throw IllegalArgumentException(
                "Neplatné ID modulu „$id“. Povolená jsou písmena, číslice, " +
                    "tečka, pomlčka a podtržítko, bez „..“ a lomítek."
            )
        }
    }

    /** Parsování module.prop (id/name/version), čistá logika pro testy. */
    fun parseModuleProp(
        text: String,
        enabled: Boolean = true,
        removePending: Boolean = false,
    ): ModuleInfo {
        val props = mutableMapOf<String, String>()
        text.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val eq = line.indexOf('=')
            if (eq > 0) props[line.substring(0, eq).trim()] =
                line.substring(eq + 1).trim()
        }
        val id = props["id"].orEmpty()
        return ModuleInfo(
            id = id,
            name = props["name"]?.takeIf { it.isNotBlank() } ?: id,
            version = props["version"].orEmpty(),
            enabled = enabled,
            removePending = removePending,
        )
    }

    // Skript bez uvozovek, aby šel bezpečně obalit do su -c "..." přes ADB.
    private val LIST_MODULES_SCRIPT =
        "for d in $MODULES_DIR/*; do [ -d \$d ] || continue; " +
            "echo ===DIR:\${d##*/}; cat \$d/module.prop 2>/dev/null; " +
            "[ -f \$d/disable ] && echo __DISABLED__; " +
            "[ -f \$d/remove ] && echo __REMOVE__; echo ===END===; done"

    private fun parseModuleList(output: String): List<ModuleInfo> {
        val result = mutableListOf<ModuleInfo>()
        var dirId: String? = null
        var prop = StringBuilder()
        var disabled = false
        var remove = false
        fun flush() {
            val id = dirId ?: return
            val info = parseModuleProp(prop.toString(), !disabled, remove)
            result += if (info.id.isBlank()) info.copy(id = id, name = id) else info
            dirId = null; prop = StringBuilder(); disabled = false; remove = false
        }
        output.lineSequence().forEach { raw ->
            val line = raw.trim()
            when {
                line.startsWith("===DIR:") -> {
                    flush(); dirId = line.removePrefix("===DIR:").trim()
                }
                line == "===END===" -> flush()
                line == "__DISABLED__" -> disabled = true
                line == "__REMOVE__" -> remove = true
                dirId != null -> prop.appendLine(raw)
            }
        }
        flush()
        return result.sortedBy { it.name.lowercase() }
    }

    /** Moduly na tomto telefonu (vyžaduje root; bez rootu prázdný seznam). */
    fun listLocalModules(): List<ModuleInfo> {
        val result = Shell.run(LIST_MODULES_SCRIPT, root = true)
        return if (result.code == 0) parseModuleList(result.output) else emptyList()
    }

    /** Moduly na druhém telefonu přes ADB (su na vzdáleném zařízení). */
    fun listRemoteModules(client: AdbClient): List<ModuleInfo> =
        parseModuleList(client.shell(remoteSu(LIST_MODULES_SCRIPT)))

    /** Obalí skript do su -c "..." pro ADB shell (escapuje $ pro vnější shell). */
    private fun remoteSu(script: String): String =
        "su -c \"" + script.replace("$", "\\$").replace("\"", "\\\"") + "\""

    private fun shellQuote(path: String): String =
        "'" + path.replace("'", "'\\''") + "'"

    /** Detekce správce bez vyvolání su promptu (jako BootAnimation). */
    private fun detectLocalManager(): String {
        val paths = Shell.run(
            "ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap 2>/dev/null; " +
                "command -v magisk ksud apd su 2>/dev/null",
        ).output
        return managerFromPaths(paths)
    }

    private fun managerFromPaths(paths: String): String = when {
        "/data/adb/magisk" in paths ||
            paths.lineSequence().any { it.trim().endsWith("/magisk") } -> "Magisk"
        "/data/adb/ksu" in paths ||
            paths.lineSequence().any { it.trim().endsWith("/ksud") } -> "KernelSU"
        "/data/adb/ap" in paths ||
            paths.lineSequence().any { it.trim().endsWith("/apd") } -> "APatch"
        paths.lineSequence().any { it.trim().endsWith("/su") } -> "Root (neznámý správce)"
        else -> "Bez rootu"
    }

    private fun installCommand(manager: String, modulePath: String): String {
        val q = shellQuote(modulePath)
        return when (manager) {
            "Magisk" -> "magisk --install-module $q"
            "KernelSU" -> "/data/adb/ksu/bin/ksud module install $q"
            "APatch" -> "/data/adb/ap/bin/apd module install $q"
            else ->
                "if command -v magisk >/dev/null; then magisk --install-module $q; " +
                    "elif [ -x /data/adb/ksu/bin/ksud ]; then " +
                    "/data/adb/ksu/bin/ksud module install $q; " +
                    "elif [ -x /data/adb/ap/bin/apd ]; then " +
                    "/data/adb/ap/bin/apd module install $q; " +
                    "else echo 'Nenalezen Magisk/KernelSU/APatch.'; exit 1; fi"
        }
    }

    private fun validateModuleZip(zip: File) {
        if (!zip.isFile) {
            throw IllegalArgumentException("Soubor modulu ${zip.name} neexistuje.")
        }
        if (!zip.name.endsWith(".zip", ignoreCase = true)) {
            throw IllegalArgumentException(
                "Modul musí být ZIP soubor (dostal jsem ${zip.name})."
            )
        }
        val hasProp = runCatching {
            ZipFile(zip).use { z -> z.getEntry("module.prop") != null }
        }.getOrDefault(false)
        if (!hasProp) {
            throw IllegalArgumentException(
                "${zip.name} není modul Magisk/KernelSU/APatch " +
                    "(chybí module.prop v kořenu ZIPu)."
            )
        }
    }

    /** Instalace modulu na tomto telefonu podle správce (Shell root). */
    fun installModuleLocal(zip: File): String {
        validateModuleZip(zip)
        val manager = detectLocalManager()
        if (manager == "Bez rootu") {
            throw IllegalStateException(
                "Bez rootu modul nainstalovat nelze. Nainstaluj Magisk, " +
                    "KernelSU nebo APatch a zkus to znovu."
            )
        }
        val result = Shell.run(installCommand(manager, zip.absolutePath), root = true)
        if (result.code != 0) {
            throw IllegalStateException(
                "Instalace modulu přes $manager selhala:\n${result.output}"
            )
        }
        return (result.output.ifBlank { "Modul ${zip.name} nainstalován přes $manager." }) +
            "\nRestartuj telefon, aby se modul aktivoval."
    }

    /** Instalace modulu na druhém telefonu: push do /data/local/tmp + su instalace. */
    fun installModuleRemote(client: AdbClient, zip: File): String {
        validateModuleZip(zip)
        val safeName = zip.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val remotePath = "/data/local/tmp/acid-module-$safeName"
        client.pushFile(zip, remotePath)
        try {
            val manager = managerFromPaths(
                runCatching {
                    client.shell(
                        "ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap " +
                            "2>/dev/null; command -v magisk ksud apd su 2>/dev/null"
                    )
                }.getOrDefault("")
            )
            val output = client.shell(remoteSu(installCommand(manager, remotePath)))
            if ("Nenalezen Magisk" in output) {
                throw IllegalStateException(
                    "Na druhém telefonu není Magisk, KernelSU ani APatch."
                )
            }
            return output.ifBlank { "Modul ${zip.name} nainstalován přes $manager." } +
                "\nRestartuj druhý telefon, aby se modul aktivoval."
        } finally {
            runCatching { client.shell("rm -f ${shellQuote(remotePath)}") }
        }
    }

    private fun moduleFlagCommand(id: String, flag: String, create: Boolean): String {
        val dir = "$MODULES_DIR/$id"
        val action = if (create) "touch $dir/$flag" else "rm -f $dir/$flag"
        return "[ -d $dir ] || { echo 'Modul $id neexistuje.'; exit 1; }; " +
            "$action && echo OK"
    }

    private fun runLocalFlag(id: String, flag: String, create: Boolean, done: String): String {
        requireValidId(id)
        val result = Shell.run(moduleFlagCommand(id, flag, create), root = true)
        if (result.code != 0 || "OK" !in result.output) {
            throw IllegalStateException(
                "Akci pro modul $id se nepodařilo provést: ${result.output}"
            )
        }
        return done
    }

    private fun runRemoteFlag(
        client: AdbClient,
        id: String,
        flag: String,
        create: Boolean,
        done: String,
    ): String {
        requireValidId(id)
        val output = client.shell(remoteSu(moduleFlagCommand(id, flag, create)))
        if ("OK" !in output) {
            throw IllegalStateException(
                "Akci pro modul $id na druhém telefonu se nepodařilo provést: $output"
            )
        }
        return done
    }

    fun setModuleEnabledLocal(id: String, enabled: Boolean): String = runLocalFlag(
        id, "disable", create = !enabled,
        done = if (enabled) {
            "Modul $id bude po restartu zapnutý."
        } else {
            "Modul $id bude po restartu vypnutý."
        },
    )

    fun setModuleEnabledRemote(client: AdbClient, id: String, enabled: Boolean): String =
        runRemoteFlag(
            client, id, "disable", create = !enabled,
            done = if (enabled) {
                "Modul $id bude po restartu druhého telefonu zapnutý."
            } else {
                "Modul $id bude po restartu druhého telefonu vypnutý."
            },
        )

    fun removeModuleLocal(id: String): String = runLocalFlag(
        id, "remove", create = true,
        done = "Modul $id bude po restartu odebrán.",
    )

    fun removeModuleRemote(client: AdbClient, id: String): String = runRemoteFlag(
        client, id, "remove", create = true,
        done = "Modul $id bude po restartu druhého telefonu odebrán.",
    )

    // ------------------------------------------------------------------ //
    // Stažení modulu
    // ------------------------------------------------------------------ //

    private fun isAllowedHost(host: String): Boolean {
        val h = host.lowercase()
        return h in ALLOWED_HOSTS || h.endsWith(".github.io") ||
            h.endsWith(".githubusercontent.com")
    }

    /**
     * Stáhne modul z katalogu do [outDir]. Jen HTTPS a známé/oficiální hosty
     * (vč. přesměrování), název souboru se sanitizuje proti path traversal.
     */
    fun downloadModule(item: CatalogItem, outDir: File): File {
        var url = URL(item.url)
        if (url.protocol != "https") {
            throw IllegalArgumentException(
                "Modul lze stáhnout jen přes HTTPS (odkaz: ${item.url})."
            )
        }
        if (!isAllowedHost(url.host)) {
            throw IllegalArgumentException(
                "Host ${url.host} není mezi známými oficiálními zdroji modulů, " +
                    "stažení se odmítá."
            )
        }
        if (url.path.endsWith("/releases") || url.path.endsWith("/releases/")) {
            throw IllegalArgumentException(
                "Odkaz vede na stránku vydání, ne na přímý soubor modulu. " +
                    "Vyber konkrétní ZIP z vydání autora."
            )
        }
        outDir.mkdirs()
        var redirects = 0
        while (true) {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "ACID-FLASH-APK")
            val code = conn.responseCode
            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                    ?: throw IllegalStateException("Server přesměroval bez cíle (HTTP $code).")
                if (++redirects > 5) {
                    throw IllegalStateException("Příliš mnoho přesměrování při stahování.")
                }
                val next = URL(url, location)
                if (next.protocol != "https" || !isAllowedHost(next.host)) {
                    throw IllegalStateException(
                        "Přesměrování na nepovolený zdroj ${next.host} se odmítá."
                    )
                }
                url = next
                continue
            }
            if (code !in 200..299) {
                throw IllegalStateException(
                    "Stažení modulu selhalo: server odpověděl HTTP $code."
                )
            }
            if (conn.contentLengthLong > MAX_DOWNLOAD_BYTES) {
                throw IllegalStateException("Soubor modulu je příliš velký.")
            }
            val rawName = URLDecoder.decode(
                url.path.substringAfterLast('/'), "UTF-8"
            )
            var safeName = rawName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                .trim('.', '_')
            if (safeName.isBlank()) {
                safeName = item.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            }
            if (!safeName.contains('.')) safeName += ".zip"
            val target = File(outDir, safeName)
            try {
                conn.inputStream.use { input ->
                    target.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            total += read
                            if (total > MAX_DOWNLOAD_BYTES) {
                                throw IllegalStateException(
                                    "Soubor modulu je příliš velký."
                                )
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
            } catch (e: Exception) {
                target.delete()
                throw e
            }
            if (target.length() == 0L) {
                target.delete()
                throw IllegalStateException("Stažený soubor modulu je prázdný.")
            }
            return target
        }
    }

    // ------------------------------------------------------------------ //
    // Plány a stav
    // ------------------------------------------------------------------ //

    /**
     * Český automatizační plán pro větev a codename zařízení.
     * Prázdný codename nechá v plánu zástupný text s varováním.
     */
    fun recoveryPlan(branchId: String, codename: String): String {
        val code = codename.trim().lowercase()
        if (code.isNotEmpty() && !CODENAME_REGEX.matches(code)) {
            throw IllegalArgumentException(
                "Neplatný codename „$codename“. Codename obsahuje jen malá " +
                    "písmena, číslice, podtržítko, pomlčku a plus."
            )
        }
        val device = code.ifEmpty { "<codename>" }
        val missing = if (code.isEmpty()) {
            "\nVAROVÁNÍ: codename není vyplněný – nejdřív ho zjisti " +
                "(getprop ro.product.device), bez něj nestahuj nic.\n"
        } else {
            ""
        }
        val common = """
            Záloha před zásahem: data mimo telefon + stock boot, vendor_boot,
            vbmeta (a recovery, pokud existuje) z přesného firmwaru zařízení.
            Ověření: stáhni jen build pro codename $device, zkontroluj SHA-256
            součet od vydavatele a poznámky maintainera (verze Androidu/ROM).
            A/B zařízení: obvykle nemají samostatný recovery oddíl – recovery
            žije v boot/vendor_boot, instalace probíhá dočasným bootem a
            instalačním ZIPem, ne flashem recovery.img naslepo.
            vbmeta: vypínání verity/verification (--disable-verity
            --disable-verification) snižuje zabezpečení, může rozbít OTA a
            atestaci; dělej jen když to návod pro zařízení výslovně vyžaduje.
            Šifrování: recovery musí umět dešifrovat /data dané ROM (FBEv1/FBEv2),
            jinak neuvidí interní úložiště – data neformátuj bez zálohy.
            Měj po ruce stock firmware a cestu do fastbootu pro obnovu.
        """.trimIndent()
        return when (branchId) {
            "twrp" -> """
                Plán TWRP pro $device
                $missing
                1. Stažení: https://twrp.me/Devices/ → najdi $device, přímé
                   soubory bývají na https://dl.twrp.me/$device/ (zrcadlo
                   https://eu.dl.twrp.me/$device/). Ber jen oficiální build
                   pro přesný codename, ne pro podobný model.
                2. Ověření SHA-256 podle souboru .sha256 u buildu.
                3. Dočasný boot (bezpečnější první krok):
                   fastboot boot twrp-$device.img
                   Ověř dotyk, dešifrování /data a zálohu oddílů.
                4. Trvalá instalace: na zařízení s recovery oddílem
                   fastboot flash recovery twrp-$device.img a hned restart
                   do recovery. Na A/B zařízení flashni instalační ZIP
                   TWRP z dočasně nabootovaného recovery.
                5. Po instalaci zálohuj boot/recovery a teprve pak instaluj
                   Magisk nebo ROM. OTA aktualizace recovery obvykle přepíše.
                $common
            """.trimIndent()
            "orangefox" -> """
                Plán OrangeFox pro $device
                $missing
                1. Stažení: https://orangefox.download/device/$device
                   (přehled https://orangefox.download/). Čti poznámky
                   maintainera – ROM, šifrování FBEv1/FBEv2, požadavky na
                   firmware. Ber jen ZIP pro přesný codename $device.
                2. Ověření SHA-256 a rozbalení recovery.img ze ZIPu.
                3. Dočasný boot, pokud to zařízení dovolí:
                   fastboot boot recovery.img
                   Ověř dešifrování /data a zálohu.
                4. Trvalá instalace: fastboot flash recovery recovery.img
                   (na A/B recovery_ab podle návodu maintainera), restart
                   přímo do OrangeFox a flash celého ZIPu – dokončí
                   instalaci a doplňky.
                5. Zálohuj boot/recovery/data a nastavení OrangeFox.
                $common
            """.trimIndent()
            "magisk" -> """
                Plán Magisk pro $device
                $missing
                1. Stažení: Magisk APK jen z oficiálních vydání
                   https://github.com/topjohnwu/Magisk/releases
                2. Připrav stock boot.img, resp. init_boot.img (novější
                   zařízení) z přesného firmwaru pro $device – špatný image
                   znamená bootloop.
                3. V Magisku: Install → Select and Patch a File → vyber
                   stock image. Patchnutý magisk_patched*.img přenes do PC.
                4. Dočasné ověření, pokud to zařízení dovolí:
                   fastboot boot magisk_patched.img
                   Trvalý flash: fastboot flash boot magisk_patched.img
                   (resp. init_boot podle zařízení).
                5. Restart, otevři Magisk a dokonči dodatečné nastavení.
                   Před moduly zálohuj stock image; moduly instaluj jen
                   z oficiálních zdrojů. Na A/B při OTA použij instalaci
                   do neaktivního slotu podle návodu Magisku.
                $common
            """.trimIndent()
            "root" -> """
                Plán ROOT (KernelSU / APatch / LSPosed / Shizuku) pro $device
                $missing
                1. KernelSU: správce a LKM balíčky podle KMI z
                   https://github.com/tiann/KernelSU/releases, návod
                   https://kernelsu.org/guide/installation.html
                   GKI zařízení patchují boot image, ostatní potřebují
                   kernel pro přesný codename $device.
                2. APatch: správce z https://github.com/bmax121/APatch/releases,
                   patch boot image v telefonu, bezpečně ulož SuperKey.
                3. LSPosed: modul z https://github.com/LSPosed/LSPosed/releases,
                   vyžaduje Zygisk (Magisk) nebo Zygisk Next
                   (KernelSU/APatch); katalog modulů $LSPOSED_INDEX
                4. Shizuku: APK z https://github.com/RikkaApps/Shizuku/releases,
                   spuštění přes ADB/wireless debugging, root nevyžaduje.
                5. Moduly mají formát Magisku (/data/adb/modules), instalace
                   přes ksud/apd; před změnami zálohuj moduly i boot image.
                $common
            """.trimIndent()
            else -> throw IllegalArgumentException(
                "Neznámá větev „$branchId“. Platné: magisk, twrp, orangefox, root."
            )
        }
    }

    /** Stav rootu na tomto telefonu (český souhrn). */
    fun rootStatusLocal(): String {
        val manager = detectLocalManager()
        if (manager == "Bez rootu") {
            return "Root: nenalezen. Nainstaluj Magisk, KernelSU nebo APatch, " +
                "případně použij Shizuku pro shell oprávnění bez rootu."
        }
        val detail = Shell.run(
            "id; magisk -v 2>/dev/null; /data/adb/ksu/bin/ksud --version 2>/dev/null; " +
                "/data/adb/ap/bin/apd --version 2>/dev/null; " +
                "ls $MODULES_DIR 2>/dev/null | wc -l",
            root = true,
        ).output
        val modules = runCatching { listLocalModules() }.getOrDefault(emptyList())
        return buildString {
            appendLine("Root správce: $manager")
            if (detail.isNotBlank()) appendLine(detail)
            append("Modulů: ${modules.size}")
            if (modules.isNotEmpty()) {
                append(" (" + modules.joinToString(", ") {
                    it.id + if (it.enabled) "" else " [vypnutý]"
                } + ")")
            }
        }
    }

    /** Stav rootu na druhém telefonu přes ADB (český souhrn). */
    fun rootStatusRemote(client: AdbClient): String {
        val paths = runCatching {
            client.shell(
                "ls -d /data/adb/magisk /data/adb/ksu /data/adb/ap 2>/dev/null; " +
                    "command -v magisk ksud apd su 2>/dev/null; " +
                    "getprop ro.product.device; getprop ro.build.version.release"
            )
        }.getOrDefault("")
        val manager = managerFromPaths(paths)
        if (manager == "Bez rootu") {
            return "Root na druhém telefonu: nenalezen.\n$paths".trim()
        }
        val detail = runCatching {
            client.shell(
                remoteSu(
                    "id; magisk -v 2>/dev/null; " +
                        "/data/adb/ksu/bin/ksud --version 2>/dev/null; " +
                        "/data/adb/ap/bin/apd --version 2>/dev/null"
                )
            )
        }.getOrDefault("")
        val modules = runCatching { listRemoteModules(client) }
            .getOrDefault(emptyList())
        return buildString {
            appendLine("Root správce na druhém telefonu: $manager")
            if (paths.isNotBlank()) appendLine(paths)
            if (detail.isNotBlank()) appendLine(detail)
            append("Modulů: ${modules.size}")
            if (modules.isNotEmpty()) {
                append(" (" + modules.joinToString(", ") {
                    it.id + if (it.enabled) "" else " [vypnutý]"
                } + ")")
            }
        }
    }

    /**
     * Automatizační skripty pro makra/Termux (název -> shell skript).
     * Skripty předpokládají root shell (su); § je zástupný znak pro $,
     * nahrazuje se při sestavení seznamu.
     */
    fun automationScripts(): List<Pair<String, String>> {
        fun script(body: String): String = body.trimIndent().replace('§', '$')
        return listOf(
            "Záloha modulů" to script(
                """
                #!/system/bin/sh
                # Záloha všech modulů (vyžaduje root shell).
                set -eu
                DEST=/sdcard/acid-backup
                mkdir -p "§DEST"
                STAMP=§(date +%Y%m%d-%H%M%S)
                tar -czf "§DEST/modules-§STAMP.tar.gz" -C /data/adb modules
                echo "Záloha modulů: §DEST/modules-§STAMP.tar.gz"
                """
            ),
            "Seznam modulů" to script(
                """
                #!/system/bin/sh
                # Seznam modulů včetně stavu (vyžaduje root shell).
                for d in /data/adb/modules/*; do
                  [ -d "§d" ] || continue
                  state=zapnutý
                  [ -f "§d/disable" ] && state=vypnutý
                  [ -f "§d/remove" ] && state="k odebrání po restartu"
                  name=§(grep '^name=' "§d/module.prop" 2>/dev/null | cut -d= -f2-)
                  version=§(grep '^version=' "§d/module.prop" 2>/dev/null | cut -d= -f2-)
                  echo "§{d##*/} | §name §version | §state"
                done
                """
            ),
            "Vypnutí všech modulů" to script(
                """
                #!/system/bin/sh
                # Nouzové vypnutí všech modulů při bootloopu (root shell).
                # Projeví se po restartu; moduly se nemažou.
                for d in /data/adb/modules/*; do
                  [ -d "§d" ] || continue
                  touch "§d/disable"
                  echo "Vypnutý: §{d##*/}"
                done
                echo "Restartuj telefon. Zapnutí zpět: rm /data/adb/modules/<id>/disable"
                """
            ),
            "Obnova modulů ze zálohy" to script(
                """
                #!/system/bin/sh
                # Obnova modulů ze zálohy vytvořené skriptem Záloha modulů.
                # POZOR: přepíše /data/adb/modules. Vyžaduje root shell.
                set -eu
                ARCHIVE="§{1:-}"
                [ -f "§ARCHIVE" ] || { echo "Použití: §0 /sdcard/acid-backup/modules-<datum>.tar.gz"; exit 1; }
                echo "Obnovit moduly z §ARCHIVE? Přepíše současné moduly. [y/N]"
                read answer
                case "§answer" in y|Y) ;; *) echo "Zrušeno."; exit 0 ;; esac
                tar -xzf "§ARCHIVE" -C /data/adb
                echo "Moduly obnoveny. Restartuj telefon."
                """
            ),
            "Odebrání problematického modulu" to script(
                """
                #!/system/bin/sh
                # Označí modul k odebrání po restartu (root shell).
                # Použití: skript <id-modulu>
                set -eu
                ID="§{1:-}"
                case "§ID" in ''|*/*|*..*) echo "Neplatné ID modulu."; exit 1 ;; esac
                [ -d "/data/adb/modules/§ID" ] || { echo "Modul §ID neexistuje."; exit 1; }
                touch "/data/adb/modules/§ID/remove"
                echo "Modul §ID bude po restartu odebrán."
                """
            ),
        )
    }
}

/**
 * Minimální čistý JSON parser (objekty/pole/řetězce/čísla/bool/null),
 * aby šlo online katalog parsovat i v JVM testech bez org.json stubu.
 */
private object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.skipWhitespace()
        if (!parser.atEnd()) parser.fail("neočekávaný text za JSON hodnotou")
        return value
    }

    private class Parser(private val text: String) {
        private var pos = 0

        fun atEnd(): Boolean = pos >= text.length

        fun fail(reason: String): Nothing = throw IllegalArgumentException(
            "Neplatný JSON katalogu modulů: $reason (pozice $pos)."
        )

        fun skipWhitespace() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            skipWhitespace()
            if (atEnd()) fail("neočekávaný konec")
            return when (text[pos]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> number()
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            if (!text.startsWith(word, pos)) fail("neplatná hodnota")
            pos += word.length
            return result
        }

        private fun obj(): Map<String, Any?> {
            val map = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWhitespace()
            if (!atEnd() && text[pos] == '}') {
                pos++; return map
            }
            while (true) {
                skipWhitespace()
                if (atEnd() || text[pos] != '"') fail("očekáván klíč objektu")
                val key = string()
                skipWhitespace()
                if (atEnd() || text[pos] != ':') fail("očekávána dvojtečka")
                pos++
                map[key] = value()
                skipWhitespace()
                if (atEnd()) fail("neuzavřený objekt")
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++; return map
                    }
                    else -> fail("očekávána čárka nebo }")
                }
            }
        }

        private fun array(): List<Any?> {
            val list = mutableListOf<Any?>()
            pos++ // [
            skipWhitespace()
            if (!atEnd() && text[pos] == ']') {
                pos++; return list
            }
            while (true) {
                list += value()
                skipWhitespace()
                if (atEnd()) fail("neuzavřené pole")
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++; return list
                    }
                    else -> fail("očekávána čárka nebo ]")
                }
            }
        }

        private fun string(): String {
            val sb = StringBuilder()
            pos++ // úvodní uvozovka
            while (true) {
                if (atEnd()) fail("neuzavřený řetězec")
                val c = text[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (atEnd()) fail("neuzavřený escape")
                        when (val e = text[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > text.length) fail("neplatný \\u escape")
                                val hex = text.substring(pos, pos + 4)
                                sb.append(
                                    hex.toIntOrNull(16)?.toChar()
                                        ?: fail("neplatný \\u escape")
                                )
                                pos += 4
                            }
                            else -> fail("neplatný escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
        }

        private fun number(): Double {
            val start = pos
            while (pos < text.length && text[pos] in "-+0123456789.eE") pos++
            if (start == pos) fail("neplatná hodnota")
            return text.substring(start, pos).toDoubleOrNull()
                ?: fail("neplatné číslo")
        }
    }
}
