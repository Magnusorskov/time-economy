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

    @Test
    fun `sites move to the one Browsing list`() {
        val browsing = Reward(BROWSING_REWARD_ID, "Browsing", hardBlock = false)
        val reddit = Reward("r", "Reddit", setOf("com.reddit.frontpage"), setOf("reddit.com"))
        val loose = Reward("l", "Loose", domains = setOf("news.com"), hardBlock = false)
        val config = Config(rewards = listOf(browsing, yt, reddit, loose))

        val saved = config.sitesMovedToBrowsing().associateBy { it.id }
        assertEquals(setOf("youtube.com", "youtu.be", "reddit.com"), saved.getValue(BROWSING_REWARD_ID).domains)
        assertEquals(true, saved.getValue(BROWSING_REWARD_ID).hardBlock)
        assertEquals(emptySet(), saved.getValue("yt").domains)
        assertEquals(setOf("com.google.android.youtube"), saved.getValue("yt").packages)
        assertEquals(emptySet(), saved.getValue("l").domains)

        val after = Config(rewards = config.rewards.map { saved[it.id] ?: it })
        assertEquals(emptyList(), after.sitesMovedToBrowsing())
        assertEquals(BROWSING_REWARD_ID, RewardMatcher(after.rewards).forUrl("m.youtube.com")?.id)
    }

    @Test
    fun `nothing moves without a Browsing reward`() {
        assertEquals(emptyList(), Config(rewards = listOf(yt)).sitesMovedToBrowsing())
    }
}
