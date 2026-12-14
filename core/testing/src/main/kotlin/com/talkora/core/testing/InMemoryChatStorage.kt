package com.talkora.core.testing

import com.talkora.core.contracts.ChatStorage
import com.talkora.core.contracts.ChatStorageManager
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.StorageKind

/** Storage figures for the preview build; clearing zeroes them. */
class InMemoryChatStorage(
    private var chats: List<ChatStorage> = emptyList(),
    private var cache: Long = 0,
) : ChatStorageManager {
    override suspend fun chats(): List<ChatStorage> = chats.filter { it.total > 0 }.sortedByDescending { it.total }

    override suspend fun clear(conversationId: ConversationId, kinds: Set<StorageKind>): Long {
        val chat = chats.firstOrNull { it.conversationId == conversationId } ?: return 0
        val freed = kinds.sumOf { chat.bytes(it) }
        val left = chat.copy(
            photos = if (StorageKind.PHOTOS in kinds) 0 else chat.photos,
            videos = if (StorageKind.VIDEOS in kinds) 0 else chat.videos,
            voice = if (StorageKind.VOICE in kinds) 0 else chat.voice,
            files = if (StorageKind.FILES in kinds) 0 else chat.files,
        )
        chats = chats.map { if (it.conversationId == conversationId) left else it }
        return freed
    }

    override suspend fun cacheBytes(): Long = cache

    override suspend fun clearCache(): Long = cache.also { cache = 0 }
}
