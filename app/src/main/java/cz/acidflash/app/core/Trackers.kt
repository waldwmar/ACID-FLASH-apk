package cz.acidflash.app.core

import android.content.Context
import android.content.pm.ApplicationInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/** Známý sledovač (tracker SDK) a jeho signatury v DEX kódu aplikace. */
data class TrackerSig(
    val name: String,
    val company: String,
    val category: String,
    val signatures: List<String>,
)

/**
 * Vestavěný offline seznam známých trackerů.
 * Detekce hledá signatury balíčků SDK přímo v DEX souborech aplikace
 * (stejný princip jako Exodus Privacy) – nic se nikam neposílá.
 */
val TRACKERS: List<TrackerSig> = listOf(
    // Reklama
    TrackerSig("Google AdMob", "Google", "Reklama", listOf("com/google/android/gms/ads")),
    TrackerSig("Google Ad Manager / DoubleClick", "Google", "Reklama",
        listOf("com/google/android/gms/ads/doubleclick", "com/doubleclick")),
    TrackerSig("Meta Audience Network", "Meta", "Reklama", listOf("com/facebook/ads")),
    TrackerSig("AppLovin", "AppLovin", "Reklama", listOf("com/applovin")),
    TrackerSig("Unity Ads", "Unity", "Reklama",
        listOf("com/unity3d/ads", "com/unity3d/services/ads")),
    TrackerSig("ironSource", "ironSource", "Reklama", listOf("com/ironsource")),
    TrackerSig("Vungle / Liftoff", "Liftoff", "Reklama", listOf("com/vungle")),
    TrackerSig("Chartboost", "Chartboost", "Reklama", listOf("com/chartboost")),
    TrackerSig("AdColony", "Digital Turbine", "Reklama", listOf("com/adcolony")),
    TrackerSig("Tapjoy", "Tapjoy", "Reklama", listOf("com/tapjoy")),
    TrackerSig("InMobi", "InMobi", "Reklama", listOf("com/inmobi")),
    TrackerSig("Flurry Ads", "Yahoo", "Reklama", listOf("com/flurry/android/ads")),
    TrackerSig("StartApp", "Start.io", "Reklama", listOf("com/startapp")),
    TrackerSig("Mintegral", "Mintegral", "Reklama", listOf("com/mbridge")),
    TrackerSig("Pangle", "ByteDance", "Reklama", listOf("com/bytedance/sdk/openadsdk")),
    TrackerSig("Huawei Ads", "Huawei", "Reklama", listOf("com/huawei/hms/ads")),
    TrackerSig("Yandex Ads", "Yandex", "Reklama", listOf("com/yandex/mobile/ads")),
    TrackerSig("Smaato", "Smaato", "Reklama", listOf("com/smaato")),
    TrackerSig("PubMatic", "PubMatic", "Reklama", listOf("com/pubmatic")),
    TrackerSig("Criteo", "Criteo", "Reklama", listOf("com/criteo")),
    TrackerSig("Amazon Ads", "Amazon", "Reklama", listOf("com/amazon/device/ads")),
    // Analytika
    TrackerSig("Google Analytics", "Google", "Analytika",
        listOf("com/google/android/gms/analytics", "com/google/firebase/analytics")),
    TrackerSig("Google Tag Manager", "Google", "Analytika",
        listOf("com/google/android/gms/tagmanager")),
    TrackerSig("Meta App Events", "Meta", "Analytika", listOf("com/facebook/appevents")),
    TrackerSig("Amplitude", "Amplitude", "Analytika", listOf("com/amplitude")),
    TrackerSig("Mixpanel", "Mixpanel", "Analytika", listOf("com/mixpanel")),
    TrackerSig("Segment", "Twilio", "Analytika", listOf("com/segment/analytics")),
    TrackerSig("Flurry Analytics", "Yahoo", "Analytika", listOf("com/flurry/android/FlurryAgent")),
    TrackerSig("Yandex AppMetrica", "Yandex", "Analytika",
        listOf("com/yandex/metrica", "io/appmetrica")),
    TrackerSig("Adobe Analytics", "Adobe", "Analytika", listOf("com/adobe/marketing")),
    TrackerSig("Tealium", "Tealium", "Analytika", listOf("com/tealium")),
    TrackerSig("Countly", "Countly", "Analytika", listOf("ly/count/android")),
    TrackerSig("Matomo", "Matomo", "Analytika", listOf("org/matomo")),
    TrackerSig("PostHog", "PostHog", "Analytika", listOf("com/posthog")),
    TrackerSig("Umeng", "Alibaba", "Analytika", listOf("com/umeng")),
    TrackerSig("TalkingData", "TalkingData", "Analytika", listOf("com/talkingdata")),
    TrackerSig("Sensors Analytics", "Sensors Data", "Analytika", listOf("com/sensorsdata")),
    TrackerSig("GrowingIO", "GrowingIO", "Analytika", listOf("com/growingio")),
    TrackerSig("Heap", "Heap", "Analytika", listOf("com/heapanalytics")),
    TrackerSig("Pendo", "Pendo", "Analytika", listOf("sdk/pendo/io")),
    TrackerSig("Microsoft Clarity", "Microsoft", "Analytika", listOf("com/microsoft/clarity")),
    // Atribuce a marketing
    TrackerSig("AppsFlyer", "AppsFlyer", "Atribuce", listOf("com/appsflyer")),
    TrackerSig("Adjust", "Adjust", "Atribuce", listOf("com/adjust/sdk")),
    TrackerSig("Branch", "Branch", "Atribuce", listOf("io/branch")),
    TrackerSig("Kochava", "Kochava", "Atribuce", listOf("com/kochava")),
    TrackerSig("Singular", "Singular", "Atribuce", listOf("com/singular/sdk")),
    TrackerSig("Braze", "Braze", "Marketing", listOf("com/braze", "com/appboy")),
    TrackerSig("OneSignal", "OneSignal", "Push / marketing", listOf("com/onesignal")),
    TrackerSig("CleverTap", "CleverTap", "Marketing", listOf("com/clevertap")),
    TrackerSig("MoEngage", "MoEngage", "Marketing", listOf("com/moengage")),
    TrackerSig("WebEngage", "WebEngage", "Marketing", listOf("com/webengage")),
    TrackerSig("Leanplum", "Leanplum", "Marketing", listOf("com/leanplum")),
    TrackerSig("Iterable", "Iterable", "Marketing", listOf("com/iterable")),
    TrackerSig("Airship", "Airship", "Push / marketing", listOf("com/urbanairship")),
    TrackerSig("Pushwoosh", "Pushwoosh", "Push / marketing", listOf("com/pushwoosh")),
    TrackerSig("Salesforce Marketing Cloud", "Salesforce", "Marketing",
        listOf("com/salesforce/marketingcloud")),
    TrackerSig("Customer.io", "Customer.io", "Marketing", listOf("io/customer")),
    TrackerSig("Firebase Cloud Messaging", "Google", "Push",
        listOf("com/google/firebase/messaging")),
    TrackerSig("Huawei Push", "Huawei", "Push", listOf("com/huawei/hms/push")),
    TrackerSig("Xiaomi Push", "Xiaomi", "Push", listOf("com/xiaomi/push")),
    // Pády a výkon
    TrackerSig("Firebase Crashlytics", "Google", "Pády",
        listOf("com/google/firebase/crashlytics", "com/crashlytics")),
    TrackerSig("Sentry", "Sentry", "Pády", listOf("io/sentry")),
    TrackerSig("Bugsnag", "Bugsnag", "Pády", listOf("com/bugsnag")),
    TrackerSig("Instabug", "Instabug", "Pády", listOf("com/instabug")),
    TrackerSig("New Relic", "New Relic", "Výkon", listOf("com/newrelic")),
    TrackerSig("Datadog", "Datadog", "Výkon", listOf("com/datadog")),
    TrackerSig("Microsoft App Center", "Microsoft", "Pády / analytika",
        listOf("com/microsoft/appcenter")),
    TrackerSig("Rollbar", "Rollbar", "Pády", listOf("com/rollbar")),
    TrackerSig("Raygun", "Raygun", "Pády", listOf("com/mindscapehq")),
    TrackerSig("Tencent Bugly", "Tencent", "Pády", listOf("com/tencent/bugly")),
    TrackerSig("ACRA", "ACRA", "Pády", listOf("org/acra")),
    // Záznam obrazovky a chování
    TrackerSig("Hotjar", "Hotjar", "Záznam chování", listOf("com/hotjar")),
    TrackerSig("FullStory", "FullStory", "Záznam chování", listOf("com/fullstory")),
    TrackerSig("LogRocket", "LogRocket", "Záznam chování", listOf("com/logrocket")),
    TrackerSig("Smartlook", "Smartlook", "Záznam chování", listOf("com/smartlook")),
    TrackerSig("UXCam", "UXCam", "Záznam chování", listOf("com/uxcam")),
)

/**
 * Aho-Corasick vyhledávání více signatur najednou v proudu bajtů.
 * Stav se drží mezi bloky, takže signatura může být přes hranici bloku.
 */
class SignatureScanner(signatures: List<Pair<String, String>>) {
    private class Node {
        val next = mutableMapOf<Byte, Int>()
        var fail = 0
        val output = mutableSetOf<String>()
    }

    private val nodes = mutableListOf(Node())
    private var state = 0
    val found = mutableSetOf<String>()

    init {
        for ((tracker, signature) in signatures) {
            var node = 0
            for (byte in signature.toByteArray(Charsets.UTF_8)) {
                val next = nodes[node].next.getOrPut(byte) {
                    nodes += Node()
                    nodes.lastIndex
                }
                node = next
            }
            nodes[node].output += tracker
        }
        // Odkazy na selhání (BFS).
        val queue = ArrayDeque<Int>()
        for ((_, child) in nodes[0].next) {
            nodes[child].fail = 0
            queue.add(child)
        }
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            for ((byte, child) in nodes[node].next) {
                var fail = nodes[node].fail
                while (fail != 0 && byte !in nodes[fail].next) fail = nodes[fail].fail
                nodes[child].fail = nodes[fail].next[byte] ?: 0
                nodes[child].output += nodes[nodes[child].fail].output
                queue.add(child)
            }
        }
    }

    fun feed(bytes: ByteArray, length: Int = bytes.size) {
        for (i in 0 until length) {
            val byte = bytes[i]
            while (state != 0 && byte !in nodes[state].next) state = nodes[state].fail
            state = nodes[state].next[byte] ?: 0
            if (nodes[state].output.isNotEmpty()) found += nodes[state].output
        }
    }
}

/** Čistá detekce v bajtech (pro unit testy i sken DEX). */
fun scanBytesForTrackers(bytes: ByteArray): Set<String> {
    val scanner = SignatureScanner(
        TRACKERS.flatMap { tracker -> tracker.signatures.map { tracker.name to it } }
    )
    scanner.feed(bytes)
    return scanner.found
}

data class AppTrackers(
    val packageName: String,
    val label: String,
    val trackers: List<TrackerSig>,
    val scannedAt: Long,
)

object TrackerScan {
    private fun prefs(context: Context) =
        context.getSharedPreferences("tracker_cache", Context.MODE_PRIVATE)

    private fun newScanner() = SignatureScanner(
        TRACKERS.flatMap { tracker -> tracker.signatures.map { tracker.name to it } }
    )

    /** Naskenuje DEX soubory aplikace (base.apk + split APK). */
    fun scanApp(context: Context, packageName: String): AppTrackers {
        val pm = context.packageManager
        val info = pm.getApplicationInfo(packageName, 0)
        val label = pm.getApplicationLabel(info).toString()
        val scanner = newScanner()
        val apkPaths = listOf(info.sourceDir) + (info.splitSourceDirs?.toList() ?: emptyList())
        val buffer = ByteArray(256 * 1024)
        for (path in apkPaths) {
            runCatching {
                ZipFile(File(path)).use { zip ->
                    val dexEntries = zip.entries().toList()
                        .filter { it.name.endsWith(".dex") }
                    for (entry in dexEntries) {
                        zip.getInputStream(entry).use { stream ->
                            while (true) {
                                val read = stream.read(buffer)
                                if (read <= 0) break
                                scanner.feed(buffer, read)
                            }
                        }
                    }
                }
            }
        }
        val found = TRACKERS.filter { it.name in scanner.found }
        val result = AppTrackers(packageName, label, found, System.currentTimeMillis())
        cache(context, info, result)
        return result
    }

    private fun versionCode(info: ApplicationInfo, context: Context): Long =
        runCatching {
            val pkg = context.packageManager.getPackageInfo(info.packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) pkg.longVersionCode
            else @Suppress("DEPRECATION") pkg.versionCode.toLong()
        }.getOrDefault(0L)

    private fun cache(context: Context, info: ApplicationInfo, result: AppTrackers) {
        val names = JSONArray()
        result.trackers.forEach { names.put(it.name) }
        val entry = JSONObject()
            .put("label", result.label)
            .put("version", versionCode(info, context))
            .put("time", result.scannedAt)
            .put("trackers", names)
        prefs(context).edit().putString(result.packageName, entry.toString()).apply()
    }

    /** Uložené výsledky z minulých skenů (jen pro stále nainstalované aplikace). */
    fun cachedResults(context: Context): List<AppTrackers> {
        val byName = TRACKERS.associateBy { it.name }
        return prefs(context).all.mapNotNull { (pkg, raw) ->
            val o = runCatching { JSONObject(raw as String) }.getOrNull() ?: return@mapNotNull null
            val names = o.optJSONArray("trackers") ?: JSONArray()
            AppTrackers(
                packageName = pkg,
                label = o.optString("label", pkg),
                trackers = List(names.length()) { names.optString(it) }
                    .mapNotNull { byName[it] },
                scannedAt = o.optLong("time"),
            )
        }.sortedByDescending { it.trackers.size }
    }

    /** Sken všech uživatelských (volitelně i systémových) aplikací s průběhem. */
    fun scanAll(
        context: Context,
        includeSystem: Boolean,
        onProgress: (done: Int, total: Int, label: String) -> Unit,
    ): List<AppTrackers> {
        val apps = AppPermissions.listApps(context, includeSystem)
            .filter { it.packageName != context.packageName }
        val results = mutableListOf<AppTrackers>()
        apps.forEachIndexed { index, app ->
            onProgress(index, apps.size, app.label)
            runCatching { scanApp(context, app.packageName) }
                .onSuccess { results += it }
        }
        onProgress(apps.size, apps.size, "")
        return results.sortedByDescending { it.trackers.size }
    }
}
