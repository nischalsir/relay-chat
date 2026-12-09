package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PinOrderTest {
    private data class Chat(val id: String, val pinned: Boolean, val newest: Long)

    private fun order(chats: List<Chat>, times: Map<String, Long>) =
        chats.sortedWith(pinOrder({ it.pinned }, { it.id }, { it.newest }, times)).map { it.id }

    @Test
    fun lastPinnedComesFirstThenTheRestByNewestMessage() {
        val chats = listOf(
            Chat("a", pinned = true, newest = 900),
            Chat("b", pinned = false, newest = 1000),
            Chat("c", pinned = true, newest = 100),
            Chat("d", pinned = false, newest = 500),
        )
        // c was pinned after a, so it sits above a even though a has a newer message.
        assertEquals(listOf("c", "a", "b", "d"), order(chats, mapOf("a" to 10L, "c" to 20L)))
    }

    @Test
    fun pinsWithoutATimeFallBackToNewestMessage() {
        val chats = listOf(Chat("a", true, 100), Chat("b", true, 300), Chat("c", true, 200))
        assertEquals(listOf("a", "b", "c"), order(chats, mapOf("a" to 5L)))
    }

    @Test
    fun aStaleTimeOnAnUnpinnedChatIsIgnored() {
        val chats = listOf(Chat("a", false, 100), Chat("b", false, 300))
        assertEquals(listOf("b", "a"), order(chats, mapOf("a" to 99L)))
    }

    @Test
    fun newMessageInOlderPinDoesNotOvertakeNewerPinAndNewPinGoesOnTop() {
        val times = mutableMapOf("a" to 100L, "b" to 200L)
        // Pin A then B -> B is on top.
        val initial = listOf(
            Chat("a", pinned = true, newest = 500),
            Chat("b", pinned = true, newest = 400),
            Chat("c", pinned = false, newest = 600),
        )
        assertEquals(listOf("b", "a", "c"), order(initial, times))

        // A gets a brand-new message -> B stays on top, A stays second.
        val afterMessage = listOf(
            Chat("a", pinned = true, newest = 999),
            Chat("b", pinned = true, newest = 400),
            Chat("c", pinned = false, newest = 600),
        )
        assertEquals(listOf("b", "a", "c"), order(afterMessage, times))

        // Pin C -> new pin always comes on top.
        times["c"] = 300L
        val afterThirdPin = listOf(
            Chat("a", pinned = true, newest = 999),
            Chat("b", pinned = true, newest = 400),
            Chat("c", pinned = true, newest = 600),
        )
        assertEquals(listOf("c", "b", "a"), order(afterThirdPin, times))
    }
}
