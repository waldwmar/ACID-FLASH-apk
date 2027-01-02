# ACID FLASH APK

Android aplikace úzce provázaná s desktopovou [ACID FLASH](https://github.com/waldwmar/ACID-FLASH-app).
Desktop je mozek pro flashování a servis, mobil je jeho dálkové ovládání, senzor a zálohovací agent
přímo v telefonu.

## Které APK stáhnout

Release obsahuje čtyři instalační soubory podle architektury telefonu:

- `ACID-FLASH-<verze>-arm64-v8a.apk` – skoro všechny dnešní telefony (64bit ARM)
- `ACID-FLASH-<verze>-armeabi-v7a.apk` – starší 32bit ARM telefony
- `ACID-FLASH-<verze>-x86_64.apk` – emulátory a x86 zařízení
- `ACID-FLASH-<verze>-universal.apk` – univerzální, funguje všude; když si nejsi jistý, stáhni tuhle

Aktualizace uvnitř aplikace si správnou variantu pro tvůj telefon vybere sama.

## Funkce

- **Vzhled jako desktop** – Matrix rain pozadí (animované/nehybné/vypnuto), písmo JetBrains Mono
  přibalené offline, glitch logo, každá sekce vlastní výrazná barva s plynule se posouvajícími
  odstíny, velké čitelné písmo, spodní navigace Domů / Záloha / Nástroje / Katalogy / PC / Expert / Servis (interaktivní shell, vlastní příkazy, logcat filtr/export, ovládání a detaily druhého telefonu, chmod, detaily aplikací, zálohy s prohlížením/rozbalením/obnovou, snímky obrazovky, živý screencast a záznam videa, bezdrátové ADB s libovolným portem).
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
- **Expert** – vlastní makra pro shell/Shizuku/root s historií, plánované úlohy
  a automatická záloha podle rozvrhu do aktivního PC nebo na úložiště, správa oprávnění
  a App Ops, offline přehled trackerů v aplikacích, aktualizace katalogů i aplikace
  z GitHubu jedním kliknutím, více spárovaných PC s aktivním, historie záloh
  a záloha/obnova nastavení aplikace (JSON).
- **Propojení PC↔telefon** – obousměrný přenos souborů, APK fronta z PC, záloha
  a obnova oběma směry, průběh a potvrzení operací na telefonu, sdílená historie,
  vzdálené spuštění zálohy/instalace/debloatu/rebootu z telefonu.
- **Servis (druhý telefon)** – telefon jako servisní stanice přes USB OTG:
  vlastní ADB a fastboot klient, shell a logcat druhého telefonu, správce souborů,
  instalace APK, debloat, reboot do recovery/bootloaderu, sideload, flash
  recovery/boot jen na odemčeném bootloaderu s potvrzením, diagnostika, záloha
  druhého telefonu a migrace telefon→telefon, bezdrátové ADB, servisní protokol,
  ROM/recovery katalogy podle zařízení. Žádné obcházení zámků účtů/FRP.
- **Obsah / Přenos / Systém** – správa obsahu druhého telefonu (procesy,
  kontakty a duplicity, SMS, galerie/hudba/vyzvánění/tapety, přesun na SD,
  čištění místa, převod obrázků), přenos telefon–telefon jedním kliknutím
  vč. WhatsAppu, selektivní záloha/obnova po kategoriích, obnova smazaných
  dat z koše a záloh, bezpečné vymazání před prodejem, bezdrátová záloha
  jen na Wi-Fi, aktualizace a oprava systému oficiální cestou, zrcadlení
  obrazovky s ovládáním, virtuální poloha a správce hesel ze zálohy.
- **iDroid** – průvodce spuštěním iOS na Androidu (projekt tiann/iDroid,
  GPL-3.0): kontrola požadavků, stažení oficiálního release APK z GitHubu
  s ověřením SHA-256, návod na firmware ze serverů Apple, .ipa a sdílenou
  složku. Work in progress, aplikace z App Store nefungují.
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
