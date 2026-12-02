package com.talkora.core.testing

import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Draft
import com.talkora.core.contracts.Drafts
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

class InMemoryDrafts : Drafts {
    private val state = MutableStateFlow(emptyMap<ConversationId, Draft>())
    override val all: StateFlow<Map<ConversationId, Draft>> = state
    override fun setText(id: ConversationId, text: String) = change(id) { it.copy(text = text) }
    override fun setVoice(id: ConversationId, voice: VoiceRecording?) = change(id) { it.copy(voice = voice) }
    private fun change(id: ConversationId, how: (Draft) -> Draft) = state.update { all ->
        val now = how(all[id] ?: Draft())
        if (now.isEmpty) all - id else all + (id to now)
    }
}
