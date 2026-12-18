package com.talkora.ui.chats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ChannelPageTextTest {
    private val at = Instant.parse("2026-12-20T10:00:00Z")
    private fun before(d: Duration) = countdownText(at, at.minus(d))

    @Test fun moreThanADayShowsDaysAndHours() =
        assertEquals("2d 04h", before(Duration.ofDays(2).plusHours(4).plusMinutes(12).plusSeconds(30)))

    @Test fun moreThanAnHourShowsHoursAndMinutes() = assertEquals("4h 12m", before(Duration.ofHours(4).plusMinutes(12)))

    @Test fun underAnHourShowsMinutesAndSeconds() = assertEquals("12m 05s", before(Duration.ofMinutes(12).plusSeconds(5)))

    @Test fun forADayItIsHappening() {
        assertEquals("Happening now", countdownText(at, at))
        assertEquals("Happening now", countdownText(at, at.plus(Duration.ofHours(23))))
    }

    @Test fun thenItIsGone() = assertNull(countdownText(at, at.plus(Duration.ofHours(24)).plusSeconds(1)))
}
