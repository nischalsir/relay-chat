package com.talkora.core.data

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

class SettingsSnapshotTest {
    private val all: (String, Any?) -> Boolean = { _, _ -> true }

    @Test
    fun everyValueKeepsItsType() {
        val values = listOf(true, 7, 9_000_000_000L, 1.15f, "ocean", setOf("b", "a"))
        values.forEach { value ->
            val back = SettingsSnapshot.decode(SettingsSnapshot.encode(value)!!)
            assertEquals(value, back)
            assertEquals(value::class, back!!::class)
        }
    }

    @Test
    fun secretsAndPhotosStayOnThePhone() {
        val noVault: (String, Any?) -> Boolean = { key, _ -> !key.startsWith("vault") }
        val noPhotos: (String, Any?) -> Boolean = { _, value -> !(value is String && value.contains("photo:")) }
        val snapshot = SettingsSnapshot.take(
            mapOf(
                "privacy_flags" to (mapOf("blockScreenshots" to true, "vaultHash" to "x", "vaultSalt" to "y") to noVault),
                "looks" to (mapOf("default" to "ocean|dots", "c1" to "ocean|photo:/data/x.jpg") to noPhotos),
            ),
        )
        val files = snapshot["files"]!!.jsonObject
        assertEquals(setOf("blockScreenshots"), files["privacy_flags"]!!.jsonObject.keys)
        assertEquals(setOf("default"), files["looks"]!!.jsonObject.keys)
    }

    @Test
    fun roundTripsThroughText() {
        val snapshot = SettingsSnapshot.take(mapOf("sounds" to (mapOf("message" to "pop") to all)))
        val parsed = SettingsSnapshot.parse(snapshot.toString())!!
        assertTrue(SettingsSnapshot.hasAny(parsed))
        assertEquals("pop", SettingsSnapshot.decode(parsed["files"]!!.jsonObject["sounds"]!!.jsonObject["message"]!!))
    }

    @Test
    fun emptyOrBrokenSavesRestoreNothing() {
        assertFalse(SettingsSnapshot.hasAny(SettingsSnapshot.take(mapOf("sounds" to (emptyMap<String, Any>() to all)))))
        assertNull(SettingsSnapshot.parse("not json"))
        assertFalse(SettingsSnapshot.hasAny(JsonObject(emptyMap())))
        assertNull(SettingsSnapshot.decode(SettingsSnapshot.parse("""{"t":"zz","v":1}""")!!))
    }
}
