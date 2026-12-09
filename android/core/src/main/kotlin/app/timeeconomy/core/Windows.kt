package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Expands recurring windows into concrete intervals in a time zone. */
object Windows {

    /** Occurrence of [window] that starts on [day], or null if the window isn't active that day. */
    fun occurrenceOn(window: TimeWindow, day: LocalDate, zone: ZoneId): Interval? {
        if (day.dayOfWeek !in window.days) return null
        val start = day.atTime(window.start).atZone(zone).toInstant()
        val endDay = if (window.overnight) day.plusDays(1) else day
        val end = endDay.atTime(window.end).atZone(zone).toInstant()
        return Interval(start, end)
    }

    /** Occurrences of [window] that overlap [from, to). */
    fun occurrences(window: TimeWindow, from: Instant, to: Instant, zone: ZoneId): List<Interval> {
        val first = from.atZone(zone).toLocalDate().minusDays(1)
        val last = to.atZone(zone).toLocalDate()
        val out = mutableListOf<Interval>()
        var d = first
        while (!d.isAfter(last)) {
            occurrenceOn(window, d, zone)?.let { if (it.start.isBefore(to) && it.end.isAfter(from)) out += it }
            d = d.plusDays(1)
        }
        return out
    }

    /** The occurrence of [window] containing [t], if any. */
    fun containing(window: TimeWindow, t: Instant, zone: ZoneId): Interval? =
        occurrences(window, t, t.plusMillis(1), zone).firstOrNull { t in it }
}
