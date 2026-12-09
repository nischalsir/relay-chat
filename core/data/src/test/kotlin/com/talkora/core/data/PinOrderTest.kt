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
}
