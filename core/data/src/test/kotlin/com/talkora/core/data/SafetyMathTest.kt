package com.talkora.core.data

import com.talkora.core.data.e2e.SafetyMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyMathTest {
    private fun key(n: Int) = ByteArray(33) { (it * 7 + n).toByte() }
    private val alice = listOf(key(1), key(2))
    private val bob = listOf(key(3))

    @Test
    fun `both people see the same 60 digits`() {
        val mine = SafetyMath.number("alice", alice, "bob", bob)
        val theirs = SafetyMath.number("bob", bob, "alice", alice)
        assertEquals(mine, theirs)
        assertEquals(60, mine.length)
        assertTrue(mine.all(Char::isDigit))
    }

    @Test
    fun `the order phones are listed in does not matter`() {
        assertEquals(SafetyMath.number("alice", alice, "bob", bob), SafetyMath.number("alice", alice.reversed(), "bob", bob))
    }

    @Test
    fun `a new, replaced or removed key changes it`() {
        val before = SafetyMath.number("alice", alice, "bob", bob)
        assertNotEquals(before, SafetyMath.number("alice", alice, "bob", bob + key(4)))
        assertNotEquals(before, SafetyMath.number("alice", alice, "bob", listOf(key(5))))
        assertNotEquals(before, SafetyMath.number("alice", alice.take(1), "bob", bob))
    }

    @Test
    fun `the same keys for someone else give a different number`() {
        assertNotEquals(SafetyMath.number("alice", alice, "bob", bob), SafetyMath.number("alice", alice, "carol", bob))
    }

    @Test
    fun `the QR code holds the number and nothing else is taken`() {
        val n = SafetyMath.number("alice", alice, "bob", bob)
        assertEquals(n, SafetyMath.fromQr(SafetyMath.qr(n)))
        assertNull(SafetyMath.fromQr("relay://add/bob"))
        assertNull(SafetyMath.fromQr("relay-safety:1:123"))
        assertNull(SafetyMath.fromQr("relay-safety:1:" + "x".repeat(60)))
    }
}
