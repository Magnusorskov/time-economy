package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ResumeWatchTest {
    @Test
    fun `the blocker still switching off right after pausing is not a resume`() {
        val w = ResumeWatch()
        assertFalse(w.resumed(true))
        assertFalse(w.resumed(true))
        assertFalse(w.resumed(false))
        assertFalse(w.resumed(false))
    }

    @Test
    fun `switched back on after it was off is a resume`() {
        val w = ResumeWatch()
        assertFalse(w.resumed(true))
        assertFalse(w.resumed(false))
        assertTrue(w.resumed(true))
    }
}
