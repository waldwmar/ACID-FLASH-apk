# Release podpis ACID FLASH APK

Jak vznikne vlastní release keystore, jak se zálohuje, jak se předá
do GitHub Actions a co znamená přechod z dosavadního debug klíče.

**Keystore si vytváří sám majitel projektu na svém počítači.**
Nikdo jiný (ani automatizace, ani AI asistent) ho nevytváří a hesla
se nikam neposílají – kdo má keystore + hesla, může podepisovat
vydání, která telefony přijmou jako aktualizaci aplikace.

## Současný stav

- Vlastní release keystore zatím neexistuje; vydaná APK jsou
  podepsaná **debug klíčem** (viz poznámky k vydáním).
- Build (`app/build.gradle.kts`) i workflow `.github/workflows/release.yml`
  už jsou na vlastní klíč připravené: když jsou nastavené GitHub
  Secrets níže, release se podepíše jimi; bez nich se tiše použije
  debug klíč. **Release bez secretů proto nevydávej jako oficiální** –
  nejdřív ověř podpis (viz Ověření podpisu).
- Keystore ani hesla nikdy nepatří do gitu. `.gitignore` kryje
  `keystore.properties`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`
  i base64 kopie; verzuje se jen `keystore.properties.example`
  bez skutečných hodnot.

## Proč na klíči záleží

- Android přijme aktualizaci jen tehdy, když je podepsaná **stejným
  klíčem** jako nainstalovaná verze. Stejný klíč = plynulé
  aktualizace bez odinstalace a bez ztráty dat.
- **Ztráta keystore nebo hesel je nevratná.** Nový klíč znamená, že
  stávající instalace nepůjdou aktualizovat – každý uživatel bude
  muset aplikaci odinstalovat a nainstalovat znovu (se ztrátou dat).
- **Únik keystore + hesel** znamená, že kdokoli může vydat falešnou
  „aktualizaci“, kterou telefony přijmou. Pak nezbývá než přejít na
  nový klíč a všechny uživatele nechat přeinstalovat.

## 1. Vytvoření keystore (jednorázově, u sebe)

Potřebuješ `keytool` z JDK (součást Android Studia / Temurin JDK 17,
které používá i CI). Keystore ulož **mimo repozitář**, např. do
složky, která se nezálohuje do gitu ani nesdílí:

```bash
keytool -genkeypair -v \
  -keystore ~/acid-release.jks \
  -alias acid-flash \
  -keyalg RSA -keysize 4096 \
  -validity 10000 \
  -storetype PKCS12
```

- Heslo keystore zvol dlouhé a unikátní a ulož ho do správce hesel.
  U formátu PKCS12 je heslo klíče stejné jako heslo keystore –
  později ho vyplníš do obou secretů `ACID_KEYSTORE_PASSWORD`
  i `ACID_KEY_PASSWORD`.
- Jméno/organizaci v certifikátu vyplň pravdivě (zobrazuje se
  v informacích o podpisu), platnost 10 000 dní ≈ 27 let stačí
  na celou životnost projektu.
- Alias `acid-flash` si poznamenej – bude potřeba jako
  `ACID_KEY_ALIAS`.

Otisk certifikátu (veřejný údaj, hodí se do poznámek k vydání,
aby si uživatelé mohli ověřit pravost APK):

```bash
keytool -list -v -keystore ~/acid-release.jks -alias acid-flash
# řádek: SHA256: XX:XX:...
```

## 2. Záloha

Keystore je nenahraditelný, zálohuj ho jako heslo k bankovnímu účtu:

- aspoň **dvě kopie na různých místech** (např. šifrovaný USB disk
  doma + příloha v správci hesel / šifrovaný trezor),
- hesla jen ve správci hesel, nikdy v textovém souboru vedle
  keystore,
- nikdy neposílat e-mailem, chatem ani neukládat nešifrovaně do
  cloudu,
- po záloze ověř, že kopie jde otevřít (`keytool -list` výše)
  a že znáš hesla – záloha, ke které chybí heslo, je k ničemu.

## 3. GitHub Secrets pro CI

V repozitáři `waldwmar/ACID-FLASH-apk`:
**Settings → Secrets and variables → Actions → New repository secret.**
Přidej přesně tyto čtyři (názvy čte `release.yml` i build):

| Secret | Obsah |
|---|---|
| `ACID_KEYSTORE_BASE64` | celý keystore soubor zakódovaný v base64 (jeden řádek) |
| `ACID_KEYSTORE_PASSWORD` | heslo keystore |
| `ACID_KEY_ALIAS` | alias klíče, např. `acid-flash` |
| `ACID_KEY_PASSWORD` | heslo klíče (u PKCS12 stejné jako heslo keystore) |

Base64 z keystore vyrobíš lokálně, výsledek vlož rovnou do secretu
a mezisoubor smaž – base64 kopie je stejně citlivá jako keystore:

```bash
# Linux / macOS
base64 -w0 ~/acid-release.jks | xclip -selection clipboard   # nebo pbcopy
```

```powershell
# Windows PowerShell
[Convert]::ToBase64String([IO.File]::ReadAllBytes("$HOME\acid-release.jks")) | Set-Clipboard
```

Jak to CI použije (`.github/workflows/release.yml`): secret
`ACID_KEYSTORE_BASE64` se na runneru dekóduje do dočasného souboru,
cesta se předá jako `ACID_KEYSTORE_PATH` a ostatní tři secrety jako
proměnné prostředí buildu. Po skončení jobu runner zanikne.
Uložené secrety GitHub zpětně nezobrazí – jdou jen přepsat novou
hodnotou, proto si hesla drž ve správci hesel, ne jen v GitHubu.

## 4. Lokální release build

```bash
cp keystore.properties.example keystore.properties
# vyplň cestu ke keystore mimo repozitář a hesla
./gradlew assembleRelease
```

`keystore.properties` je v `.gitignore`; před commitem přesto
zkontroluj `git status`, že se do commitu nedostal ani on, ani
keystore soubor.

## 5. Ověření podpisu

Po buildu i u APK staženého z GitHub Release ověř, že podpis sedí
s tvým certifikátem (ne debug klíčem):

```bash
apksigner verify --print-certs ACID-FLASH-<verze>-android8-15-standard-universal.apk
# SHA-256 digest certifikátu se musí shodovat s otiskem z keytool -list
```

`apksigner` je v Android SDK build-tools. Otisk certifikátu uveď
i v poznámkách k prvnímu podepsanému vydání.

## 6. Přechod z debug klíče = jednorázová přeinstalace

První verze podepsaná vlastním klíčem **nepůjde nainstalovat jako
aktualizace** přes dosavadní debug verzi – Android instalaci odmítne
kvůli jinému podpisu. Každý uživatel (včetně tebe) musí:

1. **Před odinstalací** si v aplikaci exportovat nastavení
   (Expert → záloha nastavení, JSON) a případně zálohu telefonu do
   PC. Export nastavení obsahuje i párovací tokeny k PC – soubor
   hlídej jako heslo a po obnově ho smaž.
2. Odinstalovat starou verzi (smažou se data aplikace: spárovaná
   PC a tokeny, makra, plány, nastavení).
3. Nainstalovat novou podepsanou verzi, obnovit export nastavení
   nebo znovu spárovat PC přes QR kód z desktopu.

Tohle výslovně napiš do poznámek k prvnímu podepsanému vydání,
jinak budou uživatelé hlásit, že „aktualizace nejde nainstalovat“.
Od té verze dál už aktualizace poběží normálně, dokud se podepisuje
stejným klíčem. Aktualizátor uvnitř aplikace stáhne nové APK, ale
přes jiný podpis ho systém stejně odmítne – přeinstalaci za
uživatele neudělá.

## Když se něco pokazí

- **Zapomenuté heslo / ztracený keystore:** klíč nejde obnovit.
  Vytvoř nový podle kroku 1, přepiš všechny čtyři secrety a počítej
  s přeinstalací u všech uživatelů (krok 6).
- **Podezření na únik:** stejný postup jako ztráta, navíc v poznámkách
  k vydání upozorni, že starý klíč už není důvěryhodný, a uveď nový
  otisk certifikátu.
- **Build v CI podepsal debug klíčem:** chybí některý secret
  (typicky `ACID_KEYSTORE_BASE64`). Vydání stáhni, doplň secrety
  a vydej znovu; podpis ověř podle kroku 5.
