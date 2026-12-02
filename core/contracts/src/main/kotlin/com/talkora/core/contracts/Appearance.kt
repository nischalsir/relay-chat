package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow

/** How a chat looks. IDs of the UI's own themes and backgrounds; a photo background is "photo:" and a file path. */
data class ChatLook(val theme: String, val background: String)

/** Kept on this device. The other person never sees it. */
interface AppearanceRepository {
    fun observeDefault(): Flow<ChatLook?>
    /** Null: this chat uses the default. */
    fun observe(id: ConversationId): Flow<ChatLook?>
    suspend fun setDefault(look: ChatLook)
    suspend fun set(id: ConversationId, look: ChatLook?)
    /** Copies a picked photo; returns the background to use. */
    suspend fun importPhoto(source: Uri): AppResult<String>
    /** Size of message text: 0.85 to 1.3. */
    val textScale: kotlinx.coroutines.flow.StateFlow<Float>
    fun setTextScale(scale: Float)
}
