package com.talkora.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.TransferState
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlin.math.abs

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun VoiceBubbleContent(
    messageId: MessageId,
    attachment: Attachment,
    waveform: List<Int>,
    onBlue: Boolean,
    senderName: String,
    senderPhoto: MediaRef?,
    meta: @Composable () -> Unit,
    playbackState: PlaybackState,
    onTogglePlay: () -> Unit,
    onSeek: (Long) -> Unit,
    onSpeedCycle: () -> Unit,
    onLongClick: () -> Unit = {},
    selecting: Boolean = false,
    onSelectClick: () -> Unit = {},
    /** Plays only once: marked as such, and it cannot be skipped through. */
    once: Boolean = false,
    transcript: String? = null,
    transcribing: Boolean = false,
    onTranscribe: (() -> Unit)? = null,
    onDismissTranscript: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val isThisActive = playbackState.messageId == messageId
    val isThisPlaying = isThisActive && playbackState.playing
    val totalMs = (if (isThisActive && playbackState.durationMs > 0) playbackState.durationMs else attachment.durationMs) ?: 1_000L
    val posMs = if (isThisActive) playbackState.positionMs else 0L
    val progress = (posMs.toFloat() / totalMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)

    val bubble = if (onBlue) colors.bubbleOutgoing else colors.bubbleIncoming
    val ink = if (onBlue) colors.bubbleOutgoingText else colors.textPrimary
    val ownDark = onBlue && colors.bubbleOutgoingText.luminance() > 0.5f
    val played = if (ownDark) colors.bubbleOutgoingText else colors.accent
    val unplayed = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.3f) else colors.textSecondary.copy(alpha = 0.35f)
    val sub = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.8f) else colors.textSecondary

    // The player reports where it is a few times a second; between reports the dot glides on by itself,
    // frame by frame, only while this message plays.
    var shown by remember(messageId) { mutableFloatStateOf(progress) }
    LaunchedEffect(messageId, isThisPlaying, posMs, totalMs, playbackState.speed) {
        if (!isThisPlaying) {
            shown = progress
            return@LaunchedEffect
        }
        // A jump (a seek, or a restart) is followed at once; small differences are smoothed over.
        if (abs(progress - shown) * totalMs > 700) shown = progress
        val from = maxOf(shown, progress)
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val moved = (now - start) / 1_000_000f * playbackState.speed
                shown = (from + moved / totalMs.coerceAtLeast(1L)).coerceIn(0f, 1f)
            }
        }
    }
    val heard = (if (isThisPlaying) shown else progress) * totalMs

    Column(Modifier.widthIn(min = 216.dp, max = 270.dp).fillMaxWidth().padding(top = 2.dp)) {
        // One line: who spoke (or the speed while it plays), play or pause, and the waveform, all centred together.
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(48.dp)) {
            Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                if (isThisActive) {
                    Surface(onClick = onSpeedCycle, shape = RoundedCornerShape(14.dp), color = ink.copy(alpha = 0.14f)) {
                        Text(
                            if (playbackState.speed % 1f == 0f) "${playbackState.speed.toInt()}×" else "${playbackState.speed}×",
                            fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ink,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        )
                    }
                } else if (once) {
                    Icon(TalkoraIcons.Once, contentDescription = "Plays once", tint = played, modifier = Modifier.size(30.dp))
                } else {
                    TalkoraAvatar(name = senderName, photo = senderPhoto, size = 46.dp)
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(bubble),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Mic, contentDescription = null, tint = played, modifier = Modifier.size(14.dp))
                    }
                }
            }
            Box(
                Modifier.padding(start = 4.dp).size(40.dp).clip(CircleShape).combinedClickable(onClick = { if (selecting) onSelectClick() else onTogglePlay() }, onLongClick = onLongClick),
                contentAlignment = Alignment.Center,
            ) {
                if (isThisActive && playbackState.buffering) {
                    CircularProgressIndicator(color = ink, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                } else {
                    Icon(
                        imageVector = if (isThisPlaying) TalkoraIcons.Pause else TalkoraIcons.Play,
                        contentDescription = if (isThisPlaying) "Pause" else "Play voice message",
                        tint = ink.copy(alpha = 0.8f),
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            WaveformBars(
                bars = waveform,
                progress = if (isThisPlaying) shown else progress,
                activeColor = played,
                inactiveColor = unplayed,
                thumbColor = played,
                // While picking messages a tap picks this one; a long press anywhere opens the message menu.
                onSeekFraction = { frac -> if (selecting) onSelectClick() else if (isThisActive) onSeek((frac * totalMs).toLong()) else onTogglePlay() },
                onLongPress = onLongClick,
                modifier = Modifier.weight(1f).padding(end = 4.dp).height(30.dp),
            )
        }
        // Underneath, starting where the waveform starts: the length on the left, optional Aa transcribe chip, and the time/ticks on the right.
        Row(Modifier.fillMaxWidth().padding(start = 92.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (attachment.transfer == TransferState.Expired) "Expired"
                else formatDurationMs(if (isThisActive && heard > 0) heard.toLong() else totalMs),
                fontSize = 11.sp,
                color = sub,
                modifier = Modifier.weight(1f),
            )
            if (!once && attachment.transfer != TransferState.Expired && onTranscribe != null) {
                Surface(
                    onClick = {
                        if (selecting) onSelectClick()
                        else if (transcript != null) onDismissTranscript()
                        else if (!transcribing) onTranscribe()
                    },
                    shape = RoundedCornerShape(10.dp),
                    color = ink.copy(alpha = 0.12f),
                    modifier = Modifier.padding(end = 6.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        if (transcribing) {
                            CircularProgressIndicator(
                                color = ink,
                                strokeWidth = 1.5.dp,
                                modifier = Modifier.size(10.dp),
                            )
                        }
                        Text(
                            text = when {
                                transcribing -> "…"
                                transcript != null -> "Hide"
                                else -> "Aa"
                            },
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = ink.copy(alpha = 0.9f),
                        )
                    }
                }
            }
            meta()
        }
        if (transcript != null) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(ink.copy(alpha = 0.09f))
                    .padding(horizontal = 9.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "Transcript",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = sub,
                )
                Text(
                    text = transcript,
                    style = MaterialTheme.typography.bodyMedium,
                    color = ink,
                )
            }
        }
    }
}

@Composable
internal fun InlineTranslationBlock(
    smart: MessageSmartState,
    onBlue: Boolean,
    textColor: Color,
    metaColor: Color,
) {
    val colors = TalkoraTheme.colors
    var langMenu by remember { mutableStateOf(false) }
    val bg = if (onBlue) textColor.copy(alpha = 0.14f) else colors.background.copy(alpha = 0.65f)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (smart.translating) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(
                    color = metaColor,
                    strokeWidth = 1.6.dp,
                    modifier = Modifier.size(12.dp),
                )
                Text(
                    text = "Translating…",
                    fontSize = 11.sp,
                    fontStyle = FontStyle.Italic,
                    color = metaColor,
                )
            }
        } else if (smart.translation != null) {
            val res = smart.translation
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "文A ${MessageTranslator.labelFor(res.targetLang)} ▾",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = metaColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { langMenu = true }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                    )
                    DropdownMenu(
                        expanded = langMenu,
                        onDismissRequest = { langMenu = false },
                        containerColor = colors.surfaceElevated,
                    ) {
                        MessageTranslator.languages.forEach { lang ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (lang.code == res.targetLang) "✓ ${lang.label}" else lang.label,
                                        color = if (lang.code == res.targetLang) colors.accent else colors.textPrimary,
                                        fontWeight = if (lang.code == res.targetLang) FontWeight.SemiBold else FontWeight.Normal,
                                    )
                                },
                                onClick = {
                                    langMenu = false
                                    smart.onChangeTranslationLang(lang.code)
                                },
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = smart.onDismissTranslation),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TalkoraIcons.Close,
                        contentDescription = "Hide translation",
                        tint = metaColor,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(
                text = res.translatedText,
                style = MaterialTheme.typography.bodyMedium,
                color = textColor,
            )
        }
    }
}

@Composable
fun WaveformBars(
    bars: List<Int>,
    progress: Float,
    activeColor: Color,
    inactiveColor: Color,
    onSeekFraction: ((Float) -> Unit)? = null,
    modifier: Modifier = Modifier,
    thumbColor: Color? = null,
    onLongPress: (() -> Unit)? = null,
) {
    val sampled = remember(bars) {
        if (bars.isEmpty()) List(36) { 30 }
        else if (bars.size > 40) {
            val step = bars.size / 40f
            List(40) { i -> bars[(i * step).toInt().coerceIn(bars.indices)] }
        } else bars
    }

    val latestSeek by rememberUpdatedState(onSeekFraction)
    val latestLongPress by rememberUpdatedState(onLongPress)
    val hasSeek = onSeekFraction != null

    Canvas(
        modifier = modifier.then(
            if (hasSeek) {
                Modifier.pointerInput(sampled) {
                    detectTapGestures(onLongPress = { latestLongPress?.invoke() }) { offset ->
                        if (size.width > 0) {
                            latestSeek?.invoke((offset.x / size.width.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            } else Modifier,
        ),
    ) {
        val count = sampled.size.coerceAtLeast(1)
        val slotW = size.width / count
        val barW = (slotW * 0.5f).coerceIn(2.dp.toPx(), 3.dp.toPx())
        sampled.forEachIndexed { index, raw ->
            val norm = (raw.coerceIn(10, 100) / 100f)
            val barH = (size.height * norm).coerceAtLeast(4.dp.toPx())
            val x = index * slotW + (slotW - barW) / 2f
            val y = (size.height - barH) / 2f
            val isPlayed = (index.toFloat() / count.toFloat()) <= progress
            drawRoundRect(
                color = if (isPlayed) activeColor else inactiveColor,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
        if (thumbColor != null) {
            val r = 6.dp.toPx()
            if (size.width >= r * 2f) {
                drawCircle(thumbColor, r, Offset((progress * size.width).coerceIn(r, size.width - r), size.height / 2f))
            }
        }
    }
}
