package com.talkora.ui.conversation

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.Attachment
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

data class StoryReplyPayload(
    val kind: String, // "photo" | "video" | "text"
    val snippet: String?,
    val replyText: String,
)

object StoryReplyCodec {
    private const val PREFIX = "[relay-story-reply:"

    fun encodeMediaReply(isVideo: Boolean, reply: String): String {
        val kind = if (isVideo) "video" else "photo"
        return "${PREFIX}$kind]\n${reply.trim()}"
    }

    fun encodeTextReply(snippet: String, reply: String): String {
        val cleanSnippet = snippet.replace('\n', ' ').replace(']', ' ').trim().take(80)
        return "${PREFIX}text:$cleanSnippet]\n${reply.trim()}"
    }

    fun parse(raw: String): StoryReplyPayload? {
        if (!raw.startsWith(PREFIX)) return null
        val close = raw.indexOf(']')
        if (close < 0) return null
        val meta = raw.substring(PREFIX.length, close)
        val body = raw.substring(close + 1).trimStart('\n', '\r')
        if (body.isBlank()) return null
        return when {
            meta == "photo" -> StoryReplyPayload("photo", null, body)
            meta == "video" -> StoryReplyPayload("video", null, body)
            meta.startsWith("text:") -> StoryReplyPayload("text", meta.removePrefix("text:").trim().ifBlank { null }, body)
            else -> null
        }
    }

    fun previewSummary(raw: String): String? {
        val parsed = parse(raw) ?: return null
        return "Replied to story: ${parsed.replyText}"
    }
}

/** Instagram-style compact portrait story thumbnail card attached above a story reply bubble. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StoryReplyThumbnailHeader(
    attachment: Attachment,
    payload: StoryReplyPayload,
    fromMe: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    Column(
        horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start,
        modifier = modifier.padding(bottom = 4.dp),
    ) {
        Text(
            text = if (fromMe) "You replied to their story" else "Replied to your story",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!fromMe) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(112.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.divider),
                )
            }
            Box(
                modifier = Modifier
                    .size(width = 86.dp, height = 128.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.surfaceSubtle)
                    .combinedClickable(onClick = onClick, onLongClick = onLongClick),
                contentAlignment = Alignment.Center,
            ) {
                val model: Any? = attachment.localPreview ?: attachment.thumbnail ?: attachment.ref
                if (model != null) {
                    AsyncImage(
                        model = model,
                        contentDescription = if (payload.kind == "video") "Video story thumbnail" else "Photo story thumbnail",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (payload.kind == "video") {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TalkoraIcons.Play,
                            contentDescription = "Video story",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
            if (fromMe) {
                Box(
                    Modifier
                        .width(3.dp)
                        .height(112.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(colors.divider),
                )
            }
        }
    }
}

/** Compact quote card for replies to text-only stories. */
@Composable
fun StoryReplyTextQuoteHeader(
    payload: StoryReplyPayload,
    fromMe: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    Column(
        horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start,
        modifier = modifier.padding(bottom = 4.dp),
    ) {
        Text(
            text = if (fromMe) "You replied to their story" else "Replied to your story",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = colors.surfaceElevated,
        ) {
            Text(
                text = payload.snippet ?: "Story",
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = colors.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}
