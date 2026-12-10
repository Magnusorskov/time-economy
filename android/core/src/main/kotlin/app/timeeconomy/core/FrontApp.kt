package app.timeeconomy.core

/** An app window on screen, as the accessibility service sees it. */
data class AppWindow(val packageName: String, val active: Boolean)

/** Which app on screen decides what is blocked or metered. */
object FrontApp {
    /**
     * The active app window, unless a reward app is also on screen next to something else: Recents
     * (the launcher) can show a reward app's task still live, and split screen or a pop-up view
     * shows two apps at once. The reward app counts then, so it can't be used beside the lock.
     * A browser in front keeps its own say, since its site may be the one blocked.
     */
    fun pick(windows: List<AppWindow>, isRewardApp: (String) -> Boolean, isBrowser: (String) -> Boolean): String? {
        val front = (windows.firstOrNull { it.active } ?: windows.firstOrNull())?.packageName ?: return null
        if (isRewardApp(front) || isBrowser(front)) return front
        return windows.firstOrNull { isRewardApp(it.packageName) }?.packageName ?: front
    }
}
