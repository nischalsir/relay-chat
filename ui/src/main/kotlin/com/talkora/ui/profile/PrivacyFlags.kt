package com.talkora.ui.profile

import android.content.Context
import android.util.Base64
import com.talkora.core.contracts.AppWindow
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Local privacy flags: screenshot blocking (FLAG_SECURE) and the secret code for hidden locked chats.
 * The code is kept only as a salted hash, so it can be checked but never shown again (like WhatsApp's).
 */
object PrivacyFlags {
    private const val PREFS = "privacy_flags"
    private const val KEY_SCREENSHOTS = "blockScreenshots"
    /** Older versions kept the code itself; it is hashed and removed on first read. */
    private const val KEY_VAULT_CODE_PLAIN = "vaultCode"
    private const val KEY_VAULT_HASH = "vaultHash"
    private const val KEY_VAULT_SALT = "vaultSalt"
    const val MIN_CODE = 4
    const val MAX_CODE = 12

    private fun prefs(context: Context): android.content.SharedPreferences {
        val slot = context.getSharedPreferences("account_vault", Context.MODE_PRIVATE)
            .getString("active_slot", "default")
            .orEmpty()
        val name = if (slot.isBlank() || slot == "default") PREFS else "${PREFS}_$slot"
        return context.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    fun blockScreenshots(context: Context): Boolean = prefs(context).getBoolean(KEY_SCREENSHOTS, false)

    fun setBlockScreenshots(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCREENSHOTS, enabled).apply()
        AppWindow.blockScreenshots.value = enabled
    }

    private fun hash(code: String, salt: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest((salt + ":" + code.trim()).toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun migrate(context: Context) {
        val p = prefs(context)
        val plain = p.getString(KEY_VAULT_CODE_PLAIN, null) ?: return
        p.edit().remove(KEY_VAULT_CODE_PLAIN).apply()
        if (plain.trim().length >= MIN_CODE && p.getString(KEY_VAULT_HASH, null) == null) setVaultCode(context, plain)
    }

    fun hasVaultCode(context: Context): Boolean {
        migrate(context)
        return prefs(context).getString(KEY_VAULT_HASH, null) != null
    }

    /** Null or blank turns hidden locked chats off. */
    fun setVaultCode(context: Context, code: String?) {
        val clean = code?.trim().orEmpty().take(MAX_CODE)
        val p = prefs(context).edit().remove(KEY_VAULT_CODE_PLAIN)
        if (clean.length < MIN_CODE) {
            p.remove(KEY_VAULT_HASH).remove(KEY_VAULT_SALT).apply()
            return
        }
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }.let { Base64.encodeToString(it, Base64.NO_WRAP) }
        p.putString(KEY_VAULT_SALT, salt).putString(KEY_VAULT_HASH, hash(clean, salt)).apply()
    }

    fun isLockedHidden(context: Context): Boolean = hasVaultCode(context)

    fun matchesVaultCode(context: Context, query: String): Boolean {
        val q = query.trim()
        if (q.length < MIN_CODE || q.length > MAX_CODE || !hasVaultCode(context)) return false
        val p = prefs(context)
        val salt = p.getString(KEY_VAULT_SALT, null) ?: return false
        val saved = p.getString(KEY_VAULT_HASH, null) ?: return false
        return MessageDigest.isEqual(hash(q, salt).toByteArray(), saved.toByteArray())
    }
}
