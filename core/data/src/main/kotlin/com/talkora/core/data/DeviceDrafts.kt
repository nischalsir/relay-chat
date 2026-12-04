package com.talkora.core.data

import android.content.Context
import android.net.Uri
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Draft
import com.talkora.core.contracts.Drafts
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Drafts in the app's private storage; a voice draft whose file has gone is dropped. */
internal class DeviceDrafts(context: Context, prefsName: String = "drafts") : Drafts {
    @Serializable
    private data class Saved(val text: String = "", val voice: String? = null, val ms: Long = 0, val bars: List<Int> = emptyList())

    private val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(load())
    override val all: StateFlow<Map<ConversationId, Draft>> = state

    private fun load(): Map<ConversationId, Draft> = prefs.all.mapNotNull { (key, value) ->
        val saved = runCatching { json.decodeFromString(Saved.serializer(), value as String) }.getOrNull() ?: return@mapNotNull null
        val voice = saved.voice?.let(Uri::parse)?.takeIf { it.path?.let { p -> File(p).exists() } == true }
            ?.let { VoiceRecording(it, saved.ms, saved.bars) }
        Draft(saved.text, voice).takeUnless { it.isEmpty }?.let { ConversationId(key) to it }
    }.toMap()

    override fun setText(id: ConversationId, text: String) = change(id) { it.copy(text = text.take(4000)) }

    override fun setVoice(id: ConversationId, voice: VoiceRecording?) = change(id) { it.copy(voice = voice) }

    private fun change(id: ConversationId, how: (Draft) -> Draft) {
        val now = how(state.value[id] ?: Draft())
        if (now == state.value[id] || (now.isEmpty && id !in state.value)) return
        state.update { if (now.isEmpty) it - id else it + (id to now) }
        val editor = prefs.edit()
        if (now.isEmpty) editor.remove(id.value)
        else editor.putString(
            id.value,
            json.encodeToString(Saved.serializer(), Saved(now.text, now.voice?.uri?.toString(), now.voice?.durationMs ?: 0, now.voice?.waveform.orEmpty())),
        )
        editor.apply()
    }

    /** Signing out leaves nothing behind. */
    fun clear() {
        state.value = emptyMap()
        prefs.edit().clear().apply()
    }
}
