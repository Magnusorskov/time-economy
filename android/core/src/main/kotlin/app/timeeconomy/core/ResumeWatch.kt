package app.timeeconomy.core

/**
 * Tells, during a banking pause, when the blocker has been switched back on. Android switches the
 * blocker off a moment after the pause starts, so at first it still looks "running": that is not a
 * resume. Only running again after it was seen switched off is.
 */
class ResumeWatch {
    private var sawOff = false

    /** Feed whether the blocker runs now; true once it is back on after being off. */
    fun resumed(blockerRunning: Boolean): Boolean {
        if (!blockerRunning) sawOff = true
        return sawOff && blockerRunning
    }
}
