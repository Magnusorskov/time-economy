package app.timeeconomy.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrontAppTest {
    private val reddit = "com.reddit.frontpage"
    private val launcher = "com.sec.android.app.launcher"
    private val chrome = "com.android.chrome"
    private fun pick(vararg w: AppWindow) = FrontApp.pick(w.toList(), { it == reddit }, { it == chrome })

    @Test
    fun `the active app counts`() {
        assertEquals(launcher, pick(AppWindow(launcher, true)))
        assertEquals(reddit, pick(AppWindow(launcher, false), AppWindow(reddit, true)))
        assertNull(pick())
    }

    @Test
    fun `a reward app still live in Recents counts, not the launcher`() {
        assertEquals(reddit, pick(AppWindow(launcher, true), AppWindow(reddit, false)))
    }

    @Test
    fun `a reward app in split screen counts beside another app`() {
        assertEquals(reddit, pick(AppWindow("com.google.android.keep", true), AppWindow(reddit, false)))
    }

    @Test
    fun `a browser in front keeps its say`() {
        assertEquals(chrome, pick(AppWindow(chrome, true), AppWindow(reddit, false)))
    }
}
