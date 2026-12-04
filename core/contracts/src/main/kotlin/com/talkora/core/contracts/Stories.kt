package com.talkora.core.contracts

import kotlinx.coroutines.flow.Flow

/** One photo, video or line of text in someone's story; gone 24 hours after it was posted. */
data class Story(
    val message: Message,
    val seen: Boolean,
    val closeFriends: Boolean = false,
    val conversation: ConversationId? = null,
)

/** Someone's stories (mine or a friend's), oldest first. */
data class StoryRing(
    val owner: UserId,
    val name: String,
    val photo: MediaRef?,
    val conversation: ConversationId,
    val mine: Boolean,
    val stories: List<Story>,
) {
    val unseen get() = stories.any { !it.seen }
    val hasUnseenCloseFriends get() = stories.any { !it.seen && it.closeFriends }
    val hasCloseFriends get() = stories.any { it.closeFriends }
}

/** Stories: friends see each other's for 24 hours. Encrypted like messages; who saw one comes from read receipts. */
interface StoryRepository {
    /** Mine first (even with nothing in it), then friends with something new, then the rest; newest first. */
    fun observe(): Flow<List<StoryRing>>
    /** A photo or video, with an optional caption. */
    suspend fun post(media: OutgoingMedia, closeFriends: Boolean = false): AppResult<Unit>
    suspend fun postText(text: String, closeFriends: Boolean = false): AppResult<Unit>
    /** Seen by me (tells its owner, if read receipts are on). */
    suspend fun markSeen(ring: StoryRing, story: MessageId)
    /** For one of mine: friends who saw it. */
    suspend fun viewers(story: MessageId): AppResult<List<Receipt>>
    suspend fun delete(story: MessageId): AppResult<Unit>
    /** Friends who can't see my story yet: their app is too old for stories, or they aren't signed in anywhere. */
    suspend fun notShownTo(closeFriends: Boolean = false): AppResult<List<String>>
    /** I opened a story I had already seen (feeds its owner's replay count). */
    suspend fun markReplay(story: MessageId) {}
    /** For one of mine, while Verified: friends who watched it again, and how many extra times. */
    suspend fun replays(story: MessageId): AppResult<Map<UserId, Int>> = AppResult.Success(emptyMap())
}
