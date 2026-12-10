package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals

class DebounceTest {
    @Test
    fun `a flick's scroll events send home once`() {
        val d = Debounce(1_000)
        // Scroll events every 100 ms for a second, as a flick winds down.
        val fired = (0L..900L step 100).count { d.allow(it) }
        assertEquals(1, fired)
    }

    @Test
    fun `a new scroll later sends home again`() {
        val d = Debounce(1_000)
        assertEquals(true, d.allow(0))
        assertEquals(false, d.allow(999))
        assertEquals(true, d.allow(1_000))
    }
}
