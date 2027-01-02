# Changelog

## Unreleased
- Menší APK bez minifikace: odstraněna závislost material-icons-extended (tisíce ikon kvůli sedmi použitým ve spodní navigaci), ikony jsou teď vlastní vektorové tvary v ui/AcidIcons.kt. Minifikace ani shrink zdrojů se dál nepoužívají.
- Odolnější otevírání offline katalogů: AndroidDatabase i Catalogs zkouší postupně .gzip -> .gz -> rozbalený .json a gzip poznají podle magic bajtů, takže TAC ani ostatní katalogy nespadnou, kdyby AGP při balení soubor rozbalil/přejmenoval. CI i release workflow ověřují přítomnost catalogs/*.gzip (vč. tac.json.gzip) v repozitáři i uvnitř hotového APK.
- Legacy sestavení (Android 6–7) má v manifestu uses-sdk tools:overrideLibrary pro rikka.shizuku.provider a rikka.shizuku.api, aby manifest merger variantu s minSdk 23 neodmítl. Lokální verze sladěna s vydanou 0.6.0 (versionCode 600).
- Bezpečnost dat a sítě: aplikace se už nezálohuje do cloudu ani nepřenáší na nový telefon (`allowBackup=false` + backup/data-extraction pravidla vylučující vše), takže párovací tokeny k PC ani ADB klíč přes systémovou zálohu neopustí telefon; po přeinstalaci je potřeba znovu spárovat, případně obnovit vlastní export nastavení. Explicitní network security config: HTTP zůstává jen pro párování s vlastním PC v LAN/VPN/USB tunelu (config neumí privátní IP rozsahy, veřejné HTTP odmítá kód, veřejné zdroje jsou pevně HTTPS), pro HTTPS se věří jen systémovým CA. Příprava release podpisu vlastním klíčem: návod docs/RELEASE_SIGNING.md (vytvoření keystore majitelem, záloha, GitHub Secrets, přechod z debug klíče = jednorázová přeinstalace), vzor keystore.properties.example a rozšířený .gitignore. Žádný keystore ani secret zatím nevznikl, vydání jsou dál podepsaná debug klíčem.
- Sestavení podle verze Androidu: legacy pro Android 6–7 (API 23–25), standard pro Android 8–15 a modern pro Android 16–17, každé ve čtyřech architekturách (12 APK v release s názvem ACID-FLASH-<verze>-<android>-<architektura>.apk). Legacy používá zxing:core 3.3.0, core library desugaring a nemá rychlou dlaždici; aktualizátor vybírá přesnou variantu podle Androidu i ABI.
- Instalační APK rozdělená podle architektury telefonu: release nově obsahuje arm64-v8a, armeabi-v7a, x86_64 a univerzální variantu s jasnými názvy souborů. Aktualizace uvnitř aplikace vybírá variantu podle ABI telefonu, jinak univerzální.
- Oprava pádu hned po spuštění (v0.5.0 na telefonu nešla spustit): release build se už neminifikuje ani nezkracují zdroje (R8/shrink byli hlavní podezřelí, větší APK je menší zlo), Shizuku provider při startu neinicializuje Sui, keep pravidla pro skutečné balíčky rikka.shizuku/moe.shizuku, startovací kód (notifikace, preference, senzory, Matrix rain) je ošetřený proti výjimkám.
- Opravené offline katalogy .gz: AGP je při balení rozbaloval a odstraňoval příponu, takže Databáze Android a retro modely by na zařízení nenašly soubor. Assety jsou teď .gzip a kód je tak otevírá.

## 0.5.0
- Propojení s Windows aplikací všemi cestami (nová záložka Propojení PC v Servisu): USB přes adb reverse, Wi-Fi LAN, Bluetooth RFCOMM, QR párování a vzdáleně přes internet (Tailscale/WireGuard/relay/HTTPS s tokenem); soubory a schránka oběma směry, notifikace/SMS na PC, ovládání PC, zrcadlení, zálohy do PC, průběh operací s potvrzením, najít telefon, baterie a příkazy z povoleného seznamu. Desktop endpointy nad rámec protokolu 2 se sladí později.
- Nová záložka iPhone a iPad: offline databáze 92 modelů, detekce Apple zařízení přes OTG (VID/PID režimy normal/recovery/DFU), vlastní usbmuxd/lockdownd klient v Kotlinu, návod na spárování Důvěřovat, fotky přes PTP/MTP, návody na zálohu, aplikace a zrcadlení. Žádné obcházení Activation Lock.
- Databáze Android zařízení offline i online (nová záložka Databáze Android): přibalená data z desktopu (55 193 zařízení, 812 specifikací, 277 523 TAC, USB VID/PID a režimy), hledání modelů a specifikací, TAC z IMEI, ROM/recovery odkazy pro zařízení a online aktualizace z GitHubu s ověřením SHA-256.
- Boot animace totožná s Windows verzí (nová záložka Boot animace v Servisu): galerie 25 animací s náhledy a přibalenými ZIPy, vlastní soubor v libovolném formátu (obrázek/GIF/WebP/APNG/video/bootanimation.zip), automatický návrh podle zařízení (rozlišení, RAM, čip), instalace na tento telefon i druhý telefon přes OTG/ADB systemless Magisk/KernelSU/APatch modulem se zálohou a obnovením původní animace, export Xiaomi .mtz a Magisk modulu, Samsung QMG návod s exportem snímků pro Theme Designer.
- Vzdálená bezdrátová klávesnice a myš (nová záložka Klávesnice v Servisu): psaní textu, klávesy vč. F1–F12 a modifikátorů a dotyková plocha pro připojené zařízení přes ADB (OTG i Wi-Fi), instalace pomocné IME aplikace do připojeného zařízení pro diakritiku/unicode a LAN server s tokenem pro psaní z prohlížeče jiného zařízení v stejné Wi-Fi.

- Nové větve Magisk, TWRP, OrangeFox, Root, BusyBox a Termux v Servisu: funkce a databáze z offline katalogů, všechny dostupné moduly (offline katalog + online Magisk Modules Alt Repo, stažení a instalace na tento i druhý telefon, zapnutí/vypnutí/odebrání modulů), automatizované plány instalace recovery podle codename, automatizační skripty a české návody. BusyBox: katalog 390 appletů se spuštěním lokálně i na druhém telefonu. Termux pečlivě: katalog 129 balíčků podle kategorií s instalací přes RUN_COMMAND, 54 příkazů vč. Termux:API, 12 automatizačních skriptů (uložení i spuštění), addony a české návody.

## 0.4.0
- Balíček 1 Správa obsahu (nová záložka Obsah v Servisu, vlastní implementace podle vzoru MobileGo/MoboPlay/HiSuite a sledování procesů z Bugjaegeru): procesy druhého telefonu s ukončením, kontakty s hledáním duplicit a importem/exportem vCard, SMS správa a odesílání, galerie fotek/videí, hudba, vyzvánění a tapety (místní i druhý telefon), přesun aplikací na SD kartu, čištění místa a velké soubory, převod obrázků JPEG/PNG/WebP vestavěným kodekem (video/hudba návod na desktop ffmpeg).
- Balíček 2 Přenos a zálohy (nová záložka Přenos): přenos telefon–telefon jedním kliknutím oběma směry vč. WhatsAppu a chatů jako souborů zálohy, selektivní záloha a obnova po kategoriích, obnova smazaných dat z koše médií/úložiště a ze zálohy, bezpečné vymazání souborů a příprava na prodej s potvrzením VYMAZAT (factory reset druhého telefonu), bezdrátová záloha podle plánu jen na Wi-Fi.
- Balíček 3 Systém a zrcadlení (nová záložka Systém): informace o systému, aktualizace OTA a návrat na starší verzi oficiální cestou s varováním anti-rollback, oprava systému a nebootujícího telefonu (recovery sideload, fastboot), zrcadlení obrazovky s ovládáním dotyky/swipe/klávesami/textem, virtuální poloha (mock location), správce hesel ze zálohy (maskovaný přehled). Žádné obcházení zámků/FRP/MDM.
- Nová záložka iDroid: průvodce spuštěním iOS na Androidu podle projektu tiann/iDroid (GPL-3.0, bez přebírání kódu), kontrola požadavků arm64/Android 11+/RAM/50 GB/kernelu, stažení oficiálního release APK z GitHubu s ověřením velikosti a SHA-256 a instalace, návod na firmware ze serverů Apple, instalaci nešifrovaných .ipa a sdílenou složku, upozornění work in progress.
- Střídání barev vráceno v klikací podobě: odstíny sekcí se posunou o krok jen při kliknutí v aplikaci, žádná automatická animace. Matrix rain zůstává zelený, fáze barev se pamatuje i po restartu.

## 0.3.0
- Servis podle vzoru mobilních ADB nástrojů (vlastní implementace, vše zdarma bez limitů): interaktivní shell druhého telefonu bez limitu příkazů, vlastní příkazy a skripty bez omezení počtu, logcat s filtrem textu/úrovně a exportem, ovládání druhého telefonu (restart/bootloader/recovery, otočení displeje, ukončení aplikací, zamknutí, Domů/Zpět), podrobné informace Android/CPU/ABI/displej/baterie (teplota, zdraví, napětí, technologie).
- Správce souborů druhého telefonu: push/pull a změna oprávnění (chmod vč. rekurze); aplikace: detaily balíčku, ukončení, vymazání dat, úplná odinstalace vedle zakázání/odinstalace pro uživatele; zálohy druhého telefonu: vytvoření, prohlížení obsahu balíčku, rozbalení a obnova souborů do druhého telefonu.
- Nová záložka Obrazovka: snímky obrazovky bez limitu, živý screencast a záznam obrazovky do videa; bezdrátové ADB s libovolným TCP portem (přepnutí adbd i připojení).
- Odstraněno střídání odstínů barev jako na desktopu – barvy sekcí i Matrix rain jsou pevné.

## 0.2.0
- Propojení PC↔telefon na plnou kompatibilitu s desktopem (protokol 2): obousměrný přenos souborů, APK fronta z PC (stažení, ověření SHA-256, instalace, hlášení výsledku), zálohy na PC ke stažení a obnova v telefonu (kontakty do adresáře, soubory do ACID-FLASH/obnova), průběh operací s potvrzením/odmítnutím/zrušením na telefonu, sdílená historie a vzdálené spuštění zálohy/instalace/debloatu/rebootu z telefonu.
- Nová sekce Servis – telefon jako servisní stanice přes USB OTG: detekce druhého telefonu, vlastní ADB a fastboot klient (USB host API, RSA autentizace s potvrzením na cílovém zařízení), shell a logcat, správce souborů druhého telefonu, instalace APK, debloat s UAD katalogem, reboot do recovery/bootloaderu, sideload v recovery, flash recovery/boot jen na odemčeném bootloaderu s potvrzením, diagnostika a záloha druhého telefonu do hostitele.
- Expert propojení: bezdrátové ADB telefon–telefon (TCP režim po přepnutí přes USB, uložená zařízení), více zařízení, migrace zálohy telefon→telefon, servisní režim s protokolem a sdílením, ROM/recovery katalogy podle codename připojeného zařízení. Žádné obcházení zámků účtů/FRP, mazací akce s potvrzením.
- Nová sekce Expert: vlastní příkazy a makra pro shell/Shizuku/root s historií spuštění a předvolbami.
- Plánované úlohy přes AlarmManager: automatická záloha podle rozvrhu do aktivního PC nebo na úložiště a plánované spuštění maker, obnova plánu po restartu telefonu.
- Správa oprávnění aplikací a App Ops přehled; změna přes Shizuku/root, jinak odkaz do nastavení aplikace.
- Offline přehled trackerů v aplikacích (vestavěný seznam známých SDK, detekce signatur v DEX, uložené výsledky).
- Aktualizace katalogů a aplikace z GitHubu jedním kliknutím (kontrola vydání, stažení APK, instalace přes systém), kontrola verze desktopu.
- Více spárovaných PC s volbou aktivního PC a historie záloh.
- Záloha a obnova nastavení samotné aplikace (export/import JSON).

## 0.1.0
- První vydání Android aplikace ACID FLASH.
- Matrix rain vzhled jako desktop, JetBrains Mono, glitch logo, barvy sekcí s barevným cyklem.
- Párování s PC přes QR, stav a notifikace operací, potvrzení na telefonu.
- HW diagnostika a informace o zařízení.
- Zálohování bez rootu do balíčku kompatibilního s desktopem, odeslání do PC.
- Shizuku, terminál a logcat, debloat s UAD katalogem, root moduly, servisní protokol.
- Offline katalogy: české návody, retro kódy a modely, boot animace, ROM zdroje.
- Widget a rychlá dlaždice.
