package com.talkora.ui.auth

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talkora.ui.R
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The app's mark on its violet-to-blue tile. */
@Composable
fun TalkoraLogo(size: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.29f))
            .background(Brush.linearGradient(listOf(Color(0xFF8B5CF6), Color(0xFF2F6BFF)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_talkora_mark),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(size * 0.66f),
        )
    }
}

private class HeroBubble(val text: String, val mine: Boolean)

private val heroBubbles = listOf(
    HeroBubble("Are we still on for tonight?", mine = false),
    HeroBubble("Yes! Saving you a seat", mine = true),
    HeroBubble("On my way", mine = false),
)

/** A short exchange that arrives one bubble at a time, each growing from its own corner. */
@Composable
internal fun WelcomeHero(modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    val reducedMotion = rememberReducedMotion()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        heroBubbles.forEachIndexed { index, bubble ->
            val scale = remember { Animatable(if (reducedMotion) 1f else 0.9f) }
            val alpha = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay(if (reducedMotion) 0 else 260L + index * 420L)
                launch { alpha.animateTo(1f, tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut)) }
                scale.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (bubble.mine) Arrangement.End else Arrangement.Start,
            ) {
                Text(
                    text = bubble.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (bubble.mine) colors.bubbleOutgoingText else colors.bubbleIncomingText,
                    modifier = Modifier
                        .graphicsLayer {
                            this.alpha = alpha.value
                            scaleX = scale.value
                            scaleY = scale.value
                            transformOrigin = TransformOrigin(if (bubble.mine) 1f else 0f, 1f)
                        }
                        .widthIn(max = 270.dp)
                        .background(
                            color = if (bubble.mine) colors.bubbleOutgoing else colors.bubbleIncoming,
                            shape = RoundedCornerShape(
                                topStart = 20.dp, topEnd = 20.dp,
                                bottomStart = if (bubble.mine) 20.dp else 6.dp,
                                bottomEnd = if (bubble.mine) 6.dp else 20.dp,
                            ),
                        )
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}
