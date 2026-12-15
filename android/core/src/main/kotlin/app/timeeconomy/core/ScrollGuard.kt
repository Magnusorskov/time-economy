package app.timeeconomy.core

/**
 * Whether a "view scrolled" event from a locked app means content actually moved, so the user got a
 * swipe in before the lock (see the blocker's scroll guard). A list that lays itself out while the
 * app starts reports a scroll that moved nothing (both deltas 0); that one isn't the user's, and
 * sending them home for it would take the lock's Buy and Earn away. Views that don't report how far
 * they moved give -1 (unknown): those still count, to stay on the safe side.
 */
object ScrollGuard {
    fun moved(deltaX: Int, deltaY: Int): Boolean = deltaX != 0 || deltaY != 0
}
