package com.talkora.core.data

import com.talkora.core.contracts.PackKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PackJsonTest {
    private val id = "6f1f2c3a-1b2c-4d5e-8f90-123456789abc"

    @Test
    fun `a sticker pack keeps only files inside its own folder`() {
        val packs = PackJson.list(
            """[{"id":"$id","kind":"stickers","name":"Christmas","description":"","verifiedOnly":false,"version":3,"size":300,
               "items":[{"path":"packs/$id/a.webp","size":100},{"path":"packs/other/b.webp","size":100},
                        {"path":"packs/$id/../../settings/qr.png","size":100},{"path":"avatars/x.webp","size":100}]}]""",
        )
        assertEquals(1, packs.size)
        val pack = packs.single()
        assertEquals(PackKind.STICKERS, pack.kind)
        assertEquals(3, pack.version)
        assertEquals(listOf("packs/$id/a.webp"), pack.files.map { it.path })
    }

    @Test
    fun `themes read their colours, and bad ones are skipped`() {
        val pack = PackJson.list(
            """[{"id":"$id","kind":"themes","name":"Holidays","verifiedOnly":true,"version":1,"size":0,
               "items":[{"id":"snow","name":"Snow","from":"#E53935","to":"#1E88E5","text":"#FFFFFF"},
                        {"id":"bad","name":"Bad","from":"red","to":"#1E88E5","text":"#FFFFFF"}]}]""",
        ).single()
        assertTrue(pack.verifiedOnly)
        assertEquals(1, pack.themes.size)
        val snow = pack.themes.single()
        assertEquals(0xFFE53935L, snow.from)
        assertEquals("#E53935", PackJson.hex(snow.from))
        assertEquals(0xFFFFFFFFL, snow.text)
    }

    @Test
    fun `unknown kinds and broken ids are dropped, and what a phone saves reads back the same`() {
        assertTrue(PackJson.list("""[{"id":"not-a-uuid","kind":"stickers","name":"x","items":[]}]""").isEmpty())
        assertTrue(PackJson.list("""[{"id":"$id","kind":"music","name":"x","items":[]}]""").isEmpty())
        assertTrue(PackJson.list("not json").isEmpty())

        val pack = PackJson.list(
            """[{"id":"$id","kind":"wallpapers","name":"Snow","description":"Winter","verifiedOnly":false,"version":2,"size":5,
               "items":[{"path":"packs/$id/w1.webp","size":5}]}]""",
        ).single()
        val again = PackJson.list("[" + PackJson.write(pack) + "]").single()
        assertEquals(pack, again)
        assertFalse(again.published.not())
    }

    @Test
    fun `a file is saved under the last part of its path`() {
        assertEquals("a.webp", packFileName("packs/$id/a.webp"))
    }

    @Test
    fun `a festival keeps its day, whether it repeats, and whether it greets by itself`() {
        val list = PackJson.occasions(
            """[{"id":"christmas","name":"Christmas","title":"Merry Christmas, {name}!","body":"Hi","icon":"christmas","live":true,
                "greetedAt":null,"nextAt":"2026-12-25T01:15:00+00:00","yearly":true,"auto":true,"packs":3},
               {"id":"teej","name":"Teej","title":"Happy Teej","body":"Hi","icon":null,"live":false,"greetedAt":null,
                "nextAt":null,"yearly":false,"auto":false,"packs":0},
               {"id":"old","name":"Old server","title":"T","body":"B","live":false,"packs":0}]""",
        )
        assertEquals(3, list.size)
        assertEquals(java.time.Instant.parse("2026-12-25T01:15:00Z").toEpochMilli(), list[0].nextAt)
        assertTrue(list[0].yearly)
        assertTrue(list[0].auto)
        assertEquals(null, list[1].nextAt)
        assertFalse(list[1].auto)
        // A server from before festival days: nothing set, and it still greets when switched on.
        assertEquals(null, list[2].nextAt)
        assertFalse(list[2].yearly)
        assertTrue(list[2].auto)
    }
}
