package cz.acidflash.app.core

import cz.acidflash.app.core.usb.AdbClient
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Vzdálená bezdrátová klávesnice a myš pro druhý telefon (USB OTG i Wi-Fi ADB)
 * a naopak tento telefon jako klávesnice pro jiné zařízení v LAN ([LanServer]).
 *
 * Cesty odeslání textu na druhý telefon:
 * 1. Pomocná IME aplikace (ADB Keyboard, protokol ADB_INPUT_B64) – primární
 *    pro českou diakritiku a veškerý unicode, protože `input text` unicode
 *    spolehlivě neumí. Viz [helperGuide].
 * 2. Bez pomocné aplikace: ASCII přes `input text` (mezery jako %s),
 *    ne-ASCII úseky jako broadcast ADB_INPUT_B64 (bez nainstalované a aktivní
 *    pomocné klávesnice se tyto úseky prostě nenapíšou – [sendText] na to
 *    v návratové zprávě upozorní).
 */
object RemoteKeyboard {

    /** Klávesa vzdálené klávesnice; [code] je Android keycode (KeyEvent). */
    data class Key(val label: String, val code: Int)

    /** Speciální klávesy (bez modifikátorů, ty jsou v [MODIFIERS]). */
    val KEYS: List<Key> = listOf(
        Key("Esc", 111),          // KEYCODE_ESCAPE
        Key("Tab", 61),           // KEYCODE_TAB
        Key("Enter", 66),         // KEYCODE_ENTER
        Key("Backspace", 67),     // KEYCODE_DEL
        Key("Delete", 112),       // KEYCODE_FORWARD_DEL
        Key("Insert", 124),       // KEYCODE_INSERT
        Key("←", 21),             // KEYCODE_DPAD_LEFT
        Key("↑", 19),             // KEYCODE_DPAD_UP
        Key("↓", 20),             // KEYCODE_DPAD_DOWN
        Key("→", 22),             // KEYCODE_DPAD_RIGHT
        Key("Home", 122),         // KEYCODE_MOVE_HOME
        Key("End", 123),          // KEYCODE_MOVE_END
        Key("PgUp", 92),          // KEYCODE_PAGE_UP
        Key("PgDn", 93),          // KEYCODE_PAGE_DOWN
        Key("Mezerník", 62),      // KEYCODE_SPACE
        Key("Zpět", 4),           // KEYCODE_BACK
        Key("Domů", 3),           // KEYCODE_HOME
        Key("Nedávné", 187),      // KEYCODE_APP_SWITCH
        Key("Menu", 82),          // KEYCODE_MENU
        Key("Hledat", 84),        // KEYCODE_SEARCH
    ) + (1..12).map { Key("F$it", 130 + it) } // KEYCODE_F1=131 … F12=142

    /** Modifikátory – drží se zvlášť a kombinují s klávesou přes metaState. */
    val MODIFIERS: List<Key> = listOf(
        Key("Ctrl", 113),  // KEYCODE_CTRL_LEFT
        Key("Alt", 57),    // KEYCODE_ALT_LEFT
        Key("Shift", 59),  // KEYCODE_SHIFT_LEFT
        Key("Meta", 117),  // KEYCODE_META_LEFT
    )

    // Meta bity podle android.view.KeyEvent (META_*_ON).
    const val META_SHIFT = 1
    const val META_ALT = 2
    const val META_CTRL = 4096
    const val META_META = 65536

    /** Meta bit pro modifikátor z [MODIFIERS] (0 pro jinou klávesu). */
    fun metaStateFor(modifierCode: Int): Int = when (modifierCode) {
        59, 60 -> META_SHIFT
        57, 58 -> META_ALT
        113, 114 -> META_CTRL
        117, 118 -> META_META
        else -> 0
    }

    /**
     * Shell příkaz pro klávesu. Bez modifikátorů `input keyevent [--longpress]
     * <code>`, s modifikátory `input keycombination <meta kódy…> <code>`
     * (starší Androidy keycombination nemusí znát – pak pomůže pomocná
     * klávesnice, viz [sendKey]).
     */
    fun keyEventCommand(code: Int, metaState: Int = 0, longPress: Boolean = false): String {
        require(code in 0..1000) { "Neplatný keycode: $code" }
        val metaCodes = modifierCodes(metaState)
        return if (metaCodes.isEmpty()) {
            if (longPress) "input keyevent --longpress $code" else "input keyevent $code"
        } else {
            // --longpress keycombination neumí, kombinace se posílá bez něj.
            "input keycombination ${(metaCodes + code).joinToString(" ")}"
        }
    }

    /** Keycodes modifikátorů pro daný metaState (vč. levých/pravých bitů). */
    private fun modifierCodes(metaState: Int): List<Int> {
        val codes = mutableListOf<Int>()
        // Pořadí Ctrl, Alt, Shift, Meta; pravá varianta má přednost před levou.
        if (metaState and (META_CTRL or 8192 or 16384) != 0)
            codes += if (metaState and 16384 != 0) 114 else 113
        if (metaState and (META_ALT or 16 or 32) != 0)
            codes += if (metaState and 32 != 0) 58 else 57
        if (metaState and (META_SHIFT or 64 or 128) != 0)
            codes += if (metaState and 128 != 0) 60 else 59
        if (metaState and (META_META or 131072 or 262144) != 0)
            codes += if (metaState and 262144 != 0) 118 else 117
        return codes
    }

    // ------------------------------------------------------------- text
    /**
     * Rozdělí text na bezpečné shell příkazy pro druhý telefon:
     * - ASCII slova (vč. mezer jako %s) přes `input text '…'` v jednoduchých
     *   uvozovkách, takže shell speciální znaky (& ; | $ ` " \ …) neinterpretuje;
     *   znak % se posílá samostatně, aby nevznikla falešná sekvence %s.
     * - Slova s diakritikou/unicode přes broadcast ADB_INPUT_B64 (base64
     *   UTF-8) pro pomocnou IME aplikaci – bez ní se nenapíšou.
     * - Enter (\n) a Tab (\t) jako keyevent 66 / 61, Backspace (\b) jako 67,
     *   ostatní řídicí znaky se vynechají.
     */
    fun textCommands(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val commands = mutableListOf<String>()
        val ascii = StringBuilder()
        var pendingSpaces = 0

        fun flushAscii() {
            if (ascii.isEmpty()) return
            commands += asciiTextCommands(ascii.toString())
            ascii.clear()
        }
        fun flushSpacesAlone() {
            if (pendingSpaces > 0) {
                commands += "input text '${"%s".repeat(pendingSpaces)}'"
                pendingSpaces = 0
            }
        }

        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\r' || c == '\n' -> {
                    if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    if (ascii.isNotEmpty()) {
                        ascii.append(" ".repeat(pendingSpaces)); pendingSpaces = 0
                        flushAscii()
                    } else flushSpacesAlone()
                    commands += keyEventCommand(66)
                    i++
                }
                c == '\t' || c == '\b' -> {
                    if (ascii.isNotEmpty()) {
                        ascii.append(" ".repeat(pendingSpaces)); pendingSpaces = 0
                        flushAscii()
                    } else flushSpacesAlone()
                    commands += keyEventCommand(if (c == '\t') 61 else 67)
                    i++
                }
                c == ' ' -> { pendingSpaces++; i++ }
                c.code < 32 || c.code == 127 -> i++ // řídicí znaky vynechat
                else -> {
                    // Jedno slovo = souvislé tisknutelné znaky bez mezery.
                    var j = i
                    while (j < text.length && text[j] != ' ' &&
                        text[j].code >= 32 && text[j].code != 127
                    ) j++
                    val word = text.substring(i, j)
                    if (word.all { it.code in 32..126 }) {
                        ascii.append(" ".repeat(pendingSpaces)).append(word)
                    } else {
                        flushAscii()
                        // Mezery před slovem jdou do base64, ať se zachová pořadí.
                        commands += helperTextCommands(" ".repeat(pendingSpaces) + word)
                    }
                    pendingSpaces = 0
                    i = j
                }
            }
        }
        if (ascii.isNotEmpty()) {
            ascii.append(" ".repeat(pendingSpaces))
            flushAscii()
        } else flushSpacesAlone()
        return commands
    }

    /** ASCII úsek -> `input text` příkazy (mezery %s, % samostatně, chunky). */
    private fun asciiTextCommands(ascii: String): List<String> {
        val result = mutableListOf<String>()
        var segment = StringBuilder()
        fun flushSegment() {
            if (segment.isEmpty()) return
            var rest = segment.toString()
            while (rest.isNotEmpty()) {
                val chunk = rest.take(100)
                rest = rest.drop(chunk.length)
                val escaped = chunk.replace(" ", "%s").replace("'", "'\\''")
                result += "input text '$escaped'"
            }
            segment = StringBuilder()
        }
        for (c in ascii) {
            if (c == '%') {
                flushSegment()
                result += "input text '%'"
            } else segment.append(c)
        }
        flushSegment()
        return result
    }

    // ------------------------------------------------------------- myš
    /**
     * Myš/dotyk z jednoho bodu: tap, double_tap, longpress (swipe na místě
     * 600 ms), swipe a scroll (vertikální posun o 400/300 px; scroll =
     * posun obsahu dolů, tj. swipe nahoru; scroll_up opačně), drag (pomalý
     * swipe nahoru – pro přesný cíl použij přetížení se dvěma body).
     */
    fun mouseCommands(action: String, x: Int, y: Int): List<String> {
        require(x >= 0 && y >= 0) { "Souřadnice nesmí být záporné." }
        return when (action.lowercase().replace('-', '_').replace(' ', '_')) {
            "tap", "click", "klepnutí", "klepnuti" -> listOf(SystemTools.tapCommand(x, y))
            "double_tap", "doubletap", "double_click" ->
                listOf(SystemTools.tapCommand(x, y), SystemTools.tapCommand(x, y))
            "longpress", "long_press", "long", "dlouhé_stisknutí", "dlouhe_stisknuti" ->
                listOf(SystemTools.swipeCommand(x, y, x, y, 600))
            "swipe", "swipe_up" ->
                listOf(SystemTools.swipeCommand(x, y, x, (y - 400).coerceAtLeast(0), 300))
            "swipe_down" -> listOf(SystemTools.swipeCommand(x, y, x, y + 400, 300))
            "swipe_left" ->
                listOf(SystemTools.swipeCommand(x, y, (x - 400).coerceAtLeast(0), y, 300))
            "swipe_right" -> listOf(SystemTools.swipeCommand(x, y, x + 400, y, 300))
            "scroll", "scroll_down" ->
                listOf(SystemTools.swipeCommand(x, y, x, (y - 300).coerceAtLeast(0), 200))
            "scroll_up" -> listOf(SystemTools.swipeCommand(x, y, x, y + 300, 200))
            "drag", "tažení", "tazeni" ->
                listOf(SystemTools.swipeCommand(x, y, x, (y - 400).coerceAtLeast(0), 1000))
            else -> throw IllegalArgumentException("Neznámá akce myši: $action")
        }
    }

    /** Myš/dotyk mezi dvěma body: swipe, scroll (rychlejší) a drag (pomalý). */
    fun mouseCommands(
        action: String, x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Int = 0,
    ): List<String> {
        require(x1 >= 0 && y1 >= 0 && x2 >= 0 && y2 >= 0) {
            "Souřadnice nesmí být záporné."
        }
        val duration = when {
            durationMs > 0 -> durationMs
            action.lowercase().startsWith("drag") -> 1000
            action.lowercase().startsWith("scroll") -> 200
            else -> 300
        }
        return when (action.lowercase().replace('-', '_')) {
            "swipe", "scroll", "scroll_up", "scroll_down", "drag" ->
                listOf(SystemTools.swipeCommand(x1, y1, x2, y2, duration))
            "tap", "click" -> listOf(SystemTools.tapCommand(x1, y1))
            "longpress", "long_press" ->
                listOf(SystemTools.swipeCommand(x1, y1, x1, y1, 600))
            else -> throw IllegalArgumentException("Neznámá akce myši: $action")
        }
    }

    // ------------------------------------------------- pomocná IME aplikace
    const val HELPER_PACKAGE = "com.android.adbkeyboard"
    const val HELPER_IME = "com.android.adbkeyboard/.AdbIME"
    const val HELPER_URL = "https://github.com/senzhk/ADBKeyBoard"

    fun helperGuide(): String =
        "Pomocná klávesnice pro diakritiku a unicode (ADB Keyboard):\n" +
            "Bez ní umí druhý telefon přes `input text` spolehlivě jen ASCII. " +
            "Pomocná aplikace je malá IME klávesnice, která přijímá text " +
            "broadcastem ADB_INPUT_B64 (base64 UTF-8), takže projde česká " +
            "diakritika, emoji i speciální znaky.\n" +
            "1. Stáhni ADBKeyboard.apk z oficiálního repozitáře projektu: " +
            "$HELPER_URL (soubor ADBKeyboard.apk v repozitáři, případně " +
            "vydání projektu). Nikdy neinstaluj APK z neověřených zdrojů.\n" +
            "2. Nainstaluj ji do připojeného zařízení tlačítkem v ACID FLASH " +
            "(installHelper) nebo ručně: adb install ADBKeyboard.apk\n" +
            "3. Povol a přepni vstup: adb shell ime enable $HELPER_IME a " +
            "adb shell ime set $HELPER_IME – nebo v zařízení Nastavení → " +
            "Systém → Jazyky a zadávání → Klávesnice na obrazovce povolit " +
            "ADBKeyBoard a pak ji zvolit jako aktuální klávesnici.\n" +
            "4. Ověření: adb shell ime list -s (musí obsahovat $HELPER_IME) " +
            "a adb shell settings get secure default_input_method.\n" +
            "5. Po skončení přepni zpět na původní klávesnici (adb shell " +
            "ime reset nebo v nastavení), pomocná klávesnice nemá vlastní " +
            "rozložení pro psaní prstem.\n" +
            "Bezpečnost: IME vidí všechen psaný text a broadcasty " +
            "ADB_INPUT_* může v zařízení poslat i jiná aplikace. Používej " +
            "jen ověřenou pomocnou klávesnici, jen po dobu ovládání, a " +
            "nepiš přes ni hesla do cizích zařízení."

    /** Broadcast příkaz s textem v base64 (protokol ADB Keyboard). */
    fun helperTextCommand(text: String): String {
        val b64 = Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))
        return "am broadcast -a ADB_INPUT_B64 --es msg '$b64'"
    }

    /** Broadcast příkazy pro delší text (chunky po 500 znacích, bez dělení párů). */
    fun helperTextCommands(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + 500, text.length)
            if (end < text.length && text[end - 1].isHighSurrogate()) end--
            result += helperTextCommand(text.substring(start, end))
            start = end
        }
        return result
    }

    /**
     * Broadcast příkaz pro klávesu: ADB_INPUT_CODE, s modifikátory
     * ADB_INPUT_TEXT s extra mcode "<metaState>,<code>" (protokol ADB Keyboard).
     */
    fun helperKeyCommand(code: Int, metaState: Int = 0): String {
        require(code in 0..1000) { "Neplatný keycode: $code" }
        return if (metaState == 0) "am broadcast -a ADB_INPUT_CODE --ei code $code"
        else "am broadcast -a ADB_INPUT_TEXT --es mcode '$metaState,$code'"
    }

    fun helperInstalled(client: AdbClient): Boolean =
        runCatching { client.shell("pm list packages $HELPER_PACKAGE") }
            .getOrDefault("")
            .lines().any { it.trim() == "package:$HELPER_PACKAGE" }

    /** Aktuální IME druhého telefonu (prázdné, když se nepodaří zjistit). */
    fun currentIme(client: AdbClient): String =
        runCatching { client.shell("settings get secure default_input_method") }
            .getOrDefault("").trim()

    /**
     * Zajistí, že je pomocná klávesnice povolená a aktivní (jinak broadcasty
     * nikdo nepřijme). Vrací poznámku, co se přepnulo, nebo prázdný řetězec.
     */
    fun ensureHelperActive(client: AdbClient): String {
        if (currentIme(client) == HELPER_IME) return ""
        client.shell("ime enable $HELPER_IME")
        client.shell("ime set $HELPER_IME")
        return if (currentIme(client) == HELPER_IME)
            "Vstup přepnut na pomocnou klávesnici ADBKeyBoard."
        else "⚠ Pomocnou klávesnici se nepodařilo přepnout jako aktivní " +
            "vstup – text se možná nenapíše. Povol ji ručně v nastavení " +
            "klávesnic druhého telefonu."
    }

    /** Nainstaluje pomocnou APK, povolí a přepne IME a ověří přes ime list. */
    fun installHelper(client: AdbClient, apk: File): String {
        require(apk.isFile) { "APK pomocné klávesnice neexistuje: ${apk.path}" }
        val install = client.installApk(apk)
        val enable = client.shell("ime enable $HELPER_IME")
        val set = client.shell("ime set $HELPER_IME")
        val listed = runCatching { client.shell("ime list -s") }.getOrDefault("")
        val active = currentIme(client)
        val ok = listed.lines().any { it.trim() == HELPER_IME } && active == HELPER_IME
        return buildString {
            append("Pomocná klávesnice nainstalována (${apk.name}): ")
            append(install.lineSequence().lastOrNull { it.isNotBlank() } ?: "OK")
            append("\nime enable: ${enable.ifBlank { "OK" }}")
            append("\nime set: ${set.ifBlank { "OK" }}")
            if (ok) append("\nAktivní vstup: $active ✓ Diakritika a unicode teď projdou.")
            else append(
                "\n⚠ Ověření selhalo (ime list obsahuje pomocnou klávesnici: " +
                    "${listed.contains(HELPER_IME)}, aktivní vstup: " +
                    "${active.ifBlank { "neznámý" }}). Povol a přepni ji ručně " +
                    "v Nastavení → Klávesnice druhého telefonu."
            )
        }
    }

    fun sendTextViaHelper(client: AdbClient, text: String): String {
        if (text.isEmpty()) return "Nic k odeslání."
        val note = ensureHelperActive(client)
        helperTextCommands(text).forEach { client.shell(it) }
        return "Text odeslán přes pomocnou klávesnici (${text.length} znaků)." +
            if (note.isEmpty()) "" else " $note"
    }

    fun sendKeyViaHelper(client: AdbClient, code: Int, metaState: Int = 0): String {
        val note = ensureHelperActive(client)
        client.shell(helperKeyCommand(code, metaState))
        return "Klávesa $code odeslána přes pomocnou klávesnici." +
            if (note.isEmpty()) "" else " $note"
    }

    // ------------------------------------------------------- odesílání
    /**
     * Pošle text na druhý telefon: přes pomocnou klávesnici, pokud je
     * nainstalovaná (diakritika i unicode), jinak ASCII přes `input text`
     * a ne-ASCII úseky broadcastem (bez pomocné aplikace se nenapíšou).
     */
    fun sendText(client: AdbClient, text: String): String {
        if (text.isEmpty()) return "Nic k odeslání."
        if (helperInstalled(client)) return sendTextViaHelper(client, text)
        val commands = textCommands(text)
        commands.forEach { client.shell(it) }
        val hasUnicode = text.any { it.code > 126 }
        return "Text odeslán přes input text (${commands.size} příkazů)." +
            if (hasUnicode) " ⚠ Obsahuje diakritiku/unicode a pomocná " +
                "klávesnice není nainstalovaná – tyto znaky se pravděpodobně " +
                "nenapsaly. Nainstaluj pomocnou klávesnici (viz návod)."
            else ""
    }

    fun sendKey(client: AdbClient, code: Int, metaState: Int = 0): String {
        val command = keyEventCommand(code, metaState)
        val output = client.shell(command)
        val failed = output.contains("Unknown command", ignoreCase = true) ||
            output.contains("Error", ignoreCase = true)
        if (failed && metaState != 0 && helperInstalled(client)) {
            return sendKeyViaHelper(client, code, metaState) +
                " (input keycombination zařízení nepodporuje)"
        }
        return "Klávesa $code odeslána" +
            if (metaState != 0) " s modifikátory (metaState $metaState)." else "."
    }

    fun sendMouse(client: AdbClient, action: String, x: Int, y: Int): String {
        val commands = mouseCommands(action, x, y)
        commands.forEach { client.shell(it) }
        return "Akce myši $action na [$x, $y] odeslána."
    }

    fun lanGuide(): String =
        "Tento telefon jako bezdrátová klávesnice v LAN:\n" +
            "1. Spusť server a otevři zobrazenou adresu v prohlížeči druhého " +
            "zařízení (PC, tablet, jiný telefon) ve stejné Wi-Fi síti.\n" +
            "2. Adresa obsahuje náhodný token – bez něj server nic nepřijme. " +
            "Nesdílej ji a po skončení server zastav.\n" +
            "3. Server běží jen v místní síti (žádný cloud), ale kdokoli " +
            "v síti s adresou a tokenem může posílat text a klávesy. " +
            "Nepoužívej na veřejných Wi-Fi sítích."

    // ------------------------------------------------- LAN server (tento telefon)
    /**
     * Jednoduchý HTTP server bez závislostí: tento telefon přijímá text a
     * klávesy z prohlížeče jiného zařízení v LAN.
     * GET /?t=token – HTML stránka s polem a tlačítky,
     * POST /text?t=token (tělo UTF-8, případně ?text=…),
     * POST /key?t=token&code=66.
     * Token se generuje náhodně při každém spuštění a ověřuje konstantním
     * časem; bez něj server vrací 401. Port 0 = volný port od systému.
     */
    class LanServer(private val port: Int = 8766) {
        init { require(port in 0..65535) { "Neplatný port: $port" } }

        @Volatile var running: Boolean = false
            private set
        @Volatile var token: String = ""
            private set
        @Volatile var url: String = ""
            private set

        private var serverSocket: ServerSocket? = null
        private var thread: Thread? = null

        /** Spustí server a vrátí URL pro prohlížeč druhého zařízení. */
        @Synchronized
        fun start(onText: (String) -> Unit, onKey: (Int) -> Unit): String {
            if (running) return url
            token = ByteArray(16).also { SecureRandom().nextBytes(it) }
                .joinToString("") { "%02x".format(it) }
            val socket = ServerSocket(port)
            serverSocket = socket
            running = true
            url = "http://${localIpAddress()}:${socket.localPort}/?t=$token"
            thread = Thread {
                while (running) {
                    val client = try {
                        socket.accept()
                    } catch (e: Exception) {
                        break // socket zavřený přes stop()
                    }
                    Thread { handle(client, onText, onKey) }
                        .apply { isDaemon = true; name = "acid-lan-keyboard-client" }
                        .start()
                }
            }.apply { isDaemon = true; name = "acid-lan-keyboard" }
            thread?.start()
            return url
        }

        @Synchronized
        fun stop() {
            running = false
            runCatching { serverSocket?.close() }
            serverSocket = null
            thread = null
            token = ""
            url = ""
        }

        private fun handle(
            client: Socket, onText: (String) -> Unit, onKey: (Int) -> Unit,
        ) {
            client.use { socket ->
                socket.soTimeout = 5000
                val input = socket.getInputStream().buffered()
                val headerBytes = readHeader(input) ?: return
                val header = headerBytes.decodeToString()
                val lines = header.split("\r\n")
                val requestLine = lines.firstOrNull()?.split(" ") ?: return
                if (requestLine.size < 2) return respond(socket, 400, "Bad Request")
                val method = requestLine[0].uppercase()
                val target = requestLine[1]
                val path = target.substringBefore('?')
                val query = parseQuery(target.substringAfter('?', ""))
                val contentLength = lines.drop(1).firstNotNullOfOrNull { line ->
                    val parts = line.split(":", limit = 2)
                    if (parts.size == 2 &&
                        parts[0].trim().equals("Content-Length", ignoreCase = true)
                    ) parts[1].trim().toIntOrNull() else null
                } ?: 0
                if (contentLength < 0 || contentLength > 65536)
                    return respond(socket, 413, "Payload Too Large")
                val body = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = input.read(body, read, contentLength - read)
                    if (n < 0) break
                    read += n
                }

                if (!tokenMatches(query["t"])) return respond(socket, 401, "Unauthorized")
                try {
                    when {
                        method == "GET" && (path == "/" || path == "/index.html") ->
                            respond(socket, 200, pageHtml(token), "text/html; charset=utf-8")
                        method == "POST" && path == "/text" -> {
                            val text = if (read > 0) body.decodeToString()
                            else query["text"] ?: ""
                            if (text.isEmpty()) respond(socket, 400, "Empty text")
                            else { onText(text); respond(socket, 200, "OK") }
                        }
                        method == "POST" && path == "/key" -> {
                            val code = query["code"]?.toIntOrNull()
                                ?: body.decodeToString().trim().toIntOrNull()
                            if (code == null || code !in 0..1000)
                                respond(socket, 400, "Bad key code")
                            else { onKey(code); respond(socket, 200, "OK") }
                        }
                        path == "/" || path == "/text" || path == "/key" ->
                            respond(socket, 405, "Method Not Allowed")
                        else -> respond(socket, 404, "Not Found")
                    }
                } catch (e: Exception) {
                    runCatching { respond(socket, 500, "Error: ${e.message}") }
                }
            }
        }

        private fun tokenMatches(given: String?): Boolean {
            if (given.isNullOrEmpty() || token.isEmpty()) return false
            return MessageDigest.isEqual(
                given.toByteArray(Charsets.UTF_8), token.toByteArray(Charsets.UTF_8),
            )
        }

        /** Čte hlavičku do prázdného řádku (max 16 kB), jinak null. */
        private fun readHeader(input: java.io.InputStream): ByteArray? {
            val out = java.io.ByteArrayOutputStream()
            var matched = 0
            val end = byteArrayOf(13, 10, 13, 10) // \r\n\r\n
            while (out.size() < 16384) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else out.toByteArray()
                out.write(b)
                matched = if (b.toByte() == end[matched]) matched + 1 else
                    if (b == 13) 1 else 0
                if (matched == 4) return out.toByteArray()
            }
            return null
        }

        private fun respond(
            socket: Socket, status: Int, body: String,
            contentType: String = "text/plain; charset=utf-8",
        ) {
            val reason = when (status) {
                200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"
                404 -> "Not Found"; 405 -> "Method Not Allowed"
                413 -> "Payload Too Large"; else -> "Internal Server Error"
            }
            val bytes = body.toByteArray(Charsets.UTF_8)
            val head = "HTTP/1.1 $status $reason\r\n" +
                "Content-Type: $contentType\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Cache-Control: no-store\r\n" +
                "X-Content-Type-Options: nosniff\r\n" +
                "Connection: close\r\n\r\n"
            socket.getOutputStream().apply {
                write(head.toByteArray(Charsets.UTF_8)); write(bytes); flush()
            }
        }

        private fun parseQuery(query: String): Map<String, String> =
            query.split('&').filter { it.isNotEmpty() }.associate { pair ->
                val key = pair.substringBefore('=')
                val value = pair.substringAfter('=', "")
                URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
            }

        private fun localIpAddress(): String {
            val addresses = runCatching {
                NetworkInterface.getNetworkInterfaces().toList()
                    .filter { it.isUp && !it.isLoopback }
                    .flatMap { it.inetAddresses.toList() }
                    .filterIsInstance<Inet4Address>()
            }.getOrDefault(emptyList())
            return (addresses.firstOrNull { it.isSiteLocalAddress }
                ?: addresses.firstOrNull())?.hostAddress ?: "127.0.0.1"
        }

        private fun pageHtml(token: String): String = """
            <!DOCTYPE html>
            <html lang="cs"><head><meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <title>ACID FLASH – vzdálená klávesnice</title>
            <style>body{font-family:sans-serif;margin:16px;background:#111;color:#eee}
            textarea{width:100%;height:120px;font-size:18px;box-sizing:border-box}
            button{font-size:16px;padding:10px 14px;margin:4px 2px}
            #stav{color:#8f8;min-height:1.2em}</style></head>
            <body><h2>ACID FLASH – vzdálená klávesnice</h2>
            <textarea id="text" placeholder="Napiš text (diakritika funguje)…"></textarea>
            <div><button onclick="posliText()">Odeslat text</button>
            <button onclick="posliText(true)">Odeslat + Enter</button></div>
            <div id="klavesy"></div><p id="stav"></p>
            <script>
            const t = "$token";
            const klavesy = [["Esc",111],["Tab",61],["Enter",66],
              ["Backspace",67],["Delete",112],["←",21],["↑",19],["↓",20],
              ["→",22],["Home",122],["End",123],["PgUp",92],["PgDn",93]];
            const box = document.getElementById('klavesy');
            klavesy.forEach(([label, code]) => {
              const b = document.createElement('button');
              b.textContent = label; b.onclick = () => posliKlic(code);
              box.appendChild(b);
            });
            async function hlas(r) {
              document.getElementById('stav').textContent =
                r.ok ? 'Odesláno ✓' : 'Chyba ' + r.status;
            }
            async function posliText(enter) {
              const pole = document.getElementById('text');
              if (!pole.value) return;
              hlas(await fetch('/text?t=' + t, {method:'POST', body: pole.value}));
              pole.value = '';
              if (enter) posliKlic(66);
            }
            async function posliKlic(code) {
              hlas(await fetch('/key?t=' + t + '&code=' + code, {method:'POST'}));
            }
            </script></body></html>
        """.trimIndent()
    }
}
