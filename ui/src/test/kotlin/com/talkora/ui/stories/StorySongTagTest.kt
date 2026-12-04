package com.talkora.ui.stories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorySongTagTest {
    @Test
    fun `song round-trips and leaves an empty caption`() {
        val tagged = StorySongTag.encode("", "Blinding Lights", "The Weeknd")
        val parsed = StorySongTag.parse(tagged)
        assertEquals("", parsed.caption)
        assertEquals("Blinding Lights", parsed.title)
        assertEquals("The Weeknd", parsed.artist)
    }

    @Test
    fun `old apps see a readable line`() {
        val tagged = StorySongTag.encode("", "Song", "Artist")
        assertTrue(tagged.endsWith("🎵 Song · Artist"))
    }

    @Test
    fun `keeps a real caption above the song`() {
        val parsed = StorySongTag.parse(StorySongTag.encode("Beach day", "Song", ""))
        assertEquals("Beach day", parsed.caption)
        assertEquals("Song", parsed.title)
        assertNull(parsed.artist)
    }

    @Test
    fun `plain captions are untouched`() {
        val parsed = StorySongTag.parse("🎵 just an emoji caption")
        assertEquals("🎵 just an emoji caption", parsed.caption)
        assertNull(parsed.title)
    }

    @Test
    fun `newlines in titles cannot break the tag`() {
        val parsed = StorySongTag.parse(StorySongTag.encode("", "Line\nbreak", "A\nB"))
        assertEquals("Line break", parsed.title)
        assertEquals("A B", parsed.artist)
    }

    @Test
    fun `waveform is stable and in range`() {
        val a = songWaveform("https://x/preview.m4a", 56)
        assertEquals(a, songWaveform("https://x/preview.m4a", 56))
        assertTrue(a.all { it in 0.18f..1f })
    }
}
