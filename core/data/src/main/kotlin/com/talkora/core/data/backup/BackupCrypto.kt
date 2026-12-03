package com.talkora.core.data.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * The keys of a chat backup.
 *
 * - D: a random key on the phone that encrypts the backup file.
 * - The PIN is stretched with the salt (PBKDF2). From that come the proof the server checks, and half of the key that
 *   wraps D. The other half is the server's random share, given back only for the right proof.
 *
 * So the file, and D as the server keeps it, can only be opened with both the PIN and the server's share.
 */
internal object BackupCrypto {
    const val ITERATIONS = 200_000
    private const val NONCE = 12
    private const val TAG_BITS = 128
    val MAGIC = "RLB1".toByteArray()
    private val random = SecureRandom()

    fun random(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun stretch(pin: String, salt: ByteArray, iterations: Int = ITERATIONS): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, iterations, 256)
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)

    /** What the server checks. It cannot be turned back into the stretched PIN. */
    fun proof(stretched: ByteArray) = hmac(stretched, "relay-backup-proof".toByteArray())

    /** The key that wraps D: the stretched PIN and the server's share together. */
    fun wrappingKey(stretched: ByteArray, share: ByteArray) = hmac(share, hmac(stretched, "relay-backup-key".toByteArray()))

    /** AES-256-GCM: nonce, then ciphertext and tag. [context] must match when opening. */
    fun seal(key: ByteArray, plain: ByteArray, context: ByteArray): ByteArray {
        val nonce = random(NONCE)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(context)
        return nonce + cipher.doFinal(plain)
    }

    /** Throws if the key is wrong or anything was changed. */
    fun open(key: ByteArray, sealed: ByteArray, context: ByteArray): ByteArray {
        require(sealed.size > NONCE) { "too short" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE))
        cipher.updateAAD(context)
        return cipher.doFinal(sealed, NONCE, sealed.size - NONCE)
    }

    fun wrapContext(user: String) = "relay-backup-wrap:$user".toByteArray()
    fun fileContext(user: String) = MAGIC + "relay-backup-file:$user".toByteArray()

    /** The backup file: a marker, then the sealed contents. */
    fun sealFile(d: ByteArray, contents: ByteArray, user: String): ByteArray = MAGIC + seal(d, contents, fileContext(user))

    fun openFile(d: ByteArray, file: ByteArray, user: String): ByteArray {
        require(file.size > MAGIC.size && file.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) { "not a Relay backup" }
        return open(d, file.copyOfRange(MAGIC.size, file.size), fileContext(user))
    }
}
