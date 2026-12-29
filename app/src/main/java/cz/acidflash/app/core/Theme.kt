package cz.acidflash.app.core

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import cz.acidflash.app.R
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

/** Sekce aplikace – každá má vlastní barvu jako na desktopu. */
enum class Section(val title: String, val hue: Float) {
    HOME("Domů", 174f),
    BACKUP("Záloha", 145f),
    TOOLS("Nástroje", 32f),
    CATALOGS("Katalogy", 265f),
    PC("PC", 330f),
    EXPERT("Expert", 55f),
    SERVICE("Servis", 200f),
}

/** O kolik stupňů se odstíny sekcí posunou při každém kliknutí. */
const val HUE_STEP_DEGREES = 15f

/**
 * Odstín sekce po [phase] kliknutích. Fáze se mění jen kliknutím uživatele,
 * nikdy sama od sebe časovačem. Po 24 kliknutích se barvy vrátí na začátek.
 */
fun shiftedHue(section: Section, phase: Float): Float {
    val shifted = (section.hue + phase * HUE_STEP_DEGREES) % 360f
    return if (shifted < 0f) shifted + 360f else shifted
}

fun sectionColor(section: Section, phase: Float): Color =
    Color.hsv(shiftedHue(section, phase), 0.85f, 1.0f)

val AcidFont = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

@Composable
fun AcidTheme(content: @Composable () -> Unit) {
    val scheme = darkColorScheme(
        primary = Color(0xFF39FF88),
        background = Color(0xFF050807),
        surface = Color(0xFF0B120E),
        onBackground = Color(0xFFE6F2EA),
        onSurface = Color(0xFFE6F2EA),
    )
    val type = Typography(
        headlineLarge = TextStyle(fontFamily = AcidFont, fontSize = 30.sp, fontWeight = FontWeight.Bold),
        headlineMedium = TextStyle(fontFamily = AcidFont, fontSize = 24.sp, fontWeight = FontWeight.Bold),
        titleLarge = TextStyle(fontFamily = AcidFont, fontSize = 21.sp, fontWeight = FontWeight.Bold),
        bodyLarge = TextStyle(fontFamily = AcidFont, fontSize = 17.sp, lineHeight = 24.sp),
        bodyMedium = TextStyle(fontFamily = AcidFont, fontSize = 15.sp, lineHeight = 21.sp),
        labelLarge = TextStyle(fontFamily = AcidFont, fontSize = 15.sp, fontWeight = FontWeight.Bold),
    )
    MaterialTheme(colorScheme = scheme, typography = type, content = content)
}

enum class RainMode { ANIMATED, STATIC, OFF }

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("acid", Context.MODE_PRIVATE)
    var rainMode: RainMode
        // Poškozená/importovaná hodnota nesmí shodit start aplikace.
        get() = runCatching {
            RainMode.valueOf(sp.getString("rain", RainMode.ANIMATED.name)!!)
        }.getOrDefault(RainMode.ANIMATED)
        set(v) = sp.edit().putString("rain", v.name).apply()

    /** Počet kliknutí pro posun odstínů – drží barvy i po restartu aplikace. */
    var hueClicks: Int
        get() = runCatching { sp.getInt("hueClicks", 0) }.getOrDefault(0)
        set(v) = sp.edit().putInt("hueClicks", v).apply()
}

/**
 * Pozoruje kliknutí (tap) kdekoli v UI, aniž by je spotřeboval – tlačítka
 * i posouvání fungují dál normálně. Dlouhé podržení a tažení se nepočítá.
 */
@Composable
fun Modifier.observeTaps(onTap: () -> Unit): Modifier {
    val currentOnTap by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitPointerEventScope {
            while (true) {
                val downEvent = awaitPointerEvent(PointerEventPass.Initial)
                val down = downEvent.changes.firstOrNull { it.pressed } ?: continue
                val downId = down.id
                val downPos = down.position
                val downTime = down.uptimeMillis
                var isTap = true
                var finished = false
                while (!finished) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == downId } ?: break
                    if ((change.position - downPos).getDistance() > slop * 2) isTap = false
                    if (!change.pressed) {
                        finished = true
                        if (isTap && change.uptimeMillis - downTime <= 500) currentOnTap()
                    }
                }
            }
        }
    }
}

private const val GLYPHS = "アイウエオカキクケコサシスセソタチツテト0123456789ABCDEF<>/\\|=+*"

/** Matrix rain je vždy zelený – klikací posun odstínů se ho netýká. */
fun rainHue(column: Int): Float = (145f + sin(column.toFloat()) * 18f + 360f) % 360f

/** Matrix rain pozadí – animované, nehybné, nebo vypnuté. */
@Composable
fun MatrixRain(mode: RainMode, modifier: Modifier = Modifier) {
    if (mode == RainMode.OFF) return
    var tick by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(mode) {
        if (mode != RainMode.ANIMATED) return@LaunchedEffect
        while (true) {
            delay(90)
            tick += 1f
        }
    }
    val measurer: TextMeasurer = rememberTextMeasurer()
    val columns = remember { List(28) { Random.nextFloat() } }
    Canvas(modifier.fillMaxSize()) {
        if (size.width <= 0f || size.height <= 0f) return@Canvas
        val colWidth = size.width / columns.size
        val rowHeight = 26f
        val rows = (size.height / rowHeight).toInt() + 2
        columns.forEachIndexed { i, seed ->
            val speed = 0.6f + seed
            val head = ((seed * 100 + tick * speed) % (rows + 14)) - 7
            for (r in 0 until rows) {
                val dist = head - r
                if (dist < 0 || dist > 12) continue
                val alpha = (1f - dist / 12f) * 0.34f
                val glyph = GLYPHS[((i * 31 + r * 17 + (tick / 3).toInt()) % GLYPHS.length + GLYPHS.length) % GLYPHS.length]
                val hue = rainHue(i)
                drawText(
                    textMeasurer = measurer,
                    text = glyph.toString(),
                    topLeft = Offset(i * colWidth, r * rowHeight),
                    style = TextStyle(
                        fontFamily = AcidFont,
                        fontSize = 15.sp,
                        color = Color.hsv(hue, 0.8f, 1f).copy(alpha = alpha),
                    ),
                )
            }
        }
    }
}
