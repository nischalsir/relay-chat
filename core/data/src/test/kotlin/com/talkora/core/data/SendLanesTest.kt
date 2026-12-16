package com.talkora.core.data

import com.talkora.core.contracts.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendLanesTest {
    private fun row(id: String, chat: String, at: Long) = MessageRow(
        id = id, conversationId = chat, seq = null, changeSeq = 0, senderId = "me",
        type = "text", text = id, replyToId = null, replySenderId = null, replyType = null, replyText = null, forwarded = false,
        reactions = "{}", sentAt = at, edited = false, unsent = false, hidden = false, state = MessageRow.SENDING,
    )

    @Test fun keepsOrderWithinAChat() {
        val l = SendLanes { 0L }
        assertEquals("a1", l.next(listOf(row("a2", "A", 2), row("a1", "A", 1)))?.id)
    }

    @Test fun restingChatDoesNotBlockOthers() {
        val l = SendLanes { 0L }
        l.rest("A")
        assertEquals("b1", l.next(listOf(row("a1", "A", 1), row("b1", "B", 5)))?.id)
    }

    @Test fun restingChatKeepsItsOrder() {
        val l = SendLanes { 0L }
        l.rest("A")
        assertNull(l.next(listOf(row("a1", "A", 1), row("a2", "A", 2))))
    }

    @Test fun restEndsAfterItsWait() {
        var now = 0L
        val l = SendLanes { now }
        l.rest("A"); now = 999
        assertNull(l.next(listOf(row("a1", "A", 1))))
        now = 1_000
        assertEquals("a1", l.next(listOf(row("a1", "A", 1)))?.id)
    }

    @Test fun backoffCapsAtSix() {
        val l = SendLanes { 0L }
        repeat(6) { l.rest("A") }
        assertEquals(6_000L, l.nextWakeAt())
    }

    @Test fun wakeAllClearsRests() {
        val l = SendLanes { 0L }
        l.rest("A"); l.wakeAll()
        assertEquals("a1", l.next(listOf(row("a1", "A", 1)))?.id)
    }

    @Test fun clearResetsBackoff() {
        val l = SendLanes { 0L }
        repeat(3) { l.rest("A") }
        l.clear("A"); l.rest("A")
        assertEquals(1_000L, l.nextWakeAt())
    }

    @Test fun outcomes() {
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.Offline, 99))
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.NotSignedIn, 99))
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.RateLimited(null), 99))
        assertEquals(SendOutcome.RETRY, outcomeOf(AppError.Unknown, 2))
        assertEquals(SendOutcome.FAIL, outcomeOf(AppError.Unknown, 3))
        assertEquals(SendOutcome.FAIL, outcomeOf(AppError.Blocked, 0))
    }
}
