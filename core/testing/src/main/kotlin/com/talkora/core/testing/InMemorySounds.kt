package com.talkora.core.testing

import com.talkora.core.contracts.SoundRepository
import kotlinx.coroutines.flow.MutableStateFlow

class InMemorySounds : SoundRepository {
    override val message = MutableStateFlow("talkora")
    override val ringtone = MutableStateFlow("talkora")
    override fun setMessage(id: String) { message.value = id }
    override fun setRingtone(id: String) { ringtone.value = id }
}
