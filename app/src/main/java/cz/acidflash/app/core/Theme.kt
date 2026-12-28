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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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

/** Barva sekce s plynule se posouvajícím odstínem (barevný cyklus). */
fun sectionColor(section: Section, phase: Float): Color =
    Color.hsv((section.hue + phase) % 360f, 0.85f, 1.0f)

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
        get() = RainMode.valueOf(sp.getString("rain", RainMode.ANIMATED.name)!!)
        set(v) = sp.edit().putString("rain", v.name).apply()
    var colorCycle: Boolean
        get() = sp.getBoolean("cycle", true)
        set(v) = sp.edit().putBoolean("cycle", v).apply()
}

/** Fáze barevného cyklu (stupně), posouvá se pomalu jako na desktopu. */
@Composable
fun rememberHuePhase(enabled: Boolean): Float {
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(enabled) {
        if (!enabled) return@LaunchedEffect
        while (true) {
            delay(120)
            phase = (phase + 0.35f) % 360f
        }
    }
    return phase
}

private const val GLYPHS = "アイウエオカキクケコサシスセソタチツテト0123456789ABCDEF<>/\\|=+*"

/** Matrix rain pozadí – animované, nehybné, nebo vypnuté. */
@Composable
fun MatrixRain(mode: RainMode, phase: Float, modifier: Modifier = Modifier) {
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
                val hue = (145f + phase + sin(i.toFloat()) * 18f + 360f) % 360f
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
