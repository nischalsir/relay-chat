package com.talkora.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FetchesOnArrivalTest {
    private val now = 1_800_000_000_000L
    private val me = "me"

    private fun row(
        type: String,
        size: Long = 200_000,
        sender: String = "friend",
        sentAt: Long = now - 60_000,
        sticker: Boolean = false,
        once: Boolean = false,
        path: String = "c/friend/m/f1",
        unsent: Boolean = false,
    ) = MessageRow(
        id = "m", conversationId = "c", seq = 1, changeSeq = 1, senderId = sender, type = type, text = null,
        replyToId = null, replySenderId = null, replyType = null, replyText = null, forwarded = false, reactions = "{}",
        sentAt = sentAt, edited = false, unsent = unsent, hidden = false, state = MessageRow.STORED,
        media = mediaJson.encodeToString(MediaInfo.serializer(), MediaInfo(path = path, sizeBytes = size, sticker = sticker, once = once)),
    )

    @Test
    fun `voice messages and photos come down as they arrive, on any network`() {
        assertTrue(fetchesOnArrival(row("voice"), me, now, wifi = false))
        assertTrue(fetchesOnArrival(row("image"), me, now, wifi = false))
    }

    @Test
    fun `videos and documents only on wifi, and not huge ones`() {
        assertFalse(fetchesOnArrival(row("video", size = 5_000_000), me, now, wifi = false))
        assertTrue(fetchesOnArrival(row("video", size = 5_000_000), me, now, wifi = true))
        assertTrue(fetchesOnArrival(row("file", size = 5_000_000), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("video", size = ARRIVAL_BYTES_WIFI + 1), me, now, wifi = true))
    }

    @Test
    fun `data saver on mobile data keeps photos for a tap, voice messages still come`() {
        assertFalse(fetchesOnArrival(row("image"), me, now, wifi = false, savingData = true))
        assertTrue(fetchesOnArrival(row("voice"), me, now, wifi = false, savingData = true))
        assertFalse(fetchesOnArrival(row("video", size = 5_000_000), me, now, wifi = false, savingData = true))
    }

    @Test
    fun `never ones own, stickers, view once, removed, unopened or old ones`() {
        assertFalse(fetchesOnArrival(row("voice", sender = me), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("image", sticker = true), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("image", once = true), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("voice", unsent = true), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("encrypted"), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("voice", path = ""), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("voice", sentAt = now - ARRIVAL_WINDOW_MS - 1), me, now, wifi = true))
        assertFalse(fetchesOnArrival(row("text"), me, now, wifi = true))
    }
}
