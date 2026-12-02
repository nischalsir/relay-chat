package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AppearanceRepository
import com.talkora.core.contracts.ChatLook
import com.talkora.core.contracts.ConversationId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class InMemoryAppearance : AppearanceRepository {
    private val all = MutableStateFlow(emptyMap<String, ChatLook>())
    override fun observeDefault(): Flow<ChatLook?> = all.map { it["default"] }
    override fun observe(id: ConversationId): Flow<ChatLook?> = all.map { it[id.value] }
    override suspend fun setDefault(look: ChatLook) = all.update { it + ("default" to look) }
    override suspend fun set(id: ConversationId, look: ChatLook?) = all.update { if (look == null) it - id.value else it + (id.value to look) }
    override suspend fun importPhoto(source: Uri): AppResult<String> = AppResult.Success("photo:$source")
    override val textScale = MutableStateFlow(1f)
    override fun setTextScale(scale: Float) { textScale.value = scale }
}
