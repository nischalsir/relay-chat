package com.talkora.core.notifications

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReactionChoiceTest {
    @Test
    fun `the quick reactions are accepted`() {
        MessageActionReceiver.REACTIONS.forEach { assertEquals(it, MessageActionReceiver.reactionFrom(it)) }
        assertEquals("❤️", MessageActionReceiver.reactionFrom(" ❤️ "))
    }

    @Test
    fun `anything else is ignored`() {
        listOf("", "hello", "🍕", "❤️❤️", "👍 nice").forEach { assertNull(it, MessageActionReceiver.reactionFrom(it)) }
    }
}
