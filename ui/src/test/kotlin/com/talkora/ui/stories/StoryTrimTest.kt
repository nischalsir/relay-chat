package com.talkora.ui.stories

import org.junit.Assert.assertEquals
import org.junit.Test

class StoryTrimTest {
    private val minute = StoryArt.MAX_VIDEO_MS

    @Test
    fun `a part inside the video is kept`() {
        assertEquals(2_000L..9_000L, StoryArt.trim(0L..10_000L, 2_000, 9_000, 10_000))
    }

    @Test
    fun `a part can't go past either end`() {
        assertEquals(0L..10_000L, StoryArt.trim(0L..10_000L, -50, 12_000, 10_000))
    }

    @Test
    fun `stories are at most a minute, keeping the end that was dragged`() {
        // The end was dragged: the start follows it.
        assertEquals(30_000L..(30_000L + minute), StoryArt.trim(0L..minute, 0, 30_000 + minute, 120_000))
        // The start was dragged: the end follows it.
        assertEquals(10_000L..(10_000L + minute), StoryArt.trim(0L..minute, 10_000, 100_000, 120_000))
    }

    @Test
    fun `a part shorter than a second is refused`() {
        assertEquals(0L..5_000L, StoryArt.trim(0L..5_000L, 4_500, 5_000, 10_000))
    }
}
