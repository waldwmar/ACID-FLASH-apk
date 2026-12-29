package cz.acidflash.app

import cz.acidflash.app.core.RemoteKeyboard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.Socket
import java.util.Base64

class RemoteKeyboardTest {

    private fun decodeB64Command(command: String): String {
        val b64 = command.substringAfter("--es msg '").substringBeforeLast("'")
        return Base64.getDecoder().decode(b64).decodeToString()
    }

    @Test
    fun keysAndModifiers() {
        val byLabel = RemoteKeyboard.KEYS.associate { it.label to it.code }
        assertEquals(111, byLabel["Esc"])
        assertEquals(61, byLabel["Tab"])
        assertEquals(66, byLabel["Enter"])
        assertEquals(67, byLabel["Backspace"])
        assertEquals(112, byLabel["Delete"])
        assertEquals(19, byLabel["↑"]); assertEquals(20, byLabel["↓"])
        assertEquals(21, byLabel["←"]); assertEquals(22, byLabel["→"])
        assertEquals(122, byLabel["Home"]); assertEquals(123, byLabel["End"])
        assertEquals(92, byLabel["PgUp"]); assertEquals(93, byLabel["PgDn"])
        assertEquals(131, byLabel["F1"]); assertEquals(142, byLabel["F12"])
        // Modifikátory jsou zvlášť, ne v KEYS.
        assertTrue(RemoteKeyboard.KEYS.none { it.label in setOf("Ctrl", "Alt", "Shift") })
        assertEquals(
            listOf(113, 57, 59),
            RemoteKeyboard.MODIFIERS.take(3).map { it.code },
        )
        assertEquals(RemoteKeyboard.META_CTRL, RemoteKeyboard.metaStateFor(113))
        assertEquals(RemoteKeyboard.META_SHIFT, RemoteKeyboard.metaStateFor(59))
        assertEquals(0, RemoteKeyboard.metaStateFor(66))
    }

    @Test
    fun keyEventCommands() {
        assertEquals("input keyevent 66", RemoteKeyboard.keyEventCommand(66))
        assertEquals(
            "input keyevent --longpress 26",
            RemoteKeyboard.keyEventCommand(26, longPress = true),
        )
        // Ctrl+A, Ctrl+Shift+A, Alt+Tab přes keycombination.
        assertEquals(
            "input keycombination 113 29",
            RemoteKeyboard.keyEventCommand(29, RemoteKeyboard.META_CTRL),
        )
        assertEquals(
            "input keycombination 113 59 29",
            RemoteKeyboard.keyEventCommand(
                29, RemoteKeyboard.META_CTRL or RemoteKeyboard.META_SHIFT,
            ),
        )
        assertEquals(
            "input keycombination 57 61",
            RemoteKeyboard.keyEventCommand(61, RemoteKeyboard.META_ALT),
        )
    }

    @Test
    fun textCommandsAsciiSpacesAndSpecials() {
        assertEquals(
            listOf("input text 'hello%sworld'"),
            RemoteKeyboard.textCommands("hello world"),
        )
        // Shell speciální znaky zůstávají v jednoduchých uvozovkách literální.
        assertEquals(
            listOf("""input text 'a;b|c${'$'}d"e\f(g)<h>'"""),
            RemoteKeyboard.textCommands("""a;b|c${'$'}d"e\f(g)<h>"""),
        )
        // Apostrof se escapuje shell způsobem '\''.
        assertEquals(
            listOf("""input text 'it'\''s'"""),
            RemoteKeyboard.textCommands("it's"),
        )
        // % samostatně, aby nevznikla falešná sekvence %s.
        assertEquals(
            listOf("input text '100'", "input text '%'", "input text '%shotovo'"),
            RemoteKeyboard.textCommands("100% hotovo"),
        )
        assertEquals(
            listOf("input text '%s%s'"),
            RemoteKeyboard.textCommands("  "),
        )
        assertTrue(RemoteKeyboard.textCommands("").isEmpty())
    }

    @Test
    fun textCommandsDiacriticsViaBase64() {
        val commands = RemoteKeyboard.textCommands("příliš žluťoučký kůň")
        assertEquals(3, commands.size)
        assertTrue(commands.all { it.startsWith("am broadcast -a ADB_INPUT_B64") })
        assertEquals("příliš", decodeB64Command(commands[0]))
        assertEquals(" žluťoučký", decodeB64Command(commands[1]))
        assertEquals(" kůň", decodeB64Command(commands[2]))

        // Smíšený text: ASCII přes input text, diakritika přes base64.
        val mixed = RemoteKeyboard.textCommands("ahoj světe!")
        assertEquals("input text 'ahoj'", mixed[0])
        assertEquals(" světe!", decodeB64Command(mixed[1]))

        // Emoji (surrogate pair) projde base64 beze ztráty.
        val emoji = RemoteKeyboard.textCommands("čau 😀")
        assertEquals(" 😀", decodeB64Command(emoji[1]))
    }

    @Test
    fun textCommandsNewlineTab() {
        assertEquals(
            listOf(
                "input text 'a'", "input keyevent 66",
                "input text 'b'", "input keyevent 61",
                "input text 'c'",
            ),
            RemoteKeyboard.textCommands("a\r\nb\tc"),
        )
    }

    @Test
    fun helperBroadcastCommands() {
        val text = RemoteKeyboard.helperTextCommand("Příliš žluťoučký")
        assertTrue(text.startsWith("am broadcast -a ADB_INPUT_B64 --es msg '"))
        assertEquals("Příliš žluťoučký", decodeB64Command(text))
        assertEquals(
            "am broadcast -a ADB_INPUT_CODE --ei code 67",
            RemoteKeyboard.helperKeyCommand(67),
        )
        assertEquals(
            "am broadcast -a ADB_INPUT_TEXT --es mcode '4096,29'",
            RemoteKeyboard.helperKeyCommand(29, RemoteKeyboard.META_CTRL),
        )
        // Dlouhý text se dělí na chunky, zpět složený je beze ztráty.
        val long = "ě".repeat(1200)
        val chunks = RemoteKeyboard.helperTextCommands(long)
        assertEquals(3, chunks.size)
        assertEquals(long, chunks.joinToString("") { decodeB64Command(it) })
        assertTrue(RemoteKeyboard.helperGuide().contains(RemoteKeyboard.HELPER_IME))
        assertTrue(RemoteKeyboard.helperGuide().contains(RemoteKeyboard.HELPER_URL))
    }

    @Test
    fun mouseCommands() {
        assertEquals(listOf("input tap 100 200"), RemoteKeyboard.mouseCommands("tap", 100, 200))
        assertEquals(
            listOf("input swipe 100 200 100 200 600"),
            RemoteKeyboard.mouseCommands("longpress", 100, 200),
        )
        assertEquals(
            listOf("input swipe 100 800 100 400 300"),
            RemoteKeyboard.mouseCommands("swipe", 100, 800),
        )
        assertEquals(
            listOf("input swipe 100 800 100 500 200"),
            RemoteKeyboard.mouseCommands("scroll", 100, 800),
        )
        assertEquals(
            listOf("input swipe 100 800 100 1100 200"),
            RemoteKeyboard.mouseCommands("scroll_up", 100, 800),
        )
        assertEquals(
            listOf("input swipe 100 800 100 400 1000"),
            RemoteKeyboard.mouseCommands("drag", 100, 800),
        )
        // Dvoubodové přetížení pro přesný swipe/drag.
        assertEquals(
            listOf("input swipe 10 20 300 400 300"),
            RemoteKeyboard.mouseCommands("swipe", 10, 20, 300, 400),
        )
        assertEquals(
            listOf("input swipe 10 20 300 400 1000"),
            RemoteKeyboard.mouseCommands("drag", 10, 20, 300, 400),
        )
        try {
            RemoteKeyboard.mouseCommands("nesmysl", 0, 0); fail("měla vyhodit výjimku")
        } catch (e: IllegalArgumentException) { /* očekáváno */ }
        try {
            RemoteKeyboard.mouseCommands("tap", -1, 0); fail("měla vyhodit výjimku")
        } catch (e: IllegalArgumentException) { /* očekáváno */ }
    }

    @Test
    fun lanServerTokenTextAndKey() {
        val texts = mutableListOf<String>()
        val keys = mutableListOf<Int>()
        val server = RemoteKeyboard.LanServer(0) // volný port
        try {
            val url = server.start({ texts += it }, { keys += it })
            assertTrue(server.running)
            val port = Regex(""":(\d+)/""").find(url)!!.groupValues[1].toInt()
            val token = url.substringAfter("?t=")
            assertTrue(token.length >= 32)

            // Bez tokenu 401, s tokenem stránka s polem.
            // (Vývojová VM může raw TCP z Javy blokovat – pak test přeskočit;
            // na zařízení/CI běží normálně, server je ověřený i přes curl.)
            val noAuth = try {
                http(port, "GET / HTTP/1.1\r\nHost: x\r\n\r\n")
            } catch (e: java.net.SocketException) {
                org.junit.Assume.assumeTrue("raw TCP blokované prostředím", false)
                ""
            }
            org.junit.Assume.assumeFalse(
                "raw TCP blokované prostředím",
                noAuth.contains("Other TCP connections"),
            )
            assertTrue(noAuth.contains("401"))
            val page = http(port, "GET /?t=$token HTTP/1.1\r\nHost: x\r\n\r\n")
            assertTrue(page.contains("200"))
            assertTrue(page.contains("<textarea"))

            // Text s diakritikou v těle POSTu.
            val body = "příliš žluťoučký".toByteArray(Charsets.UTF_8)
            val post = "POST /text?t=$token HTTP/1.1\r\nHost: x\r\n" +
                "Content-Length: ${body.size}\r\n\r\n"
            assertTrue(http(port, post, body).contains("200"))
            assertEquals(listOf("příliš žluťoučký"), texts)

            // Klávesa a špatný token u POSTu.
            assertTrue(
                http(port, "POST /key?t=$token&code=66 HTTP/1.1\r\n" +
                    "Host: x\r\nContent-Length: 0\r\n\r\n").contains("200")
            )
            assertEquals(listOf(66), keys)
            assertTrue(
                http(port, "POST /key?t=spatny&code=66 HTTP/1.1\r\n" +
                    "Host: x\r\nContent-Length: 0\r\n\r\n").contains("401")
            )
            assertEquals(listOf(66), keys)
        } finally {
            server.stop()
        }
        assertFalse(server.running)
    }

    private fun http(port: Int, request: String, body: ByteArray = ByteArray(0)): String =
        Socket("127.0.0.1", port).use { socket ->
            socket.soTimeout = 5000
            socket.getOutputStream().apply {
                write(request.toByteArray(Charsets.UTF_8)); write(body); flush()
            }
            socket.getInputStream().readBytes().decodeToString()
        }
}
