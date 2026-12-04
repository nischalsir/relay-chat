package com.talkora.ui.stories

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.NoteSong
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryExtrasRepository
import com.talkora.ui.conversation.MessageTranslator
import com.talkora.ui.conversation.StoryReplyCodec
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicAndSmartToolsTest {

    @Test
    fun translatorDefaultsDevanagariToEnglishAndLatinToNepali() {
        assertEquals("en", MessageTranslator.defaultTargetFor("नमस्ते, के छ खबर?"))
        assertEquals("en", MessageTranslator.defaultTargetFor("Hello नमस्ते"))
        assertEquals("ne", MessageTranslator.defaultTargetFor("Hey, how are you doing?"))
        assertEquals("Nepali", MessageTranslator.labelFor("ne"))
        assertEquals("English", MessageTranslator.labelFor("en"))
    }

    @Test
    fun noteSupportsSongOnlyAndSongWithTextAndCloseFriendsAudience() = runTest {
        val backend = InMemoryBackend(backgroundScope)
        val extras = InMemoryExtrasRepository(backend)
        val song = NoteSong(
            title = "Resham Firiri",
            artist = "Nepali Folk",
            artworkUrl = "https://example.com/art.jpg",
            previewUrl = "https://example.com/preview.m4a",
            startMs = 5_000,
        )

        // Song-only note should succeed and auto-fill display text with song title.
        val res1 = extras.setStatusNote(note = "", closeFriendsOnly = true, song = song)
        assertTrue(res1 is AppResult.Success)
        val saved1 = extras.notes.value[backend.me.id]
        assertNotNull(saved1)
        assertEquals("🎵 Resham Firiri", saved1!!.text)
        assertEquals("close_friends", saved1.audience)
        assertEquals(song, saved1.song)

        // Song + custom text note preserves custom text.
        val res2 = extras.setStatusNote(note = "Late night vibes", closeFriendsOnly = false, song = song)
        assertTrue(res2 is AppResult.Success)
        val saved2 = extras.notes.value[backend.me.id]
        assertEquals("Late night vibes", saved2!!.text)
        assertEquals("friends", saved2.audience)
        assertEquals(song, saved2.song)

        // Empty text + null song clears note.
        val res3 = extras.setStatusNote(note = "", closeFriendsOnly = false, song = null)
        assertTrue(res3 is AppResult.Success)
        assertNull(extras.notes.value[backend.me.id])
    }

    @Test
    fun storyReplyCodecRoundTripsMediaReply() {
        val encoded = StoryReplyCodec.encodeMediaReply(isVideo = true, reply = "So cool!")
        val parsed = StoryReplyCodec.parse(encoded)
        assertNotNull(parsed)
        assertEquals("video", parsed!!.kind)
        assertEquals("So cool!", parsed.replyText)
    }
}
