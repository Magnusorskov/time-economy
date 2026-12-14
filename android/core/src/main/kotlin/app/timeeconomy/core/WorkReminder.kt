package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The "start the work timer?" prompt once the workday's start time has passed. */
data class WorkReminderSettings(
    val enabled: Boolean = true,
    /** When each workday starts, in minutes since midnight (set alongside the work hours). Missing = no prompt that day. */
    val starts: Map<DayOfWeek, Int> = emptyMap(),
)

object WorkReminder {
    /** Delays offered on the prompt, in minutes. */
    val DELAYS = listOf(15, 30, 60, 120, 180)

    /**
     * When to check next: the delay the user picked while it is still ahead, else the next
     * workday start still ahead. Null when the reminder is off or no start time is set.
     */
    fun nextCheck(now: Instant, zone: ZoneId, settings: WorkReminderSettings, delayedUntil: Instant?): Instant? {
        if (!settings.enabled || settings.starts.isEmpty()) return null
        if (delayedUntil != null && delayedUntil.isAfter(now)) return delayedUntil
        val today = now.atZone(zone).toLocalDate()
        return (0L..7L).asSequence()
            .map { today.plusDays(it) }
            .mapNotNull { day ->
                val m = settings.starts[day.dayOfWeek] ?: return@mapNotNull null
                day.atTime(LocalTime.of(m / 60 % 24, m % 60)).atZone(zone).toInstant()
            }
            .firstOrNull { it.isAfter(now) }
    }

    /**
     * Whether to ask: a workday with work still left, Work not running, and not during Sleep.
     * Another activity running doesn't stop the prompt; starting Work replaces it.
     */
    fun shouldAsk(snapshot: Snapshot, config: Config): Boolean {
        val unlock = snapshot.unlock
        if (!unlock.workDay || unlock.workMet) return false
        if (snapshot.blackout != null) return false
        val running = snapshot.active?.session ?: return true
        return !(running.kind == SessionKind.ACTIVITY && config.activity(running.targetId)?.work == true)
    }
}
