package app.timeeconomy.blocker

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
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
 * Full-screen lock drawn as an accessibility overlay, so it needs no "draw over other apps"
 * permission and sits above the blocked app. Must be used from the main thread.
 */
class OverlayController(
    private val service: AccessibilityService,
    /** Read when the lock is shown, so it matches the app's colour theme. */
    private val appearance: () -> Appearance,
) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var owner: OverlayOwner? = null
    private val state = mutableStateOf<LockOverlayState?>(null)
    var onAction: (LockOverlayAction) -> Unit = {}

    val isShowing: Boolean get() = view != null
    val current: LockOverlayState? get() = state.value

    fun show(overlay: LockOverlayState) {
        state.value = overlay
        if (view != null) return
        val owner = OverlayOwner().also { it.start() }
        val composeView = ComposeView(service).apply {
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            val look = appearance()
            setContent { state.value?.let { LockOverlay(it, look) { action -> onAction(action) } } }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        )
        windowManager.addView(composeView, params)
        this.view = composeView
        this.owner = owner
    }

    fun hide() {
        view?.let { runCatching { windowManager.removeView(it) } }
        owner?.stop()
        view = null
        owner = null
        state.value = null
    }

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

