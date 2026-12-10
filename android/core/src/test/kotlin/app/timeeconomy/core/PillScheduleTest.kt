package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PillScheduleTest {
    private val s = PillSettings()
    private val open = 60_000L // the reward has been on screen a while
    private fun min(m: Int, sec: Int = 0) = m * 60_000L + sec * 1_000L

    /** Seconds (of a 1 s tick from [fromMillis] down to [toMillis]) during which the pill shows. */
    private fun shownTicks(fromMillis: Long, toMillis: Long, settings: PillSettings = s): List<Long> =
        generateSequence(fromMillis) { it - 1_000 }.takeWhile { it >= toMillis }
            .filter { PillSchedule.visible(it, open, settings) }.toList()

    @Test
    fun flashesForTwoSecondsAtEachTenMinutes() {
        assertEquals(listOf(min(20), min(19, 59)), shownTicks(min(20, 5), min(19, 50)))
        assertEquals(listOf(min(10), min(9, 59)), shownTicks(min(10, 5), min(9, 50)))
        assertFalse(PillSchedule.visible(min(15), open, s))
        assertFalse(PillSchedule.visible(min(12, 30), open, s))
    }

    @Test
    fun aTickOffTheSecondStillFlashesTwoSeconds() {
        // Ticks at x.4 s: 10:00.4 is before the mark, 9:59.4 and 9:58.4 after it.
        val ticks = generateSequence(min(10) + 2_400) { it - 1_000 }.take(6).filter { PillSchedule.visible(it, open, s) }.toList()
        assertEquals(listOf(min(9, 59) + 400, min(9, 58) + 400), ticks)
    }

    @Test
    fun flashesAtFiveAndOneMinute() {
        assertEquals(listOf(min(5), min(4, 59)), shownTicks(min(5, 5), min(4, 50)))
        assertEquals(listOf(min(1), min(0, 59)), shownTicks(min(1, 5), min(0, 50)))
        assertFalse(PillSchedule.visible(min(3), open, s))
    }

    @Test
    fun showsTheWholeLastTenSeconds() {
        assertEquals((10 downTo 1).map { it * 1_000L }, shownTicks(min(0, 15), 1_000))
        assertFalse(PillSchedule.visible(0, open, s))
    }

    @Test
    fun flashesWhenTheRewardOpens() {
        assertTrue(PillSchedule.visible(min(33, 20), 0, s))
        assertTrue(PillSchedule.visible(min(33, 19), 1_500, s))
        assertFalse(PillSchedule.visible(min(33, 18), 2_000, s))
    }

    @Test
    fun alwaysAndOff() {
        assertTrue(PillSchedule.visible(min(33, 20), open, s.copy(mode = PillMode.ALWAYS)))
        assertFalse(PillSchedule.visible(min(0, 5), 0, s.copy(mode = PillMode.OFF)))
    }

    @Test
    fun settingsChangeTheSchedule() {
        val custom = s.copy(everyMinutes = 15, flashSeconds = 3, marksMinutes = listOf(2), finalSeconds = 5)
        assertEquals(3, shownTicks(min(15, 5), min(14, 50), custom).size)
        assertFalse(PillSchedule.visible(min(10), open, custom))
        assertFalse(PillSchedule.visible(min(5), open, custom))
        assertTrue(PillSchedule.visible(min(2), open, custom))
        assertFalse(PillSchedule.visible(min(0, 8), open, custom))
        assertTrue(PillSchedule.visible(min(0, 5), open, custom))
        assertFalse(PillSchedule.visible(min(20), open, custom.copy(everyMinutes = 0)))
    }

    @Test
    fun redAtFiveMinutesOrLess() {
        assertFalse(PillSchedule.red(min(5, 1)))
        assertTrue(PillSchedule.red(min(5)))
        assertTrue(PillSchedule.red(min(0, 3)))
    }

    @Test
    fun vibratesOnlyAsFiveAndOneMinuteAreCrossed() {
        assertTrue(PillSchedule.vibrate(min(5, 0) + 300, min(4, 59) + 300, s))
        assertTrue(PillSchedule.vibrate(min(1, 1), min(1), s))
        // Not at the ten-minute flashes or in the final countdown.
        assertFalse(PillSchedule.vibrate(min(10, 1), min(10), s))
        assertFalse(PillSchedule.vibrate(min(0, 10), min(0, 9), s))
        // Not on the first reading (a reward opened with 4 minutes left).
        assertFalse(PillSchedule.vibrate(null, min(4), s))
        // Not when switched off.
        assertFalse(PillSchedule.vibrate(min(5, 1), min(5), s.copy(vibration = PillVibration.OFF)))
    }

    @Test
    fun vibratesOncePerMark() {
        val left = generateSequence(min(5, 3)) { it - 1_000 }.take(8).toList()
        assertEquals(1, left.zipWithNext().count { (a, b) -> PillSchedule.vibrate(a, b, s) })
    }
}
