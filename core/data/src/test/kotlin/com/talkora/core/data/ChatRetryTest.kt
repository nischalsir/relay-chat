package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatRetryTest {
    @Test fun backsOffPerChat() {
        var now = 0L
        val r = ChatRetry { now }
        r.failed("a"); assertFalse(r.due("a")); now = 2_000; assertTrue(r.due("a"))
        r.failed("a"); now = 5_999; assertFalse(r.due("a")); now = 6_000; assertTrue(r.due("a"))
    }

    @Test fun capsAtSixtySeconds() {
        val now = 0L
        val r = ChatRetry { now }
        repeat(10) { r.failed("a") }
        assertEquals(60_000L, r.nextDueAt())
    }

    @Test fun othersStayDue() {
        val r = ChatRetry { 0L }
        r.failed("a")
        assertTrue(r.due("b"))
    }

    @Test fun successClears() {
        val r = ChatRetry { 0L }
        r.failed("a"); r.succeeded("a")
        assertTrue(r.due("a")); assertNull(r.nextDueAt())
    }

    @Test fun chatsThatLeftAreDropped() {
        val r = ChatRetry { 0L }
        r.failed("gone"); r.failed("kept")
        r.retainOnly(setOf("kept"))
        assertTrue(r.due("gone"))
        assertEquals(2_000L, r.nextDueAt())
        r.retainOnly(emptySet())
        assertNull(r.nextDueAt())
    }

    /** A wait that ended while the pass was still running is still woken for, soon, not skipped. */
    @Test fun wakeIsNeverInThePast() {
        var now = 0L
        val r = ChatRetry { now }
        r.failed("a")
        now = 5_000
        assertEquals(6_000L, r.wakeAt())
        now = 0
        assertEquals(2_000L, r.wakeAt())
    }
}
