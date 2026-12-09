package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RewardMatcherTest {
    private val yt = Reward("yt", "YouTube", setOf("com.google.android.youtube"), setOf("youtube.com", "youtu.be"))
    private val matcher = RewardMatcher(listOf(yt, Reward("old", "Old", domains = setOf("x.com"), archived = true)))

    @Test
    fun `matches packages, hosts and subdomains`() {
        assertEquals(yt, matcher.forPackage("com.google.android.youtube"))
        assertEquals(yt, matcher.forUrl("https://m.youtube.com/watch?v=1"))
        assertEquals(yt, matcher.forUrl("youtube.com"))
        assertEquals(yt, matcher.forUrl("www.youtu.be/abc"))
    }

    @Test
    fun `does not match lookalikes or archived rewards`() {
        assertNull(matcher.forUrl("notyoutube.com"))
        assertNull(matcher.forUrl("youtube.com.evil.io"))
        assertNull(matcher.forUrl("search for youtube.com"))
        assertNull(matcher.forUrl("x.com"))
    }
}
