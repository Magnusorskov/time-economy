package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime

/** Earn rate: [activityMinutes] of activity earns [rewardMinutes] of reward time (e.g. 3:1). */
data class Rate(val activityMinutes: Int, val rewardMinutes: Int) {
    init {
        require(activityMinutes > 0 && rewardMinutes > 0) { "Rate parts must be positive" }
    }

    fun earnedMillis(activityMillis: Long): Long = activityMillis * rewardMinutes / activityMinutes
}

data class Activity(
    val id: String,
    val name: String,
    val rate: Rate,
    val archived: Boolean = false,
)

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
)

/** A free allowance that resets at local midnight and can only be spent by [rewardIds]. */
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

data class Config(
    val activities: List<Activity> = emptyList(),
    val rewards: List<Reward> = emptyList(),
    val grants: List<DailyGrant> = emptyList(),
    val blackouts: List<BlackoutWindow> = emptyList(),
    val focusWindows: List<FocusWindow> = emptyList(),
) {
    fun activity(id: String) = activities.firstOrNull { it.id == id }
    fun reward(id: String) = rewards.firstOrNull { it.id == id }
}

enum class SessionKind { ACTIVITY, REWARD }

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
)

/** A concrete occurrence of a [TimeWindow]: [start, end). */
data class Interval(val start: Instant, val end: Instant) {
    operator fun contains(t: Instant) = !t.isBefore(start) && t.isBefore(end)
}
