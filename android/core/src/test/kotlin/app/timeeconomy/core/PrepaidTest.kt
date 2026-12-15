package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
private const val MIN = 60_000L
private const val P = 1_000L

private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

private val coding = Activity("coding", "Coding", PointRate(1000))
private val youtube = Reward("yt", "YouTube", setOf("com.google.android.youtube"), cost = PointRate(3000))
private val reddit = Reward("rd", "Reddit", setOf("com.reddit.frontpage"), cost = PointRate(2000))

private fun earn(id: String, from: String, to: String) = Session(id, SessionKind.ACTIVITY, coding.id, at(from), at(to))
private fun use(id: String, r: Reward, from: String, to: String?) = Session(id, SessionKind.REWARD, r.id, at(from), to?.let(::at))
private fun buy(id: String, r: Reward, at: String, minutes: Int) = Session(id, SessionKind.PURCHASE, r.id, at(at), at(at), minutes)

class PrepaidTest {
    private val config = Config(
        rules = Rules(prepaid = true),
        activities = listOf(coding),
        rewards = listOf(youtube, reddit),
    )
    private val e = Economy(config, ZONE)

    @Test
    fun `buying costs points upfront and adds bought time`() {
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:00", 15)),
            at("2026-12-07T10:05"),
        )
        assertEquals((60 - 45) * P, snap.points)
        assertEquals(15 * MIN, snap.credit(youtube.id))
        assertEquals(15 * MIN, snap.settlements.last().purchasedMillis)
    }

    @Test
    fun `deleting a purchase doesn't refund it, deleting earning does remove the points`() {
        val sessions = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 15).copy(deleted = true),
            earn("c", "2026-12-07T11:00", "2026-12-07T11:10").copy(deleted = true),
        )
        val snap = e.snapshot(sessions, at("2026-12-07T12:00"))
        assertEquals((60 - 45) * P, snap.points)
        assertEquals(15 * MIN, snap.credit(youtube.id))
    }

    @Test
    fun `deleted test points no longer count`() {
        val bonus = Session("t", SessionKind.BONUS, "test", at("2026-12-07T09:00"), at("2026-12-07T09:00"), 10)
        val sessions = listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), bonus.copy(deleted = true))
        assertEquals(60 * P, e.snapshot(sessions, at("2026-12-07T12:00")).points)
        assertEquals(70 * P, e.snapshot(listOf(sessions[0], bonus), at("2026-12-07T12:00")).points)
    }

    @Test
    fun `bought time is only used while a reward session runs, and costs no more points`() {
        val snap = e.snapshot(
            listOf(
                earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
                buy("b", youtube, "2026-12-07T10:00", 15),
                use("u1", youtube, "2026-12-07T10:10", "2026-12-07T10:14"),
                use("u2", youtube, "2026-12-07T11:00", "2026-12-07T11:03"),
            ),
            at("2026-12-07T12:00"),
        )
        assertEquals(15 * P, snap.points)
        assertEquals(8 * MIN, snap.credit(youtube.id))
    }

    @Test
    fun `a session stops when bought time runs out, and credit is per reward`() {
        val snap = e.snapshot(
            listOf(
                earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
                buy("b", youtube, "2026-12-07T10:00", 5),
                use("u", youtube, "2026-12-07T10:10", "2026-12-07T10:30"),
            ),
            at("2026-12-07T12:00"),
        )
        val s = snap.settlements.last()
        assertEquals(at("2026-12-07T10:15"), s.effectiveEnd)
        assertEquals(StopReason.BALANCE_EXHAUSTED, s.stopReason)
        assertEquals(0, snap.credit(youtube.id))
        assertEquals(0, e.spendable(reddit.id, snap))
    }

    @Test
    fun `a purchase is capped by the balance`() {
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T09:30"), buy("b", youtube, "2026-12-07T09:30", 60)),
            at("2026-12-07T09:31"),
        )
        // 30 points buy 10 minutes at 3 pt/min.
        assertEquals(10 * MIN, snap.credit(youtube.id))
        assertEquals(0, snap.points)
    }

    @Test
    fun `a started break opens rewards before the day is unlocked, only while it lasts`() {
        val rules = Rules(prepaid = true, productiveMinutesPerDay = 120, breakMinutes = 30)
        val e = Economy(config.copy(rules = rules), ZONE)
        val brk = Session("br", SessionKind.BREAK, "break", at("2026-12-07T12:00"), at("2026-12-07T12:30"))
        val base = listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), brk)
        // Locked before the break: nothing can be bought.
        assertEquals(0, e.buyable(youtube.id, e.snapshot(base, at("2026-12-07T11:59"))))
        // During the break: buying works (here limited by the 60 points at 3 a minute).
        val during = e.snapshot(base, at("2026-12-07T12:10"))
        assertEquals(20 * MIN, e.buyable(youtube.id, during))
        // Ending the break early keeps a purchase made during it.
        val endedEarly = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            brk.copy(end = at("2026-12-07T12:11")),
            buy("b", youtube, "2026-12-07T12:10", 15),
        )
        assertEquals(15 * MIN, e.snapshot(endedEarly, at("2026-12-07T12:20")).credit(youtube.id))
        assertEquals(true, during.breakTakenToday)
        // Using bought time stops when the break ends.
        val used = e.snapshot(
            base + buy("b", youtube, "2026-12-07T12:10", 15) + use("u", youtube, "2026-12-07T12:20", "2026-12-07T12:40"),
            at("2026-12-07T13:00"),
        )
        val use = used.settlements.first { it.session.id == "u" }
        assertEquals(at("2026-12-07T12:30"), use.effectiveEnd)
        assertEquals(StopReason.LOCKED, use.stopReason)
        assertEquals(null, used.onBreak)
    }

    @Test
    fun `unused bought time is refunded when sleep starts`() {
        val withBed = config.copy(blackouts = listOf(BlackoutWindow("sleep", TimeWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)))))
        val e = Economy(withBed, ZONE)
        val sessions = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T21:00", 15),
            use("u", youtube, "2026-12-07T21:10", "2026-12-07T21:15"),
        )
        val before = e.snapshot(sessions, at("2026-12-07T21:30"))
        assertEquals((60 - 45) * P, before.points)
        val after = e.snapshot(sessions, at("2026-12-07T22:01"))
        assertEquals((60 - 45 + 30) * P, after.points)
        assertEquals(0, after.credit(youtube.id))
        val refund = after.settlements.last()
        assertEquals(30 * P, refund.earnedPoints)
        assertEquals(-10 * MIN, refund.purchasedMillis)
    }

    @Test
    fun `daily minutes up to bedtime don't stop buying more`() {
        val withBed = config.copy(
            blackouts = listOf(BlackoutWindow("sleep", TimeWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)))),
            grants = listOf(DailyGrant("g", "Free YouTube", 30, setOf(youtube.id))),
        )
        val e = Economy(withBed, ZONE)
        val sessions = listOf(earn("a", "2026-12-07T09:00", "2026-12-07T11:00"), buy("b", youtube, "2026-12-07T21:30", 20))
        val snap = e.snapshot(sessions, at("2026-12-07T21:31"))
        assertEquals(20 * MIN, snap.credit(youtube.id))
    }

    @Test
    fun `time can't be bought past bedtime`() {
        val withBed = config.copy(blackouts = listOf(BlackoutWindow("sleep", TimeWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)))))
        val e = Economy(withBed, ZONE)
        val sessions = listOf(earn("a", "2026-12-07T09:00", "2026-12-07T21:00"), buy("b", youtube, "2026-12-07T21:40", 60))
        val snap = e.snapshot(sessions, at("2026-12-07T21:41"))
        assertEquals(20 * MIN, snap.credit(youtube.id))
        assertEquals(0, e.buyable(youtube.id, snap))
    }

    @Test
    fun `buying more while a session runs extends it`() {
        val snap = e.snapshot(
            listOf(
                earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
                buy("b", youtube, "2026-12-07T10:00", 5),
                use("u", youtube, "2026-12-07T10:00", null),
                buy("c", youtube, "2026-12-07T10:03", 5),
            ),
            at("2026-12-07T10:04"),
        )
        assertEquals(at("2026-12-07T10:10"), snap.active!!.mustStopAt)
    }

    @Test
    fun `no bought time but enough points asks for a purchase`() {
        val snap = e.snapshot(listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00")), at("2026-12-07T10:00"))
        val gate = e.sessionGate(youtube.id, snap)
        assertIs<Gate.NeedsPurchase>(gate)
        assertEquals(20 * MIN, gate.buyableMillis)
    }

    @Test
    fun `bought time expires with the weekly reset`() {
        val weekly = Economy(config.copy(rules = Rules(prepaid = true, weeklyReset = true)), ZONE)
        val snap = weekly.snapshot(
            listOf(earn("a", "2026-12-13T09:00", "2026-12-13T10:00"), buy("b", youtube, "2026-12-13T10:00", 10)),
            at("2026-12-14T09:00"),
        )
        assertEquals(0, snap.credit(youtube.id))
        assertEquals(0, snap.points)
    }

    @Test
    fun `purchases don't end the running session`() {
        val sessions = e.normalize(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T09:30", 5)),
        )
        assertEquals(at("2026-12-07T10:00"), sessions.first { it.id == "a" }.end)
    }

    @Test
    fun `nothing can be bought while the day is locked, except in the work break up to its cap`() {
        val gated = config.copy(
            rules = Rules(prepaid = true, workMinutes = Rules.sameEveryDay(60)),
            focusWindows = listOf(FocusWindow("break", TimeWindow(LocalTime.of(12, 0), LocalTime.of(13, 0)), capMinutes = 20)),
        )
        val e = Economy(gated, ZONE)
        val sessions = listOf(earn("a", "2026-12-07T08:00", "2026-12-07T10:00"))
        assertEquals(0, e.buyable(youtube.id, e.snapshot(sessions, at("2026-12-07T11:00"))))
        assertEquals(20 * MIN, e.buyable(youtube.id, e.snapshot(sessions, at("2026-12-07T12:10"))))
        val bought = e.snapshot(sessions + buy("b", youtube, "2026-12-07T12:10", 60), at("2026-12-07T12:11"))
        assertEquals(20 * MIN, bought.credit(youtube.id))
        assertEquals(0, e.buyable(youtube.id, bought))
    }

    @Test
    fun `daily grant minutes are used before bought time`() {
        val e = Economy(config.copy(grants = listOf(DailyGrant("g", "YT", 5, setOf(youtube.id)))), ZONE)
        val snap = e.snapshot(
            listOf(
                earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
                buy("b", youtube, "2026-12-07T10:00", 10),
                use("u", youtube, "2026-12-07T10:10", "2026-12-07T10:18"),
            ),
            at("2026-12-07T11:00"),
        )
        assertEquals(0, e.grantRemaining("g", snap))
        assertEquals(7 * MIN, snap.credit(youtube.id))
    }

    @Test
    fun `the warning fires 5 minutes before bought time runs out`() {
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:00", 10), use("u", youtube, "2026-12-07T10:00", null)),
            at("2026-12-07T10:01"),
        )
        assertEquals(at("2026-12-07T10:05"), snap.active!!.warnAt)
    }

    @Test
    fun `a clock with sub-millisecond precision doesn't hang the engine`() {
        val withBed = config.copy(blackouts = listOf(BlackoutWindow("sleep", TimeWindow(LocalTime.of(22, 0), LocalTime.of(6, 0)))))
        val e = Economy(withBed, ZONE)
        val sessions = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T12:00"),
            buy("b", youtube, "2026-12-07T12:00", 30),
            use("u", youtube, "2026-12-07T12:01", null),
        )
        val now = at("2026-12-07T12:05").plusNanos(123_456)
        val snap = e.snapshot(sessions, now)
        assertEquals(at("2026-12-07T12:31"), snap.active!!.mustStopAt)
        val precise = Session("p", SessionKind.REWARD, youtube.id, at("2026-12-07T12:01").plusNanos(777), null)
        e.settle(precise, now, snap.state)
    }

    @Test
    fun `a bedtime added later doesn't undo an earlier purchase`() {
        val withBed = config.copy(blackouts = listOf(BlackoutWindow("sleep", TimeWindow(LocalTime.of(18, 0), LocalTime.of(23, 0)))))
        val e = Economy(withBed, ZONE, listOf(ConfigVersion(Instant.EPOCH, config), ConfigVersion(at("2026-12-07T18:53"), withBed)))
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T12:00"), buy("b", youtube, "2026-12-07T18:48", 15)),
            at("2026-12-07T18:55"),
        )
        assertEquals(15 * MIN, snap.credit(youtube.id))
        assertEquals((180 - 45) * P, snap.points)
    }

    @Test
    fun `an activity and reward this device learned of later still count from the start`() {
        // This device saved a version before the activity and reward synced to it; the device that
        // made them already earned and bought with them, and both must agree on the balance.
        val before = config.copy(activities = emptyList(), rewards = emptyList())
        val e = Economy(config, ZONE, listOf(ConfigVersion(Instant.EPOCH, before), ConfigVersion(at("2026-12-07T12:00"), config)))
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), buy("b", youtube, "2026-12-07T10:30", 15)),
            at("2026-12-07T13:00"),
        )
        assertEquals(15 * MIN, snap.credit(youtube.id))
        assertEquals((60 - 45) * P, snap.points)
    }

    @Test
    fun `a new rate only counts from when it was changed`() {
        val double = config.copy(activities = listOf(coding.copy(earn = PointRate(2000))))
        val e = Economy(double, ZONE, listOf(ConfigVersion(Instant.EPOCH, config), ConfigVersion(at("2026-12-07T12:00"), double)))
        val snap = e.snapshot(
            listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00"), earn("c", "2026-12-07T13:00", "2026-12-07T14:00")),
            at("2026-12-07T15:00"),
        )
        assertEquals((60 + 120) * P, snap.points)
    }

    @Test
    fun `points are whole and per full minute`() {
        val half = config.copy(activities = listOf(coding.copy(earn = PointRate(1500))))
        val e = Economy(half, ZONE)
        val snap = e.snapshot(
            listOf(
                Session("s1", SessionKind.ACTIVITY, coding.id, at("2026-12-07T09:00"), at("2026-12-07T09:01").plusSeconds(30)),
                Session("s2", SessionKind.ACTIVITY, coding.id, at("2026-12-07T10:00"), at("2026-12-07T10:10")),
            ),
            at("2026-12-07T11:00"),
        )
        assertEquals((1 + 15) * P, snap.points)
    }

    @Test
    fun `a free reward can't be bought`() {
        val free = config.copy(rewards = listOf(youtube.copy(cost = PointRate(0))))
        val e = Economy(free, ZONE)
        val snap = e.snapshot(listOf(earn("a", "2026-12-07T09:00", "2026-12-07T10:00")), at("2026-12-07T10:05"))
        assertEquals(0, e.buyable(youtube.id, snap))
    }

    @Test
    fun `points earned in a running activity can buy time right away`() {
        val snap = e.snapshot(
            listOf(
                Session("c", SessionKind.ACTIVITY, coding.id, at("2026-12-07T09:00"), null),
                buy("b", youtube, "2026-12-07T09:40", 10),
            ),
            at("2026-12-07T09:45"),
        )
        assertEquals(10 * MIN, snap.credit(youtube.id))
        assertEquals((45 - 30) * P, snap.points)
    }

    @Test
    fun `test points from the developer tool add whole points and can be spent`() {
        val bonus = Session("t", SessionKind.BONUS, "test", at("2026-12-07T10:00"), at("2026-12-07T10:00"), 100)
        val running = Session("a", SessionKind.ACTIVITY, coding.id, at("2026-12-07T09:00"), null)
        val snap = e.snapshot(listOf(running, bonus, buy("b", youtube, "2026-12-07T10:01", 10)), at("2026-12-07T10:05"))
        // A running activity isn't cut short by test points.
        assertEquals(running.id, snap.active?.session?.id)
        assertEquals(100 * P + 65 * P - 30 * P, snap.points)
        assertEquals(10 * MIN, snap.credit(youtube.id))
    }

    @Test
    fun `time left is bought time not used yet, counted once`() {
        // Bought 5 min, used 1: 4 left (the widget used to add the bought time twice and show 8).
        val sessions = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 5),
            use("c", youtube, "2026-12-07T10:00", "2026-12-07T10:01"),
        )
        val snap = e.snapshot(sessions, at("2026-12-07T10:05"))
        assertEquals(4 * MIN, e.timeLeft(youtube.id, snap))
        assertEquals(0, e.timeLeft(reddit.id, snap))
    }

    @Test
    fun `time left adds today's allowance`() {
        val withGrant = Economy(config.copy(grants = listOf(DailyGrant("g", "Daily", 30, setOf(youtube.id)))), ZONE)
        val sessions = listOf(
            earn("a", "2026-12-07T09:00", "2026-12-07T10:00"),
            buy("b", youtube, "2026-12-07T10:00", 5),
        )
        val snap = withGrant.snapshot(sessions, at("2026-12-07T10:05"))
        assertEquals(35 * MIN, withGrant.timeLeft(youtube.id, snap))
    }
}
