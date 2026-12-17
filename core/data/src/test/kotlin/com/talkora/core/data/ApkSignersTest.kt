package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ApkSignersTest {
    private val relay = "14abc626"
    private val other = "deadbeef"

    @Test
    fun `the same key is fine`() {
        assertEquals(ApkSigners.Verdict.SAME, ApkSigners.compare(setOf(relay), setOf(relay)))
    }

    @Test
    fun `sharing one key is enough when a phone reports extra ones`() {
        assertEquals(ApkSigners.Verdict.SAME, ApkSigners.compare(setOf(relay, other), setOf(relay)))
        assertEquals(ApkSigners.Verdict.SAME, ApkSigners.compare(setOf(relay), setOf(other, relay)))
    }

    @Test
    fun `a download whose key the phone cannot read is left to Android`() {
        assertEquals(ApkSigners.Verdict.UNREADABLE, ApkSigners.compare(emptySet(), setOf(relay)))
        assertEquals(ApkSigners.Verdict.UNREADABLE, ApkSigners.compare(setOf(relay), emptySet()))
    }

    @Test
    fun `a different key is refused`() {
        assertEquals(ApkSigners.Verdict.DIFFERENT, ApkSigners.compare(setOf(other), setOf(relay)))
    }
}
