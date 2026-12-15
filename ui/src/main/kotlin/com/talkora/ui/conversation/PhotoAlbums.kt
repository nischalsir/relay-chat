package com.talkora.ui.conversation

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageStatus
import com.talkora.ui.components.localDate
import java.time.Duration

/**
 * Photos and videos sent together show as one album bubble. Nothing changes in what is sent or stored:
 * the chat only draws a run of them as one grid, so albums also work for older messages and older apps.
 *
 * A run is two to [MAX] pictures or videos in a row from the same person, each within [GAP] of the one
 * before, on the same day. Only the oldest (the album's own message) may carry the caption, a reply or
 * reactions; one that does breaks the run, so nothing on it is hidden. View-once media, stickers and
 * failed sends stay on their own.
 */
internal object PhotoAlbums {
    const val MAX = 10
    private val GAP: Duration = Duration.ofSeconds(90)

    /** [display] is what the list draws, newest first; [members] holds each album's messages, oldest first. */
    class Layout(
        val display: List<Message>,
        val members: Map<MessageId, List<Message>>,
        private val albumOf: Map<MessageId, MessageId>,
    ) {
        /** The message that stands for [id] in the list: its album's, or itself. */
        fun shownFor(id: MessageId): MessageId = albumOf[id] ?: id
    }

    private fun picture(m: Message): Boolean {
        val media = when (val c = m.content) {
            is MessageContent.Image -> if (StoryReplyCodec.parse(c.caption) != null) return false else c.media
            is MessageContent.Video -> c.media
            else -> return false
        }
        return !media.once && !media.sticker && m.status != MessageStatus.FAILED
    }

    private fun caption(m: Message): String = when (val c = m.content) {
        is MessageContent.Image -> c.caption
        is MessageContent.Video -> c.caption
        else -> ""
    }

    private fun batch(m: Message): String? = when (val c = m.content) {
        is MessageContent.Image -> c.media.album
        is MessageContent.Video -> c.media.album
        else -> null
    }

    /**
     * Whether two pictures next to each other were sent together. Ones that carry a send mark go together only
     * when the marks match; ones from older versions of Relay, which have none, by how close in time they went.
     */
    private fun together(older: Message, newer: Message): Boolean {
        val a = batch(older)
        val b = batch(newer)
        if (a != null || b != null) return a == b
        return older.sentAt.localDate() == newer.sentAt.localDate() && Duration.between(older.sentAt, newer.sentAt).abs() <= GAP
    }

    /** Nothing on it would be lost by drawing it inside someone else's bubble. */
    private fun plain(m: Message): Boolean = m.replyTo == null && m.reactions.isEmpty() && caption(m).isBlank()

    /** [messages] are newest first, as the chat list holds them. */
    fun group(messages: List<Message>): Layout {
        if (messages.size < 2) return Layout(messages, emptyMap(), emptyMap())
        val display = ArrayList<Message>(messages.size)
        val members = HashMap<MessageId, List<Message>>()
        val albumOf = HashMap<MessageId, MessageId>()
        var i = 0
        while (i < messages.size) {
            val first = messages[i]
            if (!picture(first) || !plain(first)) {
                // Not a picture, or a newest one with a caption, reply or reaction: it stays on its own.
                display += first
                i++
                continue
            }
            // Walk to older messages while they belong with this one. The oldest may carry the caption.
            val run = arrayListOf(first)
            var j = i + 1
            while (j < messages.size && run.size < MAX) {
                val older = messages[j]
                val newer = run.last()
                if (!picture(older) || older.senderId != newer.senderId || older.fromMe != newer.fromMe) break
                if (!together(older, newer)) break
                run += older
                j++
                if (!plain(older)) break // only the oldest may have extras
            }
            if (run.size < 2) {
                display += first
                i++
                continue
            }
            val oldestFirst = run.asReversed().toList()
            val album = oldestFirst.first()
            display += album
            members[album.id] = oldestFirst
            run.forEach { albumOf[it.id] = album.id }
            i = j
        }
        return Layout(display, members, albumOf)
    }
}

/**
 * The album's pictures as a grid: two side by side, three as one wide over two, four as two by two,
 * and more as a pair on top with rows of three under it.
 */
@Composable
internal fun AlbumGrid(
    members: List<Message>,
    onBlue: Boolean,
    onItemClick: (Message) -> Unit,
    onLongClick: () -> Unit,
    selectionMode: Boolean,
    onSelectClick: () -> Unit,
) {
    val rows: List<List<Message>> = when (members.size) {
        0, 1 -> listOf(members)
        2 -> listOf(members)
        3 -> listOf(members.take(1), members.drop(1))
        4 -> members.chunked(2)
        else -> listOf(members.take(2)) + members.drop(2).chunked(3)
    }
    val gap = 2.dp
    Column(Modifier.width(264.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
        rows.forEach { row ->
            val height: Dp = when {
                members.size == 3 && row.size == 1 -> 170.dp
                row.size == 1 -> 200.dp
                row.size == 2 -> 130.dp
                else -> 88.dp
            }
            Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(gap)) {
                row.forEach { m ->
                    val (media, video) = when (val c = m.content) {
                        is MessageContent.Image -> c.media to false
                        is MessageContent.Video -> c.media to true
                        else -> return@forEach
                    }
                    Box(Modifier.weight(1f).fillMaxSize()) {
                        MediaThumbnailCard(
                            attachment = media,
                            isVideo = video,
                            onBlue = onBlue,
                            onClick = { if (selectionMode) onSelectClick() else onItemClick(m) },
                            onLongClick = onLongClick,
                            tile = true,
                        )
                    }
                }
            }
        }
    }
}

/** The caption the album was sent with: the oldest picture carries it. */
internal fun albumCaption(members: List<Message>): String = members.firstNotNullOfOrNull { m ->
    when (val c = m.content) {
        is MessageContent.Image -> c.caption.takeIf { it.isNotBlank() }
        is MessageContent.Video -> c.caption.takeIf { it.isNotBlank() }
        else -> null
    }
}.orEmpty()
