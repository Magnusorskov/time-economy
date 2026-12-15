package app.timeeconomy.core

import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * A work break pauses the running activity, and the activity carries on when the break ends.
 *
 * The break remembers the paused session: its target is that session's id ([NO_TARGET] when
 * nothing was running). When the break is over:
 * - the session is still paused: it resumes from the break's end, so the break isn't counted;
 * - a reward stopped it during the break: the same activity starts again at the break's end,
 *   as a new session with an id made from the break's id, so two devices never both add one.
 *
 * Every device can run this; resuming and restarting give the same result on each.
 */
object BreakResume {
    /** Target of a break that paused nothing. */
    const val NO_TARGET = "break"

    /** How long after a break's end a stopped activity is still started again. */
    val RESTART_WITHIN: Duration = Duration.ofMinutes(30)

    /** How far back finished breaks are looked at. */
    private val LOOK_BACK: Duration = Duration.ofHours(16)

    sealed class Action {
        abstract val breakId: String
        abstract val at: Instant

        /** Resume the paused session [sessionId] at [at] (the break's end). */
        data class Resume(override val breakId: String, val sessionId: String, val activityId: String, override val at: Instant) : Action()

        /** Start [activityId] again as session [sessionId] from [at] (the break's end). */
        data class Restart(override val breakId: String, val sessionId: String, val activityId: String, override val at: Instant) : Action()
    }

    /** Id of the session that carries on after break [breakId]; the same on every device. */
    fun restartId(breakId: String): String = UUID.nameUUIDFromBytes("time-economy-break-resume:$breakId".toByteArray()).toString()

    /**
     * What to do now for breaks that are over. [mayRestart] tells whether this device may start a
     * stopped activity again for a break (false when the user stopped it on purpose).
     */
    fun due(sessions: List<Session>, now: Instant, mayRestart: (breakId: String) -> Boolean = { true }): Action? {
        val byId = sessions.associateBy { it.id }
        val running = sessions.filter { it.end == null && !it.deleted && it.kind.single }
        val ended = sessions
            .filter { it.kind == SessionKind.BREAK && !it.deleted && it.targetId != NO_TARGET }
            .filter { b -> b.end != null && !b.end.isAfter(now) && Duration.between(b.end, now) < LOOK_BACK }
            .sortedByDescending { it.end }
        for (b in ended) {
            val end = b.end ?: continue
            val paused = byId[b.targetId] ?: continue
            if (paused.deleted || paused.kind != SessionKind.ACTIVITY) continue
            if (paused.end == null) {
                // Still paused by this break (not paused again by hand after it).
                val at = paused.pausedAt ?: continue
                if (at.isAfter(end) || at.isBefore(b.start.minusSeconds(5))) continue
                return Action.Resume(b.id, paused.id, paused.targetId, end)
            }
            // Stopped during the break (a reward started): start it again, once.
            if (Duration.between(end, now) >= RESTART_WITHIN || !mayRestart(b.id)) continue
            val id = restartId(b.id)
            if (byId.containsKey(id) || running.isNotEmpty()) continue
            // Something else ran on after the break: the user moved on. (A reward the break's end
            // stopped ends right at it; a few seconds of slack for the device that stops it.)
            val slack = end.plusSeconds(5)
            if (sessions.any { !it.deleted && it.kind.single && it.id != paused.id && it.end?.isAfter(slack) == true }) continue
            if (paused.end.isAfter(end)) continue
            return Action.Restart(b.id, id, paused.targetId, end)
        }
        return null
    }

    private val SessionKind.single get() = this == SessionKind.ACTIVITY || this == SessionKind.REWARD
}
