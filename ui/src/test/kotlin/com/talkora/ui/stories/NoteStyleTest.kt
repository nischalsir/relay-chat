package com.talkora.ui.stories

import com.talkora.ui.conversation.StoryReplyCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteStyleTest {
    @Test
    fun `note colour round-trips and the text reads clean`() {
        val stored = NoteStyle.encode("Beach day", NoteColor.PINK)
        assertEquals(NoteColor.PINK, NoteStyle.color(stored))
        assertEquals("Beach day", NoteStyle.text(stored))
        assertEquals("Beach day".length + NoteStyle.TAG_LENGTH, stored.length)
    }

    @Test
    fun `plain notes and old notes are untouched`() {
        assertEquals("Hello", NoteStyle.encode("Hello", NoteColor.PLAIN))
        assertEquals(NoteColor.PLAIN, NoteStyle.color("Hello"))
        assertEquals("Hello", NoteStyle.text("Hello"))
        assertEquals("", NoteStyle.text(""))
    }

    @Test
    fun `a song-only coloured note has no text`() {
        val stored = NoteStyle.encode("", NoteColor.BLUE)
        assertEquals(NoteColor.BLUE, NoteStyle.color(stored))
        assertTrue(NoteStyle.text(stored).isEmpty())
    }

    @Test
    fun `note replies carry the note and its song`() {
        val raw = StoryReplyCodec.encodeNoteReply("Missing summer", "Sunflower", "Post Malone", "Same!")
        val parsed = StoryReplyCodec.parse(raw)!!
        assertEquals("note", parsed.kind)
        assertEquals("Same!", parsed.replyText)
        assertEquals("Missing summer", parsed.snippet)
        assertEquals("Sunflower", parsed.songTitle)
        assertEquals("Post Malone", parsed.songArtist)
        assertEquals("Same!", StoryReplyCodec.displayBody(raw))
    }

    @Test
    fun `story mentions parse as mentions, not replies`() {
        val raw = StoryReplyCodec.encodeMention(isVideo = true, username = "sanu")
        val parsed = StoryReplyCodec.parse(raw)!!
        assertTrue(parsed.mention)
        assertEquals("video", parsed.kind)
        assertTrue(parsed.replyText.contains("@sanu"))
        assertFalse(StoryReplyCodec.parse(StoryReplyCodec.encodeMediaReply(false, "hi"))!!.mention)
    }
}
