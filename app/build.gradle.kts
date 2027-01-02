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
        minSdk = 26
        targetSdk = 35
        versionCode = 502
        versionName = "0.5.2"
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
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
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
// nevezme jako aktualizaci jiné varianty. Základ se násobí deseti
// (0.5.1 = 501 -> 501x), takže další verze (502 -> 502x) je vždy vyšší
// než všechny varianty předchozí.
val abiVersionCodes = mapOf(
    "armeabi-v7a" to 1,
    "arm64-v8a" to 2,
    "x86_64" to 3,
)
android.applicationVariants.all {
    outputs.all {
        val abi = filters.find { it.filterType == "ABI" }?.identifier
        val base = android.defaultConfig.versionCode ?: 1
        (this as com.android.build.gradle.api.ApkVariantOutput).versionCodeOverride = base * 10 + (abiVersionCodes[abi] ?: 0)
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
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // QR skenování a generování (párování s PC, servisní štítky)
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Animované náhledy boot animací (GIF)
    implementation("io.coil-kt:coil-compose:2.7.0")
    implementation("io.coil-kt:coil-gif:2.7.0")
    // Shizuku API (volitelná vrstva oprávnění)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    testImplementation("junit:junit:4.13.2")
}
    
