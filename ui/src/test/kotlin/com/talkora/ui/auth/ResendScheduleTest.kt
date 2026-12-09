package com.talkora.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random

class ResendScheduleTest {
    private val zone = ZoneOffset.UTC
    private val t0 = Instant.parse("2026-12-09T10:00:00Z").toEpochMilli()

    @Test
    fun `resend ladder progresses 1m, 5m, 30m, 1h, then tomorrow`() {
        val s1 = ResendSchedule.afterSend(null, t0)
        assertEquals(1, s1.sends)
        assertFalse(ResendSchedule.canSend(s1, t0 + 30_000, zone))
        assertEquals("Resend code (30s)", ResendSchedule.label(s1, t0 + 30_000, zone))
        assertTrue(ResendSchedule.canSend(s1, t0 + 60_000, zone))
        assertEquals("Resend code", ResendSchedule.label(s1, t0 + 60_000, zone))

        val s2 = ResendSchedule.afterSend(s1, t0)
        assertEquals("Resend code (4:59)", ResendSchedule.label(s2, t0 + 1_000, zone))

        val s3 = ResendSchedule.afterSend(s2, t0)
        assertEquals("Resend code (30:00)", ResendSchedule.label(s3, t0, zone))

        val s4 = ResendSchedule.afterSend(s3, t0)
        assertEquals("Resend code (1:00:00)", ResendSchedule.label(s4, t0, zone))

        val s5 = ResendSchedule.afterSend(s4, t0)
        assertEquals("Try again tomorrow", ResendSchedule.label(s5, t0 + 3_600_000, zone))
    }

    @Test
    fun `welcome conversation picker never repeats last index`() {
        val rng = Random(42)
        for (last in WelcomeConversations.all.indices) {
            repeat(20) {
                assertNotEquals(last, WelcomeConversations.pickIndex(last, rng))
            }
        }
    }
}
