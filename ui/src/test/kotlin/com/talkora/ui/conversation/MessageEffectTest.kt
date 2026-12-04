package com.talkora.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MessageEffectTest {
    @Test
    fun `effect round-trips and the text reads clean`() {
        val sent = MessageEffect.encode("Happy birthday!  ", MessageEffect.CONFETTI)
        assertEquals(MessageEffect.CONFETTI, MessageEffect.of(sent))
        assertEquals("Happy birthday!", MessageEffect.strip(sent))
    }

    @Test
    fun `a plain emoji at the end is not an effect`() {
        assertNull(MessageEffect.of("love you ❤️"))
        assertNull(MessageEffect.of("love you\n❤️"))
        assertEquals("love you ❤️", MessageEffect.strip("love you ❤️"))
    }
}
