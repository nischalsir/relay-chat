package com.talkora.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageRetryTest {
    @Test
    fun firstRetryComesSoon() {
        assertEquals(2_000L, imageRetryDelay(0))
    }

    @Test
    fun waitDoublesEachTime() {
        assertEquals(4_000L, imageRetryDelay(1))
        assertEquals(8_000L, imageRetryDelay(2))
    }

    @Test
    fun waitStopsGrowingAtThirtySeconds() {
        assertEquals(30_000L, imageRetryDelay(4))
        assertEquals(30_000L, imageRetryDelay(50))
    }
}
