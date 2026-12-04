package com.talkora.ui.stories

import com.talkora.ui.conversation.MessageTranslator
import com.talkora.ui.conversation.StoryReplyCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryReplyAndHelpersTest {

    @Test
    fun storyReplyCodec_encodesParsesAndStripsHeader() {
        val photoWire = StoryReplyCodec.encodeMediaReply(isVideo = false, reply = "  Awesome shot! ")
        val photoParsed = StoryReplyCodec.parse(photoWire)
        assertNotNull(photoParsed)
        assertEquals("photo", photoParsed!!.kind)
        assertNull(photoParsed.snippet)
        assertEquals("Awesome shot!", photoParsed.replyText)
        assertEquals("Awesome shot!", StoryReplyCodec.displayBody(photoWire))
        assertEquals("Replied to story: Awesome shot!", StoryReplyCodec.previewSummary(photoWire))

        val videoWire = StoryReplyCodec.encodeMediaReply(isVideo = true, reply = "Nice clip")
        assertEquals("video", StoryReplyCodec.parse(videoWire)?.kind)

        val textWire = StoryReplyCodec.encodeTextReply("Line 1\nLine [2]", "Totally agree")
        val textParsed = StoryReplyCodec.parse(textWire)
        assertNotNull(textParsed)
        assertEquals("text", textParsed!!.kind)
        assertEquals("Line 1 Line [2", textParsed.snippet)
        assertEquals("Totally agree", textParsed.replyText)
        assertEquals("Totally agree", StoryReplyCodec.displayBody(textWire))

        assertNull(StoryReplyCodec.parse("Normal chat message"))
        assertEquals("Normal chat message", StoryReplyCodec.displayBody("Normal chat message"))
    }

    @Test
    fun messageTranslator_picksSmartDefaultAndLabels() {
        assertEquals("en", MessageTranslator.defaultTargetFor("नमस्ते साथी"))
        assertEquals("ne", MessageTranslator.defaultTargetFor("Hello friend"))
        assertEquals("Nepali", MessageTranslator.labelFor("ne"))
        assertEquals("DE", MessageTranslator.labelFor("de"))
    }

    @Test
    fun storyArt_trimRespectsMinAndMaxAndMovedDetectsChanges() {
        val trimmed = StoryArt.trim(old = 0L..30_000L, start = 10_000L, end = 80_000L, duration = 90_000L)
        assertEquals(10_000L, trimmed.first)
        assertEquals(70_000L, trimmed.last)

        val tooShort = StoryArt.trim(old = 5_000L..10_000L, start = 9_500L, end = 10_000L, duration = 30_000L)
        assertEquals(5_000L..10_000L, tooShort)

        assertFalse(StoryArt.moved(StoryDraft()))
        assertTrue(StoryArt.moved(StoryDraft(photoScale = 1.2f)))
        assertEquals("Alex and Sam can't see it until they update Relay and sign in.", notShownText(listOf("Alex", "Sam")))
        assertEquals("A, B and 2 more can't see it until they update Relay and sign in.", notShownText(listOf("A", "B", "C", "D")))
    }
}
