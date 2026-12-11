package com.talkora.core.data

import com.talkora.core.contracts.ConversationId
import android.content.Context
import com.talkora.core.contracts.AppSounds
import com.talkora.core.contracts.SoundRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class DeviceSounds(
    context: Context,
    soundsPrefs: String = "sounds",
    chatSoundsPrefs: String = "chat_sounds",
) : SoundRepository, ReloadsSettings {
    private val store = context.getSharedPreferences(soundsPrefs, Context.MODE_PRIVATE)
    private val _message = MutableStateFlow(AppSounds.message(store.getString(MESSAGE, "").orEmpty()).id)
    private val _ringtone = MutableStateFlow(AppSounds.ringtone(store.getString(RINGTONE, "").orEmpty()).id)
    override val message: StateFlow<String> = _message
    override val ringtone: StateFlow<String> = _ringtone
    private val chatStore = context.getSharedPreferences(chatSoundsPrefs, Context.MODE_PRIVATE)
    private val _chats = MutableStateFlow(chatStore.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap())
    override val chats: StateFlow<Map<String, String>> = _chats

    override fun reload() {
        _message.value = AppSounds.message(store.getString(MESSAGE, "").orEmpty()).id
        _ringtone.value = AppSounds.ringtone(store.getString(RINGTONE, "").orEmpty()).id
        _chats.value = chatStore.all.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }.toMap()
    }

    @Synchronized
    override fun setChat(conversation: ConversationId, id: String?) {
        chatStore.edit().apply { if (id == null) remove(conversation.value) else putString(conversation.value, id) }.apply()
        _chats.value = if (id == null) _chats.value - conversation.value else _chats.value + (conversation.value to id)
    }

    override fun setMessage(id: String) {
        store.edit().putString(MESSAGE, id).apply()
        _message.value = id
    }

    override fun setRingtone(id: String) {
        store.edit().putString(RINGTONE, id).apply()
        _ringtone.value = id
    }

    /** Part of signing out. */
    @Synchronized
    fun clear() {
        store.edit().clear().apply()
        chatStore.edit().clear().apply()
        _message.value = AppSounds.message("").id
        _ringtone.value = AppSounds.ringtone("").id
        _chats.value = emptyMap()
    }

    private companion object {
        const val MESSAGE = "message"
        const val RINGTONE = "ringtone"
    }
}
