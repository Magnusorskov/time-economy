package app.timeeconomy

/** 3_725_000 ms -> "1:02:05", 125_000 -> "2:05". */
fun formatClock(millis: Long): String {
    val total = (millis.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** 5_400_000 ms -> "1h 30m", 300_000 -> "5m", 20_000 -> "0m". */
fun formatMinutes(millis: Long): String {
    val minutes = millis.coerceAtLeast(0) / 60_000
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h > 0 && m > 0 -> "${h}h ${m}m"
        h > 0 -> "${h}h"
        else -> "${m}m"
    }
}
