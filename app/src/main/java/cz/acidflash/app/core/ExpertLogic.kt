package cz.acidflash.app.core

import java.util.Calendar

/**
 * Čistá logika expertní sekce (bez Androidu) – jde testovat unit testy.
 * Dny v týdnu: bit 0 = pondělí … bit 6 = neděle, maska 0 = každý den.
 */

val DAY_NAMES = listOf("Po", "Út", "St", "Čt", "Pá", "So", "Ne")

fun daysLabel(mask: Int): String = when {
    mask == 0 || mask == 0x7F -> "každý den"
    mask == 0x1F -> "Po–Pá"
    mask == 0x60 -> "So–Ne"
    else -> DAY_NAMES.filterIndexed { i, _ -> mask and (1 shl i) != 0 }.joinToString(", ")
}

/** Bit dne pro Calendar.DAY_OF_WEEK (neděle = 1 … sobota = 7). */
private fun dayBit(calendarDayOfWeek: Int): Int = when (calendarDayOfWeek) {
    Calendar.MONDAY -> 0
    Calendar.TUESDAY -> 1
    Calendar.WEDNESDAY -> 2
    Calendar.THURSDAY -> 3
    Calendar.FRIDAY -> 4
    Calendar.SATURDAY -> 5
    else -> 6 // neděle
}

private fun atTime(base: Calendar, hour: Int, minute: Int): Calendar =
    (base.clone() as Calendar).apply {
        set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
        set(Calendar.MINUTE, minute.coerceIn(0, 59))
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }

private fun matchesDay(cal: Calendar, mask: Int): Boolean =
    mask == 0 || mask and (1 shl dayBit(cal.get(Calendar.DAY_OF_WEEK))) != 0

/** Příští výskyt času [hour]:[minute] v povolených dnech, přísně po [nowMillis]. */
fun nextRunMillis(hour: Int, minute: Int, daysMask: Int, nowMillis: Long): Long {
    val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
    for (offset in 0..8) {
        val day = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
        if (!matchesDay(day, daysMask)) continue
        val candidate = atTime(day, hour, minute)
        if (candidate.timeInMillis > nowMillis) return candidate.timeInMillis
    }
    // Nemělo by nastat (maska má vždy aspoň jeden den v příštích 8 dnech).
    return nowMillis + 24L * 60 * 60 * 1000
}

/** Poslední výskyt času [hour]:[minute] v povolených dnech, nejpozději v [nowMillis]. */
fun prevRunMillis(hour: Int, minute: Int, daysMask: Int, nowMillis: Long): Long {
    val now = Calendar.getInstance().apply { timeInMillis = nowMillis }
    for (offset in 0..8) {
        val day = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -offset) }
        if (!matchesDay(day, daysMask)) continue
        val candidate = atTime(day, hour, minute)
        if (candidate.timeInMillis <= nowMillis) return candidate.timeInMillis
    }
    return nowMillis - 24L * 60 * 60 * 1000
}

/** Porovnání verzí typu "0.1.0" / "v0.2.1-beta": záporné = a je starší. */
fun compareVersions(a: String, b: String): Int {
    fun parts(v: String): List<Int> = v.trim().removePrefix("v").removePrefix("V")
        .substringBefore('-').substringBefore('+')
        .split('.').map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
    val pa = parts(a)
    val pb = parts(b)
    for (i in 0 until maxOf(pa.size, pb.size)) {
        val diff = (pa.getOrElse(i) { 0 }) - (pb.getOrElse(i) { 0 })
        if (diff != 0) return diff
    }
    return 0
}
