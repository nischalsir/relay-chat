package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow

/** What was being written in a chat and not sent yet. Kept on this phone only. */
data class Draft(val text: String = "", val voice: VoiceRecording? = null) {
    val isEmpty: Boolean get() = text.isBlank() && voice == null
}

interface Drafts {
    val all: StateFlow<Map<ConversationId, Draft>>
    fun setText(id: ConversationId, text: String)
    /** Null removes the voice draft (its file is the recorder's to delete). */
    fun setVoice(id: ConversationId, voice: VoiceRecording?)
}
