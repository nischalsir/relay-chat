package com.talkora.core.data.e2e

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The key of one encrypted file (32 bytes to encrypt, 32 to check it) and a checksum of the whole encrypted file. */
internal class FileKey(val key: ByteArray, val digest: ByteArray) {
    val text get() = E2e.b64(key)
    val digestText get() = E2e.b64(digest)

    companion object {
        fun of(key: String?, digest: String?): FileKey? {
            if (key == null || digest == null) return null
            val rawKey = runCatching { E2e.unb64(key) }.getOrNull() ?: return null
            val rawDigest = runCatching { E2e.unb64(digest) }.getOrNull() ?: return null
            if (rawKey.size != 64 || rawDigest.size != 32) return null
            return FileKey(rawKey, rawDigest)
        }
    }
}

/**
 * Files are encrypted the way Signal encrypts attachments: AES-256-CBC with a random IV, then an HMAC-SHA256 over
 * the IV and the encrypted bytes. A fresh key for every file. Works in pieces, so a large video never has to fit in memory.
 */
internal object FileCrypt {
    private const val IV = 16
    private const val MAC = 32
    private val random = SecureRandom()

    fun encrypt(source: File, target: File): FileKey {
        val key = ByteArray(64).also(random::nextBytes)
        val iv = ByteArray(IV).also(random::nextBytes)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, 0, 32, "AES"), IvParameterSpec(iv))
        }
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, 32, 32, "HmacSHA256")) }
        val digest = MessageDigest.getInstance("SHA-256")
        target.outputStream().buffered().use { out ->
            fun write(bytes: ByteArray?) {
                if (bytes == null || bytes.isEmpty()) return
                out.write(bytes)
                digest.update(bytes)
            }
            mac.update(iv)
            write(iv)
            source.inputStream().buffered().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    val part = cipher.update(buffer, 0, n)
                    if (part != null) mac.update(part)
                    write(part)
                }
            }
            val last = cipher.doFinal()
            mac.update(last)
            write(last)
            write(mac.doFinal())
        }
        return FileKey(key, digest.digest())
    }

    /** Refuses a file that was changed on the way, or is not the one the message describes. */
    fun decrypt(source: File, target: File, key: FileKey) {
        if (key.key.size != 64 || key.digest.size != 32) throw IOException("invalid key")
        val length = source.length()
        if (length < IV + MAC + 16) throw IOException("too short")
        val digest = MessageDigest.getInstance("SHA-256")
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key.key, 32, 32, "HmacSHA256")) }
        val tag = ByteArray(MAC)
        // First the checks, then the decryption: nothing unchecked is ever written out.
        source.inputStream().buffered().use { input ->
            var left = length - MAC
            val buffer = ByteArray(64 * 1024)
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (n < 0) throw IOException("cut short")
                mac.update(buffer, 0, n)
                digest.update(buffer, 0, n)
                left -= n
            }
            var got = 0
            while (got < MAC) {
                val n = input.read(tag, got, MAC - got)
                if (n < 0) throw IOException("cut short")
                got += n
            }
            digest.update(tag)
        }
        if (!MessageDigest.isEqual(digest.digest(), key.digest)) throw IOException("not the file that was sent")
        if (!MessageDigest.isEqual(mac.doFinal(), tag)) throw IOException("changed on the way")
        source.inputStream().buffered().use { input ->
            val iv = ByteArray(IV)
            var ivRead = 0
            while (ivRead < IV) {
                val n = input.read(iv, ivRead, IV - ivRead)
                if (n < 0) throw IOException("cut short")
                ivRead += n
            }
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key.key, 0, 32, "AES"), IvParameterSpec(iv))
            }
            target.outputStream().buffered().use { out ->
                var left = length - IV - MAC
                val buffer = ByteArray(64 * 1024)
                while (left > 0) {
                    val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                    if (n < 0) throw IOException("cut short")
                    cipher.update(buffer, 0, n)?.let(out::write)
                    left -= n
                }
                out.write(cipher.doFinal())
            }
        }
    }
}
