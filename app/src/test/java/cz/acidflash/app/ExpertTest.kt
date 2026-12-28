package cz.acidflash.app

import cz.acidflash.app.core.compareVersions
import cz.acidflash.app.core.daysLabel
import cz.acidflash.app.core.nextRunMillis
import cz.acidflash.app.core.prevRunMillis
import cz.acidflash.app.core.scanBytesForTrackers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ExpertTest {

    private fun millis(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        Calendar.getInstance().apply {
            set(year, month - 1, day, hour, minute, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun nextRunSameDayAndNextDay() {
        // Pondělí 28. 12. 2026 10:00 -> dnes 12:30, po 12:30 až zítra.
        val morning = millis(2026, 12, 28, 10, 0)
        assertEquals(millis(2026, 12, 28, 12, 30), nextRunMillis(12, 30, 0, morning))
        val afternoon = millis(2026, 12, 28, 13, 0)
        assertEquals(millis(2026, 12, 29, 12, 30), nextRunMillis(12, 30, 0, afternoon))
    }

    @Test
    fun nextRunRespectsWeekdayMask() {
        // Pátek 1. 1. 2027 10:00, maska Po-Pá (0x1F), čas 9:00 -> pondělí 4. 1.
        val friday = millis(2027, 1, 1, 10, 0)
        assertEquals(millis(2027, 1, 4, 9, 0), nextRunMillis(9, 0, 0x1F, friday))
        // Jen víkend (0x60) -> sobota 2. 1.
        assertEquals(millis(2027, 1, 2, 9, 0), nextRunMillis(9, 0, 0x60, friday))
    }

    @Test
    fun prevRunFindsLastOccurrence() {
        val now = millis(2026, 12, 28, 13, 0)
        assertEquals(millis(2026, 12, 28, 12, 30), prevRunMillis(12, 30, 0, now))
        assertEquals(millis(2026, 12, 27, 23, 0), prevRunMillis(23, 0, 0, millis(2026, 12, 28, 1, 0)))
    }

    @Test
    fun daysLabels() {
        assertEquals("každý den", daysLabel(0))
        assertEquals("Po–Pá", daysLabel(0x1F))
        assertEquals("So–Ne", daysLabel(0x60))
        assertEquals("Po, St", daysLabel(0b0000101))
    }

    @Test
    fun versionComparison() {
        assertTrue(compareVersions("v0.2.0", "0.1.0") > 0)
        assertTrue(compareVersions("0.1.0", "0.1.0") == 0)
        assertTrue(compareVersions("0.1.0", "0.2.0") < 0)
        assertTrue(compareVersions("1.0", "0.9.9") > 0)
        assertTrue(compareVersions("v0.1.1-beta", "0.1.0") > 0)
    }

    @Test
    fun trackerSignaturesDetected() {
        val dex = "....Lcom/google/android/gms/ads/AdView;....Lcom/appsflyer/AppsFlyerLib;...."
            .toByteArray()
        val found = scanBytesForTrackers(dex)
        assertTrue("Google AdMob" in found)
        assertTrue("AppsFlyer" in found)
        assertTrue(scanBytesForTrackers("cisty kod bez trackeru".toByteArray()).isEmpty())
    }
}
