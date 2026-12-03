package com.talkora.core.data.backup

import com.talkora.core.data.MessageRow
import com.talkora.core.data.RestoredRow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {
    private val salt = ByteArray(16) { it.toByte() }
    // Fewer rounds than the phone uses, to keep the test quick; the steps are the same.
    private fun stretch(pin: String, s: ByteArray = salt) = BackupCrypto.stretch(pin, s, iterations = 1000)

    @Test
    fun `the right PIN and the server's share open the key`() {
        val d = BackupCrypto.random(32)
        val share = BackupCrypto.random(32)
        val wrapped = BackupCrypto.seal(BackupCrypto.wrappingKey(stretch("123456"), share), d, BackupCrypto.wrapContext("u1"))
        val opened = BackupCrypto.open(BackupCrypto.wrappingKey(stretch("123456"), share), wrapped, BackupCrypto.wrapContext("u1"))
        assertArrayEquals(d, opened)
        assertEquals(60, wrapped.size)
    }

    @Test
    fun `a wrong PIN, a wrong share or another account cannot`() {
        val d = BackupCrypto.random(32)
        val share = BackupCrypto.random(32)
        val wrapped = BackupCrypto.seal(BackupCrypto.wrappingKey(stretch("123456"), share), d, BackupCrypto.wrapContext("u1"))
        assertThrows(Exception::class.java) {
            BackupCrypto.open(BackupCrypto.wrappingKey(stretch("123457"), share), wrapped, BackupCrypto.wrapContext("u1"))
        }
        assertThrows(Exception::class.java) {
            BackupCrypto.open(BackupCrypto.wrappingKey(stretch("123456"), BackupCrypto.random(32)), wrapped, BackupCrypto.wrapContext("u1"))
        }
        assertThrows(Exception::class.java) {
            BackupCrypto.open(BackupCrypto.wrappingKey(stretch("123456"), share), wrapped, BackupCrypto.wrapContext("u2"))
        }
    }

    @Test
    fun `the proof depends on the PIN and the salt, and is not the key`() {
        val p = BackupCrypto.proof(stretch("123456"))
        assertEquals(32, p.size)
        assertArrayEquals(p, BackupCrypto.proof(stretch("123456")))
        assertFalse(p.contentEquals(BackupCrypto.proof(stretch("654321"))))
        assertFalse(p.contentEquals(BackupCrypto.proof(stretch("123456", ByteArray(16)))))
        assertFalse(p.contentEquals(BackupCrypto.wrappingKey(stretch("123456"), ByteArray(32))))
    }

    @Test
    fun `a backup file opens with its key, for its account only, and not if changed`() {
        val d = BackupCrypto.random(32)
        val file = BackupCrypto.sealFile(d, "hello".toByteArray(), "u1")
        assertEquals("hello", BackupCrypto.openFile(d, file, "u1").toString(Charsets.UTF_8))
        assertThrows(Exception::class.java) { BackupCrypto.openFile(d, file, "u2") }
        assertThrows(Exception::class.java) { BackupCrypto.openFile(BackupCrypto.random(32), file, "u1") }
        val changed = file.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertThrows(Exception::class.java) { BackupCrypto.openFile(d, changed, "u1") }
        assertThrows(Exception::class.java) { BackupCrypto.openFile(d, "nope".toByteArray(), "u1") }
    }

    @Test
    fun `the same contents seal differently each time`() {
        val d = BackupCrypto.random(32)
        assertNotEquals(BackupCrypto.sealFile(d, "x".toByteArray(), "u").toList(), BackupCrypto.sealFile(d, "x".toByteArray(), "u").toList())
    }

    @Test
    fun `the phone's stretching is the slow kind`() {
        assertTrue(BackupCrypto.ITERATIONS >= 200_000)
    }
}

class BackupContentsTest {
    private fun row(id: String, type: String = "text", text: String? = "hi", encrypted: Boolean = true, unsent: Boolean = false,
                    hidden: Boolean = false, state: Int = MessageRow.STORED, expiresAt: Long? = null, media: String? = null) = MessageRow(
        id = id, conversationId = "c1", seq = 1, changeSeq = 1, senderId = "u1", type = type, text = text,
        replyToId = null, replySenderId = null, replyType = null, replyText = null, forwarded = false, reactions = "{}",
        sentAt = 0, edited = false, unsent = unsent, hidden = hidden, state = state, media = media, expiresAt = expiresAt,
        encrypted = encrypted,
    )

    @Test
    fun `readable encrypted messages are backed up`() {
        assertTrue(Backups.backs(row("a")))
        assertTrue(Backups.backs(row("b", type = "image", text = null, media = """{"path":"x"}""")))
    }

    @Test
    fun `nothing meant to vanish, nothing unreadable, nothing unsent and nothing the server has anyway`() {
        assertFalse("unsent", Backups.backs(row("a", unsent = true)))
        assertFalse("hidden", Backups.backs(row("a", hidden = true)))
        assertFalse("disappearing", Backups.backs(row("a", expiresAt = 5)))
        assertFalse("view once", Backups.backs(row("a", type = "image", media = """{"once":true,"path":"x"}""")))
        assertFalse("not opened here", Backups.backs(row("a", type = "encrypted", text = null)))
        assertFalse("still sending", Backups.backs(row("a", state = MessageRow.SENDING)))
        assertFalse("not encrypted", Backups.backs(row("a", encrypted = false)))
    }

    @Test
    fun `restored messages not shown yet stay in the next backup, and this phone's own copy wins`() {
        val contents = Backups.contents(
            user = "u1", now = 7,
            rows = listOf(row("a", text = "mine"), row("gone", unsent = true)),
            restored = listOf(
                RestoredRow("a", "c1", "text", "old", null, null),
                RestoredRow("b", "c1", "text", "from before", null, null),
            ),
            nicknames = mapOf("c1" to "Bro"),
        )
        assertEquals(mapOf("a" to "mine", "b" to "from before"), contents.messages.associate { it.id to it.text })
        assertEquals(mapOf("c1" to "Bro"), contents.nicknames)
    }

    @Test
    fun `a backup reads back as written`() {
        val contents = Backups.contents("u1", 7, listOf(row("a", text = "नमस्ते 👋")), emptyList(), emptyMap())
        val back = Backups.decode(Backups.encode(contents))
        assertEquals(contents, back)
        assertEquals("u1", back.user)
    }
}
