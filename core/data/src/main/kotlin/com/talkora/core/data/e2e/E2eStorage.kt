package com.talkora.core.data.e2e

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** This phone's own registration: who it belongs to, its number on the server, and its identity key (sealed). */
@Entity(tableName = "e2e_local", primaryKeys = ["key"])
internal data class E2eLocalRow(
    val key: Int = 0,
    val userId: String,
    val deviceId: Int,
    val registrationId: Int,
    val identity: ByteArray,
    val signedRotatedAt: Long,
)

/** Pre-keys of this phone: kind is pre, signed, kyber or kyber_last. Records are sealed. */
@Entity(tableName = "e2e_records", primaryKeys = ["kind", "id"])
internal data class E2eRecordRow(val kind: String, val id: Int, val record: ByteArray)

/** A session with one phone of someone (or another phone of mine). Sealed. */
@Entity(tableName = "e2e_sessions", primaryKeys = ["name", "device"])
internal data class E2eSessionRow(val name: String, val device: Int, val record: ByteArray)

/** The identity key last seen for one phone of someone. [changed] is set when it changed from an earlier one. */
@Entity(tableName = "e2e_identities", primaryKeys = ["name", "device"])
internal data class E2eIdentityRow(val name: String, val device: Int, val key: ByteArray, val changed: Boolean)

/** The key of an encrypted file, by where it is stored ("chat-media/..."). */
@Entity(tableName = "e2e_file_keys", primaryKeys = ["path"])
internal data class E2eFileKeyRow(val path: String, val key: ByteArray, val digest: ByteArray)

/** A scheduled encrypted message, kept here because the server has only its envelopes. */
@Entity(tableName = "e2e_outgoing", primaryKeys = ["id"], indices = [Index("conversationId")])
internal data class E2eOutgoingRow(val id: String, val conversationId: String, val content: String)

/** Blocking on purpose: libsignal calls its stores from inside its own functions. Never on the main thread. */
@Dao
internal interface E2eDao {
    @Query("SELECT * FROM e2e_local WHERE `key` = 0")
    fun local(): E2eLocalRow?

    @Upsert
    fun putLocal(row: E2eLocalRow)

    @Query("SELECT * FROM e2e_records WHERE kind = :kind AND id = :id")
    fun record(kind: String, id: Int): E2eRecordRow?

    @Query("SELECT * FROM e2e_records WHERE kind = :kind")
    fun records(kind: String): List<E2eRecordRow>

    @Query("SELECT MAX(id) FROM e2e_records WHERE kind = :kind")
    fun maxId(kind: String): Int?

    @Upsert
    fun putRecord(row: E2eRecordRow)

    @Upsert
    fun putRecords(rows: List<E2eRecordRow>)

    @Query("DELETE FROM e2e_records WHERE kind = :kind AND id = :id")
    fun removeRecord(kind: String, id: Int)

    @Query("SELECT * FROM e2e_sessions WHERE name = :name AND device = :device")
    fun session(name: String, device: Int): E2eSessionRow?

    @Query("SELECT device FROM e2e_sessions WHERE name = :name")
    fun sessionDevices(name: String): List<Int>

    @Upsert
    fun putSession(row: E2eSessionRow)

    @Query("DELETE FROM e2e_sessions WHERE name = :name AND device = :device")
    fun removeSession(name: String, device: Int)

    @Query("DELETE FROM e2e_sessions WHERE name = :name")
    fun removeSessions(name: String)

    @Query("SELECT * FROM e2e_identities WHERE name = :name AND device = :device")
    fun identity(name: String, device: Int): E2eIdentityRow?

    @Upsert
    fun putIdentity(row: E2eIdentityRow)

    @Query("SELECT * FROM e2e_file_keys WHERE path = :path")
    fun fileKey(path: String): E2eFileKeyRow?

    @Upsert
    fun putFileKeys(rows: List<E2eFileKeyRow>)

    @Query("SELECT * FROM e2e_outgoing WHERE id = :id")
    fun outgoing(id: String): E2eOutgoingRow?

    @Query("SELECT * FROM e2e_outgoing WHERE conversationId = :conversation")
    fun outgoingIn(conversation: String): List<E2eOutgoingRow>

    @Upsert
    fun putOutgoing(row: E2eOutgoingRow)

    @Query("DELETE FROM e2e_outgoing WHERE id = :id")
    fun removeOutgoing(id: String)

    @Query("DELETE FROM e2e_local")
    fun clearLocal()

    @Query("DELETE FROM e2e_records")
    fun clearRecords()

    @Query("DELETE FROM e2e_sessions")
    fun clearSessions()

    @Query("DELETE FROM e2e_identities")
    fun clearIdentities()
}

/**
 * Seals key material with a key that Android Keystore holds and never hands out, so a copy of the app's
 * database alone opens nothing.
 */
internal object Sealer {
    private const val ALIAS = "relay_e2e_v1"
    private const val IV = 12

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(plain)
    }

    fun open(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV) throw IllegalArgumentException("sealed payload too short")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV))
        return cipher.doFinal(sealed, IV, sealed.size - IV)
    }
}
