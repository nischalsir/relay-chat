package com.talkora.core.testing

import com.talkora.core.contracts.SoundRepository
import kotlinx.coroutines.flow.MutableStateFlow

class InMemorySounds : SoundRepository {
    override val message = MutableStateFlow("talkora")
    override val ringtone = MutableStateFlow("talkora")
    override fun setMessage(id: String) { message.value = id }
    override fun setRingtone(id: String) { ringtone.value = id }
    override val chats = MutableStateFlow(emptyMap<String, String>())
    override fun setChat(conversation: com.talkora.core.contracts.ConversationId, id: String?) {
        chats.value = if (id == null) chats.value - conversation.value else chats.value + (conversation.value to id)
    }
}
