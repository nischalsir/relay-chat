package com.talkora.ui.conversation

import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.luminance
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.expandVertically
import androidx.compose.animation.AnimatedVisibility
import com.talkora.ui.theme.TalkoraMotion
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.ReplyPreview
import com.talkora.core.contracts.TransferState
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DeliveryTicks
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.components.formatDurationSeconds
import com.talkora.ui.components.formatFileSize
import com.talkora.ui.components.formatMessageClock
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.LocalChatTheme
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.chatBubble
import com.talkora.ui.theme.onBackdrop
import com.talkora.ui.theme.popOn

/**
 * Renders a message row matching the exact bubble silhouette of the right mockup screen:
 * soft #F4F5F7 incoming bubbles, electric #0084FF outgoing bubbles, bottom-aligned 26dp sender avatar
 * on the last consecutive message of a group, in-bubble bottom-right timestamp + delivery ticks.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MessageItemRow(
    message: Message,
    myUserId: UserId?,
    /** The once-only voice message now playing, which keeps its player until it ends. */
    onceVoiceId: com.talkora.core.contracts.MessageId? = null,
    senderName: String,
    senderPhoto: MediaRef?,
    showAvatar: Boolean,
    /** In a group, over the first of someone's messages: who wrote it. */
    groupSender: String? = null,
    /** Touched: shows when it was sent. */
    showDetails: Boolean,
    /** My newest message: shows how far it has got. */
    showStatus: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    playbackState: PlaybackState,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
    onMediaClick: () -> Unit,
    onVoiceToggle: (MediaRef) -> Unit,
    onVoiceSeek: (Long) -> Unit,
    onSpeedCycle: () -> Unit,
    onReactionClick: (String) -> Unit,
    onPollVote: (String) -> Unit = {},
    onRetryClick: () -> Unit,
    onCancelSendClick: () -> Unit,
    onCallBackClick: (Boolean) -> Unit,
    /** Set in the Relay chat: what its messages' buttons and quick replies do. */
    relay: com.talkora.ui.relay.RelayChatHooks? = null,
    /** The newest message in the chat. */
    latest: Boolean = false,
    /** Optional 1-tap translation & voice-note transcription state for this message. */
    smart: MessageSmartState? = null,
) {
    val colors = TalkoraTheme.colors

    val official = message.content as? MessageContent.Official
    if (official != null) {
        com.talkora.ui.relay.OfficialBubble(
            message = message, official = official.message, info = relay?.info, latest = latest && relay != null,
            selected = selected, onClick = onClick, onLongClick = onLongClick, onAction = { relay?.onAction?.invoke(it) },
            onReactionClick = onReactionClick, loadingVideo = relay?.loadingVideo,
        ) { words -> Text(linkified(words, colors.accent), style = MaterialTheme.typography.bodyLarge, color = colors.bubbleIncomingText) }
        return
    }

    if (message.content is MessageContent.System) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = CircleShape,
                color = colors.surfaceSubtle,
            ) {
                Text(
                    text = (message.content as MessageContent.System).text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
        return
    }

    val isMe = message.fromMe
    val bubbleBg = if (isMe) colors.bubbleOutgoing else colors.bubbleIncoming
    val textColor = if (isMe) colors.bubbleOutgoingText else colors.bubbleIncomingText
    val metaColor = if (isMe) colors.bubbleOutgoingMeta else colors.bubbleIncomingTime
    val darkBubble = isMe && colors.bubbleOutgoingText.luminance() > 0.5f
    val deleted = message.content is MessageContent.Deleted
    // A picture fills its bubble, with only a thin edge of colour.
    val media = when (val c = message.content) {
        is MessageContent.Image -> c.media
        is MessageContent.Video -> c.media
        else -> null
    }
    val storyReplyImage = remember(message.content) {
        (message.content as? MessageContent.Image)?.let { img ->
            StoryReplyCodec.parse(img.caption)?.let { img to it }
        }
    }
    val storyReplyText = remember(message.content) {
        (message.content as? MessageContent.Text)?.let { StoryReplyCodec.parse(it.text) }
    }
    val gifKind = (message.content as? MessageContent.Gif)?.gif?.kind
    val sticker = media?.sticker == true || gifKind == com.talkora.core.contracts.GifKind.STICKER
    val picture = (media != null && !media.once && !sticker && storyReplyImage == null) || (gifKind != null && !sticker)
    val bubbleShape = RoundedCornerShape(
        topStart = 14.dp,
        topEnd = 14.dp,
        bottomStart = if (!isMe && showAvatar) 4.dp else 14.dp,
        bottomEnd = if (isMe && showAvatar) 4.dp else 14.dp,
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.accentSoft else Color.Transparent)
            // No full-width ripple: touching a message only reveals its time.
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
                onLongClick = onLongClick,
                onDoubleClick = onDoubleClick,
            )
            .padding(start = if (isMe) 56.dp else 10.dp, end = if (isMe) 10.dp else 56.dp, top = if (showAvatar) 2.dp else 1.dp, bottom = if (showAvatar) 4.dp else 1.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (isMe) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom,
        ) {

            Column(
                horizontalAlignment = if (isMe) Alignment.End else Alignment.Start,
                modifier = Modifier.weight(1f, fill = false),
            ) {
                if (groupSender != null) {
                    Text(
                        groupSender, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                        color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp, bottom = 2.dp),
                    )
                }
                if (storyReplyImage != null && !deleted) {
                    StoryReplyThumbnailHeader(
                        attachment = storyReplyImage.first.media,
                        payload = storyReplyImage.second,
                        fromMe = isMe,
                        onClick = if (selectionMode) onClick else onMediaClick,
                        onLongClick = onLongClick,
                    )
                } else if (storyReplyText != null && !deleted) {
                    StoryReplyTextQuoteHeader(payload = storyReplyText, fromMe = isMe)
                }
                Surface(
                    shape = bubbleShape,
                    color = if (deleted) colors.surfaceElevated else if (isMe || sticker) Color.Transparent else bubbleBg,
                    shadowElevation = if (sticker || isMe || deleted) 0.dp else 0.5.dp,
                    modifier = Modifier
                        .widthIn(max = if (picture) 268.dp else 300.dp)
                        .then(if (isMe && !deleted && !sticker) Modifier.chatBubble(LocalChatTheme.current, bubbleShape) else Modifier),
                ) {
                    Column(
                        // Edits and unsends change size smoothly.
                        modifier = Modifier
                            .animateContentSize(TalkoraMotion.snappySpring())
                            .padding(if (sticker) PaddingValues(0.dp) else if (picture) PaddingValues(3.dp) else PaddingValues(start = 11.dp, end = 9.dp, top = 7.dp, bottom = 5.dp)),
                    ) {
                        if (message.forwarded && message.content !is MessageContent.Deleted) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(if (picture) PaddingValues(start = 9.dp, top = 5.dp, bottom = 4.dp) else PaddingValues(bottom = 4.dp)),
                            ) {
                                Icon(
                                    imageVector = TalkoraIcons.Forward,
                                    contentDescription = null,
                                    tint = metaColor,
                                    modifier = Modifier.size(12.dp),
                                )
                                Text(
                                    text = "Forwarded",
                                    fontSize = 12.sp,
                                    fontStyle = FontStyle.Italic,
                                    color = metaColor,
                                )
                            }
                        }

                        if (message.replyTo != null && message.content !is MessageContent.Deleted) {
                            ReplyPreviewChip(reply = message.replyTo!!, onBlue = isMe)
                            Spacer(Modifier.height(6.dp))
                        }

                        when (val content = message.content) {
                            is MessageContent.Text -> {
                                val poll = remember(content.text) { RelayPoll.parse(content.text) }
                                if (poll != null) {
                                    PollBubbleCard(
                                        poll = poll,
                                        reactions = message.reactions,
                                        myUserId = myUserId,
                                        darkBubble = darkBubble,
                                        textColor = textColor,
                                        metaColor = metaColor,
                                        onVote = onPollVote,
                                    )
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                        horizontalArrangement = Arrangement.End,
                                    ) {
                                        BubbleMeta(message, metaColor, darkBubble)
                                    }
                                } else if (storyReplyText != null) {
                                    TextWithMeta(linkified(storyReplyText.replyText, if (darkBubble) textColor else colors.accent), textColor) { BubbleMeta(message, metaColor, darkBubble) }
                                } else {
                                    message.preview?.let { LinkPreviewCard(it, isMe, darkBubble, selectionMode = selectionMode, onSelectClick = onClick, onLongClick = onLongClick) }
                                    TextWithMeta(linkified(content.text, if (darkBubble) textColor else colors.accent), textColor) { BubbleMeta(message, metaColor, darkBubble) }
                                }
                            }

                            is MessageContent.Image -> if (storyReplyImage != null) {
                                TextWithMeta(linkified(storyReplyImage.second.replyText, if (darkBubble) textColor else colors.accent), textColor) { BubbleMeta(message, metaColor, darkBubble) }
                            } else if (content.media.once) {
                                OnceCard(content.media, isMe, isVideo = false, selectionMode = selectionMode, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick)
                            } else if (sticker) {
                                StickerView(content.media, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick)
                            } else {
                                MediaThumbnailCard(
                                    attachment = content.media,
                                    isVideo = false,
                                    onBlue = isMe,
                                    onClick = if (selectionMode) onClick else onMediaClick,
                                    onLongClick = onLongClick,
                                )
                                if (content.caption.isNotBlank()) {
                                    Text(
                                        text = content.caption,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = textColor,
                                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 7.dp),
                                    )
                                }
                            }

                            is MessageContent.Video -> if (content.media.once) {
                                OnceCard(content.media, isMe, isVideo = true, selectionMode = selectionMode, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick)
                            } else {
                                MediaThumbnailCard(
                                    attachment = content.media,
                                    isVideo = true,
                                    onBlue = isMe,
                                    onClick = if (selectionMode) onClick else onMediaClick,
                                    onLongClick = onLongClick,
                                )
                                if (content.caption.isNotBlank()) {
                                    Text(
                                        text = content.caption,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = textColor,
                                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 7.dp),
                                    )
                                }
                            }

                            is MessageContent.File -> {
                                FileAttachmentCard(
                                    attachment = content.media,
                                    onBlue = isMe,
                                    onClick = if (selectionMode) onClick else onMediaClick,
                                    onLongClick = onLongClick,
                                )
                            }

                            // A voice message heard once plays in its bubble like any other, then says it was opened.
                            is MessageContent.Voice -> if (content.media.once && (isMe || (content.media.opened && message.id != onceVoiceId))) {
                                OnceCard(content.media, isMe, isVideo = false, selectionMode = selectionMode, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick, label = "Voice message")
                            } else if (content.media.once) {
                                VoiceBubbleContent(
                                    messageId = message.id,
                                    attachment = content.media,
                                    waveform = content.waveform,
                                    onBlue = isMe,
                                    senderName = senderName,
                                    senderPhoto = senderPhoto,
                                    meta = { BubbleMeta(message, metaColor, darkBubble) },
                                    playbackState = playbackState,
                                    onTogglePlay = { if (content.media.transfer is TransferState.Ready || message.id == onceVoiceId) onMediaClick() },
                                    onSeek = {},
                                    onSpeedCycle = onSpeedCycle,
                                    onLongClick = onLongClick,
                                    selecting = selectionMode,
                                    onSelectClick = onClick,
                                    once = true,
                                )
                            } else {
                                VoiceBubbleContent(
                                    messageId = message.id,
                                    attachment = content.media,
                                    waveform = content.waveform,
                                    onBlue = isMe,
                                    senderName = senderName,
                                    senderPhoto = senderPhoto,
                                    meta = { BubbleMeta(message, metaColor, darkBubble) },
                                    playbackState = playbackState,
                                    onTogglePlay = {
                                        content.media.ref?.let(onVoiceToggle)
                                    },
                                    onSeek = onVoiceSeek,
                                    onSpeedCycle = onSpeedCycle,
                                    onLongClick = onLongClick,
                                    selecting = selectionMode,
                                    onSelectClick = onClick,
                                    transcript = smart?.transcript,
                                    transcribing = smart?.transcribing == true,
                                    onTranscribe = smart?.onTranscribeVoice,
                                    onDismissTranscript = { smart?.onDismissTranscript?.invoke() },
                                )
                            }

                            is MessageContent.Gif -> {
                                GifMessageView(content.gif, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick, playable = !selectionMode)
                            }

                            is MessageContent.Location -> {
                                LocationCard(content.place, isMe, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick)
                            }

                            is MessageContent.Call -> {
                                CallEventBubbleContent(
                                    call = content,
                                    onBlue = isMe,
                                    // While picking messages a tap picks it instead of calling.
                                    onCallBack = { if (selectionMode) onClick() else onCallBackClick(content.video) },
                                    onLongClick = onLongClick,
                                )
                            }

                            MessageContent.Deleted -> {
                                Text(
                                    text = if (isMe) "You unsent a message" else "Message unsent",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontStyle = FontStyle.Italic,
                                    color = colors.textSecondary,
                                )
                            }

                            is MessageContent.System, is MessageContent.Official -> Unit

                            // Encrypted and not opened yet: the sender's phone was asked to send it again.
                            MessageContent.Waiting -> {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(TalkoraIcons.Clock, contentDescription = null, tint = metaColor, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        text = "Waiting for this message. It will show when " + (if (isMe) "your other phone" else "their phone") + " is online.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontStyle = FontStyle.Italic,
                                        color = textColor.copy(alpha = 0.8f),
                                    )
                                }
                            }
                        }
                        if (smart != null && (smart.translating || smart.translation != null)) {
                            InlineTranslationBlock(
                                smart = smart,
                                onBlue = isMe,
                                textColor = textColor,
                                metaColor = metaColor,
                            )
                        }
                        if (message.content !is MessageContent.Text && !(message.content is MessageContent.Voice && (message.content as MessageContent.Voice).media.let { m ->
                        // Played in the bubble, which shows its own time.
                        !m.once || (!isMe && (!m.opened || message.id == onceVoiceId))
                    })) {
                            Box(
                                Modifier.align(Alignment.End).padding(
                                    if (picture || sticker) PaddingValues(start = 6.dp, end = 6.dp, top = 3.dp, bottom = 2.dp) else PaddingValues(top = 2.dp),
                                ).then(
                                    if (sticker) Modifier.clip(RoundedCornerShape(8.dp)).background(colors.surfaceElevated).padding(horizontal = 6.dp, vertical = 2.dp)
                                    else Modifier,
                                ),
                            ) {
                                BubbleMeta(message, if (sticker || deleted) colors.textSecondary else metaColor, darkBubble && !sticker && !deleted)
                            }
                        }

                    }
                }

                // Reactions: one small pill on the bubble's lower edge, most used first; hide poll option keys (1️⃣..6️⃣) on polls.
                val isPollMessage = (message.content as? MessageContent.Text)?.let { RelayPoll.parse(it.text) != null } == true
                val shownReactions = if (isPollMessage) {
                    message.reactions.filterKeys { it !in RelayPoll.OPTION_KEYS }
                } else {
                    message.reactions
                }
                if (shownReactions.isNotEmpty()) {
                    val total = shownReactions.values.sumOf { it.size }
                    val emojis = shownReactions.entries.sortedByDescending { it.value.size }.take(3).map { it.key }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(1.dp),
                        modifier = Modifier
                            .padding(horizontal = 10.dp)
                            .offset(y = (-7).dp)
                            .popOn(total, from = 0.3f)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            // Edged in the chat's own colour, so it looks set into the bubble.
                            .border(2.dp, colors.background, CircleShape)
                            .clickable { onReactionClick(emojis.first()) }
                            .semantics { contentDescription = "Reactions: " + emojis.joinToString(" ") + if (total > 1) ", $total" else "" }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        emojis.forEach { Text(text = it, fontSize = 17.sp) }
                        if (total > 1) {
                            Text(
                                text = total.toString(),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(start = 3.dp),
                            )
                        }
                    }
                }

                // Failed send retry / cancel strip
                if (isMe && message.status == MessageStatus.FAILED) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(top = 4.dp),
                    ) {
                        Text(
                            text = "Failed to send",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.destructive,
                        )
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.accent,
                            modifier = Modifier.clickable(onClick = onRetryClick),
                        )
                        Text(
                            text = "Cancel",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier.clickable(onClick = onCancelSendClick),
                        )
                    }
                }
            }

        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StickerView(attachment: Attachment, onClick: () -> Unit, onLongClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        AsyncImage(
            model = attachment.localPreview ?: attachment.ref,
            contentDescription = "Sticker",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(148.dp)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = onClick, onLongClick = onLongClick,
                ),
        )
        if (attachment.transfer is TransferState.InProgress) {
            CircularProgressIndicator(color = TalkoraTheme.colors.accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
        }
    }
}

/** Says only that there is something to open. */
@Composable
private fun OnceCard(
    attachment: Attachment,
    mine: Boolean,
    isVideo: Boolean,
    selectionMode: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    label: String? = null,
) {
    val colors = TalkoraTheme.colors
    val color = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    val canTap = selectionMode || (!mine && !attachment.opened && attachment.transfer is TransferState.Ready)
    Row(
        modifier = Modifier.combinedClickable(
            onClick = { if (canTap) onClick() },
            onLongClick = onLongClick,
        ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (attachment.transfer is TransferState.InProgress) {
            CircularProgressIndicator(color = color, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
        } else {
            Icon(TalkoraIcons.Once, contentDescription = "View once", tint = color.copy(alpha = if (attachment.opened) 0.6f else 1f), modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = if (attachment.opened) "Opened" else label ?: if (isVideo) "Video" else "Photo",
            style = MaterialTheme.typography.bodyLarge,
            fontStyle = if (attachment.opened) FontStyle.Italic else FontStyle.Normal,
            fontWeight = if (attachment.opened || mine) FontWeight.Normal else FontWeight.SemiBold,
            color = color.copy(alpha = if (attachment.opened) 0.75f else 1f),
        )
    }
}

@Composable
private fun ReplyPreviewChip(reply: ReplyPreview, onBlue: Boolean) {
    val colors = TalkoraTheme.colors
    val bg = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.16f) else colors.background.copy(alpha = 0.7f)
    val barColor = if (onBlue) colors.bubbleOutgoingText else colors.accent
    val nameColor = if (onBlue) colors.bubbleOutgoingText else colors.accent
    val bodyColor = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.86f) else colors.textSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .clip(CircleShape)
                .background(barColor),
        )
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = reply.senderName.ifBlank { "Message" },
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = nameColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = reply.text.ifBlank { reply.kind.name.lowercase().replaceFirstChar { it.uppercase() } },
                style = MaterialTheme.typography.bodySmall,
                color = bodyColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MediaThumbnailCard(
    attachment: Attachment,
    isVideo: Boolean,
    onBlue: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val ratio = if (attachment.width != null && attachment.height != null && attachment.height!! > 0) {
        (attachment.width!!.toFloat() / attachment.height!!.toFloat()).coerceIn(0.75f, 1.6f)
    } else {
        4f / 3f
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(ratio)
            .clip(RoundedCornerShape(15.dp))
            .background(if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.15f) else colors.surfaceBorder)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        // Placeholder layer shown when MediaRef has no Coil fetcher yet
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(12.dp),
        ) {
            Icon(
                imageVector = if (isVideo) TalkoraIcons.PlayBox else TalkoraIcons.Image,
                contentDescription = null,
                tint = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.85f) else colors.textSecondary,
                modifier = Modifier.size(32.dp),
            )
            Text(
                text = attachment.fileName.ifBlank { if (isVideo) "Video" else "Photo" },
                style = MaterialTheme.typography.labelSmall,
                color = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.85f) else colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        // A photo is shown in full once it is on this phone; until then, and for a video, its small preview.
        val full = showsFullPicture(attachment.transfer)
        val model: Any? = attachment.localPreview ?: if (!isVideo && full) attachment.ref ?: attachment.thumbnail else attachment.thumbnail
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = attachment.fileName,
                contentScale = ContentScale.Crop,
                // The small preview is softened, as a hint of what comes on tap.
                modifier = Modifier.fillMaxSize().then(if (!full && attachment.localPreview == null && !isVideo) Modifier.blur(6.dp) else Modifier),
            )
        }

        if (isVideo && attachment.transfer == TransferState.Ready) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.52f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TalkoraIcons.Play,
                    contentDescription = "Play video",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Row(
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (attachment.hd) {
                Text(
                    text = "HD",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF14171C),
                    modifier = Modifier.clip(RoundedCornerShape(5.dp)).background(Color.White).padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            attachment.durationMs?.takeIf { isVideo }?.let { dur ->
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.55f)) {
                    Text(
                        text = formatDurationMs(dur),
                        fontSize = 12.sp,
                        color = Color.White,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                    )
                }
            }
        }

        when (val transfer = attachment.transfer) {
            // Sending or downloading: a ring that fills, with how far it has got.
            is TransferState.InProgress -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.30f)),
                    contentAlignment = Alignment.Center,
                ) {
                    TransferRing(transfer.fraction)
                }
            }
            // Not on this phone yet: tap to download, WhatsApp-style.
            TransferState.NotDownloaded -> DownloadButton(attachment.sizeBytes)
            is TransferState.Failed -> {
                if (attachment.ref != null) DownloadButton(attachment.sizeBytes)
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(26.dp)
                        .clip(CircleShape)
                        .background(colors.destructive),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TalkoraIcons.AlertCircle, "Failed", tint = Color.White, modifier = Modifier.size(16.dp))
                }
            }
            TransferState.Expired -> {
                Text(
                    text = "Expired",
                    fontSize = 12.sp,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.55f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
            else -> Unit
        }
    }
}

/** A round ring that fills as a file goes or comes, with the percentage inside; it spins until bytes move. */
@Composable
private fun TransferRing(fraction: Float) {
    Box(
        modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
        contentAlignment = Alignment.Center,
    ) {
        if (fraction > 0f) {
            CircularProgressIndicator(
                progress = { fraction.coerceIn(0f, 1f) },
                color = Color.White,
                trackColor = Color.White.copy(alpha = 0.25f),
                strokeWidth = 3.dp,
                modifier = Modifier.size(48.dp),
            )
            Text(
                text = "${(fraction.coerceIn(0f, 1f) * 100).toInt()}%",
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
            )
        } else {
            CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(48.dp))
        }
    }
}

/** The round download button over a picture not yet on this phone, with its size. */
@Composable
private fun DownloadButton(sizeBytes: Long) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(TalkoraIcons.Download, contentDescription = "Download", tint = Color.White, modifier = Modifier.size(26.dp))
        }
        if (sizeBytes > 0) {
            Text(
                text = formatFileSize(sizeBytes),
                fontSize = 12.sp,
                color = Color.White,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(Color.Black.copy(alpha = 0.55f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun FileAttachmentCard(
    attachment: Attachment,
    onBlue: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val containerBg = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.16f) else colors.background
    val titleColor = if (onBlue) colors.bubbleOutgoingText else colors.textPrimary
    val subColor = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.8f) else colors.textSecondary

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(containerBg)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.2f) else colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            val extension = attachment.fileName.substringAfterLast('.', "").uppercase()
            if (extension.length in 2..4) {
                Text(
                    text = extension,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (onBlue) colors.bubbleOutgoingText else colors.accent,
                    maxLines = 1,
                )
            } else {
                Icon(
                    imageVector = TalkoraIcons.Folder,
                    contentDescription = null,
                    tint = if (onBlue) colors.bubbleOutgoingText else colors.accent,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = attachment.fileName.ifBlank { "Document" },
                style = MaterialTheme.typography.titleSmall,
                color = titleColor,
                maxLines = 3,
                // The ending says what kind of document it is.
                overflow = TextOverflow.MiddleEllipsis,
            )
            Text(
                text = buildString {
                    append(formatFileSize(attachment.sizeBytes))
                    when (val t = attachment.transfer) {
                        is TransferState.InProgress -> append(if (t.fraction > 0f) " · ${(t.fraction * 100).toInt()}%" else if (attachment.ref == null) " · Sending" else " · Downloading")
                        is TransferState.Failed -> append(" · Failed")
                        TransferState.Expired -> append(" · Expired")
                        else -> Unit
                    }
                },
                style = MaterialTheme.typography.bodySmall,
                color = subColor,
                maxLines = 1,
            )
        }
        // Nothing once it is here: a tap opens it.
        when (attachment.transfer) {
            TransferState.NotDownloaded -> Icon(
                imageVector = TalkoraIcons.Download,
                contentDescription = "Download",
                tint = titleColor,
                modifier = Modifier.padding(start = 8.dp).size(18.dp),
            )
            is TransferState.InProgress -> if (attachment.transfer.let { it as TransferState.InProgress }.fraction > 0f) CircularProgressIndicator(
                progress = { (attachment.transfer as TransferState.InProgress).fraction.coerceIn(0f, 1f) },
                color = titleColor, strokeWidth = 2.dp, modifier = Modifier.padding(start = 8.dp).size(18.dp),
            ) else CircularProgressIndicator(
                color = titleColor, strokeWidth = 2.dp, modifier = Modifier.padding(start = 8.dp).size(18.dp),
            )
            else -> Unit
        }
    }
}

@Composable
private fun VoiceBubbleContent(
    messageId: com.talkora.core.contracts.MessageId,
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
    var shown by remember(messageId) { androidx.compose.runtime.mutableFloatStateOf(progress) }
    LaunchedEffect(messageId, isThisPlaying, posMs, totalMs, playbackState.speed) {
        if (!isThisPlaying) {
            shown = progress
            return@LaunchedEffect
        }
        // A jump (a seek, or a restart) is followed at once; small differences are smoothed over.
        if (kotlin.math.abs(progress - shown) * totalMs > 700) shown = progress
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

    Column(Modifier.width(270.dp).padding(top = 2.dp)) {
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
                        if (transcript != null) onDismissTranscript()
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
private fun InlineTranslationBlock(
    smart: MessageSmartState,
    onBlue: Boolean,
    textColor: Color,
    metaColor: Color,
) {
    val colors = TalkoraTheme.colors
    var langMenu by remember { androidx.compose.runtime.mutableStateOf(false) }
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
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { langMenu = true }
                            .padding(vertical = 1.dp),
                    )
                    androidx.compose.material3.DropdownMenu(
                        expanded = langMenu,
                        onDismissRequest = { langMenu = false },
                        containerColor = colors.surfaceElevated,
                    ) {
                        MessageTranslator.languages.forEach { lang ->
                            androidx.compose.material3.DropdownMenuItem(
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
                Icon(
                    imageVector = TalkoraIcons.Close,
                    contentDescription = "Hide translation",
                    tint = metaColor,
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .clickable(onClick = smart.onDismissTranslation),
                )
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
    val sampled = if (bars.isEmpty()) List(36) { 30 }
    else if (bars.size > 40) {
        val step = bars.size / 40f
        List(40) { i -> bars[(i * step).toInt().coerceIn(bars.indices)] }
    } else bars

    val latestSeek by androidx.compose.runtime.rememberUpdatedState(onSeekFraction)
    val latestLongPress by androidx.compose.runtime.rememberUpdatedState(onLongPress)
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

@Composable
private fun CallEventBubbleContent(
    call: MessageContent.Call,
    onBlue: Boolean,
    onCallBack: () -> Unit,
    onLongClick: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    // A call I made is mine; one that came to me is theirs.
    val outgoing = onBlue
    val missed = !outgoing && (call.outcome == CallOutcome.MISSED || call.outcome == CallOutcome.DECLINED)
    val kind = if (call.video) "video call" else "voice call"
    val title = when {
        missed -> "Missed $kind"
        else -> kind.replaceFirstChar { it.uppercase() }
    }
    val subtitle = when {
        call.outcome == CallOutcome.COMPLETED && call.durationSeconds > 0 -> spokenLength(call.durationSeconds)
        missed -> "Tap to call back"
        outgoing && call.outcome == CallOutcome.MISSED -> "No answer"
        call.outcome == CallOutcome.DECLINED -> "Declined"
        call.outcome == CallOutcome.CANCELLED -> "Cancelled"
        call.outcome == CallOutcome.BUSY -> "Busy"
        call.outcome == CallOutcome.FAILED -> "Didn't connect"
        else -> "Tap to call back"
    }
    val textColor = if (onBlue) colors.bubbleOutgoingText else colors.textPrimary
    val subColor = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.78f) else colors.textSecondary
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(onClickLabel = "Call back", onClick = onCallBack, onLongClick = onLongClick)
            .padding(end = 6.dp, top = 2.dp, bottom = 2.dp),
    ) {
        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.16f) else colors.textPrimary.copy(alpha = 0.08f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = when {
                    missed -> TalkoraIcons.PhoneHangup
                    call.video -> TalkoraIcons.Video
                    outgoing -> TalkoraIcons.CallOutgoing
                    else -> TalkoraIcons.CallIncoming
                },
                contentDescription = null,
                tint = if (missed) Color(0xFFF15C6D) else textColor,
                modifier = Modifier.size(22.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(text = title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = textColor)
            Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = subColor)
        }
    }
}

/** "15 secs", "2 min 5 secs", "1 hr 3 min". */
private fun spokenLength(seconds: Int): String {
    val h = seconds / 3600
    val m = seconds % 3600 / 60
    val s = seconds % 60
    return when {
        h > 0 -> "$h hr" + if (m > 0) " $m min" else ""
        m > 0 -> "$m min" + if (s > 0) " $s secs" else ""
        else -> "$s ${if (s == 1) "sec" else "secs"}"
    }
}

@Composable
fun TypingIndicatorRow(
    peerName: String,
    peerPhoto: MediaRef?,
) {
    val colors = TalkoraTheme.colors
    val transition = rememberInfiniteTransition(label = "typing")
    val dot1 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "d1",
    )
    val dot2 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450, delayMillis = 150), RepeatMode.Reverse),
        label = "d2",
    )
    val dot3 by transition.animateFloat(
        initialValue = 0.3f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450, delayMillis = 300), RepeatMode.Reverse),
        label = "d3",
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        TalkoraAvatar(name = peerName, photo = peerPhoto, size = 26.dp)
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = colors.bubbleIncoming,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            ) {
                listOf(dot1, dot2, dot3).forEach { alpha ->
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .graphicsLayer { translationY = (0.65f - alpha) * 9.dp.toPx() }
                            .clip(CircleShape)
                            .background(colors.textSecondary.copy(alpha = alpha)),
                    )
                }
            }
        }
    }
}

private fun messageDetails(message: Message, withTime: Boolean): String = buildList {
    if (withTime) {
        add(message.sentAt.formatMessageClock())
        if (message.edited) add("Edited")
        if (message.starred) add("\u2605 Starred")
    }
    if (message.fromMe && message.content !is MessageContent.Deleted) {
        when (message.status) {
            MessageStatus.SENDING -> add("Sending")
            MessageStatus.SENT -> add("Sent")
            MessageStatus.DELIVERED -> add("Delivered")
            MessageStatus.READ -> add("Seen")
            MessageStatus.FAILED, null -> Unit
        }
    }
}.joinToString(" · ")

/** Time, and how far it has got: inside the bubble, at its end. */
@Composable
private fun BubbleMeta(message: Message, color: Color, darkBubble: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (message.starred) Text("\u2605", fontSize = 10.sp, color = color)
        if (message.edited) Text("Edited", fontSize = 11.sp, color = color)
        Text(message.sentAt.formatMessageClock(), fontSize = 11.sp, color = color)
        if (message.fromMe && message.content !is MessageContent.Deleted && message.content !is MessageContent.Call) {
            DeliveryTicks(status = message.status, onBlueBubble = darkBubble, modifier = Modifier.size(15.dp))
        }
    }
}

/** The time sits at the end of the last line when it fits there, and below it when not. */
@Composable
private fun TextWithMeta(text: androidx.compose.ui.text.AnnotatedString, color: Color, meta: @Composable () -> Unit) {
    val last = remember { arrayOfNulls<androidx.compose.ui.text.TextLayoutResult>(1) }
    androidx.compose.ui.layout.Layout(
        content = {
            Text(text = text, style = MaterialTheme.typography.bodyLarge, color = color, onTextLayout = { last[0] = it })
            meta()
        },
    ) { measurables, constraints ->
        val words = measurables[0].measure(constraints.copy(minWidth = 0))
        val stamp = measurables[1].measure(androidx.compose.ui.unit.Constraints())
        val gap = 8.dp.roundToPx()
        val layout = last[0]
        val lastLine = layout?.let { (it.getLineRight(it.lineCount - 1) - it.getLineLeft(it.lineCount - 1)).toInt() } ?: words.width
        val inline = lastLine + gap + stamp.width <= constraints.maxWidth
        val width = (if (inline) maxOf(words.width, lastLine + gap + stamp.width) else maxOf(words.width, stamp.width))
            .coerceIn(constraints.minWidth, constraints.maxWidth)
        val height = if (inline) maxOf(words.height, stamp.height) + 2.dp.roundToPx() else words.height + stamp.height
        layout(width, height) {
            words.place(0, 0)
            stamp.place(width - stamp.width, height - stamp.height)
        }
    }
}

private val webAddress = Regex("""https?://[^\s<>"]+[^\s<>".,;:!?)\]'"]""")
private val mentionToken = Regex("""(?<=^|\s)@[a-zA-Z0-9_]{3,20}\b""")

/** Addresses in a message can be tapped, and @mentions stand out. */
@Composable
internal fun linkified(text: String, color: Color): androidx.compose.ui.text.AnnotatedString = remember(text, color) {
    androidx.compose.ui.text.buildAnnotatedString {
        append(text)
        mentionToken.findAll(text).forEach { found ->
            addStyle(
                androidx.compose.ui.text.SpanStyle(color = color, fontWeight = FontWeight.SemiBold),
                found.range.first, found.range.last + 1,
            )
        }
        webAddress.findAll(text).forEach { found ->
            addLink(
                androidx.compose.ui.text.LinkAnnotation.Url(
                    found.value,
                    androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(color = color, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)),
                ),
                found.range.first, found.range.last + 1,
            )
        }
    }
}

@Composable
private fun LinkPreviewCard(
    preview: com.talkora.core.contracts.LinkPreview,
    mine: Boolean,
    darkBubble: Boolean,
    selectionMode: Boolean,
    onSelectClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    val ink = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    Column(
        Modifier
            .padding(bottom = 6.dp)
            .widthIn(max = 270.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ink.copy(alpha = if (darkBubble) 0.14f else 0.06f))
            .combinedClickable(
                onClick = { if (selectionMode) onSelectClick() else runCatching { uri.openUri(preview.url) } },
                onLongClick = onLongClick,
            ),
    ) {
        val image = preview.localImage ?: preview.image
        if (image != null) {
            AsyncImage(
                model = image, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().height(140.dp),
            )
        }
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            preview.title?.let { Text(it, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            preview.description?.let { Text(it, fontSize = 13.sp, color = ink.copy(alpha = 0.75f), maxLines = 2, overflow = TextOverflow.Ellipsis) }
            preview.site?.let { Text(it, fontSize = 12.sp, color = ink.copy(alpha = 0.6f), maxLines = 1) }
        }
    }
}

@Composable
private fun LocationCard(place: com.talkora.core.contracts.Place, mine: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val ink = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    Column(Modifier.width(240.dp).clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp))
                .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFFDDEFD9), Color(0xFFCFE3F3)))),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                val line = Color.White.copy(alpha = 0.7f)
                val step = 28.dp.toPx()
                var x = -step / 2
                while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x + size.height * 0.4f, size.height), 3.dp.toPx()); x += step * 2 }
                var y = step
                while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y - 10.dp.toPx()), 2.dp.toPx()); y += step * 1.5f }
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xFFE5484D)), contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.MapPin, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
            Text(place.address ?: "Shared location", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                "%.5f, %.5f".format(java.util.Locale.US, place.latitude, place.longitude) + (place.accuracyMeters?.let { " \u00B7 \u00B1$it m" } ?: ""),
                fontSize = 12.sp, color = ink.copy(alpha = 0.65f),
            )
            Text("Open in Maps", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (mine && ink.luminance() > 0.5f) ink else colors.accent, modifier = Modifier.padding(top = 2.dp))
        }
    }
}
