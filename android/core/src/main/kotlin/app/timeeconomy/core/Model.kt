package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.Instant
import java.time.LocalTime

/**
 * A rate in points per minute, kept in thousandths of a point so 1.5 pt/min is exact (1500).
 * Activities earn at their rate; rewards cost their rate while they run.
 * All point amounts in the ledger are milli-points (1 point = 1000).
 */
data class PointRate(val milliPerMinute: Int) {
    init {
        require(milliPerMinute >= 0) { "Rate can't be negative" }
    }

    /** Milli-points earned or spent over [millis] of time (rounded down). */
    fun pointsFor(millis: Long): Long = millis * milliPerMinute / 60_000

    /** How much time [milliPoints] buys at this rate (rounded down). Free rates never run out. */
    fun millisFor(milliPoints: Long): Long =
        if (milliPerMinute == 0) Long.MAX_VALUE else milliPoints.coerceAtLeast(0) * 60_000 / milliPerMinute

    companion object {
        fun perMinute(points: Double) = PointRate(Math.round(points * 1000).toInt())
        val ONE = PointRate(1000)
    }
}

data class Activity(
    val id: String,
    val name: String,
    val earn: PointRate,
    /** Work counts toward the daily/weekly work requirement instead of the productive one. */
    val work: Boolean = false,
    /** Deleted in the apps: hidden, but past sessions still count. */
    val archived: Boolean = false,
    /** Whether time on it counts toward the daily productive minutes (work never does). */
    val countsProductive: Boolean = true,
    /** Look: order in lists, icon name and colour (ARGB, null = theme colour). */
    val style: Style = Style(),
) {
    /** Productive time: earns points, isn't work, and is marked as productive. */
    val productive: Boolean get() = !work && countsProductive && earn.milliPerMinute > 0
}

/** How an activity or reward looks in the apps. */
data class Style(val position: Int = 0, val icon: String? = null, val color: Long? = null)

data class Reward(
    val id: String,
    val name: String,
    /** Android package names that belong to this reward. */
    val packages: Set<String> = emptySet(),
    /** Web domains that belong to this reward, e.g. "youtube.com" (subdomains match too). */
    val domains: Set<String> = emptySet(),
    /** Whether the reward's apps/domains are locked when no valid session is running. */
    val hardBlock: Boolean = true,
    val archived: Boolean = false,
    /** Points per minute while a session for this reward runs (after any daily grant is used up). */
    val cost: PointRate = PointRate.ONE,
    val style: Style = Style(),
) {
    /**
     * No app or website to watch (e.g. Reading): its time can't be metered, so its sessions are
     * started and stopped by hand and keep running whatever is in front.
     */
    val isManual: Boolean get() = packages.isEmpty() && domains.isEmpty() && id != BROWSING_REWARD_ID
}

/**
 * Free minutes that unlock [rewardIds] directly each day, without costing points.
 * They reset at local midnight and never turn into points.
 */
data class DailyGrant(
    val id: String,
    val name: String,
    val minutesPerDay: Int,
    val rewardIds: Set<String>,
)

/**
 * A recurring daily time window. If [end] is not after [start] the window runs overnight
 * and ends on the following day. [days] are the days the window *starts* on.
 */
data class TimeWindow(
    val start: LocalTime,
    val end: LocalTime,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
) {
    val overnight: Boolean get() = !end.isAfter(start)
}

data class BlackoutWindow(val id: String, val window: TimeWindow)

/** Caps total reward spending (daily grants + pool combined) inside each occurrence of [window]. */
data class FocusWindow(val id: String, val window: TimeWindow, val capMinutes: Int)

/**
 * What must be done each day before rewards unlock, and when points expire.
 * The defaults require nothing, so a config without rules behaves like plain earn-and-spend.
 */
data class Rules(
    /**
     * Work needed on each weekday before rewards unlock, in minutes (missing or 0 = none).
     * Work beyond a day's need counts toward later days of the same week (rule 12).
     */
    val workMinutes: Map<DayOfWeek, Int> = emptyMap(),
    /**
     * Alternating weeks: when set, weeks alternate A and B, the week starting on this Monday being an
     * A week. A weeks use [workMinutes] and B weeks use [workMinutesB]. Null = every week is the same.
     */
    val weekAMonday: LocalDate? = null,
    val workMinutesB: Map<DayOfWeek, Int> = emptyMap(),
    /** Productive (non-work, point-earning) minutes needed each day before rewards unlock. */
    val productiveMinutesPerDay: Int = 0,
    /**
     * Points expire when a new week starts (Monday 00:00 local time), so they can be saved up
     * during the week and spent on the weekend, but never stack up forever.
     */
    val weeklyReset: Boolean = false,
    /**
     * Prepaid rewards: minutes are bought upfront with points ([SessionKind.PURCHASE]) and reward
     * sessions only use bought minutes (and daily grants), never points directly. The apps turn
     * this on and start/stop reward sessions as the reward's app or site comes to the front, so
     * bought time only ticks while it is really in use. Off by default for the plain timer model.
     */
    val prepaid: Boolean = false,
    /** Length of the work break started with a button, in minutes (0 = no break button). */
    val breakMinutes: Int = 0,
) {
    /** True when [date] falls in a B week. */
    fun isWeekB(date: LocalDate): Boolean {
        val anchor = weekAMonday ?: return false
        val monday = date.minusDays((date.dayOfWeek.value - 1).toLong())
        val anchorMonday = anchor.minusDays((anchor.dayOfWeek.value - 1).toLong())
        return Math.floorMod(ChronoUnit.WEEKS.between(anchorMonday, monday), 2L) == 1L
    }

    /** Minutes of work expected on [date], from its A or B week. */
    fun workMinutesOn(date: LocalDate): Int =
        ((if (isWeekB(date)) workMinutesB else workMinutes)[date.dayOfWeek] ?: 0).coerceAtLeast(0)

    /** A week's total: the sum of its days. */
    fun workMinutesInWeek(weekB: Boolean): Int =
        (if (weekB) workMinutesB else workMinutes).values.sumOf { it.coerceAtLeast(0) }

    companion object {
        /** The same work minutes on each of [days] (Mon-Fri by default). */
        fun sameEveryDay(minutes: Int, days: Set<DayOfWeek> = DayOfWeek.entries.filter { it.value <= 5 }.toSet()) =
            days.associateWith { minutes }
    }
}

/**
 * This config plus the activities and rewards of [current] it doesn't have. Each device records
 * config versions when it sees a change, so a version saved before an activity synced to this
 * device lacks it, though the other device already earned with it. Using today's definition for
 * such items keeps every device's balance the same.
 */
fun Config.withItemsFrom(current: Config): Config {
    val acts = activities.map { it.id }.toSet()
    val rews = rewards.map { it.id }.toSet()
    val missingActs = current.activities.filter { it.id !in acts }
    val missingRews = current.rewards.filter { it.id !in rews }
    if (missingActs.isEmpty() && missingRews.isEmpty()) return this
    return copy(activities = activities + missingActs, rewards = rewards + missingRews)
}

data class Config(
    val rules: Rules = Rules(),
    val activities: List<Activity> = emptyList(),
    val rewards: List<Reward> = emptyList(),
    val grants: List<DailyGrant> = emptyList(),
    val blackouts: List<BlackoutWindow> = emptyList(),
    val focusWindows: List<FocusWindow> = emptyList(),
) {
    fun activity(id: String) = activities.firstOrNull { it.id == id }
    fun reward(id: String) = rewards.firstOrNull { it.id == id }
}

/**
 * The "Browsing" reward: one session unlocks every blocked website at once (in phone browsers and
 * on the Mac), so the browser stays usable for normal things. Apps keep their own rewards.
 * Seeded on every device with this fixed id (UUID.nameUUIDFromBytes("time-economy-seed:browsing")).
 */
const val BROWSING_REWARD_ID = "24fa40fe-8ce0-3257-834d-f2fdd82de21c"

/**
 * Websites belong only to Browsing: one blocked-sites list. Returns the rewards to save so that
 * sites listed on other rewards (older setups) move to Browsing, or nothing when already so.
 * Sites of archived or not-blocked rewards weren't blocked, so they are dropped, not moved.
 */
fun Config.sitesMovedToBrowsing(): List<Reward> {
    val browsing = reward(BROWSING_REWARD_ID) ?: return emptyList()
    val others = rewards.filter { it.id != BROWSING_REWARD_ID && it.domains.isNotEmpty() }
    val moved = others.filter { it.hardBlock && !it.archived }.flatMap { it.domains }
    val domains = browsing.domains + moved
    val updated = browsing.copy(domains = domains, hardBlock = browsing.hardBlock || domains.isNotEmpty())
    return listOfNotNull(updated.takeIf { it != browsing }) + others.map { it.copy(domains = emptySet()) }
}

enum class SessionKind {
    ACTIVITY,
    REWARD,
    /** Buying [Session.minutes] of a reward with points. Instant: its end equals its start. */
    PURCHASE,
    /**
     * A work break the user started (rule 20): from [Session.start] to [Session.end] rewards may
     * be used even before the day is unlocked. Its end is set when it starts (start + the break
     * length); ending it early moves the end earlier.
     */
    BREAK,
    /**
     * Test points from the developer tool in debug builds: [Session.minutes] whole points, given
     * at [Session.start]. Instant, kept on the device only (never synced).
     */
    BONUS,
    /**
     * Days off (rule 22): no work is needed on the days from [Session.start] (local midnight of the
     * first day) until [Session.end] (local midnight after the last day). [Session.targetId] says
     * why: [DayOff.SICK] or [DayOff.HOLIDAY]. Taken behind the emergency password; can be deleted.
     */
    DAY_OFF,
    /**
     * Work done while the timer wasn't running, added afterwards (rule 23): [Session.targetId] is
     * the Work activity, from [Session.start] to [Session.end], both today and in the past. Counts
     * as work time like a Work session but earns no points. Added behind the emergency password;
     * can be deleted.
     */
    LOGGED_WORK,
}

/**
 * Why a [SessionKind.DAY_OFF] was taken (its target id). Fixed UUIDs, since target_id is a uuid
 * column on the server: UUID.nameUUIDFromBytes("time-economy-seed:sick" / ":holiday").
 */
object DayOff {
    const val SICK = "f6f48160-0285-386a-a7d7-c3fba5422e6b"
    const val HOLIDAY = "a1a82b20-ba24-3955-a18c-97f83febeda3"
}

/**
 * A timer session. [id] is a UUID generated on the device that started it, so the same
 * session synced twice is only counted once. [end] is null while the session is running.
 */
data class Session(
    val id: String,
    val kind: SessionKind,
    val targetId: String,
    val start: Instant,
    val end: Instant? = null,
    /** Minutes bought, for [SessionKind.PURCHASE]; 0 otherwise. */
    val minutes: Int = 0,
    /** Deleted by the user: ignored everywhere (rule 18). */
    val deleted: Boolean = false,
    /** Activities: paused time from earlier pauses that have been resumed, in millis. */
    val pausedMillis: Long = 0,
    /** Activities: when the current pause began; null while not paused. */
    val pausedAt: Instant? = null,
) {
    /** True while a running session is paused. */
    val paused: Boolean get() = pausedAt != null && end == null

    /** Paused time between [start] and [t], in millis. */
    fun pausedBy(t: Instant): Long {
        val current = pausedAt?.let { maxOf(0, t.toEpochMilli() - it.toEpochMilli()) } ?: 0
        return (pausedMillis + current).coerceIn(0, maxOf(0, t.toEpochMilli() - start.toEpochMilli()))
    }

    /** Time actually running between [start] and [t] (pauses left out), in millis. */
    fun activeMillis(t: Instant): Long = maxOf(0, t.toEpochMilli() - start.toEpochMilli()) - pausedBy(t)

    /**
     * Pause states only move forward: paused time only grows, and a pause comes after the resume
     * before it. So two copies of a session merge by keeping the later pause state; between two
     * open pauses the earlier one wins (it counts less time).
     */
    fun withPauseOf(other: Session): Session {
        val mine = compareValuesBy(this, other, { it.pausedMillis }, { it.pausedAt != null })
        val later = when {
            mine > 0 -> this
            mine < 0 -> other
            pausedAt != null && other.pausedAt != null && other.pausedAt.isBefore(pausedAt) -> other
            else -> this
        }
        return copy(pausedMillis = later.pausedMillis, pausedAt = later.pausedAt)
    }
}

/** A concrete occurrence of a [TimeWindow]: [start, end). */
data class Interval(val start: Instant, val end: Instant) {
    operator fun contains(t: Instant) = !t.isBefore(start) && t.isBefore(end)
}
