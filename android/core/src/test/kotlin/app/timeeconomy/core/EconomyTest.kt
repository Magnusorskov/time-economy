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
private const val P = 1_000L // one point, in milli-points

/** "2026-12-07T10:00" (a Monday) in Copenhagen time. */
private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

// Coding earns 1 pt/min and studying 1.5 pt/min; rewards here cost 3 pt/min,
// so 3 minutes of coding buy 1 minute of reward (the old 3:1 rate).
private val coding = Activity("coding", "Coding", PointRate(1000))
private val study = Activity("study", "Studying", PointRate(1500))
private val THREE = PointRate(3000)
private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), setOf("youtube.com"), cost = THREE)
private val reddit = Reward("rd", "Reddit", domains = setOf("reddit.com"), cost = THREE)
private val reading = Reward("read", "Reading", hardBlock = false, cost = THREE)
private val docs = Reward("docs", "Documentaries", cost = THREE)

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
        assertEquals(3 * (40 * MIN) / MIN * P, snap.points)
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
        assertEquals(0, snap.points)
        val s = snap.settlements.last()
        assertEquals(at("2026-12-07T10:10"), s.effectiveEnd)
        assertEquals(StopReason.BALANCE_EXHAUSTED, s.stopReason)
        assertEquals(10 * MIN, s.pointsTimeMillis)
        assertEquals(30 * P, s.spentPoints)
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
        assertEquals(10 * MIN, s.pointsTimeMillis)
        assertEquals(30 * P, s.spentPoints)
        assertEquals(3 * (10 * MIN) / MIN * P, snap.points)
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
        assertEquals(3 * (30 * MIN) / MIN * P, night.points) // only 22:00-22:30 was charged
    }

    @Test
    fun `activities keep earning during a blackout`() {
        val config = base.copy(blackouts = listOf(BlackoutWindow("sleep", window("22:30", "06:30"))))
        val e = Economy(config, ZONE)
        val snap = e.snapshot(listOf(activity("a", coding, "2026-12-07T23:00", "2026-12-08T00:00")), at("2026-12-08T01:00"))
        assertEquals(3 * (20 * MIN) / MIN * P, snap.points)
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
        assertEquals(3 * (15 * MIN) / MIN * P, snap.points)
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
        assertEquals(3 * (10 * MIN + 10 * MIN) / MIN * P, snap.points)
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
        assertEquals(3 * (10 * MIN) / MIN * P, snap.points)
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
        assertEquals(0, snap.points)
        assertTrue(snap.settlements.all { it.spentPoints == 0L && it.grantSpend.isEmpty() })
    }

    // ---- points, unlock rules, balance cap ---------------------------------------------------

    @Test
    fun `rewards cost their own price per minute`() {
        val cheapReading = reading.copy(cost = PointRate(500)) // 0.5 pt/min
        val e = Economy(base.copy(rewards = listOf(youtube, cheapReading)), ZONE)
        val sessions = listOf(activity("a", coding, "2026-12-07T09:00", "2026-12-07T09:30")) // 30 pts
        val snap = e.snapshot(sessions, at("2026-12-07T10:00"))
        assertEquals(10 * MIN, e.spendable(youtube.id, snap)) // 30 / 3
        assertEquals(60 * MIN, e.spendable(cheapReading.id, snap)) // 30 / 0.5
    }

    @Test
    fun `spendable time stops at the next bedtime`() {
        val config = base.copy(blackouts = listOf(BlackoutWindow("sleep", window("22:30", "06:30"))))
        val e = Economy(config, ZONE)
        val sessions = listOf(activity("a", coding, "2026-12-07T09:00", "2026-12-07T15:00")) // 360 pts = 120 min
        val snap = e.snapshot(sessions, at("2026-12-07T21:30"))
        assertEquals(60 * MIN, e.spendable(youtube.id, snap))
        assertEquals(360 * P, snap.points) // unspent points are kept
    }

    @Test
    fun `with the weekly reset, points expire when Monday starts`() {
        val e = Economy(base.copy(rules = Rules(weeklyReset = true)), ZONE)
        val sessions = listOf(
            activity("a", coding, "2026-12-08T09:00", "2026-12-08T11:00"), // Tue: 120
            activity("b", coding, "2026-12-11T09:00", "2026-12-11T10:00"), // Fri: 60
            reward("r", youtube, "2026-12-12T10:00", "2026-12-12T10:20"), // Sat: -60
            activity("c", coding, "2026-12-14T09:00", "2026-12-14T09:30"), // next Mon: 30
        )
        assertEquals(180 * P, e.snapshot(sessions.take(2), at("2026-12-11T12:00")).points) // saved up
        assertEquals(120 * P, e.snapshot(sessions.take(3), at("2026-12-13T23:59")).points)
        assertEquals(0, e.snapshot(sessions.take(3), at("2026-12-14T00:01")).points)
        assertEquals(30 * P, e.snapshot(sessions, at("2026-12-14T10:00")).points)
    }

    private val work = Activity("work", "Work", PointRate(500), work = true)
    private val rules = Rules(workMinutes = Rules.sameEveryDay(450), productiveMinutesPerDay = 30)
    private val gated = base.copy(
        rules = rules,
        activities = listOf(coding, study, work),
        focusWindows = listOf(FocusWindow("break", window("08:00", "16:00"), capMinutes = 30)),
    )

    @Test
    fun `rewards stay locked until the day's work and productive time are done`() {
        val e = Economy(gated, ZONE)
        val workDay = listOf(activity("w", work, "2026-12-07T08:00", "2026-12-07T15:30")) // 7.5 h, 225 pts
        val afterWork = e.snapshot(workDay, at("2026-12-07T17:00"))
        assertTrue(afterWork.unlock.workMet)
        assertEquals(30 * MIN, afterWork.unlock.productiveLeftMillis)
        assertIs<Gate.Locked>(e.gate(youtube.id, afterWork))
        assertEquals(0, e.spendable(youtube.id, afterWork))

        val done = workDay + activity("c", coding, "2026-12-07T17:00", "2026-12-07T17:30")
        val unlocked = e.snapshot(done, at("2026-12-07T17:30"))
        assertTrue(unlocked.unlock.unlocked)
        assertIs<Gate.NoSession>(e.gate(youtube.id, unlocked))
    }

    @Test
    fun `work activities don't count as productive time`() {
        val e = Economy(gated.copy(rules = rules.copy(workMinutes = emptyMap())), ZONE)
        val snap = e.snapshot(listOf(activity("w", work, "2026-12-07T17:00", "2026-12-07T18:00")), at("2026-12-07T18:00"))
        assertEquals(0, snap.unlock.productiveMillis)
        assertIs<Gate.Locked>(e.gate(youtube.id, snap))
    }

    @Test
    fun `the focus-window break works before the day is unlocked, and ends with the window`() {
        val e = Economy(gated, ZONE)
        val sessions = listOf(
            activity("w", work, "2026-12-07T08:00", "2026-12-07T12:00"), // 120 pts
            reward("r", youtube, "2026-12-07T15:50", null),
        )
        val active = e.snapshot(sessions, at("2026-12-07T15:55")).active!!
        assertEquals(at("2026-12-07T16:00"), active.mustStopAt)
        assertEquals(StopReason.LOCKED, active.mustStopReason)
    }

    @Test
    fun `extra work earlier in the week counts toward later days`() {
        val e = Economy(gated, ZONE)
        // Mon-Thu: 9.375 h a day = 37.5 h by Thursday evening, the whole week's 5 x 7.5 h.
        val week = (7..10).map { d ->
            activity("w$d", work, "2026-12-%02dT07:00".format(d), "2026-12-%02dT16:22:30".format(d))
        }
        val friday = week + activity("c", coding, "2026-12-11T09:00", "2026-12-11T09:30")
        val snap = e.snapshot(friday, at("2026-12-11T17:00"))
        assertTrue(snap.unlock.coveredByEarlierWork)
        assertTrue(snap.unlock.unlocked)

        // Mon-Wed: 3 x 1 h 52.5 m extra leaves Thursday needing only 1 h 52.5 m.
        val thursday = e.snapshot(week.take(3), at("2026-12-10T07:00"))
        assertEquals(450 * MIN - 3 * 112_500 * 60, thursday.unlock.workNeededMillis)
        assertEquals(450 * MIN, thursday.unlock.dayTargetMillis)

        // Next Monday the week starts over.
        val monday = e.snapshot(friday, at("2026-12-14T17:00"))
        assertTrue(!monday.unlock.workMet)
    }

    @Test
    fun `each weekday has its own work hours, and a short day doesn't raise the next`() {
        val uneven = rules.copy(workMinutes = mapOf(DayOfWeek.MONDAY to 408, DayOfWeek.TUESDAY to 535))
        val e = Economy(gated.copy(rules = uneven), ZONE)
        val monday = e.snapshot(listOf(activity("w", work, "2026-12-07T08:00", "2026-12-07T13:00")), at("2026-12-07T13:00"))
        assertEquals(408 * MIN, monday.unlock.workNeededMillis)
        assertTrue(!monday.unlock.workMet)
        val tuesday = e.snapshot(listOf(activity("w", work, "2026-12-07T08:00", "2026-12-07T13:00")), at("2026-12-08T09:00"))
        assertEquals(535 * MIN, tuesday.unlock.workNeededMillis)
        val wednesday = e.snapshot(emptyList(), at("2026-12-09T09:00"))
        assertTrue(!wednesday.unlock.workDay)
        assertTrue(wednesday.unlock.workMet)
        assertEquals(943, uneven.workMinutesInWeek(weekB = false))
    }

    private fun dayOff(id: String, from: String, through: String, why: String = DayOff.SICK) = Session(
        id, SessionKind.DAY_OFF, why,
        LocalDate.parse(from).atStartOfDay(ZONE).toInstant(),
        LocalDate.parse(through).plusDays(1).atStartOfDay(ZONE).toInstant(),
    )

    @Test
    fun `a day off needs no work, without changing the weekly hours`() {
        val e = Economy(gated, ZONE)
        val sick = listOf(dayOff("off", "2026-12-10", "2026-12-11"))
        val thursday = e.snapshot(sick + activity("c", coding, "2026-12-10T09:00", "2026-12-10T09:30"), at("2026-12-10T10:00"))
        assertEquals(DayOff.SICK, thursday.unlock.dayOff)
        assertEquals(0, thursday.unlock.workNeededMillis)
        assertTrue(thursday.unlock.unlocked)
        assertIs<Gate.NoSession>(e.gate(youtube.id, thursday))
        // Still needs the productive minutes.
        assertTrue(!e.snapshot(sick, at("2026-12-11T10:00")).unlock.productiveMet)
        assertEquals(0, e.snapshot(sick, at("2026-12-11T10:00")).unlock.workNeededMillis)
        // The day before and after are normal days.
        assertEquals(450 * MIN, e.snapshot(sick, at("2026-12-09T10:00")).unlock.workNeededMillis)
        assertNull(e.snapshot(sick, at("2026-12-09T10:00")).unlock.dayOff)
        assertEquals(450 * MIN, e.snapshot(sick, at("2026-12-14T10:00")).unlock.workNeededMillis)
        assertEquals(450, gated.rules.workMinutesOn(LocalDate.parse("2026-12-10")))
    }

    @Test
    fun `a missed day off doesn't eat into earlier extra work, and a planned one shows ahead`() {
        val e = Economy(gated, ZONE)
        // Mon: 9.5 h (2 h extra). Tue off. Wed needs 7.5 h minus the 2 h extra.
        val sessions = listOf(
            activity("w", work, "2026-12-07T07:00", "2026-12-07T16:30"),
            dayOff("off", "2026-12-08", "2026-12-08", DayOff.HOLIDAY),
        )
        assertEquals(330 * MIN, e.snapshot(sessions, at("2026-12-09T08:00")).unlock.workNeededMillis)
        // Planned for tomorrow: known today, but today still needs work.
        val planned = e.snapshot(sessions, at("2026-12-07T06:00"))
        assertEquals(DayOff.HOLIDAY, planned.daysOff[LocalDate.parse("2026-12-08")])
        assertEquals(450 * MIN, planned.unlock.workNeededMillis)
    }

    @Test
    fun `a deleted day off counts as a normal day again`() {
        val e = Economy(gated, ZONE)
        val off = dayOff("off", "2026-12-10", "2026-12-10")
        val snap = e.snapshot(listOf(off, off.copy(deleted = true)), at("2026-12-10T10:00"))
        assertNull(snap.unlock.dayOff)
        assertEquals(450 * MIN, snap.unlock.workNeededMillis)
        assertTrue(snap.settlements.none { it.session.kind == SessionKind.DAY_OFF })
    }

    @Test
    fun `alternating weeks use their own hours`() {
        val ab = rules.copy(
            workMinutes = mapOf(DayOfWeek.TUESDAY to 468),
            workMinutesB = mapOf(DayOfWeek.TUESDAY to 505),
            weekAMonday = LocalDate.parse("2026-12-14"),
        )
        val e = Economy(gated.copy(rules = ab), ZONE)
        assertEquals(505 * MIN, e.snapshot(emptyList(), at("2026-12-08T09:00")).unlock.workNeededMillis) // B
        assertEquals(468 * MIN, e.snapshot(emptyList(), at("2026-12-15T09:00")).unlock.workNeededMillis) // A
        assertEquals(505 * MIN, e.snapshot(emptyList(), at("2026-12-22T09:00")).unlock.workNeededMillis) // B
        assertEquals(468 * MIN, e.snapshot(emptyList(), at("2027-01-12T09:00")).unlock.workNeededMillis) // A, across New Year
        assertEquals(0, e.snapshot(emptyList(), at("2026-12-16T09:00")).unlock.workNeededMillis)
    }

    @Test
    fun `weekends only need the productive minutes`() {
        val e = Economy(gated, ZONE)
        val snap = e.snapshot(listOf(activity("c", coding, "2026-12-12T10:00", "2026-12-12T10:30")), at("2026-12-12T11:00"))
        assertTrue(snap.unlock.unlocked)
    }
}
