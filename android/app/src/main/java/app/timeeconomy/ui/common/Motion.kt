package app.timeeconomy.ui.common

import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

/**
 * Material 3 motion between pages:
 * - switching tabs: fade through,
 * - opening a page within a tab and going back by a tap: shared axis X,
 * - the back gesture: predictive back (the page shrinks, rounds its corners and follows the
 *   finger; letting go fades it out, cancelling springs it back).
 */
object Motion {
    // Material 3 easing and duration tokens.
    private val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    private const val SHORT = 90
    private const val MEDIUM = 300

    // Fade through: out in 90 ms, then in with a slight scale from 92 %.
    val fadeThroughIn: EnterTransition =
        fadeIn(tween(210, delayMillis = SHORT, easing = EmphasizedDecelerate)) +
            scaleIn(tween(210, delayMillis = SHORT, easing = EmphasizedDecelerate), initialScale = 0.92f)
    val fadeThroughOut: ExitTransition = fadeOut(tween(SHORT, easing = EmphasizedAccelerate))

    // Shared axis X: a 30 dp slide with a fade, forward or back.
    fun axisIn(slidePx: Int, forward: Boolean): EnterTransition =
        slideInHorizontally(tween(MEDIUM, easing = Emphasized)) { if (forward) slidePx else -slidePx } +
            fadeIn(tween(210, delayMillis = SHORT, easing = EmphasizedDecelerate))
    fun axisOut(slidePx: Int, forward: Boolean): ExitTransition =
        slideOutHorizontally(tween(MEDIUM, easing = Emphasized)) { if (forward) -slidePx else slidePx } +
            fadeOut(tween(SHORT, easing = EmphasizedAccelerate))

    // Predictive back. The gesture seeks through these; its progress runs 0..1 over the swipe.
    // The page fades only at the end, when the back is committed.
    // Most of the shrink happens early in the swipe, as in the system's own back preview.
    private val PeekEasing = CubicBezierEasing(0f, 0f, 0f, 1f)

    fun predictiveOut(shiftPx: Int): ExitTransition =
        scaleOut(tween(MEDIUM, easing = PeekEasing), targetScale = 0.9f) +
            slideOutHorizontally(tween(MEDIUM, easing = PeekEasing)) { shiftPx } +
            fadeOut(keyframes { durationMillis = MEDIUM; 1f at (MEDIUM * 0.85f).toInt() using LinearEasing })
    val predictiveIn: EnterTransition = scaleIn(tween(MEDIUM, easing = PeekEasing), initialScale = 0.95f) +
        fadeIn(tween(MEDIUM, easing = PeekEasing), initialAlpha = 0.6f)
}

/**
 * A page of the app. [rounded] says whether the page leaving now is being swiped back (only then
 * do its corners round, as the page shrinks under the finger).
 */
fun NavGraphBuilder.page(
    route: String,
    rounded: () -> Boolean,
    content: @Composable AnimatedContentScope.(NavBackStackEntry) -> Unit,
) = composable(route) { entry ->
    val corner by transition.animateDp(label = "corner") { state ->
        if (state == EnterExitState.PostExit && rounded()) 28.dp else 0.dp
    }
    Box(Modifier.fillMaxSize().clip(RoundedCornerShape(corner))) { content(entry) }
}
