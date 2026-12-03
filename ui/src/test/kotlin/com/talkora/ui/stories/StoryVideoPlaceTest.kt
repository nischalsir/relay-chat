package com.talkora.ui.stories

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StoryVideoPlaceTest {
    @Test
    fun aVideoLeftAloneIsNotChanged() {
        assertFalse(StoryArt.moved(StoryDraft()))
        assertEquals(Triple(1f, 0f, -0f), StoryArt.videoPlace(StoryDraft()))
    }

    @Test
    fun movedRightAndDownGoesRightAndDownInTheVideo() {
        val draft = StoryDraft(photoX = 0.75f, photoY = 0.75f, photoScale = 2f)
        assertTrue(StoryArt.moved(draft))
        val (scale, dx, dy) = StoryArt.videoPlace(draft)
        assertEquals(2f, scale, 0.0001f)
        // A quarter of the width right is half of the -1..1 frame; down on screen is negative in it.
        assertEquals(0.5f, dx, 0.0001f)
        assertEquals(-0.5f, dy, 0.0001f)
    }

    @Test
    fun onlySizingCountsAsMoved() {
        assertTrue(StoryArt.moved(StoryDraft(photoScale = 0.8f)))
    }
}
