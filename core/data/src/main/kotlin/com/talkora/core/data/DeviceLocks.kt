package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.AppLockSetting
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.PrivacyLocks
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class DeviceLocks(context: Context, prefsName: String = "locks") : PrivacyLocks, ReloadsSettings {
    private val store = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val _app = MutableStateFlow(AppLockSetting(store.getBoolean(ENABLED, false), store.getLong(AFTER, 0)))
    private val _chats = MutableStateFlow(store.getStringSet(CHATS, emptySet()).orEmpty().toSet())
    override val app: StateFlow<AppLockSetting> = _app
    override val chats: StateFlow<Set<String>> = _chats

    override fun reload() {
        _app.value = AppLockSetting(store.getBoolean(ENABLED, false), store.getLong(AFTER, 0))
        _chats.value = store.getStringSet(CHATS, emptySet()).orEmpty().toSet()
    }

    override fun setApp(setting: AppLockSetting) {
        store.edit().putBoolean(ENABLED, setting.enabled).putLong(AFTER, setting.afterMs).apply()
        _app.value = setting
    }

    @Synchronized
    override fun setChatLocked(id: ConversationId, locked: Boolean) {
        val next = if (locked) _chats.value + id.value else _chats.value - id.value
        store.edit().putStringSet(CHATS, next).apply()
        _chats.value = next
    }

    /** Part of signing out. */
    @Synchronized
    fun clear() {
        store.edit().clear().apply()
        _app.value = AppLockSetting(false, 0)
        _chats.value = emptySet()
    }

    private companion object {
        const val ENABLED = "app"
        const val AFTER = "after"
        const val CHATS = "chats"
    }
}
