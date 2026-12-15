package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ScrollGuardTest {
    @Test
    fun `a list laying itself out on a cold start is not a scroll`() = assertFalse(ScrollGuard.moved(0, 0))

    @Test
    fun `a flick that moved the feed is a scroll`() {
        assertTrue(ScrollGuard.moved(0, 420))
        assertTrue(ScrollGuard.moved(0, -80))
        assertTrue(ScrollGuard.moved(35, 0))
    }

    @Test
    fun `a view that doesn't say how far it moved still counts`() = assertTrue(ScrollGuard.moved(-1, -1))
}
