package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
private const val MIN = 60_000L
private const val P = 1_000L

private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

private val coding = Activity("coding", "Coding", PointRate(1000))
private val work = Activity("work", "Work", PointRate(1000), work = true)
private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), cost = PointRate(1000))

class PauseTest {
    private val e = Economy(Config(activities = listOf(coding, work), rewards = listOf(youtube)), ZONE)

    private fun coding(start: String, end: String? = null, pausedMin: Long = 0, pausedAt: String? = null) =
        Session("c", SessionKind.ACTIVITY, coding.id, at(start), end?.let(::at), pausedMillis = pausedMin * MIN, pausedAt = pausedAt?.let(::at))

    @Test
    fun `a paused session stops earning and its timer freezes`() {
        val s = coding("2026-12-07T09:00", pausedAt = "2026-12-07T09:20")
        val snap = e.snapshot(listOf(s), at("2026-12-07T10:00"))
        assertTrue(snap.active!!.session.paused)
        assertEquals(20 * P, snap.active!!.soFar.earnedPoints)
        assertEquals(20 * MIN, snap.active!!.soFar.durationMillis)
    }

    @Test
    fun `resumed time keeps counting from where it was, with no minute lost`() {
        // 09:00-09:20:30 running, paused 10 min, then running again until 09:40:30: 30 min.
        val s = coding("2026-12-07T09:00", pausedMin = 10)
        val snap = e.snapshot(listOf(s), at("2026-12-07T09:40:30"))
        assertEquals(30 * P, snap.points)
        assertEquals(30 * MIN + 30_000, snap.active!!.soFar.durationMillis)
    }

    @Test
    fun `a session stopped while paused earns only its running time`() {
        val s = coding("2026-12-07T09:00", "2026-12-07T11:00", pausedMin = 5, pausedAt = "2026-12-07T10:00")
        val snap = e.snapshot(listOf(s), at("2026-12-07T12:00"))
        assertEquals(55 * P, snap.points)
        assertEquals(55 * MIN, snap.settlements.single().durationMillis)
    }

    @Test
    fun `starting a reward while paused ends the session without earning the pause`() {
        val s = coding("2026-12-07T09:00", pausedAt = "2026-12-07T09:30")
        val r = Session("r", SessionKind.REWARD, youtube.id, at("2026-12-07T10:00"))
        val snap = e.snapshot(listOf(s, r), at("2026-12-07T10:05"))
        assertEquals(30 * P - 5 * P, snap.points)
    }

    @Test
    fun `paused work time doesn't count toward the day's work`() {
        val s = Session("w", SessionKind.ACTIVITY, work.id, at("2026-12-07T09:00"), at("2026-12-07T10:00"), pausedMillis = 15 * MIN)
        val snap = e.snapshot(listOf(s), at("2026-12-07T12:00"))
        assertEquals(45 * MIN, snap.unlock.workMillis)
    }

    @Test
    fun `copies from two devices merge to the later pause state`() {
        val plain = coding("2026-12-07T09:00")
        val paused = coding("2026-12-07T09:00", pausedAt = "2026-12-07T09:20")
        val resumed = coding("2026-12-07T09:00", pausedMin = 10)
        val now = at("2026-12-07T10:00")
        assertEquals(20 * P, e.snapshot(listOf(plain, paused), now).points)
        assertEquals(20 * P, e.snapshot(listOf(paused, plain), now).points)
        assertEquals(50 * P, e.snapshot(listOf(paused, resumed), now).points)
        assertEquals(50 * P, e.snapshot(listOf(resumed, paused, plain), now).points)
    }
}
