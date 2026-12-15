package com.talkora.ui.conversation

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.LinkPreview
import com.talkora.core.contracts.Place
import com.talkora.core.contracts.ReplyPreview
import com.talkora.core.contracts.TransferState
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.components.formatFileSize
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerView(attachment: Attachment, onClick: () -> Unit, onLongClick: () -> Unit) {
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
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun OnceCard(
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
internal fun ReplyPreviewChip(reply: ReplyPreview, onBlue: Boolean) {
    val colors = TalkoraTheme.colors
    val bg = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.16f) else colors.background.copy(alpha = 0.7f)
    val barColor = if (onBlue) colors.bubbleOutgoingText else colors.accent
    val nameColor = if (onBlue) colors.bubbleOutgoingText else colors.accent
    val bodyColor = if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.86f) else colors.textSecondary

    // A quote box: a coloured bar down its whole left side, the name in that colour, the words under it.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(androidx.compose.foundation.layout.IntrinsicSize.Min)
            .clip(RoundedCornerShape(8.dp))
            .background(bg),
    ) {
        Box(
            modifier = Modifier
                .width(4.dp)
                .fillMaxHeight()
                .background(barColor),
        )
        Column(Modifier.padding(start = 9.dp, end = 9.dp, top = 7.dp, bottom = 8.dp)) {
            Text(
                text = reply.senderName.ifBlank { "Message" },
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = nameColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = StoryReplyCodec.displayBody(reply.text).ifBlank { reply.kind.name.lowercase().replaceFirstChar { it.uppercase() } },
                style = MaterialTheme.typography.bodySmall,
                color = bodyColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MediaThumbnailCard(
    attachment: Attachment,
    isVideo: Boolean,
    onBlue: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** One picture in an album grid: fills the space it is given, with smaller corners. */
    tile: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    val ratio = if (attachment.width != null && attachment.height != null && attachment.height!! > 0) {
        (attachment.width!!.toFloat() / attachment.height!!.toFloat()).coerceIn(0.75f, 1.6f)
    } else {
        4f / 3f
    }

    Box(
        modifier = Modifier
            .then(if (tile) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatio(ratio))
            .clip(RoundedCornerShape(if (tile) 6.dp else 16.dp))
            .background(if (onBlue) colors.bubbleOutgoingText.copy(alpha = 0.15f) else colors.surfaceBorder)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        // The stand-in icon and name go once the picture is in, so they don't show through a see-through photo.
        var pictureShown by remember(attachment.localPreview, attachment.ref, attachment.thumbnail) { mutableStateOf(false) }
        if (!pictureShown) Column(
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
                onSuccess = { pictureShown = true },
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
internal fun TransferRing(fraction: Float) {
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
internal fun DownloadButton(sizeBytes: Long) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FileAttachmentCard(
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
        when (val transfer = attachment.transfer) {
            TransferState.NotDownloaded -> Icon(
                imageVector = TalkoraIcons.Download,
                contentDescription = "Download",
                tint = titleColor,
                modifier = Modifier.padding(start = 8.dp).size(18.dp),
            )
            is TransferState.InProgress -> if (transfer.fraction > 0f) CircularProgressIndicator(
                progress = { transfer.fraction.coerceIn(0f, 1f) },
                color = titleColor, strokeWidth = 2.dp, modifier = Modifier.padding(start = 8.dp).size(18.dp),
            ) else CircularProgressIndicator(
                color = titleColor, strokeWidth = 2.dp, modifier = Modifier.padding(start = 8.dp).size(18.dp),
            )
            else -> Unit
        }
    }
}

private data class LinkCardPresentation(
    val label: String,
    val accent: Color,
    val isVideo: Boolean = false,
    val isPortrait: Boolean = false,
    val isWideCard: Boolean = false,
    /** A platform Relay knows (YouTube, Instagram…), named on the picture; any other site is named once, below. */
    val known: Boolean = true,
)

private fun linkCardPresentation(preview: LinkPreview, fallbackAccent: Color): LinkCardPresentation {
    val raw = preview.url.lowercase()
    val host = raw
        .substringAfter("://", raw)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .removePrefix("www.")
        .removePrefix("m.")
        .removePrefix("mobile.")
    val path = "/" + raw.substringAfter("://", raw).substringAfter('/', "").substringBefore('?')
    fun hostIs(vararg domains: String) = domains.any { d -> host == d || host.endsWith(".$d") }

    return when {
        hostIs("youtube.com", "youtu.be") -> {
            val shorts = "/shorts/" in path
            LinkCardPresentation(
                label = if (shorts) "YouTube Shorts" else "YouTube",
                accent = Color(0xFFFF0000),
                isVideo = true,
                isPortrait = shorts,
            )
        }
        hostIs("instagram.com", "instagr.am") -> {
            val reel = "/reel/" in path || "/reels/" in path
            LinkCardPresentation(
                label = if (reel) "Instagram Reel" else "Instagram",
                accent = Color(0xFFE1306C),
                isVideo = reel,
                isPortrait = reel,
            )
        }
        hostIs("facebook.com", "fb.watch", "fb.com") -> {
            val reel = "/reel/" in path || "/share/r/" in path || host == "fb.watch"
            val video = reel || "/watch" in path || "/videos/" in path || "/share/v/" in path
            LinkCardPresentation(
                label = if (reel) "Facebook Reel" else "Facebook",
                accent = Color(0xFF1877F2),
                isVideo = video,
                isPortrait = reel,
            )
        }
        hostIs("github.com") -> LinkCardPresentation(
            label = "GitHub",
            accent = Color(0xFF6E7681),
            isWideCard = true,
        )
        hostIs("tiktok.com") -> LinkCardPresentation(
            label = "TikTok",
            accent = Color(0xFFFF0050),
            isVideo = true,
            isPortrait = true,
        )
        hostIs("x.com", "twitter.com") -> LinkCardPresentation(
            label = "X",
            accent = fallbackAccent,
        )
        hostIs("reddit.com", "redd.it") -> LinkCardPresentation(
            label = "Reddit",
            accent = Color(0xFFFF4500),
        )
        else -> LinkCardPresentation(
            label = preview.site?.takeIf { it.isNotBlank() } ?: host.ifBlank { "Website" },
            accent = fallbackAccent,
            known = false,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LinkPreviewCard(
    preview: LinkPreview,
    mine: Boolean,
    darkBubble: Boolean,
    selectionMode: Boolean,
    onSelectClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val uri = LocalUriHandler.current
    val ink = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    val style = remember(preview.url, preview.site, colors.accent) {
        linkCardPresentation(preview, colors.accent)
    }
    val image = preview.localImage ?: preview.image
    // A site that only has a small icon shows it beside the title instead of blown up across the card.
    var small by remember(image) { mutableStateOf(false) }

    Column(
        Modifier
            .padding(bottom = 6.dp)
            .widthIn(min = 216.dp, max = 274.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(ink.copy(alpha = if (darkBubble) 0.14f else 0.065f))
            .combinedClickable(
                onClick = { if (selectionMode) onSelectClick() else runCatching { uri.openUri(preview.url) } },
                onLongClick = onLongClick,
            ),
    ) {
        if (image != null && !small) {
            val imageModifier = when {
                style.isPortrait -> Modifier.fillMaxWidth().height(186.dp)
                style.isWideCard -> Modifier.fillMaxWidth().aspectRatio(1.91f)
                style.isVideo -> Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                else -> Modifier.fillMaxWidth().height(146.dp)
            }
            Box(modifier = imageModifier.background(Color.Black.copy(alpha = 0.18f))) {
                AsyncImage(
                    model = image,
                    contentDescription = preview.title ?: style.label,
                    contentScale = ContentScale.Crop,
                    onSuccess = { loaded ->
                        val width = loaded.painter.intrinsicSize.width
                        if (width.isFinite() && width in 1f..SMALL_PREVIEW_PX) small = true
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                // Subtle bottom scrim so the platform badge is always readable
                if (style.known || style.isVideo) Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(54.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.58f)),
                            ),
                        ),
                )
                if (style.isVideo) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(46.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.62f))
                            .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TalkoraIcons.Play,
                            contentDescription = "Play ${style.label}",
                            tint = Color.White,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
                // Platform pill at bottom-left of thumbnail
                if (style.known) Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color.Black.copy(alpha = 0.65f),
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(8.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(style.accent),
                        )
                        Text(
                            text = style.label,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (image != null && small) {
                AsyncImage(
                    model = image,
                    contentDescription = preview.title ?: style.label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .padding(end = 10.dp)
                        .size(52.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color.White.copy(alpha = 0.9f)),
                )
            } else if (image == null) {
                Box(
                    modifier = Modifier
                        .padding(top = 2.dp, end = 9.dp)
                        .width(3.dp)
                        .height(42.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(style.accent),
                )
            }
            Column(Modifier.weight(1f)) {
                if (image == null) {
                    Text(
                        text = style.label,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (darkBubble) ink.copy(alpha = 0.78f) else style.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(1.dp))
                }
                preview.title?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp,
                        lineHeight = 18.sp,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                preview.description?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        fontSize = 12.5.sp,
                        lineHeight = 16.5.sp,
                        color = ink.copy(alpha = 0.76f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                val domain = preview.site?.takeIf { it.isNotBlank() && !it.equals(style.label, ignoreCase = true) }
                    ?: runCatching { java.net.URL(preview.url).host.removePrefix("www.") }.getOrNull()
                if (domain != null) {
                    Text(
                        text = domain,
                        fontSize = 11.5.sp,
                        color = ink.copy(alpha = 0.58f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}

/** The live locations of the open chat: where each is now, which this phone sends, and how to stop one. */
data class LiveUi(
    val positions: Map<com.talkora.core.contracts.MessageId, com.talkora.core.contracts.LivePosition>,
    val mine: Set<com.talkora.core.contracts.MessageId>,
    val onStop: (com.talkora.core.contracts.MessageId) -> Unit,
)

val LocalLive = androidx.compose.runtime.compositionLocalOf<LiveUi?> { null }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LocationCard(
    place: Place,
    mine: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    messageId: com.talkora.core.contracts.MessageId? = null,
    liveUntil: java.time.Instant? = null,
) {
    if (liveUntil != null && messageId != null) {
        LiveLocationCard(place, mine, messageId, liveUntil, onClick, onLongClick)
        return
    }
    val colors = TalkoraTheme.colors
    val ink = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    Column(Modifier.width(240.dp).clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFDDEFD9), Color(0xFFCFE3F3)))),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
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
                "%.5f, %.5f".format(Locale.US, place.latitude, place.longitude) + (place.accuracyMeters?.let { " \u00B7 \u00B1$it m" } ?: ""),
                fontSize = 12.sp, color = ink.copy(alpha = 0.65f),
            )
            Text("Open in Maps", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = if (mine && ink.luminance() > 0.5f) ink else colors.accent, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

/** A location that follows its sender: where they are now, how fresh that is, and until when. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveLocationCard(
    sent: Place,
    mine: Boolean,
    messageId: com.talkora.core.contracts.MessageId,
    liveUntil: java.time.Instant,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val ink = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText
    val live = LocalLive.current
    val position = live?.positions?.get(messageId)
    // The times on the card move on by themselves.
    val now by androidx.compose.runtime.produceState(java.time.Instant.now()) {
        while (true) {
            kotlinx.coroutines.delay(15_000)
            value = java.time.Instant.now()
        }
    }
    val endsAt = position?.endsAt ?: liveUntil
    val on = if (position != null) position.liveAt(now) else now.isBefore(endsAt)
    val updated = position?.updatedAt
    val clock = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT)
        .withZone(java.time.ZoneId.systemDefault())
    val green = Color(0xFF2EB85C)
    Column(Modifier.width(240.dp).clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick)) {
        Box(
            Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFDDEFD9), Color(0xFFCFE3F3)))),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val line = Color.White.copy(alpha = 0.7f)
                val step = 28.dp.toPx()
                var x = -step / 2
                while (x < size.width) { drawLine(line, Offset(x, 0f), Offset(x + size.height * 0.4f, size.height), 3.dp.toPx()); x += step * 2 }
                var y = step
                while (y < size.height) { drawLine(line, Offset(0f, y), Offset(size.width, y - 10.dp.toPx()), 2.dp.toPx()); y += step * 1.5f }
                // A soft ring round the pin while it is live.
                if (on) drawCircle(green.copy(alpha = 0.22f), radius = 34.dp.toPx())
            }
            Box(
                Modifier.size(44.dp).clip(CircleShape).background(if (on) green else Color(0xFF8A9099)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(TalkoraIcons.MapPin, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            }
            Row(
                Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(7.dp).clip(CircleShape).background(if (on) green else Color(0xFFB0B5BC)))
                Spacer(Modifier.width(5.dp))
                Text(if (on) "LIVE" else "ENDED", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
        }
        Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp)) {
            Text("Live location", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = ink)
            val detail = when {
                on && updated != null -> "Updated ${agoText(updated, now)} \u00B7 until ${clock.format(endsAt)}"
                on -> "Until ${clock.format(endsAt)}"
                updated != null -> "Ended \u00B7 last seen ${clock.format(updated)}"
                else -> "Ended"
            }
            Text(detail, fontSize = 12.sp, color = ink.copy(alpha = 0.65f))
            val accent = if (mine && ink.luminance() > 0.5f) ink else colors.accent
            if (on && live != null && messageId in live.mine) {
                Text(
                    "Stop sharing", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFE5484D),
                    modifier = Modifier.padding(top = 2.dp).clip(RoundedCornerShape(6.dp)).clickable { live.onStop(messageId) }.padding(vertical = 2.dp),
                )
            } else {
                Text("Open in Maps", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = accent, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

private fun agoText(at: java.time.Instant, now: java.time.Instant): String {
    val seconds = java.time.Duration.between(at, now).seconds.coerceAtLeast(0)
    return when {
        seconds < 60 -> "just now"
        seconds < 3600 -> "${seconds / 60} min ago"
        else -> "${seconds / 3600} h ago"
    }
}

/** A preview picture narrower than this (in pixels) is a site icon, not a picture of the page. */
private const val SMALL_PREVIEW_PX = 360f
