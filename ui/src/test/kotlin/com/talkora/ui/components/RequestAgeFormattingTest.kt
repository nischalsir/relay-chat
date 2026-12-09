package com.talkora.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit

class RequestAgeFormattingTest {
    private val now = Instant.parse("2026-12-09T12:00:00Z")

    @Test
    fun `formats seconds, minutes, hours, days, weeks, months, and years`() {
        assertEquals("", Instant.EPOCH.formatRequestAge(now))
        assertEquals("Just now", now.minusSeconds(25).formatRequestAge(now))
        assertEquals("1m", now.minus(1, ChronoUnit.MINUTES).formatRequestAge(now))
        assertEquals("45m", now.minus(45, ChronoUnit.MINUTES).formatRequestAge(now))
        assertEquals("22h", now.minus(22, ChronoUnit.HOURS).formatRequestAge(now))
        assertEquals("1d", now.minus(1, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("6d", now.minus(6, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("1w", now.minus(7, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("4w", now.minus(28, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("1mo", now.minus(30, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("11mo", now.minus(350, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("1y", now.minus(365, ChronoUnit.DAYS).formatRequestAge(now))
        assertEquals("3y", now.minus(365L * 3 + 10, ChronoUnit.DAYS).formatRequestAge(now))
    }
}
