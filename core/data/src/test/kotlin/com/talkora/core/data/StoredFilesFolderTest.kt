package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class StoredFilesFolderTest {
    private val cache = Files.createTempDirectory("cache").toFile()
    private val kept = Files.createTempDirectory("files").toFile()
    private val home = FileHome(cache, kept)

    @Test
    fun `chat files are kept where Android never clears them`() {
        assertTrue(home.fileFor("chat-media/c/s/m/photo").startsWith(kept))
    }

    @Test
    fun `profile photos stay in the cache`() {
        assertTrue(home.fileFor("avatars/u/photo.webp").startsWith(cache))
    }

    @Test
    fun `a chat file downloaded by an older version is found and moved`() {
        val path = "chat-media/c/s/m/photo"
        val old = cache.resolve("stored").resolve(home.fileFor(path).name).apply { parentFile?.mkdirs(); writeText("old") }

        val found = home.kept(path)

        assertEquals("old", found?.readText())
        assertTrue(found!!.startsWith(kept))
        assertFalse(old.exists())
    }

    @Test
    fun `on the first start every older chat file named in a message moves, without waiting to be looked at`() {
        val c = "11111111-1111-1111-1111-111111111111"
        val photo = "$c/$c/$c/f1"
        val thumb = "$c/$c/$c/thumb.jpg"
        val picture = "$c/$c/$c/preview.jpg"
        val stored = cache.resolve("stored").apply { mkdirs() }
        listOf(photo, thumb, picture).forEach { stored.resolve(home.fileFor("chat-media/$it").name).writeText(it) }
        val avatar = stored.resolve(home.fileFor("avatars/u/photo.webp").name).apply { writeText("me") }

        home.settle(listOf(
            """{"path":"$photo","thumbPath":"$thumb","mimeType":"image/jpeg"}""",
            """{"url":"https://example.com","image_path":"$picture"}""",
        ), startedAt = System.currentTimeMillis())

        listOf(photo, thumb, picture).forEach {
            assertEquals(it, kept.resolve("media").resolve(home.fileFor("chat-media/$it").name).readText())
        }
        assertTrue("profile photos stay", avatar.exists())
    }

    @Test
    fun `downloads cut off when the app was closed are cleared`() {
        val media = kept.resolve("media").apply { mkdirs() }
        val part = File.createTempFile("part", null, media)
        val open = File.createTempFile("open", null, media)
        val photo = home.fileFor("chat-media/c/s/m/photo").apply { writeText("kept") }

        val fresh = File.createTempFile("part", null, media)
        part.setLastModified(1_000); open.setLastModified(1_000)

        home.settle(emptyList(), startedAt = 2_000_000)

        assertTrue("a download begun since start is left alone", fresh.exists())
        assertFalse(part.exists())
        assertFalse(open.exists())
        assertTrue(photo.exists())
    }

    @Test
    fun `nothing kept is nothing`() {
        assertNull(home.kept("chat-media/c/s/m/none"))
    }

    @Test
    fun `a file the server no longer has is remembered as gone`() {
        val path = "chat-media/c/s/m/photo"
        assertFalse(home.gone(path))
        home.markGone(path)
        assertTrue(home.gone(path))
    }
}
