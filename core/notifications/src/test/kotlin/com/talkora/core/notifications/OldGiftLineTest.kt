package com.talkora.core.notifications

import com.talkora.core.contracts.GiftText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OldGiftLineTest {
    private fun gift(fields: String) = "[[RELAY_GIFT]]{\"id\":\"rose\",\"stars\":50,\"tx\":\"x\",$fields}"

    @Test
    fun `an old gift reads as one line, without its price`() {
        assertEquals("Gift: Rose 🌹", GiftText.line(gift("\"name\":\"Rose\",\"emoji\":\"🌹\"")))
        assertEquals("Gift: Rose ×3 🌹: for you", GiftText.line(gift("\"name\":\"Rose\",\"emoji\":\"🌹\",\"qty\":3,\"note\":\"for you\"")))
        assertEquals("Gift to Asha: Rose 🌹", GiftText.line(gift("\"name\":\"Rose\",\"emoji\":\"🌹\",\"toName\":\"Asha\"")))
    }

    @Test
    fun `a broken gift and an old Star sticker still read as words`() {
        assertEquals("🎁 Gift", GiftText.line("[[RELAY_GIFT]]{broken"))
        assertEquals("✨ Sticker", GiftText.line("[[RELAY_STAR_STICKER:golden_star]]"))
    }

    @Test
    fun `other messages are left alone`() {
        assertNull(GiftText.line("hello"))
        assertNull(GiftText.line("my gift: a rose"))
    }
}
