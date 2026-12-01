package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.AppSounds
import com.talkora.core.contracts.SoundRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class DeviceSounds(context: Context) : SoundRepository {
    private val store = context.getSharedPreferences("sounds", Context.MODE_PRIVATE)
    private val _message = MutableStateFlow(AppSounds.message(store.getString(MESSAGE, "").orEmpty()).id)
    private val _ringtone = MutableStateFlow(AppSounds.ringtone(store.getString(RINGTONE, "").orEmpty()).id)
    override val message: StateFlow<String> = _message
    override val ringtone: StateFlow<String> = _ringtone

    override fun setMessage(id: String) {
        store.edit().putString(MESSAGE, id).apply()
        _message.value = id
    }

    override fun setRingtone(id: String) {
        store.edit().putString(RINGTONE, id).apply()
        _ringtone.value = id
    }

    private companion object {
        const val MESSAGE = "message"
        const val RINGTONE = "ringtone"
    }
}
