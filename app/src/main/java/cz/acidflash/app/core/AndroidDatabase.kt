package cz.acidflash.app.core

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.Normalizer
import java.util.zip.GZIPInputStream

/**
 * Offline databáze Android zařízení (Balíček 3) – stejná data jako desktop
 * ACID FLASH, přibalená v assets/catalogs:
 *  - devices.json.gz   (Google Play seznam 55 193 zařízení, 812 specifikací
 *                       LineageOS, 190 iOS identifikátorů, 982 ROM záznamů)
 *  - usb_ids.json.gz   (3 430 USB výrobců, 20 587 produktů, 395 Android
 *                       USB režimů VID:PID – ADB/Fastboot/MTP…)
 *  - tac.json.gz       (277 523 TAC kódů IMEI → značka + model)
 *  - device_data.meta.json (datum snapshotu, počty, SHA-256, zdroje)
 *
 * ROM a recovery odkazy pro konkrétní zařízení se skládají z existujících
 * offline katalogů rom_sources.json a recovery_catalog.json.
 *
 * Proč vlastní malý JSON parser místo org.json: TAC soubor má po rozbalení
 * přes 10 MB a 277 tisíc záznamů; org.json by z něj udělal obří strom
 * objektů. Tady se velké soubory čtou proudově rovnou do kompaktních
 * struktur (TAC jako seřazená pole Int/Long + binární vyhledávání) a celé
 * jádro je díky tomu testovatelné i na JVM bez Androidu. Sekce (zařízení /
 * USB / TAC) se načítají líně až při prvním použití, aby záložka nespouštěla
 * parsování všeho najednou.
 *
 * Aktualizovaná data (po [updateFromGitHub]) mají přednost před přibalenými:
 * čte se z filesDir/catalogs, stejně jako u ostatních katalogů.
 */

// ---------------------------------------------------------------------- //
// Datové typy
// ---------------------------------------------------------------------- //

/** Zařízení ze seznamu Google Play (brand, marketingový název, codename, model). */
data class AndroidDevice(
    val brand: String,
    val name: String,
    val codename: String,
    val model: String,
) {
    val title: String get() = listOf(brand, name).filter { it.isNotBlank() }
        .joinToString(" ").ifBlank { codename }
}

/** Hardwarové specifikace z LineageOS wiki. */
data class DeviceSpecs(
    val vendor: String,
    val name: String,
    val codename: String,
    val type: String,
    val soc: String,
    val ram: String,
    val storage: String,
    val display: String,
    val battery: String,
    val release: String,
    val models: List<String>,
    val versions: List<String>,
    val romNote: String,
)

/** Záznam ROM databáze (odemčení bootloaderu, dostupné ROM) podle codename. */
data class RomDeviceInfo(
    val codename: String,
    val brand: String,
    val name: String,
    val soc: String,
    val released: String,
    val aliases: List<String>,
    val note: String,
)

/** Výsledek USB dotazu VID:PID. */
data class UsbInfo(
    val vid: String,
    val pid: String?,
    val vendor: String?,
    val product: String?,
    val modes: List<String>,
) {
    val idLabel: String get() = if (pid == null) vid else "$vid:$pid"
}

/** Jeden známý Android USB režim (VID:PID + režimy). */
data class UsbModeEntry(
    val vid: String,
    val pid: String,
    val vendor: String?,
    val product: String?,
    val modes: List<String>,
)

/** Výsledek TAC dotazu (prvních 8 číslic IMEI). */
data class TacInfo(val tac: String, val brand: String, val model: String)

/** Odkaz na ROM zdroj pro konkrétní codename. */
data class RomLink(
    val name: String,
    val provider: String,
    val url: String,
    val homepage: String,
    val relevance: String,
)

/** Odkaz na recovery / root nástroj pro konkrétní codename. */
data class RecoveryLink(
    val name: String,
    val description: String,
    val url: String,
    val note: String,
)

/** Kompletní profil zařízení podle codename. */
data class DeviceProfile(
    val codename: String,
    val devices: List<AndroidDevice>,
    val specs: DeviceSpecs?,
    val romInfo: RomDeviceInfo?,
    val romLinks: List<RomLink>,
    val recoveryLinks: List<RecoveryLink>,
)

/** Metadata snapshotu databáze (device_data.meta.json). */
data class DatabaseMeta(
    val format: String,
    val snapshotDate: String,
    val counts: Map<String, Int>,
    val sha256: Map<String, String>,
    val sources: Map<String, String>,
)

/** Počty záznamů; u nenačtených sekcí se berou z meta souboru. */
data class DatabaseStats(
    val snapshotDate: String,
    val google: Int,
    val lineage: Int,
    val ios: Int,
    val rom: Int,
    val usbVendors: Int,
    val usbProducts: Int,
    val usbAndroidModes: Int,
    val tac: Int,
)

/** Výsledek online aktualizace / ověření dat. */
data class DatabaseUpdateResult(
    val success: Boolean,
    val message: String,
    val snapshotDate: String? = null,
)

// ---------------------------------------------------------------------- //
// Hlavní třída
// ---------------------------------------------------------------------- //

class AndroidDatabase private constructor(private val sources: Sources) {

    /** Zdroje souborů; každá lambda otevře nový stream (asset nebo aktualizovaný soubor). */
    internal class Sources(
        val devices: () -> InputStream,
        val usb: () -> InputStream,
        val tac: () -> InputStream,
        val meta: () -> InputStream,
        val romSources: () -> InputStream,
        val recovery: () -> InputStream,
    )

    @Volatile private var devicesCache: AndroidDatabaseDevicesData? = null
    @Volatile private var usbCache: AndroidDatabaseUsbData? = null
    @Volatile private var tacCache: AndroidDatabaseTacData? = null
    @Volatile private var metaCache: DatabaseMeta? = null
    @Volatile private var romSourcesCache: List<Map<String, Any?>>? = null
    @Volatile private var recoveryCache: Map<String, Map<String, Any?>>? = null

    private fun devices(): AndroidDatabaseDevicesData = devicesCache ?: synchronized(this) {
        devicesCache ?: parseDevices(readGzipText(sources.devices())).also { devicesCache = it }
    }

    private fun usb(): AndroidDatabaseUsbData = usbCache ?: synchronized(this) {
        usbCache ?: parseUsb(readGzipText(sources.usb())).also { usbCache = it }
    }

    private fun tacData(): AndroidDatabaseTacData = tacCache ?: synchronized(this) {
        tacCache ?: parseTac(readGzipText(sources.tac())).also { tacCache = it }
    }

    /** Metadata snapshotu (datum, počty, SHA-256, zdroje dat). */
    fun meta(): DatabaseMeta = metaCache ?: synchronized(this) {
        metaCache ?: parseMeta(readText(sources.meta())).also { metaCache = it }
    }

    private fun romSources(): List<Map<String, Any?>> = romSourcesCache ?: synchronized(this) {
        romSourcesCache ?: parseRomSources(readText(sources.romSources()))
            .also { romSourcesCache = it }
    }

    private fun recoveryTools(): Map<String, Map<String, Any?>> =
        recoveryCache ?: synchronized(this) {
            recoveryCache ?: parseRecovery(readText(sources.recovery()))
                .also { recoveryCache = it }
        }

    /** Počty záznamů; sekce, které ještě nejsou načtené, se hlásí z meta souboru. */
    fun stats(): DatabaseStats {
        val m = runCatching { meta() }.getOrNull()
        val counts = m?.counts ?: emptyMap()
        val d = devicesCache
        val u = usbCache
        val t = tacCache
        return DatabaseStats(
            snapshotDate = m?.snapshotDate ?: "",
            google = d?.google?.size ?: counts["google"] ?: 0,
            lineage = d?.lineage?.size ?: counts["lineage"] ?: 0,
            ios = d?.ios?.size ?: counts["ios"] ?: 0,
            rom = d?.rom?.size ?: counts["rom"] ?: 0,
            usbVendors = u?.vendors?.size ?: counts["usb_vendors"] ?: 0,
            usbProducts = u?.products?.size ?: counts["usb_products"] ?: 0,
            usbAndroidModes = u?.androidModes?.size ?: counts["usb_android_modes"] ?: 0,
            tac = t?.codes?.size ?: counts["tac"] ?: 0,
        )
    }

    // ------------------------------------------------------------------ //
    // Hledání zařízení a specifikace
    // ------------------------------------------------------------------ //

    /**
     * Hledání v seznamu Google Play podle značky, názvu, codename i modelu.
     * Bez ohledu na diakritiku a velikost písmen; přesná shoda codename/modelu
     * je vždy první. Prázdný dotaz vrací prázdný seznam.
     */
    fun searchDevices(query: String, limit: Int = 50): List<AndroidDevice> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        val data = devices()
        val scored = ArrayList<Pair<Int, AndroidDevice>>()
        for ((i, device) in data.google.withIndex()) {
            val fields = data.googleFields[i]
            val score = scoreMatch(q, tokens, data.googleIndex[i], fields.first, fields.second, fields.third)
            if (score > 0) scored += score to device
        }
        return scored
            .sortedWith(compareByDescending<Pair<Int, AndroidDevice>> { it.first }
                .thenBy { it.second.brand.lowercase() }
                .thenBy { it.second.name.lowercase() })
            .take(limit.coerceAtLeast(1))
            .map { it.second }
    }

    /** Hledání ve specifikacích LineageOS (812 zařízení s HW údaji). */
    fun searchSpecs(query: String, limit: Int = 50): List<DeviceSpecs> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        val data = devices()
        val scored = ArrayList<Pair<Int, DeviceSpecs>>()
        for ((i, specs) in data.lineage.withIndex()) {
            val fields = data.lineageFields[i]
            val score = scoreMatch(
                q, tokens, data.lineageIndex[i], fields.first, fields.second, fields.third,
            )
            if (score > 0) scored += score to specs
        }
        return scored
            .sortedWith(compareByDescending<Pair<Int, DeviceSpecs>> { it.first }
                .thenBy { it.second.vendor.lowercase() }
                .thenBy { it.second.name.lowercase() })
            .take(limit.coerceAtLeast(1))
            .map { it.second }
    }

    /** Specifikace přesně podle codename (bez ohledu na velikost písmen). */
    fun specsFor(codename: String): DeviceSpecs? =
        devices().specsByCodename[codename.trim().lowercase()]

    /** Všechny Google záznamy se stejným codename (různé regionální modely). */
    fun devicesForCodename(codename: String): List<AndroidDevice> {
        val code = codename.trim()
        if (code.isEmpty()) return emptyList()
        return devices().google.filter { it.codename.equals(code, ignoreCase = true) }
    }

    /** ROM záznam (odemčení, dostupné ROM) podle codename nebo aliasu. */
    fun romInfoFor(codename: String): RomDeviceInfo? {
        val code = codename.trim()
        if (code.isEmpty()) return null
        val rom = devices().rom
        rom[code]?.let { return it }
        rom.entries.firstOrNull { it.key.equals(code, ignoreCase = true) }?.let { return it.value }
        return rom.values.firstOrNull { info ->
            info.aliases.any { it.equals(code, ignoreCase = true) }
        }
    }

    /** Hledání iOS identifikátoru (např. iPhone15,2) i názvu. */
    fun searchIos(query: String, limit: Int = 30): List<Pair<String, String>> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        return devices().ios.entries
            .filter { normalize("${it.key} ${it.value}").contains(q) }
            .sortedBy { it.key }
            .take(limit.coerceAtLeast(1))
            .map { it.key to it.value }
    }

    /** Kompletní profil: záznamy, specifikace, ROM info a odkazy ROM/recovery. */
    fun profileFor(codename: String, brand: String = ""): DeviceProfile {
        val code = codename.trim()
        val devices = devicesForCodename(code)
        val specs = specsFor(code)
        val romInfo = romInfoFor(code)
        val effectiveBrand = brand.ifBlank {
            devices.firstOrNull()?.brand ?: specs?.vendor ?: romInfo?.brand ?: ""
        }
        return DeviceProfile(
            codename = code,
            devices = devices,
            specs = specs,
            romInfo = romInfo,
            romLinks = romLinksFor(code, effectiveBrand),
            recoveryLinks = recoveryLinksFor(code, hasLineageSpecs = specs != null),
        )
    }

    // ------------------------------------------------------------------ //
    // ROM a recovery odkazy z existujících katalogů
    // ------------------------------------------------------------------ //

    /**
     * ROM zdroje relevantní pro dané zařízení z rom_sources.json.
     * Odkaz se skládá dosazením {codename} do URL vzoru; vzory, které
     * potřebují další údaje ({branch}, {version}…), vedou na domovskou
     * stránku zdroje. Existence buildu pro codename se offline ověřit nedá –
     * relevance to u každého odkazu říká nahlas.
     */
    fun romLinksFor(codename: String, brand: String = ""): List<RomLink> {
        val code = codename.trim()
        if (code.isEmpty()) return emptyList()
        val brandNorm = normalize(brand)
        val hasSpecs = specsFor(code) != null
        val result = mutableListOf<RomLink>()
        for (source in romSources()) {
            val provider = source.str("provider")
            val name = source.str("name").ifBlank { provider }
            val homepage = source.str("homepage")
            val relevance = romRelevance(provider, brandNorm, hasSpecs) ?: continue
            val patterns = source.strList("url_patterns")
            val direct = patterns.firstOrNull { pattern ->
                pattern.contains("{codename}") &&
                    PLACEHOLDER_REGEX.findAll(pattern).all { it.value == "{codename}" }
            }
            val url = direct?.replace("{codename}", code)
                ?: patterns.firstOrNull { !it.contains('{') }
                ?: homepage
            if (url.isBlank()) continue
            result += RomLink(name, provider, url, homepage, relevance)
        }
        return result
    }

    /** Null = zdroj pro tuto značku nedává smysl (např. GrapheneOS pro Xiaomi). */
    private fun romRelevance(provider: String, brandNorm: String, hasSpecs: Boolean): String? {
        fun brandIs(vararg names: String): Boolean? = when {
            brandNorm.isBlank() -> null // značka neznámá – nabídnout s výhradou
            names.any { brandNorm.contains(it) } -> true
            else -> false
        }
        fun gated(match: Boolean?, yes: String): String? = when (match) {
            true -> yes
            null -> "$yes (značka zařízení není jistá – ověř, že zdroj platí pro tvůj telefon)"
            false -> null
        }
        return when (provider) {
            "lineageos" -> if (hasSpecs)
                "Zařízení je v databázi LineageOS – buildy pro tento codename existují."
            else
                "Zařízení není v offline databázi LineageOS; podporu pro codename ověř na webu."
            "crdroid", "evolutionx", "eos", "iodeos" ->
                "Custom ROM – dostupnost buildu pro tento codename ověř na webu zdroje."
            "gsi_trebledroid" ->
                "Generický GSI obraz pro Treble zařízení (vyžaduje odemčený bootloader)."
            "grapheneos", "calyxos", "pixel" ->
                gated(brandIs("google", "pixel"), "Určeno pro Google Pixel.")
            "xiaomi", "xiaomi_eu" ->
                gated(brandIs("xiaomi", "redmi", "poco"), "Určeno pro Xiaomi / Redmi / POCO.")
            "fairphone" -> gated(brandIs("fairphone"), "Určeno pro Fairphone.")
            "asus" -> gated(brandIs("asus", "zenfone", "rog"), "Určeno pro ASUS.")
            "nothing" -> gated(brandIs("nothing", "cmf"), "Určeno pro Nothing / CMF.")
            else -> "Dostupnost pro tento codename ověř na webu zdroje."
        }
    }

    /**
     * Recovery/root nástroje z recovery_catalog.json s odkazem na stránku
     * zařízení (dosazený codename). Offline nelze zaručit, že build pro
     * codename existuje – poznámka to říká, kromě LineageOS Recovery
     * u zařízení z Lineage databáze.
     */
    fun recoveryLinksFor(codename: String, hasLineageSpecs: Boolean = false): List<RecoveryLink> {
        val code = codename.trim()
        if (code.isEmpty()) return emptyList()
        return recoveryTools().map { (id, tool) ->
            val devicePage = tool.str("device_page")
            val url = when {
                devicePage.contains("{codename}") -> devicePage.replace("{codename}", code)
                devicePage.isNotBlank() -> devicePage
                else -> tool.str("official").ifBlank { tool.str("devices") }
            }
            val note = when {
                id == "magisk" ->
                    "Root patchováním boot/init_boot obrazu – nezávisí na codename, " +
                        "ale potřebuješ stock image z přesného firmwaru."
                id == "lineage_recovery" && hasLineageSpecs ->
                    "Zařízení je v databázi LineageOS, recovery pro codename existuje."
                else ->
                    "Odkaz vede na stránku zařízení; že build pro tento codename " +
                        "existuje, ověř na webu před stažením."
            }
            RecoveryLink(
                name = tool.str("name").ifBlank { id },
                description = tool.str("description"),
                url = url,
                note = note,
            )
        }.filter { it.url.isNotBlank() }
    }

    // ------------------------------------------------------------------ //
    // USB VID/PID a Android režimy
    // ------------------------------------------------------------------ //

    /** Dotaz na USB výrobce/produkt a známé Android režimy pro VID[:PID]. */
    fun lookupUsb(vid: String, pid: String? = null): UsbInfo {
        val v = normalizeUsbId(vid) ?: vid.trim().lowercase()
        val p = pid?.let { normalizeUsbId(it) ?: it.trim().lowercase() }
        val data = usb()
        val key = if (p == null) null else "$v:$p"
        return UsbInfo(
            vid = v,
            pid = p,
            vendor = data.vendors[v],
            product = key?.let { data.products[it] },
            modes = key?.let { data.androidModes[it] } ?: emptyList(),
        )
    }

    /** Všechny známé Android USB režimy, volitelně filtrované (např. „fastboot"). */
    fun usbAndroidModes(filter: String = "", limit: Int = 100): List<UsbModeEntry> {
        val data = usb()
        val q = normalize(filter)
        return data.androidModes.entries.asSequence()
            .map { (key, modes) ->
                val vid = key.substringBefore(':')
                val pid = key.substringAfter(':', "")
                UsbModeEntry(vid, pid, data.vendors[vid], data.products[key], modes)
            }
            .filter { entry ->
                q.isBlank() || normalize(
                    "${entry.vid} ${entry.pid} ${entry.vendor ?: ""} " +
                        "${entry.product ?: ""} ${entry.modes.joinToString(" ")}",
                ).contains(q)
            }
            .sortedWith(compareBy({ it.vendor?.lowercase() ?: "" }, { it.vid }, { it.pid }))
            .take(limit.coerceAtLeast(1))
            .toList()
    }

    /** Hledání v USB databázi podle názvu výrobce/produktu/režimu. */
    fun searchUsb(query: String, limit: Int = 50): List<UsbModeEntry> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val data = usb()
        val result = LinkedHashMap<String, UsbModeEntry>()
        // Nejdřív známé Android režimy, pak ostatní produkty.
        for (entry in usbAndroidModes(query, limit)) {
            result["${entry.vid}:${entry.pid}"] = entry
        }
        if (result.size < limit) {
            for ((key, product) in data.products) {
                if (result.size >= limit) break
                if (key in result) continue
                val vid = key.substringBefore(':')
                val vendor = data.vendors[vid]
                if (normalize("$vid $key ${vendor ?: ""} $product").contains(q)) {
                    result[key] = UsbModeEntry(
                        vid, key.substringAfter(':', ""), vendor, product,
                        data.androidModes[key] ?: emptyList(),
                    )
                }
            }
        }
        return result.values.toList()
    }

    // ------------------------------------------------------------------ //
    // TAC (IMEI)
    // ------------------------------------------------------------------ //

    /**
     * TAC dotaz: přijme celé IMEI i samotný 8místný TAC, použije jen
     * prvních 8 číslic a nic nikam neposílá (čistě offline).
     */
    fun lookupTac(imeiOrTac: String): TacInfo? {
        val tac = extractTac(imeiOrTac) ?: return null
        val data = tacData()
        val index = data.codes.binarySearch(tac.toInt())
        if (index < 0) return null
        val packed = data.packed[index]
        val brand = data.brands.getOrElse((packed ushr 32).toInt()) { "" }
        val model = data.models.getOrElse((packed and 0xFFFFFFFFL).toInt()) { "" }
        return TacInfo(tac, brand, model)
    }

    /** Hledání TAC záznamů podle značky/modelu (jeden TAC na model). */
    fun searchTac(query: String, limit: Int = 50): List<TacInfo> {
        val q = normalize(query)
        if (q.isBlank()) return emptyList()
        val tokens = q.split(' ').filter { it.isNotEmpty() }
        val data = tacData()
        val matchingModels = HashSet<Int>()
        for ((i, model) in data.models.withIndex()) {
            val haystack = normalize(model)
            if (tokens.all { haystack.contains(it) }) matchingModels += i
        }
        if (matchingModels.isEmpty()) return emptyList()
        val seenModels = HashSet<Int>()
        val result = mutableListOf<TacInfo>()
        for (i in data.codes.indices) {
            if (result.size >= limit.coerceAtLeast(1)) break
            val packed = data.packed[i]
            val modelIndex = (packed and 0xFFFFFFFFL).toInt()
            if (modelIndex in matchingModels && seenModels.add(modelIndex)) {
                result += TacInfo(
                    tac = data.codes[i].toString().padStart(8, '0'),
                    brand = data.brands.getOrElse((packed ushr 32).toInt()) { "" },
                    model = data.models.getOrElse(modelIndex) { "" },
                )
            }
        }
        return result
    }

    companion object {
        /** Repozitář desktopu, odkud se data aktualizují (stejný jako katalogy). */
        const val GITHUB_BASE =
            "https://raw.githubusercontent.com/waldwmar/ACID-FLASH-app/main/" +
                "ACID-Flash/src/core/data/"

        val DATA_FILES = listOf("devices.json.gz", "usb_ids.json.gz", "tac.json.gz")
        const val META_FILE = "device_data.meta.json"

        private const val MAX_META_BYTES = 256 * 1024
        private const val MAX_DATA_BYTES = 32 * 1024 * 1024
        private val PLACEHOLDER_REGEX = Regex("\\{[^}]+}")
        private val DIACRITICS_REGEX = Regex("\\p{Mn}+")
        private val NON_ALNUM_REGEX = Regex("[^a-z0-9]+")
        private val SPACES_REGEX = Regex(" +")

        @Volatile private var instance: AndroidDatabase? = null

        /**
         * Sdílená instance pro aplikaci. Aktualizované soubory
         * z filesDir/catalogs mají přednost před přibalenými v assets.
         */
        fun get(context: Context): AndroidDatabase = instance ?: synchronized(this) {
            instance ?: AndroidDatabase(androidSources(context.applicationContext))
                .also { instance = it }
        }

        /** Zahodí načtená data (po aktualizaci se načtou znovu z nových souborů). */
        fun invalidate() {
            synchronized(this) { instance = null }
        }

        private fun androidSources(context: Context): Sources {
            fun open(name: String): InputStream {
                val updated = File(context.filesDir, "catalogs/$name")
                return if (updated.isFile && updated.length() > 0) {
                    updated.inputStream()
                } else {
                    // V assets je soubor jako .gzip: .gz AGP při balení
                    // rozbalí a příponu odstraní, takže by se nenašel.
                    context.assets.open("catalogs/" + name.replace(".gz", ".gzip"))
                }
            }
            return Sources(
                devices = { open("devices.json.gz") },
                usb = { open("usb_ids.json.gz") },
                tac = { open("tac.json.gz") },
                meta = { open(META_FILE) },
                romSources = { open("rom_sources.json") },
                recovery = { open("recovery_catalog.json") },
            )
        }

        /** Instance ze streamů – pro JVM testy a ověření stažených dat. */
        fun fromBytes(
            devicesGz: ByteArray,
            usbGz: ByteArray,
            tacGz: ByteArray,
            metaJson: ByteArray,
            romSourcesJson: ByteArray,
            recoveryJson: ByteArray,
        ): AndroidDatabase = AndroidDatabase(
            Sources(
                devices = { ByteArrayInputStream(devicesGz) },
                usb = { ByteArrayInputStream(usbGz) },
                tac = { ByteArrayInputStream(tacGz) },
                meta = { ByteArrayInputStream(metaJson) },
                romSources = { ByteArrayInputStream(romSourcesJson) },
                recovery = { ByteArrayInputStream(recoveryJson) },
            ),
        )

        // -------------------------------------------------------------- //
        // Online aktualizace s ověřením
        // -------------------------------------------------------------- //

        /**
         * Stáhne nová data z GitHubu desktopového repozitáře a ověří je:
         * 1) meta soubor (formát + SHA-256 všech tří .gz),
         * 2) SHA-256 stažených souborů proti meta,
         * 3) že jdou rozbalit a naparsovat a počty sedí s meta.
         * Teprve pak se atomicky nahradí v filesDir/catalogs; při jakékoli
         * chybě zůstávají původní data beze změny. Volat mimo hlavní vlákno.
         */
        fun updateFromGitHub(context: Context): DatabaseUpdateResult {
            val dir = File(context.filesDir, "catalogs").apply { mkdirs() }
            val tmpFiles = mutableListOf<File>()
            return try {
                val metaBytes = download(GITHUB_BASE + META_FILE, MAX_META_BYTES)
                val meta = parseMeta(String(metaBytes, Charsets.UTF_8))
                require(meta.format.startsWith("acid-flash-device-data")) {
                    "Neočekávaný formát meta souboru: ${meta.format}"
                }
                val downloaded = LinkedHashMap<String, ByteArray>()
                for (name in DATA_FILES) {
                    val expected = meta.sha256[name]
                        ?: error("Meta soubor neobsahuje SHA-256 pro $name")
                    val bytes = download(GITHUB_BASE + name, MAX_DATA_BYTES)
                    require(verifySha256(bytes, expected)) {
                        "SHA-256 nesedí pro $name – stažený soubor byl odmítnut."
                    }
                    downloaded[name] = bytes
                }
                // Ověření obsahu: parsování + počty proti meta.
                val candidate = fromBytes(
                    devicesGz = downloaded.getValue("devices.json.gz"),
                    usbGz = downloaded.getValue("usb_ids.json.gz"),
                    tacGz = downloaded.getValue("tac.json.gz"),
                    metaJson = metaBytes,
                    romSourcesJson = "{}".toByteArray(),
                    recoveryJson = "{}".toByteArray(),
                )
                candidate.devices()
                candidate.usb()
                candidate.tacData()
                val stats = candidate.stats()
                val actual = mapOf(
                    "google" to stats.google, "lineage" to stats.lineage,
                    "ios" to stats.ios, "rom" to stats.rom,
                    "usb_vendors" to stats.usbVendors,
                    "usb_products" to stats.usbProducts,
                    "usb_android_modes" to stats.usbAndroidModes,
                    "tac" to stats.tac,
                )
                for ((key, count) in actual) {
                    val expected = meta.counts[key] ?: continue
                    require(count == expected) {
                        "Počet záznamů $key nesedí s meta ($count != $expected)."
                    }
                }
                // Vše ověřeno – teprve teď nahradit soubory (meta jako poslední).
                for ((name, bytes) in downloaded) {
                    val tmp = File(dir, "$name.tmp")
                    tmp.writeBytes(bytes)
                    tmpFiles += tmp
                }
                val metaTmp = File(dir, "$META_FILE.tmp")
                metaTmp.writeBytes(metaBytes)
                tmpFiles += metaTmp
                for (tmp in tmpFiles) {
                    val target = File(dir, tmp.name.removeSuffix(".tmp"))
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
                invalidate()
                DatabaseUpdateResult(
                    success = true,
                    message = "Databáze aktualizována (snapshot ${meta.snapshotDate}): " +
                        "${stats.google} zařízení Google, ${stats.lineage} specifikací, " +
                        "${stats.tac} TAC, ${stats.usbAndroidModes} USB režimů. " +
                        "SHA-256 i počty ověřeny.",
                    snapshotDate = meta.snapshotDate,
                )
            } catch (e: Exception) {
                tmpFiles.forEach { runCatching { it.delete() } }
                DatabaseUpdateResult(
                    success = false,
                    message = "Aktualizace se nezdařila, původní data zůstávají: " +
                        (e.message ?: e.javaClass.simpleName),
                )
            }
        }

        /**
         * Ověří SHA-256 aktuálně používaných souborů (aktualizovaných, jinak
         * přibalených) proti meta souboru. Volat mimo hlavní vlákno.
         */
        fun verifyInstalled(context: Context): DatabaseUpdateResult {
            return try {
                val meta = get(context).meta()
                val lines = mutableListOf<String>()
                var allOk = true
                for (name in DATA_FILES) {
                    val expected = meta.sha256[name]
                    val bytes = openEffective(context, name).use { it.readBytes() }
                    val ok = expected != null && verifySha256(bytes, expected)
                    allOk = allOk && ok
                    lines += "$name: " + if (ok) "SHA-256 OK" else "SHA-256 NESEDÍ"
                }
                DatabaseUpdateResult(
                    success = allOk,
                    message = "Snapshot ${meta.snapshotDate}\n" + lines.joinToString("\n"),
                    snapshotDate = meta.snapshotDate,
                )
            } catch (e: Exception) {
                DatabaseUpdateResult(false, "Ověření selhalo: ${e.message}")
            }
        }

        private fun openEffective(context: Context, name: String): InputStream {
            val updated = File(context.filesDir, "catalogs/$name")
            return if (updated.isFile && updated.length() > 0) updated.inputStream()
            else context.assets.open("catalogs/" + name.replace(".gz", ".gzip"))
        }

        private fun download(url: String, maxBytes: Int): ByteArray {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            connection.setRequestProperty("User-Agent", "ACID-FLASH-APK")
            try {
                require(connection.responseCode == HttpURLConnection.HTTP_OK) {
                    "HTTP ${connection.responseCode} pro $url"
                }
                return connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                        require(out.size() <= maxBytes) {
                            "Soubor je větší než povolený limit $maxBytes B."
                        }
                    }
                    out.toByteArray()
                }
            } finally {
                connection.disconnect()
            }
        }

        // -------------------------------------------------------------- //
        // Čisté pomocné funkce (testovatelné na JVM)
        // -------------------------------------------------------------- //

        /** Normalizace pro hledání: malá písmena, bez diakritiky, mezery. */
        fun normalize(text: String): String {
            val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
            return DIACRITICS_REGEX.replace(decomposed, "")
                .replace(NON_ALNUM_REGEX, " ")
                .trim()
                .replace(SPACES_REGEX, " ")
        }

        /** SHA-256 jako hex řetězec malými písmeny. */
        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }

        /** Ověření SHA-256 (bez ohledu na velikost písmen v očekávaném hashi). */
        fun verifySha256(bytes: ByteArray, expectedHex: String): Boolean =
            expectedHex.isNotBlank() &&
                MessageDigest.isEqual(
                    sha256Hex(bytes).toByteArray(Charsets.US_ASCII),
                    expectedHex.trim().lowercase().toByteArray(Charsets.US_ASCII),
                )

        /** Normalizace VID/PID na 4 hex znaky malými písmeny, jinak null. */
        fun normalizeUsbId(raw: String): String? {
            val cleaned = raw.trim().lowercase().removePrefix("0x")
            if (cleaned.isEmpty() || cleaned.length > 4) return null
            if (!cleaned.all { it in '0'..'9' || it in 'a'..'f' }) return null
            return cleaned.padStart(4, '0')
        }

        /**
         * Rozpozná VID/PID z běžných zápisů: „18d1:4ee7“, „18D1 4EE7“,
         * „0x18d1:0x4ee7“, Windows „VID_18D1&PID_4EE7“, i samotné VID.
         * Vrací (vid, pid?) nebo null, když v textu žádný hex identifikátor není.
         */
        fun parseVidPid(input: String): Pair<String, String?>? {
            val lower = input.lowercase()
            val vidLabel = Regex("vid[_=]?\\s*(?:0x)?([0-9a-f]{1,4})").find(lower)
            val pidLabel = Regex("pid[_=]?\\s*(?:0x)?([0-9a-f]{1,4})").find(lower)
            if (vidLabel != null) {
                val vid = normalizeUsbId(vidLabel.groupValues[1]) ?: return null
                val pid = pidLabel?.let { normalizeUsbId(it.groupValues[1]) }
                return vid to pid
            }
            // Bez popisku bereme jen celé 4místné hex skupiny (nebo 0x…),
            // aby se běžný text nepletl s identifikátory.
            val tokens = Regex("0x[0-9a-f]{1,4}|(?<![0-9a-f])[0-9a-f]{4}(?![0-9a-f])")
                .findAll(lower)
                .map { normalizeUsbId(it.value) }
                .filterNotNull()
                .toList()
            return when {
                tokens.size >= 2 -> tokens[0] to tokens[1]
                tokens.size == 1 -> tokens[0] to null
                else -> null
            }
        }

        /**
         * TAC = prvních 8 číslic IMEI. Přijme IMEI (15–16 číslic, i s mezerami
         * a pomlčkami) i samotný TAC. Zbytek IMEI se nikam neukládá ani neposílá.
         */
        fun extractTac(imeiOrTac: String): String? {
            val digits = imeiOrTac.filter { it.isDigit() }
            return if (digits.length >= 8) digits.substring(0, 8) else null
        }

        /** České vysvětlení USB režimu podle klíčových slov v názvu režimu. */
        fun modeDescription(mode: String): String {
            val m = mode.lowercase()
            val parts = mutableListOf<String>()
            if ("adb" in m) parts += "ADB – ladění a servisní příkazy (telefon odemčený, " +
                "povolené USB ladění)"
            if ("fastboot" in m || "bootloader" in m) parts +=
                "Fastboot/bootloader – flashování obrazů, odemčení bootloaderu"
            if ("mtp" in m) parts += "MTP – přenos souborů"
            if ("ptp" in m) parts += "PTP – přenos fotek jako z fotoaparátu"
            if ("midi" in m) parts += "MIDI – hudební zařízení"
            if ("rndis" in m || "tether" in m) parts += "RNDIS – sdílení internetu přes USB"
            if ("edl" in m || "9008" in m) parts +=
                "EDL (Qualcomm 9008) – nouzový servisní režim čipsetu"
            if ("download" in m || "odin" in m) parts +=
                "Download režim – flashování oficiálním nástrojem výrobce (např. Odin)"
            if ("recovery" in m) parts += "Recovery – servisní prostředí pro aktualizace a zálohy"
            if ("mass storage" in m || "ums" in m) parts += "Mass storage – telefon jako USB disk"
            return parts.joinToString("; ").ifBlank { mode }
        }

        /** [codename], [model] i [name] už musí být normalizované. */
        private fun scoreMatch(
            query: String,
            tokens: List<String>,
            haystack: String,
            codename: String,
            model: String,
            name: String,
        ): Int {
            val codeNorm = codename
            val modelNorm = model
            val nameNorm = name
            return when {
                query == codeNorm || query == modelNorm -> 100
                codeNorm.startsWith(query) || modelNorm.startsWith(query) -> 85
                nameNorm == query -> 80
                nameNorm.startsWith(query) -> 70
                tokens.all { haystack.contains(it) } -> 60
                haystack.contains(query) -> 40
                else -> 0
            }
        }
    }
}

// ---------------------------------------------------------------------- //
// Parsování (proudové pro velké soubory, generické pro malé katalogy)
// ---------------------------------------------------------------------- //

private fun readText(input: InputStream): String =
    input.use { String(it.readBytes(), Charsets.UTF_8) }

private fun readGzipText(input: InputStream): String =
    input.use { String(GZIPInputStream(it).readBytes(), Charsets.UTF_8) }

internal fun parseDevices(text: String): AndroidDatabaseDevicesData {
    val reader = JsonReader(text)
    var google: List<AndroidDevice> = emptyList()
    var lineage: List<DeviceSpecs> = emptyList()
    var ios: Map<String, String> = emptyMap()
    var rom: Map<String, RomDeviceInfo> = emptyMap()
    reader.forEachObjectEntry { key ->
        when (key) {
            "google" -> {
                val list = mutableListOf<AndroidDevice>()
                reader.forEachArrayElement {
                    val fields = mutableListOf<String>()
                    reader.forEachArrayElement {
                        fields += reader.readStringOrValue()
                    }
                    list += AndroidDevice(
                        brand = fields.getOrElse(0) { "" },
                        name = fields.getOrElse(1) { "" },
                        codename = fields.getOrElse(2) { "" },
                        model = fields.getOrElse(3) { "" },
                    )
                }
                google = list
            }
            "lineage" -> {
                val list = mutableListOf<DeviceSpecs>()
                reader.forEachArrayElement {
                    @Suppress("UNCHECKED_CAST")
                    val o = reader.readValue() as? Map<String, Any?> ?: emptyMap()
                    list += DeviceSpecs(
                        vendor = o.str("vendor"),
                        name = o.str("name"),
                        codename = o.str("codename"),
                        type = o.str("type"),
                        soc = o.str("soc"),
                        ram = o.str("ram"),
                        storage = o.str("storage"),
                        display = o.str("display"),
                        battery = o.str("battery"),
                        release = o.str("release"),
                        models = o.strList("models"),
                        versions = o.strList("versions"),
                        romNote = o.str("rom_note"),
                    )
                }
                lineage = list
            }
            "ios" -> {
                val map = LinkedHashMap<String, String>()
                reader.forEachObjectEntry { id -> map[id] = reader.readValue()?.toString() ?: "" }
                ios = map
            }
            "rom" -> {
                val map = LinkedHashMap<String, RomDeviceInfo>()
                reader.forEachObjectEntry { codename ->
                    @Suppress("UNCHECKED_CAST")
                    val o = reader.readValue() as? Map<String, Any?> ?: emptyMap()
                    map[codename] = RomDeviceInfo(
                        codename = codename,
                        brand = o.str("brand"),
                        name = o.str("name"),
                        soc = o.str("soc"),
                        released = o.str("released"),
                        aliases = o.strList("aliases"),
                        note = o.str("note"),
                    )
                }
                rom = map
            }
            else -> reader.skipValue()
        }
    }
    return AndroidDatabaseDevicesData(google, lineage, ios, rom)
}

/** Pomocný nosič výsledku parsování devices (vnitřní třída databáze je privátní). */
internal class AndroidDatabaseDevicesData(
    val google: List<AndroidDevice>,
    val lineage: List<DeviceSpecs>,
    val ios: Map<String, String>,
    val rom: Map<String, RomDeviceInfo>,
) {
    // Předpočítané normalizované texty pro rychlé opakované hledání.
    val googleIndex: List<String> by lazy {
        google.map {
            AndroidDatabase.normalize("${it.brand} ${it.name} ${it.codename} ${it.model}")
        }
    }
    val lineageIndex: List<String> by lazy {
        lineage.map {
            AndroidDatabase.normalize(
                "${it.vendor} ${it.name} ${it.codename} ${it.models.joinToString(" ")}",
            )
        }
    }
    val specsByCodename: Map<String, DeviceSpecs> by lazy {
        lineage.associateBy { it.codename.lowercase() }
    }
    // Normalizované codename/model/název pro skórování bez opakované normalizace.
    val googleFields: List<Triple<String, String, String>> by lazy {
        google.map {
            Triple(
                AndroidDatabase.normalize(it.codename),
                AndroidDatabase.normalize(it.model),
                AndroidDatabase.normalize(it.name),
            )
        }
    }
    val lineageFields: List<Triple<String, String, String>> by lazy {
        lineage.map {
            Triple(
                AndroidDatabase.normalize(it.codename),
                AndroidDatabase.normalize(it.models.joinToString(" ")),
                AndroidDatabase.normalize(it.name),
            )
        }
    }
}

internal fun parseUsb(text: String): AndroidDatabaseUsbData {
    val reader = JsonReader(text)
    var vendors: Map<String, String> = emptyMap()
    var products: Map<String, String> = emptyMap()
    var modes: Map<String, List<String>> = emptyMap()
    reader.forEachObjectEntry { key ->
        when (key) {
            "vendors", "products" -> {
                val map = LinkedHashMap<String, String>()
                reader.forEachObjectEntry { id ->
                    map[id.lowercase()] = reader.readValue()?.toString() ?: ""
                }
                if (key == "vendors") vendors = map else products = map
            }
            "android_modes" -> {
                val map = LinkedHashMap<String, List<String>>()
                reader.forEachObjectEntry { id ->
                    val list = mutableListOf<String>()
                    reader.forEachArrayElement {
                        list += reader.readValue()?.toString() ?: ""
                    }
                    map[id.lowercase()] = list
                }
                modes = map
            }
            else -> reader.skipValue()
        }
    }
    return AndroidDatabaseUsbData(vendors, products, modes)
}

internal class AndroidDatabaseUsbData(
    val vendors: Map<String, String>,
    val products: Map<String, String>,
    val androidModes: Map<String, List<String>>,
)

internal fun parseTac(text: String): AndroidDatabaseTacData {
    val reader = JsonReader(text)
    var brands: List<String> = emptyList()
    var models: List<String> = emptyList()
    val codes = mutableListOf<Int>()
    val packed = mutableListOf<Long>()
    reader.forEachObjectEntry { key ->
        when (key) {
            "brands", "models" -> {
                val list = mutableListOf<String>()
                reader.forEachArrayElement { list += reader.readStringOrValue() }
                if (key == "brands") brands = list else models = list
            }
            "tac" -> reader.forEachObjectEntry { tac ->
                var brandIndex = -1
                var modelIndex = -1
                var position = 0
                reader.forEachArrayElement {
                    val value = reader.readInt()
                    if (position == 0) brandIndex = value else if (position == 1) modelIndex = value
                    position++
                }
                val code = tac.toIntOrNull()
                if (code != null && brandIndex >= 0 && modelIndex >= 0) {
                    codes += code
                    packed += (brandIndex.toLong() shl 32) or (modelIndex.toLong() and 0xFFFFFFFFL)
                }
            }
            else -> reader.skipValue()
        }
    }
    val order = codes.indices.sortedBy { codes[it] }
    return AndroidDatabaseTacData(
        brands = brands,
        models = models,
        codes = IntArray(order.size) { codes[order[it]] },
        packed = LongArray(order.size) { packed[order[it]] },
    )
}

internal class AndroidDatabaseTacData(
    val brands: List<String>,
    val models: List<String>,
    val codes: IntArray,
    val packed: LongArray,
)

internal fun parseMeta(text: String): DatabaseMeta {
    @Suppress("UNCHECKED_CAST")
    val root = JsonReader(text).readValue() as? Map<String, Any?> ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val countsRaw = root["counts"] as? Map<String, Any?> ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val shaRaw = root["sha256"] as? Map<String, Any?> ?: emptyMap()
    @Suppress("UNCHECKED_CAST")
    val sourcesRaw = root["sources"] as? Map<String, Any?> ?: emptyMap()
    return DatabaseMeta(
        format = root.str("format"),
        snapshotDate = root.str("snapshot_date"),
        counts = countsRaw.mapValues { (it.value as? Number)?.toInt() ?: 0 },
        sha256 = shaRaw.mapValues { it.value?.toString() ?: "" },
        sources = sourcesRaw.mapValues { it.value?.toString() ?: "" },
    )
}

internal fun parseRomSources(text: String): List<Map<String, Any?>> {
    @Suppress("UNCHECKED_CAST")
    val root = JsonReader(text).readValue() as? Map<String, Any?> ?: return emptyList()
    val sources = root["sources"] as? List<*> ?: return emptyList()
    return sources.mapNotNull {
        @Suppress("UNCHECKED_CAST")
        it as? Map<String, Any?>
    }
}

internal fun parseRecovery(text: String): Map<String, Map<String, Any?>> {
    @Suppress("UNCHECKED_CAST")
    val root = JsonReader(text).readValue() as? Map<String, Any?> ?: return emptyMap()
    @Suppress("UNCHECKED_CAST")
    val tools = root["tools"] as? Map<String, Any?> ?: return emptyMap()
    return tools.mapNotNull { (id, tool) ->
        @Suppress("UNCHECKED_CAST")
        (tool as? Map<String, Any?>)?.let { id to it }
    }.toMap()
}

private fun Map<String, Any?>.str(key: String): String =
    (this[key] as? String) ?: this[key]?.toString() ?: ""

private fun Map<String, Any?>.strList(key: String): List<String> =
    (this[key] as? List<*>)?.map { it?.toString() ?: "" } ?: emptyList()

// ---------------------------------------------------------------------- //
// Minimální JSON čtečka (objekty, pole, řetězce vč. \uXXXX, čísla, literály)
// ---------------------------------------------------------------------- //

internal class JsonReader(private val text: String) {
    private var pos = 0
    private val length = text.length

    private fun skipWhitespace() {
        while (pos < length && text[pos] <= ' ') pos++
    }

    private fun peek(): Char {
        skipWhitespace()
        require(pos < length) { "Neočekávaný konec JSON dat." }
        return text[pos]
    }

    private fun expect(char: Char) {
        skipWhitespace()
        require(pos < length && text[pos] == char) {
            "V JSON datech chybí '$char' na pozici $pos."
        }
        pos++
    }

    /** Projde objekt; blok dostane klíč a musí spotřebovat hodnotu (readValue/skipValue…). */
    fun forEachObjectEntry(block: (String) -> Unit) {
        expect('{')
        if (peek() == '}') {
            pos++
            return
        }
        while (true) {
            val key = readString()
            expect(':')
            block(key)
            skipWhitespace()
            when {
                pos < length && text[pos] == ',' -> pos++
                pos < length && text[pos] == '}' -> {
                    pos++
                    return
                }
                else -> error("Poškozený JSON objekt na pozici $pos.")
            }
        }
    }

    /** Projde pole; blok musí spotřebovat jeden prvek. */
    fun forEachArrayElement(block: () -> Unit) {
        expect('[')
        if (peek() == ']') {
            pos++
            return
        }
        while (true) {
            block()
            skipWhitespace()
            when {
                pos < length && text[pos] == ',' -> pos++
                pos < length && text[pos] == ']' -> {
                    pos++
                    return
                }
                else -> error("Poškozené JSON pole na pozici $pos.")
            }
        }
    }

    fun readString(): String {
        expect('"')
        val start = pos
        var builder: StringBuilder? = null
        while (pos < length) {
            val char = text[pos]
            when {
                char == '"' -> {
                    val result = builder?.toString() ?: text.substring(start, pos)
                    pos++
                    return result
                }
                char == '\\' -> {
                    if (builder == null) {
                        builder = StringBuilder()
                        builder.append(text, start, pos)
                    }
                    pos++
                    require(pos < length) { "Nedokončený escape v JSON řetězci." }
                    when (val escaped = text[pos]) {
                        '"' -> builder.append('"')
                        '\\' -> builder.append('\\')
                        '/' -> builder.append('/')
                        'b' -> builder.append('\b')
                        'f' -> builder.append('\u000C')
                        'n' -> builder.append('\n')
                        'r' -> builder.append('\r')
                        't' -> builder.append('\t')
                        'u' -> {
                            require(pos + 4 < length) { "Nedokončený \\u escape v JSON." }
                            val hex = text.substring(pos + 1, pos + 5)
                            builder.append(hex.toInt(16).toChar())
                            pos += 4
                        }
                        else -> error("Neplatný escape \\$escaped v JSON řetězci.")
                    }
                    pos++
                }
                else -> {
                    builder?.append(char)
                    pos++
                }
            }
        }
        error("Nedokončený JSON řetězec.")
    }

    /** Rychlé čtení řetězce; jiné typy převede na text (pro pole zařízení). */
    fun readStringOrValue(): String =
        if (peek() == '"') readString() else readValue()?.toString() ?: ""

    /** Rychlé čtení celého čísla (indexy v TAC datech). */
    fun readInt(): Int {
        skipWhitespace()
        var sign = 1
        if (pos < length && text[pos] == '-') {
            sign = -1
            pos++
        }
        var value = 0
        var digits = 0
        while (pos < length && text[pos] in '0'..'9') {
            value = value * 10 + (text[pos] - '0')
            pos++
            digits++
        }
        require(digits > 0) { "V JSON datech chybí číslo na pozici $pos." }
        // Případnou desetinnou část přeskočit (v datech se nevyskytuje).
        if (pos < length && (text[pos] == '.' || text[pos] == 'e' || text[pos] == 'E')) {
            while (pos < length && text[pos] in "-+0123456789.eE") pos++
        }
        return sign * value
    }

    /** Generické čtení hodnoty: Map / List / String / Double / Boolean / null. */
    fun readValue(): Any? = when (peek()) {
        '{' -> {
            val map = LinkedHashMap<String, Any?>()
            forEachObjectEntry { key -> map[key] = readValue() }
            map
        }
        '[' -> {
            val list = mutableListOf<Any?>()
            forEachArrayElement { list += readValue() }
            list
        }
        '"' -> readString()
        't' -> {
            expectLiteral("true")
            true
        }
        'f' -> {
            expectLiteral("false")
            false
        }
        'n' -> {
            expectLiteral("null")
            null
        }
        else -> readNumber()
    }

    fun skipValue() {
        when (peek()) {
            '{' -> forEachObjectEntry { skipValue() }
            '[' -> forEachArrayElement { skipValue() }
            '"' -> readString()
            't' -> expectLiteral("true")
            'f' -> expectLiteral("false")
            'n' -> expectLiteral("null")
            else -> readNumber()
        }
    }

    private fun expectLiteral(literal: String) {
        skipWhitespace()
        require(text.startsWith(literal, pos)) { "Neplatný JSON literál na pozici $pos." }
        pos += literal.length
    }

    private fun readNumber(): Double {
        skipWhitespace()
        val start = pos
        while (pos < length && text[pos] in "-+0123456789.eE") pos++
        require(pos > start) { "Neplatná JSON hodnota na pozici $pos." }
        return text.substring(start, pos).toDouble()
    }
}
