package app.timeeconomy.core

/** When the time-left pill over a reward shows. */
enum class PillMode { OFF, FLASH, ALWAYS }

/** How strongly the phone vibrates at the extra flashes. */
enum class PillVibration { OFF, SOFT, MEDIUM, STRONG }

/** The phone's time-left pill settings (local to the phone). */
data class PillSettings(
    val mode: PillMode = PillMode.FLASH,
    /** Flash each time the time left crosses a multiple of this many minutes; 0 for never. */
    val everyMinutes: Int = 10,
    val flashSeconds: Int = 2,
    /** Extra flashes (with a vibration) as the time left crosses these minutes. */
    val marksMinutes: List<Int> = listOf(5, 1),
    /** Shown the whole time in the last this many seconds. */
    val finalSeconds: Int = 10,
    val vibration: PillVibration = PillVibration.SOFT,
)

/**
 * The pill's schedule as pure functions of the time left, so it doesn't depend on how evenly
 * the clock ticks. A flash covers the [PillSettings.flashSeconds] right after a mark is crossed;
 * the time left only runs down while the reward is in front, so it also holds through pauses.
 */
object PillSchedule {
    /** The pill turns red at this much time left or less. */
    const val RED_MILLIS = 5 * 60_000L

    /**
     * @param leftMillis time left on the reward.
     * @param onScreenMillis how long the reward has been in front this time; the pill flashes
     *   when it opens, so the time left is seen once.
     */
    fun visible(leftMillis: Long, onScreenMillis: Long, s: PillSettings): Boolean {
        if (leftMillis <= 0) return false
        return when (s.mode) {
            PillMode.OFF -> false
            PillMode.ALWAYS -> true
            PillMode.FLASH -> {
                val flash = s.flashSeconds * 1_000L
                leftMillis <= s.finalSeconds * 1_000L ||
                    onScreenMillis < flash ||
                    s.marksMinutes.any { justCrossed(it * 60_000L - leftMillis, flash) } ||
                    (s.everyMinutes > 0 && justCrossed(sinceLastMultiple(leftMillis, s.everyMinutes * 60_000L), flash))
            }
        }
    }

    fun red(leftMillis: Long): Boolean = leftMillis <= RED_MILLIS

    /** True when the time left just crossed one of the extra marks (not on the first reading). */
    fun vibrate(previousLeftMillis: Long?, leftMillis: Long, s: PillSettings): Boolean {
        if (previousLeftMillis == null || s.vibration == PillVibration.OFF) return false
        return s.marksMinutes.any { val mark = it * 60_000L; previousLeftMillis > mark && leftMillis <= mark }
    }

    /** How far below the next multiple of [period] the time left is (0 exactly on it). */
    private fun sinceLastMultiple(left: Long, period: Long): Long = (period - left % period) % period

    private fun justCrossed(sinceMark: Long, flash: Long) = sinceMark in 0 until flash
}
