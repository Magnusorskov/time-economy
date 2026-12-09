package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

private val coding = Activity("coding", "Coding", PointRate(1000))
private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), cost = PointRate(3000))
private val reddit = Reward("rd", "Reddit", setOf("com.reddit.frontpage"), cost = PointRate(3000))

class MeterTest {
    private val e = Economy(Config(rules = Rules(prepaid = true), activities = listOf(coding), rewards = listOf(youtube, reddit)), ZONE)
    private val earned = Session("a", SessionKind.ACTIVITY, coding.id, at("2026-12-07T09:00"), at("2026-12-07T10:00"))
    private val boughtYt = Session("b", SessionKind.PURCHASE, youtube.id, at("2026-12-07T10:00"), at("2026-12-07T10:00"), 10)
    private val runningYt = Session("u", SessionKind.REWARD, youtube.id, at("2026-12-07T10:01"), null)

    private fun snap(vararg s: Session) = e.snapshot(listOf(earned, boughtYt, *s), at("2026-12-07T10:02"))

    @Test
    fun `starts when a reward with bought time comes to the front`() {
        assertEquals(MeterAction.Start(youtube.id), Meter.decide(e, snap(), youtube.id, unknown = false, startedHere = null))
    }

    @Test
    fun `does nothing without bought time`() {
        assertEquals(MeterAction.None, Meter.decide(e, snap(), reddit.id, unknown = false, startedHere = null))
    }

    @Test
    fun `keeps running while the reward stays in front`() {
        assertEquals(MeterAction.None, Meter.decide(e, snap(runningYt), youtube.id, unknown = false, startedHere = "u"))
    }

    @Test
    fun `stops its own session when the reward leaves the front`() {
        assertEquals(MeterAction.Stop("u"), Meter.decide(e, snap(runningYt), null, unknown = false, startedHere = "u"))
    }

    @Test
    fun `never stops a session another device started`() {
        assertEquals(MeterAction.None, Meter.decide(e, snap(runningYt), null, unknown = false, startedHere = "other"))
    }

    @Test
    fun `a manual reward (no app or site) keeps running whatever is in front`() {
        val reading = Reward("rd2", "Reading", hardBlock = false, cost = PointRate(1000))
        val m = Economy(e.config.copy(rewards = e.config.rewards + reading), ZONE)
        val buy = Session("b2", SessionKind.PURCHASE, reading.id, at("2026-12-07T10:00"), at("2026-12-07T10:00"), 10)
        val run = Session("r", SessionKind.REWARD, reading.id, at("2026-12-07T10:01"), null)
        val snap = m.snapshot(listOf(earned, buy, run), at("2026-12-07T10:02"))
        assertEquals(MeterAction.None, Meter.decide(m, snap, null, unknown = false, startedHere = "r"))
    }

    @Test
    fun `an unreadable browser keeps things as they are`() {
        assertEquals(MeterAction.None, Meter.decide(e, snap(runningYt), null, unknown = true, startedHere = "u"))
    }

    @Test
    fun `off in the plain timer model`() {
        val timer = Economy(e.config.copy(rules = Rules()), ZONE)
        assertEquals(MeterAction.None, Meter.decide(timer, timer.snapshot(listOf(earned), at("2026-12-07T10:02")), youtube.id, false, null))
    }

    @Test
    fun `hours parse as h_mm or decimals, and format back`() {
        assertEquals(378, Hours.parse("6:18"))
        assertEquals(378, Hours.parse(" 6.3 "))
        assertEquals(390, Hours.parse("6,5"))
        assertEquals(0, Hours.parse(""))
        assertNull(Hours.parse("7:75"))
        assertNull(Hours.parse("25"))
        assertNull(Hours.parse("24:30"))
        assertNull(Hours.parse("abc"))
        assertNull(Hours.parse("1:2:3"))
        assertEquals("6:18", Hours.format(378))
        assertEquals("", Hours.format(0))
    }
}
