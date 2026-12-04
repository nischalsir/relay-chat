package com.talkora.core.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.jan.supabase.auth.SessionManager
import io.github.jan.supabase.auth.exception.NoSessionFoundException
import io.github.jan.supabase.auth.user.UserSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small private values that must survive restarts. */
internal interface SecureStore {
    suspend fun get(name: String): String?
    suspend fun put(name: String, value: String)
    suspend fun clear()
}

/** Values are encrypted with a key that never leaves the Android Keystore. */
internal class KeystoreSecureStore(context: Context, prefsName: String = "secure") : SecureStore {
    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    override suspend fun get(name: String): String? = withContext(Dispatchers.IO) {
        val stored = prefs.getString(name, null) ?: return@withContext null
        try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.updateAAD(name.toByteArray())
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES))
        } catch (_: GeneralSecurityException) {
            forget(name) // The key was lost, for example after a restore: the user signs in again.
        } catch (_: IllegalArgumentException) {
            forget(name)
        }
    }

    override suspend fun put(name: String, value: String) {
        withContext(Dispatchers.IO) {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(name.toByteArray())
            val bytes = cipher.iv + cipher.doFinal(value.toByteArray())
            prefs.edit().putString(name, Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        }
    }

    override suspend fun clear() {
        withContext(Dispatchers.IO) { prefs.edit().clear().commit() }
    }

    private fun forget(name: String): String? {
        prefs.edit().remove(name).commit()
        return null
    }

    @Synchronized
    private fun key(): SecretKey {
        val keystore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (keystore.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val ALIAS = "talkora.secure"
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

internal class StoredSessionManager(private val store: SecureStore) : SessionManager {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    override suspend fun saveSession(session: UserSession) =
        store.put(SESSION, json.encodeToString(UserSession.serializer(), session))

    override suspend fun loadSession(): UserSession {
        val text = store.get(SESSION)?.takeIf { it.isNotEmpty() } ?: throw NoSessionFoundException()
        return json.decodeFromString(UserSession.serializer(), text)
    }

    override suspend fun deleteSession() = store.put(SESSION, "")

    private companion object {
        const val SESSION = "session"
    }
}
