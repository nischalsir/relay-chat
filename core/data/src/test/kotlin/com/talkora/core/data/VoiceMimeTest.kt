package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceMimeTest {
    @Test
    fun `opus recordings say so, the rest stay aac`() {
        assertEquals("audio/ogg", voiceMime("4f1c.ogg"))
        assertEquals("audio/ogg", voiceMime("4F1C.OGG"))
        assertEquals("audio/mp4", voiceMime("4f1c.m4a"))
        assertEquals("audio/mp4", voiceMime(""))
    }
}
