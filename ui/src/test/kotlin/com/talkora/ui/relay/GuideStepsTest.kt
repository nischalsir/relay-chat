package com.talkora.ui.relay

import org.junit.Assert.assertEquals
import org.junit.Test

class GuideStepsTest {
    @Test
    fun `a thumbnail is numbered with its caption`() {
        assertEquals("1. Chats ⋯ → Channels", thumbnailLabel(0, "Chats ⋯ → Channels"))
    }

    @Test
    fun `a thumbnail without a caption shows only its number`() {
        assertEquals("2", thumbnailLabel(1, ""))
    }

    @Test
    fun `the full-screen view says which step it is`() {
        assertEquals("Step 2 of 3", pagerLabel(1, 3))
    }
}
