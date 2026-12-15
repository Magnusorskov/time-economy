package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")

private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

class BreakResumeTest {
    private val workId = "work"
    private val brk = Session("b1", SessionKind.BREAK, "w1", at("2026-12-15T12:00"), at("2026-12-15T12:30"))
    private val pausedWork = Session("w1", SessionKind.ACTIVITY, workId, at("2026-12-15T09:00"), pausedAt = at("2026-12-15T12:00"))

    @Test
    fun `nothing happens during the break`() {
        assertNull(BreakResume.due(listOf(pausedWork, brk.copy(end = at("2026-12-15T12:30"))), at("2026-12-15T12:10")))
    }

    @Test
    fun `paused work resumes at the break's end`() {
        val action = BreakResume.due(listOf(pausedWork, brk), at("2026-12-15T12:30:01"))
        assertEquals(BreakResume.Action.Resume("b1", "w1", workId, at("2026-12-15T12:30")), action)
    }

    @Test
    fun `a break ended early resumes work then`() {
        val early = brk.copy(end = at("2026-12-15T12:12"))
        val action = BreakResume.due(listOf(pausedWork, early), at("2026-12-15T12:12:01"))
        assertEquals(at("2026-12-15T12:12"), (action as BreakResume.Action.Resume).at)
    }

    @Test
    fun `the paused time is the break, so the work timer just carries on`() {
        val resumed = pausedWork.copy(pausedMillis = 30 * 60_000L, pausedAt = null)
        assertEquals(3 * 3_600_000L, resumed.activeMillis(at("2026-12-15T12:30")))
        assertNull(BreakResume.due(listOf(resumed, brk), at("2026-12-15T12:31")), "already resumed")
    }

    @Test
    fun `a break that paused nothing does nothing`() {
        assertNull(BreakResume.due(listOf(brk.copy(targetId = BreakResume.NO_TARGET)), at("2026-12-15T12:31")))
    }

    @Test
    fun `work paused again by hand after the break isn't resumed`() {
        val later = pausedWork.copy(pausedMillis = 30 * 60_000L, pausedAt = at("2026-12-15T13:00"))
        assertNull(BreakResume.due(listOf(later, brk), at("2026-12-15T13:05")))
    }

    @Test
    fun `work a reward stopped during the break starts again at its end`() {
        val stopped = pausedWork.copy(end = at("2026-12-15T12:00"))
        val reward = Session("r1", SessionKind.REWARD, "yt", at("2026-12-15T12:05"), at("2026-12-15T12:30"))
        val action = BreakResume.due(listOf(stopped, brk, reward), at("2026-12-15T12:30:02"))
        assertEquals(BreakResume.Action.Restart("b1", BreakResume.restartId("b1"), workId, at("2026-12-15T12:30")), action)
    }

    @Test
    fun `no restart while the reward still runs, once restarted, or on another device`() {
        val stopped = pausedWork.copy(end = at("2026-12-15T12:00"))
        val running = Session("r1", SessionKind.REWARD, "yt", at("2026-12-15T12:05"))
        assertNull(BreakResume.due(listOf(stopped, brk, running), at("2026-12-15T12:30:02")))
        val again = Session(BreakResume.restartId("b1"), SessionKind.ACTIVITY, workId, at("2026-12-15T12:30"), at("2026-12-15T12:40"))
        assertNull(BreakResume.due(listOf(stopped, brk, again), at("2026-12-15T12:41")))
        assertNull(BreakResume.due(listOf(stopped, brk), at("2026-12-15T12:31")) { false })
    }

    @Test
    fun `no restart long after the break or after something else ran`() {
        val stopped = pausedWork.copy(end = at("2026-12-15T12:00"))
        assertNull(BreakResume.due(listOf(stopped, brk), at("2026-12-15T13:05")))
        val reading = Session("x", SessionKind.ACTIVITY, "reading", at("2026-12-15T12:20"), at("2026-12-15T12:50"))
        assertNull(BreakResume.due(listOf(stopped, brk, reading), at("2026-12-15T12:51")))
    }

    @Test
    fun `the restart id is the same on every device`() {
        // The Mac computes the same value (BreakTests.testRestartIdMatchesThePhone).
        assertEquals("7d0ef94d-7907-3ec1-87cf-8f5aabd86b1f", BreakResume.restartId("b1"))
    }
}
