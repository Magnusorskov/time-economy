package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkLogTest {
    private val zone: ZoneId = ZoneId.of("Europe/Copenhagen")
    private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(zone).toInstant()
    private val min = 60_000L

    private val work = Activity("work", "Work", PointRate(500), work = true)
    private val coding = Activity("coding", "Coding", PointRate(1000))
    private val youtube = Reward("yt", "YouTube")
    private val config = Config(
        activities = listOf(work, coding),
        rewards = listOf(youtube),
        rules = Rules(workMinutes = Rules.sameEveryDay(450)),
    )
    private val now = at("2026-12-14T12:00") // a Monday
    private val eight = 8 * 60

    private fun check(from: String, to: String, sessions: List<Session> = emptyList(), start: Int? = eight) =
        WorkLog.check(at(from), at(to), now, zone, start, config, sessions)

    @Test
    fun `today's work from the start time until now can be logged`() {
        assertNull(check("2026-12-14T08:00", "2026-12-14T12:00"))
    }

    @Test
    fun `not before the workday starts, nor before today when no start time is set`() {
        assertEquals(WorkLog.Problem.TOO_EARLY, check("2026-12-14T07:59", "2026-12-14T10:00"))
        assertNull(check("2026-12-14T06:00", "2026-12-14T10:00", start = null))
        assertEquals(WorkLog.Problem.TOO_EARLY, check("2026-12-13T23:00", "2026-12-14T10:00", start = null))
    }

    @Test
    fun `not into the future, and at least a minute`() {
        assertEquals(WorkLog.Problem.IN_FUTURE, check("2026-12-14T09:00", "2026-12-14T12:01"))
        assertEquals(WorkLog.Problem.TOO_SHORT, check("2026-12-14T09:00", "2026-12-14T09:00:30"))
        assertEquals(WorkLog.Problem.TOO_SHORT, check("2026-12-14T10:00", "2026-12-14T09:00"))
    }

    @Test
    fun `never over sessions, breaks, logged work or the running session`() {
        val coded = Session("c", SessionKind.ACTIVITY, "coding", at("2026-12-14T09:00"), at("2026-12-14T09:30"))
        assertEquals(WorkLog.Problem.OVERLAPS, check("2026-12-14T08:00", "2026-12-14T09:10", listOf(coded)))
        assertNull(check("2026-12-14T08:00", "2026-12-14T09:00", listOf(coded)))
        assertNull(check("2026-12-14T09:30", "2026-12-14T10:00", listOf(coded)))

        val brk = Session("b", SessionKind.BREAK, "break", at("2026-12-14T10:00"), at("2026-12-14T10:30"))
        assertEquals(WorkLog.Problem.OVERLAPS, check("2026-12-14T10:15", "2026-12-14T11:00", listOf(brk)))

        val logged = Session("l", SessionKind.LOGGED_WORK, "work", at("2026-12-14T08:00"), at("2026-12-14T09:00"))
        assertEquals(WorkLog.Problem.OVERLAPS, check("2026-12-14T08:30", "2026-12-14T08:45", listOf(logged)))

        val running = Session("r", SessionKind.REWARD, "yt", at("2026-12-14T11:00"))
        assertEquals(WorkLog.Problem.OVERLAPS, check("2026-12-14T10:00", "2026-12-14T11:30", listOf(running)))
        assertNull(check("2026-12-14T10:00", "2026-12-14T11:00", listOf(running)))

        // Deleted sessions don't block.
        assertNull(check("2026-12-14T09:00", "2026-12-14T09:30", listOf(coded.copy(deleted = true))))
    }

    @Test
    fun `logged work counts as work time but earns no points`() {
        val logged = WorkLog.session("l", config, at("2026-12-14T08:00"), at("2026-12-14T11:30"))!!
        val snap = Economy(config, zone).snapshot(listOf(logged), now)
        assertEquals(0L, snap.points)
        assertEquals(210 * min, snap.unlock.workMillis)
        assertEquals(450 * min, snap.unlock.workNeededMillis) // the day's target, not what's left
        assertEquals(0L, snap.settlements.single().earnedPoints)
    }

    @Test
    fun `logged work tops up a day so rewards unlock, and can be deleted`() {
        val timed = Session("w", SessionKind.ACTIVITY, "work", at("2026-12-14T12:00"), at("2026-12-14T16:00"))
        val logged = WorkLog.session("l", config, at("2026-12-14T08:30"), at("2026-12-14T12:00"))!!
        val later = at("2026-12-14T16:00")
        val e = Economy(config, zone)
        val both = e.snapshot(listOf(timed, logged), later)
        assertTrue(both.unlock.workMet)
        assertEquals(120 * 1000L, both.points) // only the timed 4 hours earn

        val undone = e.snapshot(listOf(timed, logged, logged.copy(deleted = true)), later)
        assertEquals(240 * min, undone.unlock.workMillis)
    }
}
