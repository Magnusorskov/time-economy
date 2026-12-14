package app.timeeconomy.core

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** The "start the work timer?" prompt once the usual start of the workday has passed. */
data class WorkReminderSettings(
    val enabled: Boolean = true,
    /** When the workday usually starts, in minutes since midnight. */
    val minuteOfDay: Int = 9 * 60,
)

object WorkReminder {
    /** Delays offered on the prompt, in minutes. */
    val DELAYS = listOf(15, 30, 60, 120, 180)

    /**
     * When to check next: the delay the user picked while it is still ahead, else the next
     * occurrence of the reminder time. Null when the reminder is off.
     */
    fun nextCheck(now: Instant, zone: ZoneId, settings: WorkReminderSettings, delayedUntil: Instant?): Instant? {
        if (!settings.enabled) return null
        if (delayedUntil != null && delayedUntil.isAfter(now)) return delayedUntil
        val time = LocalTime.of(settings.minuteOfDay / 60 % 24, settings.minuteOfDay % 60)
        val today = now.atZone(zone).toLocalDate()
        val todayAt = today.atTime(time).atZone(zone).toInstant()
        return if (todayAt.isAfter(now)) todayAt else today.plusDays(1).atTime(time).atZone(zone).toInstant()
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
