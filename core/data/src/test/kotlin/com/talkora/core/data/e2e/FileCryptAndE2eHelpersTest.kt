package com.talkora.core.data.e2e

import com.talkora.core.data.MessageRow
import com.talkora.core.data.millis
import com.talkora.core.data.noticeText
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

class FileCryptAndE2eHelpersTest {

    @Test
    fun fileCrypt_encryptDecryptRoundTrip() {
        val dir = Files.createTempDirectory("filecrypt_test").toFile()
        try {
            val plain = File(dir, "plain.bin")
            val sealed = File(dir, "sealed.bin")
            val opened = File(dir, "opened.bin")
            val payload = ByteArray(150_000) { i -> ((i * 31) and 0xFF).toByte() }
            plain.writeBytes(payload)

            val key = FileCrypt.encrypt(plain, sealed)
            assertEquals(64, key.key.size)
            assertEquals(32, key.digest.size)
            assertTrue(sealed.length() > payload.size)

            FileCrypt.decrypt(sealed, opened, key)
            assertArrayEquals(payload, opened.readBytes())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun fileCrypt_rejectsWrongKeyAndTamperedCiphertext() {
        val dir = Files.createTempDirectory("filecrypt_tamper").toFile()
        try {
            val plain = File(dir, "plain.txt").apply { writeText("Relay end-to-end encrypted attachment") }
            val sealed = File(dir, "sealed.bin")
            val opened = File(dir, "opened.txt")
            val key = FileCrypt.encrypt(plain, sealed)

            val wrongMacKey = FileKey(key.key.copyOf().also { it[32] = (it[32].toInt() xor 0xFF).toByte() }, key.digest)
            val wrongMacFailed = runCatching { FileCrypt.decrypt(sealed, opened, wrongMacKey) }.exceptionOrNull()
            assertTrue(wrongMacFailed is IOException)

            val wrongAesKey = FileKey(key.key.copyOf().also { it[0] = (it[0].toInt() xor 0xFF).toByte() }, key.digest)
            val wrongAesFailed = runCatching { FileCrypt.decrypt(sealed, opened, wrongAesKey) }.exceptionOrNull()
            assertTrue(wrongAesFailed is java.security.GeneralSecurityException)

            val bytes = sealed.readBytes()
            bytes[20] = (bytes[20].toInt() xor 0x01).toByte()
            sealed.writeBytes(bytes)
            val tamperedFailed = runCatching { FileCrypt.decrypt(sealed, opened, key) }.exceptionOrNull()
            assertTrue(tamperedFailed is IOException)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun e2eContentOf_preservesEncryptedLinkPreviewKeys() {
        val row = MessageRow(
            id = "m1",
            conversationId = "c1",
            seq = 1,
            changeSeq = 1,
            senderId = "u1",
            type = "text",
            text = "https://example.com",
            replyToId = null,
            replySenderId = null,
            replyType = null,
            replyText = null,
            forwarded = false,
            reactions = "{}",
            sentAt = 1_700_000_000_000L,
            edited = false,
            unsent = false,
            hidden = false,
            state = MessageRow.STORED,
            media = null,
            preview = """{"url":"https://example.com","title":"Ex","image_path":"p/1","image_key":"k1","image_digest":"d1","local_image":"file:///tmp/x"}""",
        )

        val content = E2e.contentOf(row)
        val preview = content["preview"]!!.jsonObject
        assertEquals("https://example.com", preview["url"]?.jsonPrimitive?.content)
        assertEquals("p/1", preview["image_path"]?.jsonPrimitive?.content)
        assertEquals("k1", preview["image_key"]?.jsonPrimitive?.content)
        assertEquals("d1", preview["image_digest"]?.jsonPrimitive?.content)
        assertNull(preview["local_image"])
    }

    @Test
    fun millis_parsesPostgresShortOffsetAndIsoZ() {
        val z = millis("2026-12-04T15:00:00Z")
        val pg = millis("2026-12-04 15:00:00+00")
        val full = millis("2026-12-04T15:00:00+00:00")
        assertEquals(z, pg)
        assertEquals(z, full)
        assertNotEquals(0L, z)
    }

    @Test
    fun noticeText_formatsDisappearAndGroupEvents() {
        assertEquals("Alex set messages to disappear after 7 days", noticeText("disappear:604800", "Alex"))
        assertEquals("Turned off disappearing messages", noticeText("disappear:0", null))
        assertEquals("Sam added you", noticeText("""group:{"k":"added","user":"me","name":"Nischal"}""", "Sam", me = "me"))
    }
}
