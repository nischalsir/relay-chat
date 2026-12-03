package com.talkora.core.calling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedSignalsTest {
    private val key = SealedSignals.newKey()
    private val offer = "v=0\r\na=fingerprint:sha-256 AB:CD:EF\r\n"

    @Test
    fun `sealed setup opens with the key and hides the words`() {
        val sealed = SealedSignals.seal(key, "call-1", "offer", fromCaller = true, plain = offer, wrap = "{\"d\":1}")
        assertFalse("fingerprint" in sealed)
        val parsed = SealedSignals.parse(sealed)!!
        assertEquals("{\"d\":1}", parsed.wrap)
        assertEquals(offer, SealedSignals.open(key, "call-1", "offer", true, parsed.box))
    }

    @Test
    fun `old setup is recognised as not sealed`() {
        assertNull(SealedSignals.parse(offer))
        assertNull(SealedSignals.parse("[{\"sdp\":\"candidate:1\"}]"))
    }

    @Test
    fun `anything changed, moved or sent back does not open`() {
        val sealed = SealedSignals.parse(SealedSignals.seal(key, "call-1", "answer", fromCaller = false, plain = offer))!!.box
        fun refused(block: () -> Unit) = assertTrue(runCatching(block).isFailure)
        refused { SealedSignals.open(SealedSignals.newKey(), "call-1", "answer", false, sealed) }
        refused { SealedSignals.open(key, "call-2", "answer", false, sealed) }
        refused { SealedSignals.open(key, "call-1", "offer", false, sealed) }
        refused { SealedSignals.open(key, "call-1", "answer", true, sealed) }
        refused { SealedSignals.open(key, "call-1", "answer", false, sealed.copyOf().also { it[20] = (it[20] + 1).toByte() }) }
        refused { SealedSignals.open(key, "call-1", "answer", false, SealedSignals.parse("relay-e1:not json")!!.box) }
    }
}
