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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import java.io.File

data class StoryReplyPayload(
    val kind: String, // "photo" | "video" | "text"
    val snippet: String?,
    val replyText: String,
    /** Not a reply: the sender @mentioned this person in their story (the picture is the story). */
    val mention: Boolean = false,
)

object StoryReplyCodec {
    private const val PREFIX = "[relay-story-reply:"

    fun encodeMediaReply(isVideo: Boolean, reply: String): String {
        val kind = if (isVideo) "video" else "photo"
        return "${PREFIX}$kind]\n${reply.trim()}"
    }

    /** Sent to each friend @mentioned on a new story, with the story's picture attached. */
    fun encodeMention(isVideo: Boolean, username: String): String {
        val kind = if (isVideo) "video" else "photo"
        return "${PREFIX}mention-$kind]\n📸 Mentioned you in a story @$username"
    }

    /** A reply to a note: [song] is "title · artist". Both show above the reply. */
    fun encodeNoteReply(noteText: String, song: String?, reply: String): String {
        fun clean(s: String) = s.replace('\n', ' ').replace(']', ' ').replace(NOTE_SONG, ' ').trim()
        val text = clean(noteText).take(90)
        val music = song?.let(::clean)?.take(70)?.takeIf { it.isNotBlank() }
        return "${PREFIX}note:$text${music?.let { "$NOTE_SONG$it" }.orEmpty()}]\n${reply.trim()}"
    }

    private const val NOTE_SONG = '\u001F'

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
            meta == "mention-photo" -> StoryReplyPayload("photo", null, body, mention = true)
            meta == "mention-video" -> StoryReplyPayload("video", null, body, mention = true)
            meta == "photo" -> StoryReplyPayload("photo", null, body)
            meta == "video" -> StoryReplyPayload("video", null, body)
            meta.startsWith("text:") -> StoryReplyPayload("text", meta.removePrefix("text:").trim().ifBlank { null }, body)
            meta.startsWith("note:") -> {
                val (words, song) = meta.removePrefix("note:").split(NOTE_SONG, limit = 2).let { it[0].trim() to it.getOrNull(1)?.trim() }
                val snippet = listOfNotNull(words.ifBlank { null }, song?.ifBlank { null }?.let { "🎵 $it" }).joinToString("\n").ifBlank { null }
                StoryReplyPayload("note", snippet, body)
            }
            else -> null
        }
    }

    fun previewSummary(raw: String): String? {
        val parsed = parse(raw) ?: return null
        if (parsed.mention) return "📸 Mentioned you in a story"
        if (parsed.kind == "note") return "Replied to note: ${parsed.replyText}"
        return "Replied to story: ${parsed.replyText}"
    }

    /** Strips the internal `[relay-story-reply:...]` header for copying, captions, and reply previews. */
    fun displayBody(raw: String): String = parse(raw)?.replyText ?: MessageEffect.strip(raw)
}

private fun Attachment.existingLocalPreview(): android.net.Uri? {
    val local = localPreview ?: return null
    if (local.scheme == "file") {
        val path = local.path ?: return null
        if (!File(path).exists()) return null
    }
    return local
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
    var loading by remember(attachment) { mutableStateOf(true) }
    var failed by remember(attachment) { mutableStateOf(false) }
    var fallbackStep by remember(attachment) { mutableIntStateOf(0) }
    val candidates = remember(attachment) {
        listOfNotNull(attachment.existingLocalPreview(), attachment.thumbnail, attachment.ref).distinct()
    }
    val model = candidates.getOrNull(fallbackStep)
    Column(
        horizontalAlignment = if (fromMe) Alignment.End else Alignment.Start,
        modifier = modifier.padding(bottom = 4.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = colors.surfaceElevated.copy(alpha = 0.72f),
            modifier = Modifier.padding(bottom = 3.dp),
        ) {
            Text(
                text = when {
                    payload.mention && fromMe -> "You mentioned them in your story"
                    payload.mention -> "Mentioned you in their story"
                    payload.kind == "note" && fromMe -> "You replied to their note"
                    payload.kind == "note" -> "Replied to your note"
                    fromMe -> "You replied to their story"
                    else -> "Replied to your story"
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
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
                    .combinedClickable(
                        onClick = {
                            if (failed) {
                                failed = false
                                loading = true
                                fallbackStep = 0
                            } else {
                                onClick()
                            }
                        },
                        onLongClick = onLongClick,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (model != null && !failed) {
                    AsyncImage(
                        model = model,
                        contentDescription = if (payload.kind == "video") "Video story thumbnail" else "Photo story thumbnail",
                        contentScale = ContentScale.Crop,
                        onLoading = { loading = true },
                        onSuccess = {
                            loading = false
                            failed = false
                        },
                        onError = {
                            if (fallbackStep + 1 < candidates.size) {
                                fallbackStep++
                            } else {
                                loading = false
                                failed = true
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                when {
                    failed || model == null -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(6.dp),
                    ) {
                        Icon(
                            imageVector = if (payload.kind == "video") TalkoraIcons.PlayBox else TalkoraIcons.Image,
                            contentDescription = "Story unavailable",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(22.dp),
                        )
                        Text(
                            text = if (failed) "Tap to retry" else "Story expired",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    loading -> CircularProgressIndicator(
                        color = colors.accent,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                    payload.kind == "video" -> Box(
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
        Surface(
            shape = CircleShape,
            color = colors.surfaceElevated.copy(alpha = 0.72f),
            modifier = Modifier.padding(bottom = 3.dp),
        ) {
            Text(
                text = when {
                    payload.mention && fromMe -> "You mentioned them in your story"
                    payload.mention -> "Mentioned you in their story"
                    payload.kind == "note" && fromMe -> "You replied to their note"
                    payload.kind == "note" -> "Replied to your note"
                    fromMe -> "You replied to their story"
                    else -> "Replied to your story"
                },
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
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
