package app.timeeconomy.core

/**
 * Remembers which website a browser in front is showing (rule 15). The address bar can't always
 * be read: it scrolls away, hides for fullscreen video, or reads blank or as a search hint while
 * the toolbar redraws. Missing it must not count as leaving the site, or metering stops and
 * starts and a scroll slips past a lock. So the site only changes when the bar is read with a
 * different site, when the browser shows its start page (New Tab page), when another app comes
 * to the front, or when the screen turns off.
 */
class SiteTracker {
    var packageName: String? = null
        private set
    /** The site last read in [packageName]'s address bar, or null when none has been read yet. */
    var host: String? = null
        private set

    /** An app's window came to the front. The same browser keeps its site. */
    fun window(pkg: String) {
        if (pkg != packageName) {
            packageName = pkg
            host = null
        }
    }

    /**
     * The address bar of [pkg] was looked at: [text] is what it shows, or null when it can't be
     * read (not on screen, or being typed in). [startPage] is true when the browser shows its
     * start page (Chrome's New Tab page has no address bar on phones). Returns the site to use,
     * [START_PAGE] on the start page.
     */
    fun addressBar(pkg: String, text: String?, startPage: Boolean = false): String? {
        window(pkg)
        // A site read in the bar wins: the start page's views can linger while a site opens.
        host = text?.let(::siteIn) ?: if (startPage) START_PAGE else host
        return host
    }

    /**
     * The site an address bar shows. Browsers add words after the address ("reddit.com/r/pics/.
     * Connection is not secure"), so only the first word counts; a search or hint has no site.
     */
    private fun siteIn(text: String): String? {
        val first = text.trim().substringBefore(' ').trimEnd('.', ',')
        return RewardMatcher.hostOf(first)?.takeIf { '.' in it }
    }

    companion object {
        /** Stands for a browser's start page: a known page that is no website, so nothing is blocked or used. */
        const val START_PAGE = "about:newtab"
    }

    /** The screen turned off, or the user was sent away from the browser. */
    fun clear() {
        packageName = null
        host = null
    }
}
