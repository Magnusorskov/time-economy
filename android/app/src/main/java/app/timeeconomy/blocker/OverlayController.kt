package app.timeeconomy.blocker

import android.content.Context
import android.graphics.PixelFormat
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import app.timeeconomy.ui.common.Appearance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * Full-screen lock over the blocked app. From the blocker it's an accessibility overlay, which
 * needs no "draw over other apps" permission; while blocking is paused for banking it's an
 * ordinary app overlay ([windowType]), which does. Must be used from the main thread.
 */
class OverlayController(
    private val service: Context,
    /** Read when the lock is shown, so it matches the app's colour theme. */
    private val appearance: () -> Appearance,
    private val windowType: Int = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private val state = mutableStateOf<LockOverlayState?>(null)
    private val look = mutableStateOf<Appearance?>(null)
    private var shown = false
    var onAction: (LockOverlayAction) -> Unit = {}

    val isShowing: Boolean get() = shown
    val current: LockOverlayState? get() = state.value

    /**
     * Adds the lock's window ahead of time, hidden and not touchable, so showing it later only
     * flips it visible: no window to add and nothing to compose from scratch before it covers.
     */
    fun prepare() {
        if (view != null) return
        val owner = OverlayOwner().also { it.start() }
        val composeView = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setContent {
                val s = state.value
                val l = look.value
                if (s != null && l != null) LockOverlay(s, l) { action -> onAction(action) }
            }
            visibility = View.GONE
        }
        windowManager.addView(composeView, params(visible = false))
        this.view = composeView
        this.owner = owner
    }

    fun show(overlay: LockOverlayState) {
        state.value = overlay
        if (shown) return
        prepare()
        look.value = appearance()
        val v = view ?: return
        v.visibility = View.VISIBLE
        runCatching { windowManager.updateViewLayout(v, params(visible = true)) }
        shown = true
    }

    fun hide() {
        if (!shown) return
        shown = false
        view?.let { v ->
            v.visibility = View.GONE
            runCatching { windowManager.updateViewLayout(v, params(visible = false)) }
        }
        state.value = null
    }

    /** Removes the window for good (the service is going away). */
    fun destroy() {
        view?.let { runCatching { windowManager.removeView(it) } }
        owner?.stop()
        view = null
        owner = null
        shown = false
        state.value = null
    }

    private fun params(visible: Boolean) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        windowType,
        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            (if (visible) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE),
        PixelFormat.OPAQUE,
    )

    private class OverlayOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val savedState = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = savedState.savedStateRegistry

        fun start() {
            savedState.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun stop() {
            registry.currentState = Lifecycle.State.DESTROYED
        }
    }
}

