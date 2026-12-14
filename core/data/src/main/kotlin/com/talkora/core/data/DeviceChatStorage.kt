package com.talkora.core.data

import com.talkora.core.contracts.ChatStorage
import com.talkora.core.contracts.ChatStorageManager
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.StorageKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Sizes come from the files themselves, counted once per chat: the same file forwarded into two chats counts in both,
 * and clearing it in one clears it in the other too.
 */
internal class DeviceChatStorage(
    private val dao: ChatDao,
    private val files: StoredFiles,
    /** Downloaded app updates. */
    private val updates: File,
) : ChatStorageManager {

    override suspend fun chats(): List<ChatStorage> = withContext(Dispatchers.IO) {
        paths().map { (conversation, byKind) ->
            fun sum(kind: StorageKind) = byKind[kind].orEmpty().sumOf { files.keptBytes(it) }
            ChatStorage(
                conversationId = ConversationId(conversation),
                photos = sum(StorageKind.PHOTOS),
                videos = sum(StorageKind.VIDEOS),
                voice = sum(StorageKind.VOICE),
                files = sum(StorageKind.FILES),
            )
        }.filter { it.total > 0 }.sortedByDescending { it.total }
    }

    override suspend fun clear(conversationId: ConversationId, kinds: Set<StorageKind>): Long = withContext(Dispatchers.IO) {
        val byKind = paths()[conversationId.value] ?: return@withContext 0L
        var freed = 0L
        kinds.flatMap { byKind[it].orEmpty() }.toSet().forEach { path ->
            val bytes = files.keptBytes(path)
            if (bytes > 0) {
                files.remove(path)
                freed += bytes
            }
        }
        freed
    }

    override suspend fun cacheBytes(): Long = withContext(Dispatchers.IO) { cacheFolders().sumOf { size(it) } }

    override suspend fun clearCache(): Long = withContext(Dispatchers.IO) {
        cacheFolders().sumOf { folder ->
            folder.listFiles().orEmpty().sumOf { child ->
                val bytes = size(child)
                if (child.deleteRecursively()) bytes else 0L
            }
        }
    }

    private fun cacheFolders() = files.cacheFolders + updates

    /** Chat to kind to the chat file paths its messages name. */
    private suspend fun paths(): Map<String, Map<StorageKind, Set<String>>> {
        val result = HashMap<String, HashMap<StorageKind, HashSet<String>>>()
        dao.keptMedia().forEach { row ->
            val found = FileHome.chatPaths(row.media)
            if (found.isEmpty()) return@forEach
            result.getOrPut(row.conversationId) { HashMap() }.getOrPut(kindOf(row.type)) { HashSet() }.addAll(found)
        }
        return result
    }

    private fun kindOf(type: String) = when (type) {
        "video" -> StorageKind.VIDEOS
        "voice" -> StorageKind.VOICE
        "file" -> StorageKind.FILES
        else -> StorageKind.PHOTOS
    }

    private fun size(file: File): Long = if (file.isDirectory) file.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else file.length()
}
