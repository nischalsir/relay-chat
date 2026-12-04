package com.talkora.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PollAndMentionTest {
    @Test
    fun `poll round-trip encodes and parses cleanly`() {
        val encoded = RelayPoll.encode("Where to eat?", listOf("Momo", "Pizza", "Thakali"))
        val parsed = RelayPoll.parse(encoded)
        assertNotNull(parsed)
        assertEquals("Where to eat?", parsed!!.question)
        assertEquals(listOf("Momo", "Pizza", "Thakali"), parsed.options)
        assertEquals("📊 Poll: Where to eat?", RelayPoll.summaryOf(encoded))
    }

    @Test
    fun `ordinary text is not misidentified as a poll`() {
        assertNull(RelayPoll.parse("Hello world"))
        assertNull(RelayPoll.parse("📊 Poll\nOnly question"))
    }

    @Test
    fun `activeMentionQuery and insertMention replace trailing mention cleanly`() {
        assertEquals("", activeMentionQuery("hey @"))
        assertEquals("nis", activeMentionQuery("hey @Nis"))
        assertNull(activeMentionQuery("email me@example.com"))
        assertEquals("hey @nischal ", insertMention("hey @nis", "nischal"))
        assertEquals("@nischal ", insertMention("@n", "nischal"))
    }
}
