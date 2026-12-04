package com.talkora.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.VoiceRecording
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.pressScale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TextComposerRow(
    draftText: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    panel: ComposerPanel,
    canAttach: Boolean,
    onPanel: (ComposerPanel) -> Unit,
    onCamera: () -> Unit,
    onMic: (() -> Unit)? = null,
    onSchedule: (() -> Unit)? = null,
    onSendWithEffect: ((MessageEffect) -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    var sendOptions by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun toggle(wanted: ComposerPanel) {
        if (panel == wanted) {
            onPanel(ComposerPanel.NONE)
            focus.requestFocus()
        } else {
            // The panel takes the keyboard's place.
            focusManager.clearFocus()
            keyboard?.hide()
            onPanel(wanted)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier.weight(1f),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (canAttach) ComposerIcon(
                    TalkoraIcons.Sticker, "Stickers", panel == ComposerPanel.STICKERS, Modifier.padding(start = 4.dp),
                ) { toggle(ComposerPanel.STICKERS) } else Spacer(Modifier.width(18.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 15.dp, horizontal = 2.dp),
                ) {
                    if (draftText.isEmpty()) {
                        Text(
                            text = "Message",
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textMuted,
                        )
                    }
                    BasicTextField(
                        value = draftText,
                        onValueChange = { onDraftChange(it.take(4000)) },
                        maxLines = 5,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { if (it.isFocused) onPanel(ComposerPanel.NONE) },
                    )
                }
                if (canAttach) {
                    ComposerIcon(TalkoraIcons.Paperclip, "Attach", panel == ComposerPanel.ATTACH) { toggle(ComposerPanel.ATTACH) }
                    AnimatedVisibility(
                        draftText.isEmpty(),
                        enter = expandHorizontally(Bounce.soft()) + fadeIn(), exit = shrinkHorizontally() + fadeOut(tween(90)),
                    ) {
                        ComposerIcon(TalkoraIcons.Camera, "Camera", false, Modifier.padding(end = 4.dp), onCamera)
                    }
                }
            }
        }

        val sendInteraction = remember { MutableInteractionSource() }
        val mic = draftText.isBlank() && onMic != null
        val ready by animateFloatAsState(if (draftText.isNotBlank() || mic) 1f else 0.94f, tween(140), label = "sendReady")
        val sendColor by animateColorAsState(
            targetValue = if (draftText.isNotBlank() || mic) colors.accent else colors.accent.copy(alpha = 0.45f),
            animationSpec = tween(160),
            label = "sendColor",
        )
        Surface(
            shape = CircleShape,
            color = sendColor,
            modifier = Modifier
                .pressScale(sendInteraction, pressedScale = 0.86f)
                .graphicsLayer { scaleX = ready; scaleY = ready }
                .size(52.dp)
                .clip(CircleShape)
                .combinedClickable(
                    interactionSource = sendInteraction,
                    indication = null,
                    enabled = draftText.isNotBlank() || mic,
                    onLongClick = when {
                        mic -> null
                        onSendWithEffect != null -> ({ sendOptions = true })
                        else -> onSchedule
                    },
                    onLongClickLabel = if (onSendWithEffect != null) "More send options" else "Schedule",
                ) {
                    if (mic) {
                        onMic()
                        return@combinedClickable
                    }
                    onSend()
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (mic) TalkoraIcons.Mic else TalkoraIcons.Send,
                    contentDescription = if (mic) "Record voice message" else "Send message",
                    tint = colors.onAccent,
                    modifier = Modifier.size(20.dp),
                )
                androidx.compose.material3.DropdownMenu(expanded = sendOptions, onDismissRequest = { sendOptions = false }) {
                    if (onSendWithEffect != null) {
                        MessageEffect.entries.forEach { effect ->
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("${effect.emoji}  Send with ${effect.label.lowercase()}") },
                                onClick = { sendOptions = false; onSendWithEffect(effect) },
                            )
                        }
                    }
                    if (onSchedule != null) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("⏰  Schedule message") },
                            onClick = { sendOptions = false; onSchedule() },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ComposerIcon(
    icon: ImageVector, label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(width = 44.dp, height = 52.dp)
            .pressScale(interaction, 0.82f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = label, tint = if (active) colors.accent else colors.textSecondary,
            modifier = Modifier.size(24.dp).popOn(active, from = 0.7f, onFirst = false),
        )
    }
}

/**
 * While recording, as WhatsApp lays it out: the time and the moving bars with view once on top; delete, a wide
 * pause (or resume) button and send below.
 */
@Composable
internal fun VoiceRecorderPanel(
    state: RecorderState.Recording,
    once: Boolean,
    onOnce: () -> Unit,
    onCancel: () -> Unit,
    onPauseResume: () -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = colors.surfaceElevated,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDurationMs(state.elapsedMs),
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (state.paused) colors.textSecondary else colors.textPrimary,
                )
                Spacer(Modifier.weight(0.25f))
                LiveVoiceBars(
                    state.levels, if (state.paused) colors.textSecondary else colors.textPrimary.copy(alpha = 0.7f),
                    colors.textSecondary.copy(alpha = 0.45f), Modifier.weight(0.75f).height(40.dp),
                )
                Spacer(Modifier.width(12.dp))
                Surface(
                    onClick = onOnce,
                    shape = CircleShape,
                    color = if (once) colors.accent else Color.Transparent,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            TalkoraIcons.Once, contentDescription = if (once) "Play once: on" else "Play once: off",
                            tint = if (once) colors.onAccent else colors.textPrimary, modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(onClick = onCancel, shape = CircleShape, color = colors.destructiveSoft, modifier = Modifier.size(58.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Trash, contentDescription = "Delete recording", tint = colors.destructive, modifier = Modifier.size(26.dp))
                    }
                }
                Surface(
                    onClick = onPauseResume,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.weight(1f).height(58.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (state.paused) TalkoraIcons.Mic else TalkoraIcons.Pause, contentDescription = null,
                            tint = if (state.paused) colors.destructive else colors.textPrimary, modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (state.paused) "Resume" else "Pause", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                        )
                    }
                }
                Surface(onClick = onSend, shape = CircleShape, color = colors.accent, modifier = Modifier.size(58.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Send, contentDescription = "Send voice message", tint = colors.onAccent, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

/** The newest loudness on the right; dots where nothing has been said yet. */
@Composable
private fun LiveVoiceBars(levels: List<Float>, color: Color, empty: Color, modifier: Modifier) {
    Canvas(modifier) {
        val slot = 5.dp.toPx()
        val barW = 2.5.dp.toPx()
        val count = (size.width / slot).toInt().coerceAtLeast(1)
        val shown = levels.takeLast(count)
        val start = count - shown.size
        for (i in 0 until count) {
            val x = i * slot + (slot - barW) / 2f
            val level = if (i >= start) shown[i - start] else null
            if (level == null) {
                drawCircle(empty, barW / 2f, Offset(x + barW / 2f, size.height / 2f))
            } else {
                val h = (size.height * level).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color, Offset(x, (size.height - h) / 2f), Size(barW, h),
                    CornerRadius(barW / 2f, barW / 2f),
                )
            }
        }
    }
}

@Composable
internal fun RecordedVoicePreviewBar(
    recording: VoiceRecording,
    playbackState: PlaybackState,
    onDiscard: () -> Unit,
    onTogglePreview: () -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val playing = playbackState.messageId == null && playbackState.playing
    val progress = if (playbackState.messageId == null && playbackState.durationMs > 0) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Trash,
            contentDescription = "Discard voice note",
            containerColor = colors.destructiveSoft,
            iconTint = colors.destructive,
            onClick = onDiscard,
            size = 46.dp,
        )
        Surface(
            shape = CircleShape,
            color = colors.surfaceSubtle,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 10.dp),
            ) {
                SoftCircleIconButton(
                    icon = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                    contentDescription = if (playing) "Pause preview" else "Play preview",
                    containerColor = colors.accent,
                    iconTint = colors.onAccent,
                    onClick = onTogglePreview,
                    size = 40.dp,
                    iconSize = 18.dp,
                )
                WaveformBars(
                    bars = recording.waveform,
                    progress = progress,
                    activeColor = colors.accent,
                    inactiveColor = colors.dashedBorder,
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp),
                )
                Text(
                    text = formatDurationMs(recording.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Surface(
            onClick = onSend,
            shape = CircleShape,
            color = colors.accent,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TalkoraIcons.Send,
                    contentDescription = "Send voice message",
                    tint = colors.onAccent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
