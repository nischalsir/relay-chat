package com.talkora.ui.profile

import android.content.Context
import com.talkora.core.contracts.AppWindow

/** Local privacy flags for screenshot blocking (FLAG_SECURE) and Secret Vault code for hidden locked chats. */
object PrivacyFlags {
    private const val PREFS = "privacy_flags"
    private const val KEY_SCREENSHOTS = "blockScreenshots"
    private const val KEY_VAULT_CODE = "vaultCode"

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

    fun vaultCode(context: Context): String = prefs(context).getString(KEY_VAULT_CODE, "").orEmpty()

    fun setVaultCode(context: Context, code: String?) {
        val clean = code?.trim().orEmpty().take(12)
        prefs(context).edit().putString(KEY_VAULT_CODE, clean).apply()
    }

    fun isLockedHidden(context: Context): Boolean = vaultCode(context).length >= 4

    fun matchesVaultCode(context: Context, query: String): Boolean {
        val saved = vaultCode(context)
        return saved.length >= 4 && query.trim() == saved
    }
}
