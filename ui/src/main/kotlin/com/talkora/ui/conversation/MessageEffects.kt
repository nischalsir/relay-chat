package com.talkora.ui.conversation

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import java.time.Duration
import java.time.Instant
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Verified perk: a full-screen effect sent with a text message. It rides at the end of the (encrypted) text as an
 * invisible separator plus the effect's emoji, so older apps just show the emoji on its own line.
 */
enum class MessageEffect(val emoji: String, val label: String) {
    CONFETTI("🎉", "Confetti"),
    HEARTS("❤️", "Hearts"),
    FIREWORKS("🎆", "Fireworks"),
    BALLOONS("🎈", "Balloons"),
    ;

    val tag: String get() = "\n⁣$emoji"

    companion object {
        fun encode(text: String, effect: MessageEffect): String = text.trimEnd() + effect.tag

        /** The effect at the end of [text], if any. */
        fun of(text: String): MessageEffect? = entries.firstOrNull { text.endsWith(it.tag) }

        /** [text] without its effect tag. */
        fun strip(text: String): String = of(text)?.let { text.removeSuffix(it.tag) } ?: text

        fun of(message: Message): MessageEffect? = (message.content as? MessageContent.Text)?.text?.let(::of)

        /** Each effect plays once per app run, and only for messages that are still fresh. */
        private val played = HashSet<String>()

        fun shouldPlay(message: Message, now: Instant = Instant.now()): Boolean {
            if (of(message) == null) return false
            if (Duration.between(message.sentAt, now).abs() > Duration.ofMinutes(2)) return false
            return synchronized(played) { played.add(message.id.value) }
        }

        internal fun forgetPlayed() = synchronized(played) { played.clear() }
    }
}

/** Plays the newest fresh effect in this chat, over everything, without taking touches. */
@Composable
internal fun MessageEffectPlayer(newest: Message?) {
    val playing = remember { androidx.compose.runtime.mutableStateOf<Pair<MessageId, MessageEffect>?>(null) }
    LaunchedEffect(newest?.id) {
        val m = newest ?: return@LaunchedEffect
        if (MessageEffect.shouldPlay(m)) playing.value = m.id to MessageEffect.of(m)!!
    }
    val current = playing.value ?: return
    EffectOverlay(current.second, key = current.first) { playing.value = null }
}

private class Particle(
    val x: Float,
    val delay: Float,
    val speed: Float,
    val size: Float,
    val spin: Float,
    val sway: Float,
    val color: Color,
    val angle: Float,
)

private val confettiColors = listOf(
    Color(0xFFFF5A5F), Color(0xFFFFC43D), Color(0xFF1BE7FF), Color(0xFF6EEB83), Color(0xFFB388FF), Color(0xFFFF8FAB),
)

@Composable
private fun EffectOverlay(effect: MessageEffect, key: MessageId, onDone: () -> Unit) {
    val progress = remember(key) { Animatable(0f) }
    LaunchedEffect(key) {
        progress.animateTo(1f, tween(durationMillis = 3_200, easing = LinearEasing))
        onDone()
    }
    val particles = remember(key) {
        val random = Random(key.value.hashCode())
        val count = when (effect) {
            MessageEffect.CONFETTI -> 90
            MessageEffect.FIREWORKS -> 4
            else -> 22
        }
        List(count) {
            Particle(
                x = random.nextFloat(),
                delay = random.nextFloat() * 0.35f,
                speed = 0.75f + random.nextFloat() * 0.6f,
                size = 0.6f + random.nextFloat() * 0.8f,
                spin = (random.nextFloat() - 0.5f) * 1440f,
                sway = (random.nextFloat() - 0.5f) * 0.12f,
                color = confettiColors[random.nextInt(confettiColors.size)],
                angle = random.nextFloat() * 360f,
            )
        }
    }
    when (effect) {
        MessageEffect.CONFETTI -> Canvas(Modifier.fillMaxSize()) {
            val t = progress.value
            particles.forEach { p ->
                val local = ((t - p.delay) / (1f - p.delay)).coerceIn(0f, 1f)
                if (local <= 0f || local >= 1f) return@forEach
                val x = (p.x + sin(local * 6f + p.angle) * p.sway) * size.width
                val y = -40f + local * p.speed * (size.height + 80f)
                val w = 10f * p.size * density
                rotate(p.angle + p.spin * local, Offset(x, y)) {
                    drawRoundRect(
                        p.color.copy(alpha = (1f - local).coerceIn(0f, 1f) * 0.5f + 0.5f),
                        Offset(x - w / 2f, y - w / 4f),
                        Size(w, w / 2f),
                        CornerRadius(w / 6f),
                    )
                }
            }
        }
        MessageEffect.FIREWORKS -> Canvas(Modifier.fillMaxSize()) {
            val t = progress.value
            particles.forEachIndexed { i, p ->
                val start = i * 0.18f
                val local = ((t - start) / 0.55f).coerceIn(0f, 1f)
                if (local <= 0f || local >= 1f) return@forEachIndexed
                val center = Offset((0.2f + p.x * 0.6f) * size.width, (0.18f + p.delay) * size.height)
                val radius = local * size.minDimension * 0.32f * p.size
                val alpha = 1f - local
                repeat(28) { k ->
                    val a = (k / 28f) * 2f * PI.toFloat() + p.angle
                    val pos = center + Offset(cos(a) * radius, sin(a) * radius + local * local * 60f)
                    drawCircle(confettiColors[(k + i) % confettiColors.size].copy(alpha = alpha), radius = 4.5f * density, center = pos)
                }
            }
        }
        MessageEffect.HEARTS, MessageEffect.BALLOONS -> BoxWithConstraints(Modifier.fillMaxSize()) {
            val density = LocalDensity.current
            val w = with(density) { maxWidth.toPx() }
            val h = with(density) { maxHeight.toPx() }
            val t = progress.value
            particles.forEach { p ->
                val local = ((t - p.delay) / (1f - p.delay)).coerceIn(0f, 1f)
                if (local <= 0f || local >= 1f) return@forEach
                Box(
                    Modifier.graphicsLayer {
                        translationX = (p.x + sin(local * 5f + p.angle) * p.sway) * w - 20f
                        translationY = h + 40f - local * p.speed * (h + 160f)
                        alpha = if (local > 0.8f) (1f - local) * 5f else 1f
                        scaleX = p.size
                        scaleY = p.size
                    },
                ) {
                    Text(effect.emoji, fontSize = if (effect == MessageEffect.BALLOONS) 42.sp else 32.sp)
                }
            }
        }
    }
}
