package com.talkora.ui.auth

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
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
import kotlin.random.Random

/** The Relay app icon as a rounded tile. */
@Composable
fun TalkoraLogo(size: Dp, modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.relay_logo),
        contentDescription = "Relay",
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f)),
    )
}

internal data class HeroBubble(val text: String, val mine: Boolean)

/** The rotating everyday chats Welcome plays in its bubbles (ported from Flutter WelcomeConversations). */
internal object WelcomeConversations {
    val all: List<List<HeroBubble>> = listOf(
        listOf(
            HeroBubble("I got the job!! \uD83C\uDF89", mine = false),
            HeroBubble("No way! So proud of you", mine = true),
            HeroBubble("Celebrate this weekend?", mine = false),
            HeroBubble("Dinner's on me \uD83E\uDD42", mine = true),
        ),
        listOf(
            HeroBubble("Landed safely \u2708\uFE0F", mine = false),
            HeroBubble("Yay! Eat something first", mine = true),
            HeroBubble("Already on it \uD83C\uDF5C", mine = false),
            HeroBubble("Call me tonight \u2764\uFE0F", mine = true),
        ),
        listOf(
            HeroBubble("Road trip this Friday?", mine = false),
            HeroBubble("If I pick the music \uD83C\uDFB6", mine = true),
            HeroBubble("Deal. Leaving at 7", mine = false),
            HeroBubble("Snacks are on me \uD83C\uDF6B", mine = true),
        ),
        listOf(
            HeroBubble("Coffee tomorrow? \u2615", mine = false),
            HeroBubble("Yes please, 10 am?", mine = true),
            HeroBubble("Perfect. Usual place?", mine = false),
            HeroBubble("See you there \uD83D\uDC4B", mine = true),
        ),
    )

    fun pickIndex(last: Int?, random: Random = Random.Default): Int {
        if (last == null || last !in all.indices) return random.nextInt(all.size)
        val i = random.nextInt(all.size - 1)
        return if (i >= last) i + 1 else i
    }

    fun nextFor(context: Context): List<HeroBubble> {
        val prefs = context.getSharedPreferences("welcome_hero", Context.MODE_PRIVATE)
        val last = if (prefs.contains("welcome_conversation")) prefs.getInt("welcome_conversation", -1) else null
        val picked = pickIndex(last)
        prefs.edit().putInt("welcome_conversation", picked).apply()
        return all[picked]
    }
}

/** A short exchange that arrives one bubble at a time, each growing from its own corner. */
@Composable
internal fun WelcomeHero(modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    val reducedMotion = rememberReducedMotion()
    val context = LocalContext.current
    val bubbles = remember { WelcomeConversations.nextFor(context) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clearAndSetSemantics { },
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        bubbles.forEachIndexed { index, bubble ->
            val scale = remember(bubbles) { Animatable(if (reducedMotion) 1f else 0.9f) }
            val alpha = remember(bubbles) { Animatable(0f) }
            LaunchedEffect(bubbles) {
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
