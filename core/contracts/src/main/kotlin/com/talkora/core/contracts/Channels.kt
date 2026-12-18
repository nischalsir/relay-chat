package com.talkora.core.contracts

import java.time.Instant

/** A channel as anyone can see it: for search, a shared link and its page. */
data class ChannelInfo(
    val id: ConversationId,
    val title: String,
    val about: String?,
    val followers: Int,
    val following: Boolean,
    val admin: Boolean = false,
)

/** A channel I run, for the account switcher. */
data class MyChannel(val id: ConversationId, val title: String, val followers: Int)

enum class ChannelRequestStatus { PENDING, APPROVED, REJECTED }

/** My application for a channel. */
data class ChannelRequest(
    val id: String,
    val name: String,
    val about: String?,
    val status: ChannelRequestStatus,
    val reason: String?,
    val channel: ConversationId?,
    val createdAt: Instant,
)

/** An application, as a Relay admin sees it. */
data class ChannelApplication(
    val id: String,
    val applicant: Profile,
    val friends: Int,
    val name: String,
    val about: String?,
    val createdAt: Instant,
)

/**
 * Channels: one person posts to many followers. People apply; a Relay admin approves; the applicant's friends then
 * follow it. Anyone can find a channel by name and follow or unfollow it. Posts are not end-to-end encrypted.
 */
interface ChannelRepository {
    suspend fun apply(name: String, about: String?): AppResult<Unit>
    /** My latest application, if any. */
    suspend fun myRequest(): AppResult<ChannelRequest?>
    suspend fun search(words: String): AppResult<List<ChannelInfo>>
    suspend fun info(id: ConversationId): AppResult<ChannelInfo?>
    suspend fun follow(id: ConversationId): AppResult<Unit>
    suspend fun unfollow(id: ConversationId): AppResult<Unit>
    suspend fun setAbout(id: ConversationId, about: String?): AppResult<Unit>
    /** The channels I'm an admin of. Empty when the server doesn't know this yet. */
    suspend fun mine(): AppResult<List<MyChannel>> = AppResult.Success(emptyList())

    /** Relay admins only. */
    suspend fun applications(): AppResult<List<ChannelApplication>>
    suspend fun decide(application: String, approve: Boolean, reason: String?): AppResult<Unit>

    companion object {
        const val NAME_MAX = 50
        const val ABOUT_MAX = 300
    }
}
