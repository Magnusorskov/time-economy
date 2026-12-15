package app.timeeconomy.core

/**
 * Keeps the lock down for a moment after it sent the user away (Close, Earn time), so the app being
 * left, still in front while home or the browser's neutral page opens, isn't covered again.
 *
 * The hold is for leaving, not for coming back: once something else has been seen in front (the
 * home screen) and [minMillis] have passed, it ends, so reopening the app right away locks it at
 * once. It never lasts past [maxMillis]. While it holds, [endsAt] says when to look again: nothing
 * else may happen on screen by then (a quiet app sends no events), and the lock would wait.
 */
class LeaveHold(private val minMillis: Long = 300, private val maxMillis: Long = 1_500) {
    private var left: String? = null
    private var at = 0L
    private var elsewhere = false
    private var holding = false

    /** The lock just sent the user away from [pkg] (null if unknown). */
    fun start(pkg: String?, now: Long) {
        left = pkg
        at = now
        elsewhere = false
        holding = true
    }

    /** [front] is in front now. */
    fun seen(front: String?, now: Long) {
        if (holding && front != null && front != left) elsewhere = true
        active(now)
    }

    /** True while the lock should stay down. */
    fun active(now: Long): Boolean {
        if (!holding) return false
        val held = now - at
        if (held >= maxMillis || (elsewhere && held >= minMillis)) holding = false
        return holding
    }

    /** When to look again while the hold lasts; null when it doesn't hold. */
    fun endsAt(now: Long): Long? {
        if (!active(now)) return null
        return at + if (elsewhere) minMillis else maxMillis
    }
}
