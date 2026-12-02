package com.talkora.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FetchedWhenWantedTest {
    @Test
    fun `photos videos voice and documents wait for a tap, so the bubble can say so`() {
        listOf("image", "video", "voice", "file").forEach { assertTrue(it, fetchedWhenWanted(it, MediaInfo())) }
    }

    @Test
    fun `stickers and view once are not`() {
        assertFalse(fetchedWhenWanted("image", MediaInfo(sticker = true)))
        assertFalse(fetchedWhenWanted("image", MediaInfo(once = true)))
        assertFalse(fetchedWhenWanted("text", MediaInfo()))
    }
}
