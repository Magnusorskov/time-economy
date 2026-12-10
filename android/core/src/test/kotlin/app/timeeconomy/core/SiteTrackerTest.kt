package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SiteTrackerTest {
    private val chrome = "com.android.chrome"

    @Test
    fun keepsTheSiteWhenTheAddressBarScrollsAway() {
        val t = SiteTracker()
        assertEquals("youtube.com", t.addressBar(chrome, "youtube.com/watch?v=1"))
        assertEquals("youtube.com", t.addressBar(chrome, null))
        assertEquals("youtube.com", t.addressBar(chrome, null))
    }

    @Test
    fun keepsTheSiteWhenTheBarReadsBlankOrAHint() {
        val t = SiteTracker()
        t.addressBar(chrome, "https://www.reddit.com/r/all")
        assertEquals("reddit.com", t.addressBar(chrome, ""))
        assertEquals("reddit.com", t.addressBar(chrome, "Search or type URL"))
    }

    @Test
    fun readsTheSiteBeforeWordsTheBrowserAdds() {
        val t = SiteTracker()
        assertEquals("reddit.com", t.addressBar(chrome, "reddit.com/r/pics/. Connection is not secure"))
        t.addressBar(chrome, "wikipedia.org")
        assertEquals("reddit.com", t.addressBar(chrome, "reddit.com. Connection is not secure"))
    }

    @Test
    fun aSearchIsNotASite() {
        val t = SiteTracker()
        t.addressBar(chrome, "reddit.com")
        assertEquals("reddit.com", t.addressBar(chrome, "funny cats"))
        assertEquals("reddit.com", t.addressBar(chrome, "Search Google or type URL"))
    }

    @Test
    fun changesWhenAnotherSiteIsRead() {
        val t = SiteTracker()
        t.addressBar(chrome, "youtube.com")
        assertEquals("en.m.wikipedia.org", t.addressBar(chrome, "en.m.wikipedia.org/wiki/X"))
    }

    @Test
    fun aWindowOfTheSameBrowserKeepsTheSite() {
        val t = SiteTracker()
        t.addressBar(chrome, "youtube.com")
        t.window(chrome)
        assertEquals("youtube.com", t.host)
    }

    @Test
    fun anotherAppForgetsTheSite() {
        val t = SiteTracker()
        t.addressBar(chrome, "youtube.com")
        t.window("com.google.android.apps.nexuslauncher")
        assertNull(t.host)
        // Back in the browser, nothing is known until the bar is read again.
        assertNull(t.addressBar(chrome, null))
    }

    @Test
    fun anotherBrowserStartsFresh() {
        val t = SiteTracker()
        t.addressBar(chrome, "youtube.com")
        assertNull(t.addressBar("org.mozilla.firefox", null))
        assertEquals("reddit.com", t.addressBar("org.mozilla.firefox", "reddit.com"))
    }

    @Test
    fun screenOffForgetsTheSite() {
        val t = SiteTracker()
        t.addressBar(chrome, "youtube.com")
        t.clear()
        assertNull(t.host)
        assertNull(t.addressBar(chrome, null))
    }

    @Test
    fun theStartPageEndsTheSite() {
        // Back from reddit to Chrome's New Tab page: it has no address bar on phones.
        val t = SiteTracker()
        t.addressBar(chrome, "reddit.com/r/pics/")
        assertEquals(SiteTracker.START_PAGE, t.addressBar(chrome, null, startPage = true))
        // The start page is no site: nothing matches it.
        assertNull(RewardMatcher(listOf(Reward("b", "Browsing", domains = setOf("reddit.com")))).forUrl(SiteTracker.START_PAGE))
        // Scrolling the start page (bar still unreadable) keeps it; opening a site from it reads the site.
        assertEquals(SiteTracker.START_PAGE, t.addressBar(chrome, null))
        assertEquals("reddit.com", t.addressBar(chrome, "reddit.com", startPage = true))
        // On a tablet the start page keeps its bar, showing a hint.
        assertEquals(SiteTracker.START_PAGE, t.addressBar(chrome, "Search Google or type URL", startPage = true))
    }

    @Test
    fun anotherReadableSiteEndsTheBlockedOne() {
        val t = SiteTracker()
        t.addressBar(chrome, "reddit.com")
        assertEquals("en.m.wikipedia.org", t.addressBar(chrome, "en.m.wikipedia.org/wiki/Time"))
    }
}
