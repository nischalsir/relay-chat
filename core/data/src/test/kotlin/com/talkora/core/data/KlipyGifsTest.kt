package com.talkora.core.data

import com.talkora.core.contracts.GifKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The shapes follow KLIPY's documented search responses. */
class KlipyGifsTest {
    private fun f(url: String, w: Int, h: Int) = """{"url":"$url","width":$w,"height":$h,"size":100}"""

    private val gifs = """
        {"result":true,"data":{"data":[
          {"id":1,"slug":"happy-dance","title":"Happy Dance","type":"gif","file":{
            "hd":{"gif":${f("https://static.klipy.com/hd.gif", 480, 270)},"webp":${f("https://static.klipy.com/hd.webp", 480, 270)}},
            "md":{"gif":${f("https://static.klipy.com/md.gif", 320, 180)},"webp":${f("https://static.klipy.com/md.webp", 320, 180)}},
            "sm":{"gif":${f("https://static.klipy.com/sm.gif", 220, 124)},"webp":${f("https://static.klipy.com/sm.webp", 220, 124)}}}},
          {"id":2,"type":"ad","file":{"md":{"webp":${f("https://ads.example.com/a.webp", 300, 250)}}}},
          {"id":3,"slug":"broken","type":"gif","file":{"md":{"webp":{"url":"http://insecure.example.com/x.webp","width":10,"height":10}}}},
          {"id":4,"slug":"only-hd","type":"gif","file":{"hd":{"webp":${f("https://static.klipy.com/only.webp", 200, 400)}}}}
        ],"current_page":1,"per_page":24,"has_next":true}}
    """.trimIndent()

    @Test
    fun picksMediumToSendAndSmallToChoose() {
        val page = KlipyGifs.parse(GifKind.GIF, gifs, animated = true)
        assertTrue(page.hasNext)
        assertEquals(listOf("happy-dance", "only-hd"), page.items.map { it.slug })
        val first = page.items.first()
        assertEquals("https://static.klipy.com/md.webp", first.url)
        assertEquals("https://static.klipy.com/md.gif", first.gifUrl)
        assertEquals(320, first.width)
        assertEquals(180, first.height)
        assertEquals("https://static.klipy.com/sm.webp", first.previewUrl)
        assertEquals("Happy Dance", first.title)
        // With only one size, it is used for both.
        assertEquals("https://static.klipy.com/only.webp", page.items[1].previewUrl)
    }

    @Test
    fun olderPhonesGetGifs() {
        val first = KlipyGifs.parse(GifKind.GIF, gifs, animated = false).items.first()
        assertEquals("https://static.klipy.com/md.gif", first.url)
        assertNull(first.gifUrl)
    }

    @Test
    fun memesAreStill() {
        val memes = """{"result":true,"data":{"data":[{"id":9,"slug":"3-am","title":"3 Am","type":"static-meme","file":{
            "md":{"png":${f("https://static.klipy.com/m.png", 498, 467)},"webp":${f("https://static.klipy.com/m.webp", 498, 467)}},
            "sm":{"webp":${f("https://static.klipy.com/ms.webp", 220, 206)}}}}],"has_next":false}}"""
        val page = KlipyGifs.parse(GifKind.MEME, memes, animated = true)
        assertFalse(page.hasNext)
        val meme = page.items.single()
        assertEquals(GifKind.MEME, meme.kind)
        assertEquals("https://static.klipy.com/m.webp", meme.url)
        assertNull(meme.gifUrl)
    }

    @Test
    fun nonsenseGivesNothing() {
        assertTrue(KlipyGifs.parse(GifKind.STICKER, """{"result":false,"errors":{"message":["bad"]}}""", true).items.isEmpty())
    }
}
