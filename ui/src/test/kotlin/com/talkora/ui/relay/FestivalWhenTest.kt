package com.talkora.ui.relay

import com.talkora.core.contracts.Occasion
import com.talkora.ui.packs.festivalWhen
import com.talkora.ui.packs.greetingPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class FestivalWhenTest {
    private val zone = ZoneId.of("Asia/Kathmandu")
    private fun festival(at: String?, yearly: Boolean = false, greeted: String? = null) = Occasion(
        id = "x", name = "X", title = "T", body = "B", icon = null, live = false,
        greetedAt = greeted?.let { Instant.parse(it).toEpochMilli() }, packs = 0,
        nextAt = at?.let { Instant.parse(it).toEpochMilli() }, yearly = yearly,
    )

    @Test
    fun `no day means it needs one`() {
        assertNull(festivalWhen(festival(null), Instant.parse("2026-12-10T00:00:00Z"), zone))
    }

    @Test
    fun `a day ahead says how far off it is`() {
        val text = festivalWhen(festival("2026-12-25T01:15:00Z"), Instant.parse("2026-12-10T06:00:00Z"), zone)!!
        assertTrue(text, text.startsWith("Fri 25 Dec, 7:00"))
        assertTrue(text, text.endsWith("in 15 days"))
    }

    @Test
    fun `a moon festival already greeted needs next year's day`() {
        assertNull(festivalWhen(festival("2026-12-30T01:15:00Z", greeted = "2026-12-30T01:16:00Z"), Instant.parse("2026-12-31T00:00:00Z"), zone))
    }

    @Test
    fun `the preview puts a name where the name goes`() {
        assertEquals("Merry Christmas, Aarav!", greetingPreview("Merry Christmas, {name}!"))
    }
}
