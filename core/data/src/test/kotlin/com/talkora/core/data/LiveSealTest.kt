package com.talkora.core.data

import com.talkora.core.contracts.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LiveSealTest {
    private val place = Place(27.7172, 85.3240, 12)

    @Test
    fun opensWithItsKeyAndMessage() {
        val key = LiveSeal.newKey()
        val sealed = LiveSeal.seal(key, "m1", place, 1_000L)
        assertEquals(place, LiveSeal.open(key, "m1", sealed))
    }

    @Test
    fun anotherKeyOrMessageCannotOpenIt() {
        val key = LiveSeal.newKey()
        val sealed = LiveSeal.seal(key, "m1", place, 1_000L)
        assertNull(LiveSeal.open(LiveSeal.newKey(), "m1", sealed))
        assertNull(LiveSeal.open(key, "m2", sealed))
    }

    @Test
    fun aChangedSealIsRefused() {
        val key = LiveSeal.newKey()
        val sealed = LiveSeal.seal(key, "m1", place, 1_000L)
        val flipped = sealed.toCharArray().also { it[20] = if (it[20] == 'A') 'B' else 'A' }.concatToString()
        assertNull(LiveSeal.open(key, "m1", flipped))
    }

    @Test
    fun theSameMoveSealsDifferentlyEachTime() {
        val key = LiveSeal.newKey()
        assertNotEquals(LiveSeal.seal(key, "m1", place, 1L), LiveSeal.seal(key, "m1", place, 1L))
    }
}
