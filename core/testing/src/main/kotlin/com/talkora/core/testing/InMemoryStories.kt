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

    private fun add(content: MessageContent, closeFriends: Boolean) {
        val message = Message(
            id = MessageId(UUID.randomUUID().toString()), senderId = me, fromMe = true, content = content, replyTo = null,
            forwarded = false, reactions = emptyMap(), sentAt = Instant.now(), edited = false, status = null,
            canEdit = false, canDeleteForEveryone = true,
        )
        val conv = ConversationId(if (closeFriends) "my-close-story" else "my-story")
        rings.update { list -> list.map { if (it.mine) it.copy(stories = it.stories + Story(message, true, closeFriends, conv)) else it } }
    }

    override suspend fun post(media: OutgoingMedia, closeFriends: Boolean): AppResult<Unit> {
        // Kept on the phone, as a photo or video that is already here.
        val video = media.kind == com.talkora.core.contracts.MessageKind.VIDEO
        val attachment = com.talkora.core.contracts.Attachment(
            ref = null, localPreview = media.source, thumbnail = null,
            fileName = if (video) "story.mp4" else "story.jpg", mimeType = if (video) "video/mp4" else "image/jpeg",
            sizeBytes = 0, width = null, height = null, durationMs = null, transfer = com.talkora.core.contracts.TransferState.Ready,
        )
        add(if (video) MessageContent.Video(attachment, media.caption) else MessageContent.Image(attachment, media.caption), closeFriends)
        return AppResult.Success(Unit)
    }

    override suspend fun postText(text: String, closeFriends: Boolean): AppResult<Unit> {
        add(MessageContent.Text(text), closeFriends)
        return AppResult.Success(Unit)
    }

    override suspend fun markSeen(ring: StoryRing, story: MessageId) = Unit

    /** Friends shown as not able to see stories yet. */
    var notShown: List<String> = emptyList()

    override suspend fun notShownTo(closeFriends: Boolean): AppResult<List<String>> = AppResult.Success(notShown)
    /** Who is shown as having seen each of my stories. */
    var seenBy: List<Receipt> = emptyList()

    override suspend fun viewers(story: MessageId): AppResult<List<Receipt>> = AppResult.Success(seenBy)
    override suspend fun delete(story: MessageId): AppResult<Unit> {
        rings.update { list -> list.map { r -> r.copy(stories = r.stories.filterNot { it.message.id == story }) } }
        return AppResult.Success(Unit)
    }
}
