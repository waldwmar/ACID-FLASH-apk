# Architektura ACID FLASH APK

- Kotlin + Jetpack Compose, minSdk 26, targetSdk 35, JDK 17, Gradle 8.11.1, AGP 8.7.3.
- Jednomodulový projekt `:app`, balíček `cz.acidflash.app`.
  - `core/Theme.kt` – Matrix rain, barvy sekcí s barevným cyklem, JetBrains Mono.
  - `core/Catalogs.kt` – offline JSON katalogy sdílené s desktopem + aktualizace z GitHubu.
  - `core/Pairing.kt` – QR párování, uložená PC, HTTP klient desktopového serveru.
  - `core/Backup.kt` – záloha bez rootu i s rootem (Wi-Fi hesla), balíček s manifestem a hashi.
  - `core/Shell.kt` – shell / Shizuku / root, logcat.
  - `core/DeviceInfo.kt`, `core/Notifications.kt`.
  - `ui/` – obrazovky Domů, Záloha, Nástroje, Katalogy, PC + widget a rychlá dlaždice.
- Komunikace s desktopem: HTTP v místní síti, token v hlavičce `X-Acid-Token`,
  desktopový modul `src/core/mobile_pairing.py` v ACID-FLASH-app.
  Citlivé operace čekají na potvrzení na telefonu.
- Podpis: keystore jen v GitHub Secrets / `keystore.properties`, nikdy v gitu.
- F-Droid metadata v `fastlane/metadata/android/cs-CZ/`; aplikace nemá Google služby.
