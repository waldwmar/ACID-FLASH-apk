package cz.acidflash.app

import cz.acidflash.app.core.HUE_STEP_DEGREES
import cz.acidflash.app.core.Section
import cz.acidflash.app.core.rainHue
import cz.acidflash.app.core.sectionColor
import cz.acidflash.app.core.shiftedHue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {

    @Test
    fun `bez kliknuti zustavaji zakladni odstiny sekci`() {
        for (section in Section.entries) {
            assertEquals(section.hue, shiftedHue(section, 0f), 0.001f)
        }
    }

    @Test
    fun `kazde kliknuti posune odstiny vsech sekci o krok`() {
        for (section in Section.entries) {
            assertEquals(
                (section.hue + HUE_STEP_DEGREES) % 360f,
                shiftedHue(section, 1f),
                0.001f,
            )
            assertNotEquals(sectionColor(section, 0f), sectionColor(section, 1f))
        }
    }

    @Test
    fun `po 24 kliknutich se barvy vrati na zacatek`() {
        for (section in Section.entries) {
            assertEquals(section.hue, shiftedHue(section, 24f), 0.001f)
            assertEquals(sectionColor(section, 0f), sectionColor(section, 24f))
        }
    }

    @Test
    fun `odstin se preklapi pres 360 stupnu`() {
        // PC má základní odstín 330, po 2 kliknutích 330 + 30 = 0.
        assertEquals(0f, shiftedHue(Section.PC, 2f), 0.001f)
    }

    @Test
    fun `matrix rain zustava zeleny`() {
        for (column in 0 until 64) {
            val hue = rainHue(column)
            assertTrue("sloupec $column hue $hue", hue in 120f..170f)
        }
    }
}
