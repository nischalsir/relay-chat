package com.talkora.ui.theme

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext

/**
 * Shared physical motion tokens for Talkora:
 * - Strong ease-out (0.23, 1, 0.32, 1) for snappy entrances/exits under 300ms
 * - Critically damped springs for interruptible spatial motion
 * - Respects Android's system Animator Duration Scale (reduced motion)
 */
object TalkoraMotion {
    val EaseOut = CubicBezierEasing(0.23f, 1f, 0.32f, 1f)
    val EaseInOut = CubicBezierEasing(0.77f, 0f, 0.175f, 1f)

    const val FAST_MS = 150
    const val STANDARD_MS = 240
    const val EMPHASIZED_MS = 300

    fun <T> standardSpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
    )

    fun <T> snappySpring() = spring<T>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
    )

    fun <T> bouncySpring() = spring<T>(
        dampingRatio = 0.78f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /*
     * Whole pages slide, like WhatsApp: the new page comes in from the right over the old one, and Back moves it
     * out again. Pages are opaque, so there is no fading or scaling to show through.
     */
    private const val PAGE_MS = 300
    private val PageEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    private const val BEHIND = 0.25f

    fun pushEnter(reducedMotion: Boolean): EnterTransition =
        if (reducedMotion) fadeIn(tween(FAST_MS))
        else slideInHorizontally(tween(PAGE_MS, easing = PageEasing)) { it }

    fun pushExit(reducedMotion: Boolean): ExitTransition =
        if (reducedMotion) fadeOut(tween(FAST_MS))
        else slideOutHorizontally(tween(PAGE_MS, easing = PageEasing)) { -(it * BEHIND).toInt() }

    fun popEnter(reducedMotion: Boolean): EnterTransition =
        if (reducedMotion) fadeIn(tween(FAST_MS))
        else slideInHorizontally(tween(PAGE_MS, easing = PageEasing)) { -(it * BEHIND).toInt() }

    fun popExit(reducedMotion: Boolean): ExitTransition =
        if (reducedMotion) fadeOut(tween(FAST_MS))
        else slideOutHorizontally(tween(PAGE_MS, easing = PageEasing)) { it }

    /** While the back gesture is held, the page follows the finger, so there is no easing of its own. */
    fun gestureEnter(reducedMotion: Boolean): EnterTransition =
        if (reducedMotion) EnterTransition.None
        else slideInHorizontally(tween(PAGE_MS, easing = LinearEasing)) { -(it * BEHIND).toInt() }

    fun gestureExit(reducedMotion: Boolean): ExitTransition =
        if (reducedMotion) ExitTransition.None
        else slideOutHorizontally(tween(PAGE_MS, easing = LinearEasing)) { it }

    fun modalEnter(reducedMotion: Boolean): EnterTransition = if (reducedMotion) {
        fadeIn(tween(FAST_MS))
    } else {
        fadeIn(tween(STANDARD_MS, easing = EaseOut)) +
            scaleIn(tween(STANDARD_MS, easing = EaseOut), initialScale = 0.95f)
    }

    fun modalExit(reducedMotion: Boolean): ExitTransition = if (reducedMotion) {
        fadeOut(tween(FAST_MS))
    } else {
        fadeOut(tween(FAST_MS, easing = EaseOut)) +
            scaleOut(tween(FAST_MS, easing = EaseOut), targetScale = 0.96f)
    }
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
}

/**
 * Immediate pointer-down press feedback using GPU-only graphicsLayer scale,
 * interruptible and velocity-preserving via spring.
 */
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    pressedScale: Float = 0.94f,
): Modifier = composed {
    val reducedMotion = rememberReducedMotion()
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) pressedScale else 1f,
        // Down at once, back with a bounce.
        animationSpec = if (pressed) TalkoraMotion.snappySpring() else Bounce.lively(),
        label = "pressScale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
