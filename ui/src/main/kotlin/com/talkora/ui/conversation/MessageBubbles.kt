package com.talkora.ui.conversation

import androidx.compose.ui.draw.shadow
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.GifKind
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.TransferState
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DeliveryTicks
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatMessageClock
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.OfficialBubble
import com.talkora.ui.relay.RelayChatHooks
import com.talkora.ui.theme.LocalChatTheme
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.chatBubble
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
    /** My message is the newest in the chat and they've seen it: a small "Seen" under it, gone once they reply. */
    showSeen: Boolean = false,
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
    /** Optional 1-tap translation state for this message. */
    smart: MessageSmartState? = null,
    /** The chat is a group: gifts say who they were for, and are checked the group way. */
    inGroup: Boolean = false,
    /** Photos and videos sent together, oldest first: drawn as one album in this message's bubble. */
    album: List<Message>? = null,
    /** A picture in the album was tapped. */
    onAlbumItemClick: (Message) -> Unit = {},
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
    // A video message is a circle on its own, without a bubble, like a sticker.
    val roundNote = media?.round == true && !media.once
    val sticker = media?.sticker == true || gifKind == com.talkora.core.contracts.GifKind.STICKER || roundNote
    val picture = (media != null && !media.once && !sticker && storyReplyImage == null) || (gifKind != null && !sticker)
    // The last bubble of a run gets a small tail at its bottom corner.
    val bubbleShape = remember(isMe, showAvatar, sticker, deleted) { BubbleShape(mine = isMe, tail = showAvatar && !sticker && !deleted) }
    val lightChat = colors.background.luminance() > 0.5f
    // Double-tap puts a heart on the message: a heart pops over it when one is added, not when it's taken off.
    val heartPop = remember { androidx.compose.animation.core.Animatable(1f) }
    var heartPops by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(heartPops) {
        if (heartPops > 0) {
            heartPop.snapTo(0f)
            heartPop.animateTo(1f, androidx.compose.animation.core.tween(760, easing = androidx.compose.animation.core.LinearEasing))
        }
    }
    val doubleTap: (() -> Unit)? = onDoubleClick?.let { like ->
        {
            val hadHeart = myUserId != null && message.reactions["❤️"]?.contains(myUserId) == true
            like()
            if (!hadHeart) heartPops++
        }
    }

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
                onDoubleClick = doubleTap,
            )
            // Bubbles of one run sit close together; a new run starts a little further down.
            .padding(start = if (isMe) 56.dp else 16.dp, end = if (isMe) 16.dp else 56.dp, top = 1.5.dp, bottom = if (showAvatar) 9.dp else 1.5.dp),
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
                val parsedPoll = remember((message.content as? MessageContent.Text)?.text) {
                    (message.content as? MessageContent.Text)?.let { RelayPoll.parse(it.text) }
                }
                val parsedGift = remember((message.content as? MessageContent.Text)?.text) {
                    (message.content as? MessageContent.Text)?.let { com.talkora.ui.wallet.RelayGiftMessage.parse(it.text) }
                }
                val parsedStarSticker = remember((message.content as? MessageContent.Text)?.text) {
                    (message.content as? MessageContent.Text)?.let { com.talkora.ui.wallet.RelayStarSticker.parse(it.text) }
                }
                val parsedProfile = remember((message.content as? MessageContent.Text)?.text) {
                    (message.content as? MessageContent.Text)?.let { RelayProfileCard.parse(MessageEffect.strip(it.text)) }
                }
                val isSpecialVisual = parsedGift != null || parsedStarSticker != null
                if (groupSender != null) {
                    Surface(
                        shape = CircleShape,
                        color = colors.surfaceElevated.copy(alpha = 0.78f),
                        modifier = Modifier.padding(start = 8.dp, bottom = 3.dp),
                    ) {
                        Text(
                            groupSender, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold,
                            color = colors.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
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
                    color = if (isSpecialVisual) Color.Transparent else if (deleted) colors.surfaceElevated else if (isMe || sticker) Color.Transparent else bubbleBg,
                    shadowElevation = if (isSpecialVisual || sticker || isMe || deleted) 0.dp else 0.5.dp,
                    // A hairline edge keeps light bubbles crisp on a light chat.
                    border = if (!isSpecialVisual && !sticker && lightChat) androidx.compose.foundation.BorderStroke(0.66.dp, Color.Black.copy(alpha = 0.06f)) else null,
                    modifier = Modifier
                        .widthIn(max = if (parsedGift != null) 256.dp else if (picture) 268.dp else 300.dp)
                        .then(if (isMe && !deleted && !sticker && !isSpecialVisual) Modifier.chatBubble(LocalChatTheme.current, bubbleShape) else Modifier),
                ) {
                    // A text reply is as wide as its words or the quote, whichever is wider, not the widest bubble.
                    val fitReply = message.replyTo != null && message.content is MessageContent.Text && message.preview == null &&
                        parsedGift == null && !isSpecialVisual
                    Column(
                        // Edits and unsends change size smoothly.
                        modifier = Modifier
                            .then(if (fitReply) Modifier.width(androidx.compose.foundation.layout.IntrinsicSize.Max) else Modifier)
                            .animateContentSize(TalkoraMotion.snappySpring())
                            .padding(if (isSpecialVisual || sticker) PaddingValues(0.dp) else if (picture) PaddingValues(3.dp) else PaddingValues(start = 11.dp, end = 9.dp, top = 7.dp, bottom = 5.dp)),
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
                                if (parsedGift != null) {
                                    com.talkora.ui.wallet.GiftMessageBubble(
                                        gift = parsedGift,
                                        fromMe = isMe,
                                        senderLabel = if (isMe) "You" else message.senderName?.ifBlank { null } ?: senderName.ifBlank { "A friend" },
                                        inGroup = inGroup,
                                    )
                                } else if (parsedStarSticker != null) {
                                    com.talkora.ui.wallet.AnimatedStarSticker(
                                        spec = parsedStarSticker,
                                        size = 140.dp,
                                    )
                                } else if (parsedProfile != null) {
                                    ProfileCardBubble(
                                        card = parsedProfile,
                                        textColor = textColor,
                                        metaColor = metaColor,
                                        accent = if (darkBubble) textColor else colors.accent,
                                    ) { BubbleMeta(message, metaColor, darkBubble) }
                                } else if (parsedPoll != null) {
                                    PollBubbleCard(
                                        poll = parsedPoll,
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
                                    val shown = MessageEffect.strip(content.text)
                                    // Just the link under its card: one line is enough, the card says the rest.
                                    val onlyLink = message.preview?.url?.trim()?.let { it == shown.trim() } == true
                                    TextWithMeta(
                                        linkified(shown, if (darkBubble) textColor else colors.accent), textColor,
                                        maxLines = if (onlyLink) 1 else Int.MAX_VALUE,
                                    ) { BubbleMeta(message, metaColor, darkBubble) }
                                }
                            }

                            is MessageContent.Image, is MessageContent.Video -> if (album != null && album.size > 1) {
                                AlbumGrid(
                                    members = album,
                                    onBlue = isMe,
                                    onItemClick = onAlbumItemClick,
                                    onLongClick = onLongClick,
                                    selectionMode = selectionMode,
                                    onSelectClick = onClick,
                                )
                                val caption = albumCaption(album)
                                if (caption.isNotBlank()) {
                                    Text(
                                        text = caption,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = textColor,
                                        modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 7.dp),
                                    )
                                }
                            } else when (content) {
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
                            } else if (content.media.round) {
                                VideoNoteBubble(content.media, selectionMode, onOpen = onMediaClick, onSelect = onClick, onLongClick = onLongClick)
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

                            else -> Unit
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
                                )
                            }

                            is MessageContent.Gif -> {
                                GifMessageView(content.gif, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick, playable = !selectionMode)
                            }

                            is MessageContent.Location -> {
                                LocationCard(
                                    content.place, isMe, onClick = if (selectionMode) onClick else onMediaClick, onLongClick = onLongClick,
                                    messageId = message.id, liveUntil = content.liveUntil,
                                )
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

                            // No phone can send it here again: it went out before this phone was signed in.
                            MessageContent.Unavailable -> {
                                Text(
                                    text = "This message was sent before you signed in on this phone and can't be shown here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontStyle = FontStyle.Italic,
                                    color = textColor.copy(alpha = 0.8f),
                                )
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
                        // A story reply already shows its time beside the words.
                        if (message.content !is MessageContent.Text && storyReplyImage == null && !(message.content is MessageContent.Voice && (message.content as MessageContent.Voice).media.let { m ->
                        // Played in the bubble, which shows its own time.
                        !m.once || (!isMe && (!m.opened || message.id == onceVoiceId))
                    })) {
                            // A photo or video with no words under it has its time on its corner, not on a strip below.
                            val caption = when (val c = message.content) {
                                is MessageContent.Image -> c.caption
                                is MessageContent.Video -> c.caption
                                else -> ""
                            }
                            val onPicture = picture && caption.isBlank() && (album == null || albumCaption(album).isBlank()) &&
                                !(smart != null && (smart.translating || smart.translation != null))
                            if (onPicture) Box(
                                Modifier
                                    .align(Alignment.End)
                                    .layout { measurable, constraints ->
                                        val stamp = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                                        val inset = 8.dp.roundToPx()
                                        // Takes no room of its own: it is drawn up over the picture's lower corner.
                                        layout(stamp.width, 0) { stamp.place(-inset, -stamp.height - inset) }
                                    }
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.Black.copy(alpha = 0.45f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            ) {
                                BubbleMeta(message, Color.White, darkBubble = false)
                            } else Box(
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
                val isPollMessage = parsedPoll != null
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
                            .offset(y = (-5).dp)
                            .popOn(total, from = 0.3f)
                            .shadow(0.66.dp, CircleShape)
                            .clip(CircleShape)
                            .background(colors.surfaceElevated)
                            .border(1.dp, colors.divider, CircleShape)
                            .clickable { onReactionClick(emojis.first()) }
                            .semantics { contentDescription = "Reactions: " + emojis.joinToString(" ") + if (total > 1) ", $total" else "" }
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    ) {
                        emojis.forEach { Text(text = it, fontSize = 16.sp) }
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

                if (isMe && showSeen && message.status == MessageStatus.READ) {
                    Text(
                        text = "Seen",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 3.dp, end = 4.dp),
                    )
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
        if (heartPop.value < 1f) {
            val t = heartPop.value
            Icon(
                imageVector = com.talkora.ui.icons.TalkoraIcons.HeartFilled,
                contentDescription = null,
                tint = Color(0xFFFF3B5C),
                modifier = Modifier
                    .align(if (isMe) Alignment.CenterEnd else Alignment.CenterStart)
                    .padding(horizontal = 36.dp)
                    .size(58.dp)
                    .graphicsLayer {
                        val grow = when {
                            t < 0.22f -> 0.4f + t / 0.22f * 0.8f
                            t < 0.38f -> 1.2f - (t - 0.22f) / 0.16f * 0.2f
                            else -> 1f
                        }
                        scaleX = grow
                        scaleY = grow
                        alpha = when {
                            t < 0.12f -> t / 0.12f
                            t > 0.68f -> (1f - t) / 0.32f
                            else -> 1f
                        }
                    },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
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

/** Time, and how far it has got: inside the bubble, at its end. */
@Composable
private fun BubbleMeta(message: Message, color: Color, darkBubble: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (message.starred) Text("\u2605", fontSize = 10.sp, color = color)
        if (message.edited) {
            val openHistory = LocalEditHistory.current
            Text(
                "Edited", fontSize = 11.sp, color = color,
                modifier = if (openHistory != null) Modifier.clickable { openHistory(message) } else Modifier,
            )
        }
        Text(message.sentAt.formatMessageClock(), fontSize = 11.sp, color = color)
        if (message.fromMe && message.content !is MessageContent.Deleted && message.content !is MessageContent.Call) {
            DeliveryTicks(status = message.status, onBlueBubble = darkBubble, modifier = Modifier.size(15.dp))
        }
    }
}

/** The time sits at the end of the last line when it fits there, and below it when not. */
@Composable
private fun TextWithMeta(text: AnnotatedString, color: Color, maxLines: Int = Int.MAX_VALUE, meta: @Composable () -> Unit) {
    val last = remember(text, maxLines) { arrayOfNulls<TextLayoutResult>(1) }
    Layout(
        content = {
            Text(
                text = text, style = MaterialTheme.typography.bodyLarge, color = color, onTextLayout = { last[0] = it },
                maxLines = maxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            meta()
        },
    ) { measurables, constraints ->
        val words = measurables[0].measure(constraints.copy(minWidth = 0))
        val stamp = measurables[1].measure(Constraints())
        val gap = 8.dp.roundToPx()
        val layout = last[0]
        val lastLine = layout?.takeIf { it.lineCount > 0 }
            ?.let { (it.getLineRight(it.lineCount - 1) - it.getLineLeft(it.lineCount - 1)).toInt() }
            ?: words.width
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
internal fun linkified(text: String, color: Color): AnnotatedString = remember(text, color) {
    buildAnnotatedString {
        append(text)
        mentionToken.findAll(text).forEach { found ->
            addStyle(
                SpanStyle(color = color, fontWeight = FontWeight.SemiBold),
                found.range.first, found.range.last + 1,
            )
        }
        webAddress.findAll(text).forEach { found ->
            addLink(
                LinkAnnotation.Url(
                    found.value,
                    TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)),
                ),
                found.range.first, found.range.last + 1,
            )
        }
    }
}

/**
 * A message bubble: the kit's 18dp corners, and with [tail] a small tail curling out of the bottom corner on the
 * sender's side. The tail reaches a few dp past the bubble, into the row's side padding.
 */
internal class BubbleShape(private val mine: Boolean, private val tail: Boolean) : androidx.compose.ui.graphics.Shape {
    override fun createOutline(
        size: androidx.compose.ui.geometry.Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density,
    ): androidx.compose.ui.graphics.Outline {
        val r = with(density) { 18.dp.toPx() }.coerceAtMost(minOf(size.width, size.height) / 2f)
        val body = androidx.compose.ui.geometry.RoundRect(
            0f, 0f, size.width, size.height, androidx.compose.ui.geometry.CornerRadius(r),
        )
        if (!tail) return androidx.compose.ui.graphics.Outline.Rounded(body)
        val reach = with(density) { 7.dp.toPx() }
        val rise = with(density) { 18.dp.toPx() }.coerceAtMost(size.height)
        val right = mine == (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr)
        val w = size.width
        val h = size.height
        val tailPath = androidx.compose.ui.graphics.Path().apply {
            if (right) {
                moveTo(w - r, h)
                lineTo(w + reach, h)
                quadraticTo(w + reach * 0.15f, h - rise * 0.2f, w, h - rise)
                lineTo(w - r, h - rise)
            } else {
                moveTo(r, h)
                lineTo(-reach, h)
                quadraticTo(-reach * 0.15f, h - rise * 0.2f, 0f, h - rise)
                lineTo(r, h - rise)
            }
            close()
        }
        val shape = androidx.compose.ui.graphics.Path().apply { addRoundRect(body) }
        return androidx.compose.ui.graphics.Outline.Generic(
            androidx.compose.ui.graphics.Path.combine(androidx.compose.ui.graphics.PathOperation.Union, shape, tailPath),
        )
    }
}
