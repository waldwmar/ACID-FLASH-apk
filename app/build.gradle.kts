import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Release podpis: keystore se nikdy neukládá do gitu.
// CI ho předá přes proměnné prostředí (GitHub Secrets), lokálně přes keystore.properties.
val keystoreProps = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
fun signingValue(name: String): String? =
    System.getenv(name) ?: keystoreProps.getProperty(name)

android {
    namespace = "cz.acidflash.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "cz.acidflash.app"
        // Výchozí hodnoty přepisují product flavors níže podle Androidu.
        minSdk = 23
        targetSdk = 35
        multiDexEnabled = true
        versionCode = 600
        versionName = "0.6.0"
        vectorDrawables { useSupportLibrary = true }
    }

    signingConfigs {
        create("release") {
            val store = signingValue("ACID_KEYSTORE_PATH")
            if (store != null) {
                storeFile = file(store)
                storePassword = signingValue("ACID_KEYSTORE_PASSWORD")
                keyAlias = signingValue("ACID_KEY_ALIAS")
                keyPassword = signingValue("ACID_KEY_PASSWORD")
            }
        }
    }

    // Přehledné sestavení podle verze Androidu. Uživatel si v Release
    // vybere řádek podle svého Androidu a architektury (viz README).
    // legacy: Android 6–7, standard: Android 8–15, modern: Android 16–17.
    flavorDimensions += "android"
    productFlavors {
        create("legacy") {
            dimension = "android"
            minSdk = 23
            targetSdk = 28
            versionNameSuffix = "-android6-7-legacy"
            buildConfigField("String", "ANDROID_RANGE", "\"Android 6-7 (API 23-25)\"")
        }
        create("standard") {
            dimension = "android"
            minSdk = 26
            targetSdk = 35
            versionNameSuffix = "-android8-15-standard"
            buildConfigField("String", "ANDROID_RANGE", "\"Android 8-15 (API 26-35)\"")
        }
        create("modern") {
            dimension = "android"
            // Android 16 = API 36, Android 17 = API 37. Sestavení zatím
            // cílí na API 35 (AGP 8.7.3 neumí compileSdk 37), na Androidu
            // 16/17 běží v režimu kompatibility; minSdk zaručí, že se
            // moderní varianta nenainstaluje na starší telefon omylem.
            minSdk = 36
            targetSdk = 35
            versionNameSuffix = "-android16-17-modern"
            buildConfigField("String", "ANDROID_RANGE", "\"Android 16-17 (API 36-37)\"")
        }
    }

    buildTypes {
        release {
            // v0.5.0 padala na telefonu hned po spuštění. Dokud není
            // ověřeno na fyzickém zařízení, release se neminifikuje ani
            // nezkracují zdroje – R8/shrink jsou hlavní podezřelí a
            // větší APK je menší zlo než nefunkční aplikace.
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Bez keystore ze Secrets se release podepíše debug klíčem (jen pro testování).
            signingConfig = if (signingValue("ACID_KEYSTORE_PATH") != null) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
        }
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
    }

    // Instalační APK podle architektury telefonu + univerzální varianta.
    // Každý split nese jen nativní knihovny svého ABI (pokud je závislosti
    // mají), univerzální obsahuje všechny. Názvy souborů v release:
    // ACID-FLASH-<verze>-arm64-v8a.apk / -armeabi-v7a.apk / -x86_64.apk /
    // -universal.apk (viz .github/workflows/release.yml).
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a", "x86_64")
            isUniversalApk = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // Java 8+ API (java.util.Base64 aj.) i na Androidu 6.
        isCoreLibraryDesugaringEnabled = true
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    androidResources {
        // Už zkomprimovaná data v assets se nemají znovu komprimovat.
        // Katalogy jsou .gzip (ne .gz, to AGP při balení rozbalí).
        noCompress += listOf("gzip", "gz")
    }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    }
}

// Každá ABI varianta musí mít vlastní versionCode, jinak ji Android
// nevezme jako aktualizaci jiné varianty. Základ se násobí stem
// (0.6.0 = 600 -> 600xx), takže další verze (601 -> 601xx) je vždy vyšší
// než všechny varianty předchozí.
val abiVersionCodes = mapOf(
    "armeabi-v7a" to 1,
    "arm64-v8a" to 2,
    "x86_64" to 3,
)
val flavorVersionCodes = mapOf("legacy" to 1, "standard" to 2, "modern" to 3)
android.applicationVariants.all {
    val flavorCode = flavorVersionCodes[flavorName] ?: 0
    outputs.all {
        val abi = filters.find { it.filterType == "ABI" }?.identifier
        val base = android.defaultConfig.versionCode ?: 1
        // např. 0.6.0 legacy arm64 = 60012, standard universal = 60020
        (this as com.android.build.gradle.api.ApkVariantOutput).versionCodeOverride =
            base * 100 + flavorCode * 10 + (abiVersionCodes[abi] ?: 0)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    // Ikony spodní navigace jsou vlastní vektory (ui/AcidIcons.kt).
    // material-icons-extended obsahovala tisíce ikon kvůli sedmi
    // použitým a zbytečně nafukovala APK; bez minifikace (viz výše)
    // je odstranění závislosti bezpečné zmenšení bez rizika pádu.
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // QR skenování: zxing:core 3.4 vyžaduje API 24+, legacy proto 3.3.0.
    "legacyImplementation"("com.journeyapps:zxing-android-embedded:4.3.0") {
        isTransitive = false
    }
    "legacyImplementation"("com.google.zxing:core:3.3.0")
    "standardImplementation"("com.journeyapps:zxing-android-embedded:4.3.0")
    "modernImplementation"("com.journeyapps:zxing-android-embedded:4.3.0")
    // Animované náhledy boot animací (GIF)
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    // Shizuku API (volitelná vrstva oprávnění)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
}
