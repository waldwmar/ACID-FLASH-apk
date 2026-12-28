# ACID FLASH APK

Android aplikace úzce provázaná s desktopovou [ACID FLASH](https://github.com/waldwmar/ACID-FLASH-app).
Desktop je mozek pro flashování a servis, mobil je jeho dálkové ovládání, senzor a zálohovací agent
přímo v telefonu.

## Funkce

- **Vzhled jako desktop** – Matrix rain pozadí (animované/nehybné/vypnuto), písmo JetBrains Mono
  přibalené offline, glitch logo, každá sekce vlastní výrazná barva s plynule se posouvajícími
  odstíny, velké čitelné písmo, spodní navigace Domů / Záloha / Nástroje / Katalogy / PC.
- **Párování s PC** – QR kód z desktopu, seznam spárovaných PC, stav a notifikace operací,
  potvrzení citlivých operací na telefonu, vzdálené spuštění zálohy, bezdrátové ADB průvodce.
- **Domů** – informace o zařízení a HW diagnostika: dotyk, displej, senzory, vibrace,
  reproduktor, NFC, GPS, baterie, teplota.
- **Záloha** – bez rootu kontakty, SMS, hovory, seznam aplikací a soubory do balíčku
  s manifestem a SHA-256 hashi (stejný formát jako desktop), odeslání do PC;
  s rootem navíc Wi-Fi hesla.
- **Nástroje** – Shizuku integrace, terminál shell a logcat, APK správa a debloat
  s offline UAD katalogem, Magisk/KernelSU/APatch moduly, servisní protokol s poznámkami a fotkami.
- **Katalogy offline** – české návody, retro kódy a databáze modelů, galerie boot animací
  s animovanými náhledy, ROM zdroje pro vlastní model. Katalogy jsou stejné JSON soubory
  jako na desktopu a jdou aktualizovat z GitHubu.
- **Widget a rychlá dlaždice** zálohy.

## Požadavky

- Android 8.0 (API 26) a novější.
- Pro párování: desktopová ACID FLASH na stejné Wi-Fi síti.
- Shizuku a root jsou volitelné vrstvy; bez nich funguje záloha, diagnostika a katalogy.

## Sestavení

```bash
./gradlew assembleDebug      # debug APK
./gradlew assembleRelease    # release APK
```

Release podpis: keystore se nikdy neukládá do gitu. CI ho bere z GitHub Secrets
(`ACID_KEYSTORE_BASE64`, `ACID_KEYSTORE_PASSWORD`, `ACID_KEY_ALIAS`, `ACID_KEY_PASSWORD`),
lokálně z `keystore.properties`. Bez keystore se release podepíše debug klíčem (jen pro testování).

GitHub Actions: `android-build.yml` staví a testuje při každém pushi,
`release.yml` vydává podepsané APK do GitHub Release.

## Zásady

Žádné obcházení FRP, Activation Lock, MDM ani Knox zámků. Diagnostika, záloha vlastního
zařízení a oficiální cesty. Citlivé operace z PC se potvrzují na telefonu.

## Licence

GPL-3.0-only. Písmo JetBrains Mono pod SIL Open Font License 1.1 (viz `docs/JetBrainsMono-OFL.txt`).
