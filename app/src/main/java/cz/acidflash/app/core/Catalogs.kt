package cz.acidflash.app.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.util.zip.GZIPInputStream

/** Offline katalogy sdílené s desktopem (stejné JSON soubory v assets/catalogs). */
object Catalogs {
    private val cache = mutableMapOf<String, String>()

    fun read(context: Context, name: String): String = cache.getOrPut(name) {
        // Aktualizovaný katalog má přednost před přibaleným.
        val updated = File(context.filesDir, "catalogs/$name")
        when {
            updated.exists() -> updated.readText()
            name.endsWith(".gz") -> GZIPInputStream(
                // V assets je soubor jako .gzip: .gz AGP při balení rozbalí
                // a příponu odstraní, takže by se nenašel.
                context.assets.open("catalogs/" + name.replace(".gz", ".gzip"))
            ).bufferedReader().readText()
            else -> context.assets.open("catalogs/$name").bufferedReader().readText()
        }
    }

    fun json(context: Context, name: String): JSONObject = JSONObject(read(context, name))

    /** Aktualizace katalogů z GitHubu desktopového repozitáře. */
    fun updateFromGitHub(context: Context): String {
        val base = "https://raw.githubusercontent.com/waldwmar/ACID-FLASH-app/main/" +
            "ACID-Flash/src/core/data/"
        val names = listOf(
            "guide_catalog.json", "retro_codes.json", "tool_catalog.json",
            "recovery_catalog.json", "rom_sources.json", "phone_backup_catalog.json",
        )
        val dir = File(context.filesDir, "catalogs").apply { mkdirs() }
        var ok = 0
        val errors = mutableListOf<String>()
        for (name in names) {
            try {
                val text = URL(base + name).openStream().bufferedReader().readText()
                JSONObject(text) // ověření, že je to platný JSON
                File(dir, name).writeText(text)
                cache.remove(name)
                ok++
            } catch (e: Exception) {
                errors += "$name: ${e.message}"
            }
        }
        return "Aktualizováno $ok/${names.size} katalogů." +
            if (errors.isEmpty()) "" else "\n" + errors.joinToString("\n")
    }
}

data class Guide(
    val name: String,
    val description: String,
    val steps: List<String>,
    val concepts: String,
    val troubleshooting: String,
)

fun loadGuides(context: Context): List<Guide> {
    val guides = Catalogs.json(context, "guide_catalog.json").getJSONObject("guides")
    return guides.keys().asSequence().map { name ->
        val g = guides.getJSONObject(name)
        val steps = g.optJSONArray("steps") ?: JSONArray()
        Guide(
            name = name,
            description = g.optString("description"),
            steps = List(steps.length()) { steps.optString(it) },
            concepts = g.optString("concepts"),
            troubleshooting = g.optString("troubleshooting"),
        )
    }.toList()
}

data class RetroCode(
    val brand: String,
    val code: String,
    val title: String,
    val risk: Int,
    val policy: String,
)

fun loadRetroCodes(context: Context): List<RetroCode> {
    val arr = Catalogs.json(context, "retro_codes.json").optJSONArray("codes") ?: JSONArray()
    return List(arr.length()) { i ->
        val o = arr.optJSONObject(i) ?: JSONObject()
        RetroCode(
            brand = o.optString("brand"),
            code = o.optString("code"),
            title = o.optString("title", o.optString("description")),
            risk = o.optInt("risk"),
            policy = o.optString("policy"),
        )
    }
}

fun loadRetroModels(context: Context): List<JSONObject> {
    val root = JSONObject(Catalogs.read(context, "retro_models.json.gz"))
    val arr = root.optJSONArray("models") ?: JSONArray()
    return List(arr.length()) { arr.optJSONObject(it) ?: JSONObject() }
}

/** UAD katalog pro debloat: package -> (název, doporučení). */
fun loadUad(context: Context): Map<String, Pair<String, String>> {
    val root = Catalogs.json(context, "uad_lists.json")
    val result = mutableMapOf<String, Pair<String, String>>()
    fun walk(obj: JSONObject) {
        for (key in obj.keys()) {
            val v = obj.opt(key)
            when (v) {
                is JSONObject -> {
                    if (v.has("description") || v.has("removal")) {
                        result[key] = v.optString("description") to v.optString("removal")
                    } else walk(v)
                }
                is JSONArray -> for (i in 0 until v.length()) {
                    val item = v.optJSONObject(i) ?: continue
                    val id = item.optString("id", item.optString("package"))
                    if (id.isNotEmpty()) {
                        result[id] = item.optString("description") to item.optString("removal")
                    }
                }
            }
        }
    }
    walk(root)
    return result
}

data class BootAnim(val id: String, val title: String, val previewAsset: String)

fun loadBootAnimations(context: Context): List<BootAnim> {
    val text = context.assets.open("boot_previews/manifest.json").bufferedReader().readText()
    val root = JSONObject(text)
    val arr = root.optJSONArray("animations") ?: JSONArray()
    return List(arr.length()) { i ->
        val o = arr.optJSONObject(i) ?: JSONObject()
        BootAnim(
            id = o.optString("id"),
            title = o.optString("name", o.optString("title", o.optString("id"))),
            previewAsset = "boot_previews/" + o.optString("preview", o.optString("id") + "_preview.gif"),
        )
    }
}
