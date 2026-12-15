package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LeaveHoldTest {
    private val reddit = "com.reddit.frontpage"
    private val home = "com.sec.android.app.launcher"

    @Test
    fun `holds while the app being left is still in front`() {
        val hold = LeaveHold()
        hold.start(reddit, 0)
        hold.seen(reddit, 100)
        assertTrue(hold.active(100))
        assertTrue(hold.active(1_400))
        assertEquals(1_500, hold.endsAt(1_400))
    }

    @Test
    fun `reopening the app after home was seen locks at once`() {
        val hold = LeaveHold()
        hold.start(reddit, 0)
        hold.seen(home, 150)
        hold.seen(reddit, 600)
        assertFalse(hold.active(600))
    }

    @Test
    fun `a stray event right after home is still held, and says when to look again`() {
        val hold = LeaveHold()
        hold.start(reddit, 0)
        hold.seen(home, 100)
        hold.seen(reddit, 150)
        assertTrue(hold.active(150))
        assertEquals(300, hold.endsAt(150))
        assertFalse(hold.active(300))
    }

    @Test
    fun `never lasts past the longest hold, even with no event`() {
        val hold = LeaveHold()
        hold.start(reddit, 0)
        assertFalse(hold.active(1_500))
        assertNull(hold.endsAt(1_500))
    }

    @Test
    fun `nothing is held before the lock sends anyone away`() {
        val hold = LeaveHold()
        hold.seen(reddit, 10)
        assertFalse(hold.active(10))
        assertNull(hold.endsAt(10))
    }

    @Test
    fun `many quick open and close cycles never stretch the hold`() {
        val hold = LeaveHold()
        var t = 0L
        repeat(200) {
            hold.start(reddit, t)
            hold.seen(home, t + 120)
            hold.seen(reddit, t + 700) // reopened
            assertFalse(hold.active(t + 700), "cycle $it")
            t += 1_400
        }
    }
}
