package app.timeeconomy.core

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
private const val MIN = 60_000L

/** "2026-12-07T10:00" (a Monday) in Copenhagen time. */
private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

private val coding = Activity("coding", "Coding", Rate(3, 1))
private val study = Activity("study", "Studying", Rate(2, 1))
private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), setOf("youtube.com"))
private val reddit = Reward("rd", "Reddit", domains = setOf("reddit.com"))
private val reading = Reward("read", "Reading", hardBlock = false)
private val docs = Reward("docs", "Documentaries")

private fun activity(id: String, act: Activity, from: String, to: String?) =
    Session(id, SessionKind.ACTIVITY, act.id, at(from), to?.let(::at))

private fun reward(id: String, r: Reward, from: String, to: String?) =
    Session(id, SessionKind.REWARD, r.id, at(from), to?.let(::at))

private fun window(start: String, end: String, days: Set<DayOfWeek> = DayOfWeek.entries.toSet()) =
    TimeWindow(LocalTime.parse(start), LocalTime.parse(end), days)

class EconomyTest {
    private val base = Config(
        activities = listOf(coding, study),
        rewards = listOf(youtube, reddit, reading, docs),
    )

    @Test
    fun `activities earn into the pool at their own rate`() {
        val e = Economy(base, ZONE)
        val snap = e.snapshot(
            listOf(
                activity("a", coding, "2026-12-07T09:00", "2026-12-07T10:30"), // 90 min / 3 = 30
                activity("b", study, "2026-12-07T11:00", "2026-12-07T11:20"), // 20 min / 2 = 10
            ),
            at("2026-12-07T12:00"),
        )
        assertEquals(40 * MIN, snap.poolMillis)
    }

    @Test
    fun `reward spends from the pool and stops at zero`() {
        val e = Economy(base, ZONE)
        val snap = e.snapshot(
            listOf(
                activity("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"), // earns 10
                reward("r", youtube, "2026-12-07T10:00", "2026-12-07T10:30"), // asks 30
            ),
            at("2026-12-07T12:00"),
        )
        assertEquals(0, snap.poolMillis)
        val s = snap.settlements.last()
        assertEquals(at("2026-12-07T10:10"), s.effectiveEnd)
        assertEquals(StopReason.BALANCE_EXHAUSTED, s.stopReason)
        assertEquals(10 * MIN, s.poolSpend)
    }

    @Test
    fun `eligible grants are spent before the pool, narrowest grant first`() {
        val config = base.copy(
            grants = listOf(
                DailyGrant("shared", "Shared", 20, setOf(reading.id, docs.id)),
                DailyGrant("readOnly", "Reading only", 10, setOf(reading.id)),
            ),
        )
        val e = Economy(config, ZONE)
        val snap = e.snapshot(
            listOf(
                activity("a", coding, "2026-12-07T08:00", "2026-12-07T09:00"), // earns 20
                reward("r", reading, "2026-12-07T10:00", "2026-12-07T10:40"),
            ),
            at("2026-12-07T12:00"),
        )
        val s = snap.settlements.last()
        assertEquals(mapOf("readOnly" to 10 * MIN, "shared" to 20 * MIN), s.grantSpend)
        assertEquals(10 * MIN, s.poolSpend)
        assertEquals(10 * MIN, snap.poolMillis)
    }

    @Test
    fun `rewards outside a grant cannot touch it`() {
        val config = base.copy(grants = listOf(DailyGrant("g", "Reading", 30, setOf(reading.id))))
        val e = Economy(config, ZONE)
        val snap = e.snapshot(listOf(reward("r", youtube, "2026-12-07T10:00", "2026-12-07T10:30")), at("2026-12-07T11:00"))
        assertEquals(at("2026-12-07T10:00"), snap.settlements.single().effectiveEnd)
        assertEquals(30 * MIN, e.grantRemaining("g", snap))
        assertEquals(0, e.spendable(youtube.id, snap))
    }

    @Test
    fun `grants reset at midnight and unused minutes expire`() {
        val config = base.copy(grants = listOf(DailyGrant("g", "Docs", 30, setOf(docs.id))))
        val e = Economy(config, ZONE)
        val sessions = listOf(reward("r", docs, "2026-12-07T20:00", "2026-12-07T20:20"))
        assertEquals(10 * MIN, e.grantRemaining("g", e.snapshot(sessions, at("2026-12-07T21:00"))))
        assertEquals(30 * MIN, e.grantRemaining("g", e.snapshot(sessions, at("2026-12-08T09:00"))))
    }

    @Test
    fun `a session crossing midnight counts toward the day it started`() {
        val config = base.copy(grants = listOf(DailyGrant("g", "Docs", 60, setOf(docs.id))))
        val e = Economy(config, ZONE)
        val sessions = listOf(reward("r", docs, "2026-12-07T23:30", "2026-12-08T00:20"))
        val snap = e.snapshot(sessions, at("2026-12-08T09:00"))
        val s = snap.settlements.single()
        assertEquals(LocalDate.parse("2026-12-07"), s.day)
        assertEquals(mapOf("g" to 50 * MIN), s.grantSpend)
        assertEquals(60 * MIN, e.grantRemaining("g", snap)) // Tuesday's grant untouched
    }

    @Test
    fun `an overnight blackout stops a running reward and blocks spending`() {
        val config = base.copy(blackouts = listOf(BlackoutWindow("sleep", window("22:30", "06:30"))))
        val e = Economy(config, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T18:00", "2026-12-07T21:00"), // earns 60
            reward("r", youtube, "2026-12-07T22:00", null),
        )
        val now = at("2026-12-07T22:10")
        val snap = e.snapshot(sessions, now)
        val active = snap.active!!
        assertEquals(at("2026-12-07T22:30"), active.mustStopAt)
        assertEquals(StopReason.BLACKOUT, active.mustStopReason)
        assertEquals(at("2026-12-07T22:25"), active.warnAt)

        val night = e.snapshot(sessions, at("2026-12-08T02:00"))
        assertEquals(0, e.spendable(youtube.id, night))
        assertEquals(Gate.Blackout(at("2026-12-08T06:30")), e.gate(youtube.id, night))
        assertEquals(30 * MIN, night.poolMillis) // only 22:00-22:30 was charged
    }

    @Test
    fun `activities keep earning during a blackout`() {
        val config = base.copy(blackouts = listOf(BlackoutWindow("sleep", window("22:30", "06:30"))))
        val e = Economy(config, ZONE)
        val snap = e.snapshot(listOf(activity("a", coding, "2026-12-07T23:00", "2026-12-08T00:00")), at("2026-12-08T01:00"))
        assertEquals(20 * MIN, snap.poolMillis)
    }

    @Test
    fun `blackout only applies on its configured days`() {
        val config = base.copy(
            blackouts = listOf(BlackoutWindow("sleep", window("22:30", "06:30", setOf(DayOfWeek.SUNDAY)))),
        )
        val e = Economy(config, ZONE)
        // Monday 2026-12-07 night: no blackout. Sunday 2026-12-06 night: blackout until Monday 06:30.
        assertNull(e.blackoutAt(at("2026-12-07T23:00")))
        assertEquals(at("2026-12-07T06:30"), e.blackoutAt(at("2026-12-07T01:00"))?.end)
    }

    @Test
    fun `focus window caps grant and pool spending combined`() {
        val config = base.copy(
            grants = listOf(DailyGrant("g", "Docs", 30, setOf(docs.id))),
            focusWindows = listOf(FocusWindow("work", window("08:00", "16:00"), capMinutes = 30)),
        )
        val e = Economy(config, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T06:00", "2026-12-07T07:30"), // earns 30 before the window
            reward("r1", docs, "2026-12-07T09:00", "2026-12-07T09:15"), // 15 from grant
            reward("r2", youtube, "2026-12-07T10:00", "2026-12-07T11:00"), // only 15 left in the cap
        )
        val snap = e.snapshot(sessions, at("2026-12-07T12:00"))
        val r2 = snap.settlements.last()
        assertEquals(at("2026-12-07T10:15"), r2.effectiveEnd)
        assertEquals(StopReason.FOCUS_CAP_REACHED, r2.stopReason)
        assertEquals(15 * MIN, snap.poolMillis)
        assertEquals(Gate.FocusCapReached(at("2026-12-07T16:00")), e.gate(youtube.id, snap))

        // After the window ends, the remaining balance is spendable again.
        val evening = e.snapshot(sessions, at("2026-12-07T17:00"))
        assertEquals(15 * MIN + 15 * MIN, e.spendable(docs.id, evening))
    }

    @Test
    fun `a reward that runs into a focus window is capped from the window start`() {
        val config = base.copy(focusWindows = listOf(FocusWindow("work", window("08:00", "16:00"), 10)))
        val e = Economy(config, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T05:00", "2026-12-07T07:00"), // earns 40
            reward("r", youtube, "2026-12-07T07:50", null),
        )
        val active = e.snapshot(sessions, at("2026-12-07T07:55")).active!!
        assertEquals(at("2026-12-07T08:10"), active.mustStopAt)
        assertEquals(StopReason.FOCUS_CAP_REACHED, active.mustStopReason)
    }

    @Test
    fun `starting a new session ends the running one`() {
        val e = Economy(base, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T09:00", null),
            activity("b", study, "2026-12-07T09:30", "2026-12-07T09:50"),
        )
        val snap = e.snapshot(sessions, at("2026-12-07T10:00"))
        assertEquals(at("2026-12-07T09:30"), snap.settlements.first().effectiveEnd)
        assertEquals(10 * MIN + 10 * MIN, snap.poolMillis)
        assertNull(snap.active)
    }

    @Test
    fun `the same session synced twice counts once, and a stopped copy wins`() {
        val e = Economy(base, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T09:00", null),
            activity("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"),
            activity("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"),
        )
        val snap = e.snapshot(sessions, at("2026-12-07T12:00"))
        assertEquals(10 * MIN, snap.poolMillis)
        assertEquals(1, snap.settlements.size)
    }

    @Test
    fun `gate is open only for the running reward with time left`() {
        val e = Economy(base, ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-07T09:00", "2026-12-07T09:30"), // earns 10
            reward("r", youtube, "2026-12-07T10:00", null),
        )
        val snap = e.snapshot(sessions, at("2026-12-07T10:05"))
        assertEquals(Gate.Open, e.gate(youtube.id, snap))
        assertIs<Gate.NoSession>(e.gate(reddit.id, snap))
        assertEquals(Gate.Open, e.gate(reading.id, snap)) // not hard-blocked

        val later = e.snapshot(sessions, at("2026-12-07T10:15"))
        assertTrue(later.active!!.expired(later.now))
        assertEquals(Gate.ZeroBalance, e.gate(youtube.id, later))
    }

    @Test
    fun `balance never goes negative`() {
        val e = Economy(base, ZONE)
        val snap = e.snapshot(
            listOf(
                reward("r1", youtube, "2026-12-07T10:00", "2026-12-07T11:00"),
                reward("r2", reddit, "2026-12-07T11:00", "2026-12-07T12:00"),
            ),
            at("2026-12-07T13:00"),
        )
        assertEquals(0, snap.poolMillis)
        assertTrue(snap.settlements.all { it.spentMillis == 0L })
    }
}
