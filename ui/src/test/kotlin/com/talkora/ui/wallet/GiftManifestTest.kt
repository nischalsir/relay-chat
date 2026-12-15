package com.talkora.ui.wallet

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Checks the bundled gift art: every listed file exists, matches its hash, and agrees with the catalogue. */
class GiftManifestTest {
    private val assets = File("src/main/assets")
    private val manifest = JSONObject(File(assets, "gifts/manifest.json").readText())
    private val gifts = (0 until manifest.getJSONArray("gifts").length()).map { manifest.getJSONArray("gifts").getJSONObject(it) }

    private fun sha16(f: File): String =
        MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }.take(16)

    @Test
    fun `eighteen finished gifts cover every tier`() {
        assertEquals(18, gifts.size)
        assertEquals(GiftTier.entries.map { it.key }.toSet(), gifts.map { it.getString("tier") }.toSet())
        assertEquals(gifts.size, gifts.map { it.getString("id") }.toSet().size)
    }

    @Test
    fun `every file is bundled and matches its hash`() {
        assertTrue(File(assets, manifest.getString("ibl")).length() > 0)
        gifts.forEach { g ->
            val art = File(assets, g.getString("art"))
            assertTrue(art.path, art.isFile)
            assertEquals(art.path, g.getString("hash"), sha16(art))
            assertTrue(File(assets, g.getString("preview")).isFile)
            assertFalse("gifts are silent", g.has("sound"))
            assertTrue(g.getString("type") in setOf("lottie", "glb"))
            assertFalse(g.getString("license").isBlank())
        }
    }

    @Test
    fun `prices and tiers agree with the catalogue`() {
        gifts.forEach { g ->
            val id = g.getString("id")
            val known = RelayGifts.byId(id)
            assertNotNull(id, known)
            known!!
            assertEquals(id, known.stars, g.getLong("price"))
            assertEquals(id, GiftTier.of(g.getLong("price")).key, g.getString("tier"))
            assertEquals(id, known.category.key, g.getString("category"))
        }
    }

    /** The JSON chunk of a binary glTF file. */
    private fun glbJson(f: File): JSONObject {
        val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(0x46546C67, b.getInt(0)) // "glTF"
        val length = b.getInt(12)
        return JSONObject(String(f.readBytes(), 20, length, Charsets.UTF_8))
    }

    @Test
    fun `blender models have entry, main and exit clips`() {
        val withClips = gifts.filter { it.has("clips_ms") }
        assertEquals(
            setOf(
                "blooming_rose", "moon_rocket", "diamond_ring", "heartbeat", "chiya", "momo", "candy", "hello_wave",
                "helicopter", "private_jet", "flying_dragon", "milky_way",
                "little_heart", "butterfly", "party_cake", "royal_crown",
            ),
            withClips.map { it.getString("id") }.toSet(),
        )
        withClips.forEach { g ->
            val anims = glbJson(File(assets, g.getString("art"))).getJSONArray("animations")
            val names = (0 until anims.length()).map { anims.getJSONObject(it).optString("name") }.toSet()
            assertTrue(g.getString("id"), names.containsAll(listOf("entry", "main", "exit")))
            val clips = g.getJSONObject("clips_ms")
            assertTrue(g.getLong("duration_ms") >= clips.getLong("entry") + clips.getLong("main") + clips.getLong("exit"))
        }
    }

    @Test
    fun `downloaded models credit their author`() {
        listOf("little_heart", "butterfly", "party_cake", "royal_crown").forEach { id ->
            val g = gifts.first { it.getString("id") == id }
            assertTrue(id, g.getString("license").contains("CC BY 4.0"))
        }
    }

    @Test
    fun `premium and up are 3d models`() {
        gifts.filter { it.getString("tier") in setOf("premium", "legendary", "ultra") }.forEach {
            assertEquals(it.getString("id"), "glb", it.getString("type"))
        }
    }
}
