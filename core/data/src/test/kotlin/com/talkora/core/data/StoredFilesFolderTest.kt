package com.talkora.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
        val old = cache.resolve("stored").resolve(home.fileFor(path).name).apply { parentFile.mkdirs(); writeText("old") }

        val found = home.kept(path)

        assertEquals("old", found?.readText())
        assertTrue(found!!.startsWith(kept))
        assertFalse(old.exists())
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
