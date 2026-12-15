package com.talkora.ui.conversation

import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.TransferState
import com.talkora.core.contracts.UserId
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class PhotoAlbumsTest {
    private val start = Instant.parse("2026-12-15T09:19:00Z")

    private fun photo(id: String, secondsIn: Long, album: String?) = Message(
        id = MessageId(id),
        senderId = UserId("me"),
        fromMe = true,
        content = MessageContent.Image(
            Attachment(null, null, null, "", "image/jpeg", 1, null, null, null, TransferState.Ready, album = album),
            caption = "",
        ),
        replyTo = null,
        forwarded = false,
        reactions = emptyMap(),
        sentAt = start.plusSeconds(secondsIn),
        edited = false,
        status = MessageStatus.SENT,
        canEdit = false,
        canDeleteForEveryone = true,
    )

    /** Newest first, as the chat holds them. */
    private fun shown(vararg newestFirst: Message) = PhotoAlbums.group(newestFirst.toList()).display.map { it.id.value }

    @Test
    fun `two photos sent one after the other stay apart`() {
        assertEquals(listOf("b", "a"), shown(photo("b", 10, "send2"), photo("a", 0, "send1")))
    }

    @Test
    fun `photos picked and sent together are one album`() {
        val layout = PhotoAlbums.group(listOf(photo("c", 2, "x"), photo("b", 1, "x"), photo("a", 0, "x")))
        assertEquals(listOf("a"), layout.display.map { it.id.value })
        assertEquals(listOf("a", "b", "c"), layout.members.getValue(MessageId("a")).map { it.id.value })
    }

    @Test
    fun `a new photo next to an album sent just before does not join it`() {
        assertEquals(listOf("c", "a"), shown(photo("c", 20, "y"), photo("b", 1, "x"), photo("a", 0, "x")))
    }

    @Test
    fun `photos from older versions, with no mark, still go together by time`() {
        assertEquals(listOf("a"), shown(photo("b", 5, null), photo("a", 0, null)))
        assertEquals(listOf("b", "a"), shown(photo("b", 600, null), photo("a", 0, null)))
    }

    @Test
    fun `a marked photo never joins an unmarked one`() {
        assertEquals(listOf("b", "a"), shown(photo("b", 5, "x"), photo("a", 0, null)))
    }
}
