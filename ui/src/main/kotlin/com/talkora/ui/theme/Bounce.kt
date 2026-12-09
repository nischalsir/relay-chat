package com.talkora.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import com.talkora.ui.icons.TalkoraIcons
import kotlinx.coroutines.launch

/** Springs with a visible overshoot. For things that arrive or answer a touch, never for whole pages. */
object Bounce {
    fun <T> lively() = spring<T>(dampingRatio = 0.52f, stiffness = 420f)
    fun <T> soft() = spring<T>(dampingRatio = 0.64f, stiffness = Spring.StiffnessMediumLow)
}

/** A new message springs out of its corner. Old ones are simply there. */
fun Modifier.bounceIn(animate: Boolean, fromEnd: Boolean): Modifier = composed {
    val reduced = rememberReducedMotion()
    val progress = remember { Animatable(if (animate && !reduced) 0f else 1f) }
    // Short and quiet: a message should just be there.
    LaunchedEffect(Unit) { if (progress.value < 1f) progress.animateTo(1f, androidx.compose.animation.core.tween(170)) }
    graphicsLayer {
        val p = progress.value
        scaleX = 0.96f + 0.04f * p
        scaleY = 0.96f + 0.04f * p
        alpha = p
        translationY = (1f - p) * 6.dp.toPx()
        transformOrigin = TransformOrigin(if (fromEnd) 1f else 0f, 1f)
    }
}

/** Pops whenever [key] changes, and when it first appears. */
fun Modifier.popOn(key: Any?, from: Float = 0.4f, onFirst: Boolean = true): Modifier = composed {
    val reduced = rememberReducedMotion()
    val scale = remember { Animatable(1f) }
    var seen by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (!reduced && (seen || onFirst)) {
            scale.snapTo(from)
            scale.animateTo(1f, Bounce.lively())
        }
        seen = true
    }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** Drag a message to the right to answer it; it springs back. */
@Composable
fun SwipeToReply(enabled: Boolean, onReply: () -> Unit, content: @Composable () -> Unit) {
    val offset = remember { Animatable(0f) }
    // Turned off mid-drag (the message was picked, or the chat was blocked): the bubble slides back instead of staying shifted.
    LaunchedEffect(enabled) { if (!enabled && offset.value != 0f) offset.animateTo(0f, Bounce.soft()) }
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val reply by rememberUpdatedState(onReply)
    val colors = TalkoraTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                val limit = 78.dp.toPx()
                val trigger = 52.dp.toPx()
                var dragged = 0f
                var armed = false
                fun settle() {
                    if (armed) reply()
                    armed = false
                    dragged = 0f
                    scope.launch { offset.animateTo(0f, Bounce.soft()) }
                }
                detectHorizontalDragGestures(
                    onDragStart = { dragged = 0f; armed = false },
                    onDragEnd = { settle() },
                    onDragCancel = { armed = false; settle() },
                ) { change, amount ->
                    dragged = (dragged + amount).coerceAtLeast(0f)
                    // Pulls back harder the further it goes.
                    val shown = limit * (1f - 1f / (dragged / limit * 0.9f + 1f))
                    if (shown > 0f) change.consume()
                    val now = shown >= trigger * 0.62f
                    if (now && !armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    armed = now
                    scope.launch { offset.snapTo(shown) }
                }
            },
    ) {
        Icon(
            imageVector = TalkoraIcons.Reply,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 16.dp)
                .size(20.dp)
                .graphicsLayer {
                    val p = (offset.value / 32.dp.toPx()).coerceIn(0f, 1f)
                    alpha = p
                    scaleX = 0.5f + 0.5f * p
                    scaleY = 0.5f + 0.5f * p
                },
        )
        Box(Modifier.graphicsLayer { translationX = offset.value }) { content() }
    }
}

/** Appears with a small delay for each [index], so a row fills up rather than blinking on. */
fun Modifier.popIn(index: Int): Modifier = composed {
    val reduced = rememberReducedMotion()
    val scale = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(index * 35L)
        scale.animateTo(1f, Bounce.lively())
    }
    graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}
