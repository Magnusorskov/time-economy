package app.timeeconomy.core

/**
 * Lets an action through at most once per [millis]: e.g. sending a blocked app home once per
 * scroll, not again for each of the scroll events its flick sends while it winds down.
 */
class Debounce(private val millis: Long) {
    private var last: Long? = null

    /** True when the action may run at [now] (and counts it as run). */
    fun allow(now: Long): Boolean {
        val l = last
        if (l != null && now - l < millis) return false
        last = now
        return true
    }
}
