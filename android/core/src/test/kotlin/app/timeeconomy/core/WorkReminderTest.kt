package app.timeeconomy.core

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val ZONE: ZoneId = ZoneId.of("Europe/Copenhagen")
private fun at(s: String): Instant = LocalDateTime.parse(s).atZone(ZONE).toInstant()

class WorkReminderTest {
    private val nine = WorkReminderSettings(minuteOfDay = 9 * 60)
    private val work = Activity("work", "Work", PointRate(500), work = true)
    private val coding = Activity("coding", "Coding", PointRate(1000))
    private val config = Config(
        rules = Rules(workMinutes = Rules.sameEveryDay(450)),
        activities = listOf(work, coding),
    )
    private val economy = Economy(config, ZONE)

    private fun session(id: String, act: Activity, from: String, to: String?) =
        Session(id, SessionKind.ACTIVITY, act.id, at(from), to?.let(::at))

    @Test
    fun `next check is today's time while it is ahead, else tomorrow's`() {
        assertEquals(at("2026-12-14T09:00"), WorkReminder.nextCheck(at("2026-12-14T07:00"), ZONE, nine, null))
        assertEquals(at("2026-12-15T09:00"), WorkReminder.nextCheck(at("2026-12-14T09:00"), ZONE, nine, null))
        assertEquals(at("2026-12-15T09:00"), WorkReminder.nextCheck(at("2026-12-14T12:00"), ZONE, nine, null))
    }

    @Test
    fun `a delay wins while it is ahead, and is forgotten once passed`() {
        val delayed = at("2026-12-14T10:30")
        assertEquals(delayed, WorkReminder.nextCheck(at("2026-12-14T09:01"), ZONE, nine, delayed))
        assertEquals(at("2026-12-15T09:00"), WorkReminder.nextCheck(at("2026-12-14T10:31"), ZONE, nine, delayed))
    }

    @Test
    fun `switched off means no check, even with a delay pending`() {
        assertNull(WorkReminder.nextCheck(at("2026-12-14T07:00"), ZONE, nine.copy(enabled = false), at("2026-12-14T08:00")))
    }

    @Test
    fun `asks on a workday when Work isn't running`() {
        val snap = economy.snapshot(emptyList(), at("2026-12-14T09:00")) // Monday
        assertTrue(WorkReminder.shouldAsk(snap, config))
        val coding = economy.snapshot(listOf(session("c", coding, "2026-12-14T08:30", null)), at("2026-12-14T09:00"))
        assertTrue(WorkReminder.shouldAsk(coding, config))
    }

    @Test
    fun `doesn't ask while Work runs, once the day's work is done, or on a day off`() {
        val running = economy.snapshot(listOf(session("w", work, "2026-12-14T08:30", null)), at("2026-12-14T09:00"))
        assertFalse(WorkReminder.shouldAsk(running, config))
        val done = economy.snapshot(listOf(session("w", work, "2026-12-14T06:00", "2026-12-14T13:30")), at("2026-12-14T14:00"))
        assertFalse(WorkReminder.shouldAsk(done, config))
        val saturday = economy.snapshot(emptyList(), at("2026-12-19T09:00"))
        assertFalse(WorkReminder.shouldAsk(saturday, config))
    }

    @Test
    fun `doesn't ask during Sleep`() {
        val sleepy = config.copy(blackouts = listOf(BlackoutWindow("s", TimeWindow(LocalTime.of(22, 0), LocalTime.of(10, 0)))))
        val snap = Economy(sleepy, ZONE).snapshot(emptyList(), at("2026-12-14T09:00"))
        assertFalse(WorkReminder.shouldAsk(snap, sleepy))
    }
}
