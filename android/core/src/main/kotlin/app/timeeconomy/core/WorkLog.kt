package app.timeeconomy.core

import java.time.Instant
import java.time.ZoneId

/**
 * Adding work done while the timer wasn't running (rule 23). Only today's work can be added: from
 * the workday's start time (or midnight when none is set) until now, at least a minute, and never
 * over time that's already in the log.
 */
object WorkLog {
    enum class Problem {
        /** The end isn't after the start, or the span is under a minute. */
        TOO_SHORT,
        /** The start is before today's workday start (or before today). */
        TOO_EARLY,
        /** The end is later than now. */
        IN_FUTURE,
        /** Another session, a break or logged work already covers part of the span. */
        OVERLAPS,
        /** There is no Work activity to log the time for. */
        NO_WORK,
    }

    private const val MINUTE = 60_000L

    /**
     * Earliest allowed start today: the workday's start time from [startMinuteOfDay] (minutes since
     * midnight, null when none is set for today) or else local midnight.
     */
    fun earliest(now: Instant, zone: ZoneId, startMinuteOfDay: Int?): Instant {
        val midnight = now.atZone(zone).toLocalDate().atStartOfDay(zone)
        return startMinuteOfDay?.let { midnight.plusMinutes(it.toLong()).toInstant() } ?: midnight.toInstant()
    }

    /** What's wrong with logging work from [start] to [end], or null when it can be added. */
    fun check(
        start: Instant,
        end: Instant,
        now: Instant,
        zone: ZoneId,
        startMinuteOfDay: Int?,
        config: Config,
        sessions: Collection<Session>,
    ): Problem? {
        if (config.activities.none { it.work }) return Problem.NO_WORK
        if (end.isAfter(now)) return Problem.IN_FUTURE
        if (start.isBefore(earliest(now, zone, startMinuteOfDay))) return Problem.TOO_EARLY
        if (end.toEpochMilli() - start.toEpochMilli() < MINUTE) return Problem.TOO_SHORT
        val taken = Economy(config, zone).normalize(sessions).filter {
            it.kind == SessionKind.ACTIVITY || it.kind == SessionKind.REWARD ||
                it.kind == SessionKind.BREAK || it.kind == SessionKind.LOGGED_WORK
        }
        // A running session covers everything up to now.
        if (taken.any { it.start.isBefore(end) && (it.end ?: now).isAfter(start) }) return Problem.OVERLAPS
        return null
    }

    /** The session to add, for the Work activity in [config]. */
    fun session(id: String, config: Config, start: Instant, end: Instant): Session? {
        val work = config.activities.firstOrNull { it.work && !it.archived } ?: config.activities.firstOrNull { it.work } ?: return null
        return Session(id, SessionKind.LOGGED_WORK, work.id, start, end)
    }
}
