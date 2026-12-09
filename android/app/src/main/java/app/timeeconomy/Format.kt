package app.timeeconomy

/** 3_725_000 ms -> "1:02:05", 125_000 -> "2:05". */
fun formatClock(millis: Long): String {
    val total = (millis.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** 5_400_000 ms -> "1h 30m", 300_000 -> "5m", 20_000 -> "<1m", 0 -> "0m". */
fun formatMinutes(millis: Long): String {
    if (millis in 1 until 60_000) return "<1m"
    val minutes = millis.coerceAtLeast(0) / 60_000
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}

/** Milli-points -> "12 pts", "12.5 pts" (rounded down to a tenth). */
fun formatPoints(milliPoints: Long): String {
    val tenths = milliPoints.coerceAtLeast(0) / 100
    val whole = tenths / 10
    val frac = tenths % 10
    return if (frac == 0L) "$whole pts" else "$whole.$frac pts"
}

/** 1500 -> "1.5", 1000 -> "1", 250 -> "0.25". */
fun formatRate(milliPerMinute: Int): String =
    java.math.BigDecimal(milliPerMinute).movePointLeft(3).stripTrailingZeros().toPlainString()

/** "1.5" or "1,5" -> 1500. Null when it isn't a number from 0 to 100 with at most 3 decimals. */
/** "3" -> 3000. Whole points per minute from 1 to 1000 (rule 17), or null. */
fun parseWholeRate(text: String, min: Int = 1): Int? = text.trim().toIntOrNull()?.takeIf { it in min..1000 }?.let { it * 1000 }

fun parseRate(text: String): Int? {
    val value = text.trim().replace(',', '.').toBigDecimalOrNull() ?: return null
    if (value.signum() < 0 || value > java.math.BigDecimal(100) || value.stripTrailingZeros().scale() > 3) return null
    return value.movePointRight(3).toInt()
}
