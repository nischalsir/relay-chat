package com.talkora.ui.relay

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.UserId

private val RingColors = listOf(
    Color(0xFF0095F6),
    Color(0xFF6DD5FA),
    Color(0xFF8B5CF6),
    Color(0xFF0095F6),
)

/**
 * The Verified glow ring perk: a slowly turning blue gradient ring drawn over the edge of a
 * verified user's avatar. Draws nothing (and costs nothing) for everyone else. It sits on the
 * avatar's own edge, so no layout anywhere has to change.
 */
@Composable
fun verifiedRing(user: UserId?, width: Dp = 2.5.dp): Modifier {
    if (user == null) return Modifier
    val source = LocalBadges.current
    LaunchedEffect(user) { source.want(listOf(user)) }
    val badge = source.all[user]
    if (badge == null || !badge.verified || badge.official) return Modifier
    return Modifier.then(glowRing(width))
}

/** The ring alone, for places that already know the user is verified (e.g. my own avatar). */
@Composable
fun glowRing(width: Dp = 2.5.dp): Modifier {
    val transition = rememberInfiniteTransition(label = "verifiedRing")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 4_000, easing = LinearEasing), RepeatMode.Restart),
        label = "verifiedRingAngle",
    )
    val brush = Brush.sweepGradient(RingColors)
    return Modifier.drawWithContent {
        drawContent()
        val stroke = width.toPx()
        rotate(angle) {
            drawCircle(brush = brush, radius = size.minDimension / 2f - stroke / 2f, style = Stroke(stroke))
        }
    }
}
