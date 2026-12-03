package com.talkora.core.testing

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRepository
import com.talkora.core.contracts.StoryRing
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.util.UUID

/** Stories for screens and tests: my own ring, kept in memory. */
class InMemoryStories(private val me: UserId = UserId("me"), name: String = "You") : StoryRepository {
    private val rings = MutableStateFlow(listOf(StoryRing(me, name, null, ConversationId("my-story"), true, emptyList())))

    override fun observe(): Flow<List<StoryRing>> = rings

    private fun add(content: MessageContent) {
        val message = Message(
            id = MessageId(UUID.randomUUID().toString()), senderId = me, fromMe = true, content = content, replyTo = null,
            forwarded = false, reactions = emptyMap(), sentAt = Instant.now(), edited = false, status = null,
            canEdit = false, canDeleteForEveryone = true,
        )
        rings.update { list -> list.map { if (it.mine) it.copy(stories = it.stories + Story(message, true)) else it } }
    }

    override suspend fun post(media: OutgoingMedia): AppResult<Unit> {
        add(MessageContent.Text(media.caption.ifBlank { "Photo" }))
        return AppResult.Success(Unit)
    }

    override suspend fun postText(text: String): AppResult<Unit> {
        add(MessageContent.Text(text))
        return AppResult.Success(Unit)
    }

    override suspend fun markSeen(ring: StoryRing, story: MessageId) = Unit
    override suspend fun viewers(story: MessageId): AppResult<List<Receipt>> = AppResult.Success(emptyList())
    override suspend fun delete(story: MessageId): AppResult<Unit> {
        rings.update { list -> list.map { r -> r.copy(stories = r.stories.filterNot { it.message.id == story }) } }
        return AppResult.Success(Unit)
    }
}
