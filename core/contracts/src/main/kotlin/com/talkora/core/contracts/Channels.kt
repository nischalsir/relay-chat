package com.talkora.core.contracts

import android.net.Uri
import java.time.Instant

/** A channel as anyone can see it: for search, a shared link and its page. */
data class ChannelInfo(
    val id: ConversationId,
    val title: String,
    val about: String?,
    val followers: Int,
    val following: Boolean,
    val admin: Boolean = false,
    val photo: MediaRef? = null,
    /** Stars I'd pay to follow it now; 0 when it's free, I'm in, or I paid before. */
    val price: Int = 0,
)

/** A countdown on a channel's page: shown ticking until [at], then "Happening now" for a day. */
data class ChannelCountdown(val title: String, val at: Instant, val byMe: Boolean)

/** The channel's pinned post, shown on its page. */
data class ChannelAnnouncement(val id: MessageId, val text: String?)

/** Everything a channel's page header shows. */
data class ChannelPage(
    val info: ChannelInfo,
    val photo: MediaRef?,
    val cover: MediaRef?,
    val countdown: ChannelCountdown?,
    val announcement: ChannelAnnouncement?,
    /** Its owner asked to delete it and Relay hasn't decided: it shows as deleted and nothing new goes in. */
    val held: Boolean = false,
    /** I started this channel: only I can ask to delete it. */
    val owner: Boolean = false,
    /** The price its owner set, 0 for free. Null when the server doesn't have prices yet. */
    val joinStars: Int? = null,
)

/** A request to delete a channel, as a Relay admin sees it. [owner] is null when their account is gone. */
data class ChannelDeletion(
    val id: String,
    val title: String,
    val owner: Profile?,
    val followers: Int,
    val posts: Int,
    val reason: String?,
    val createdAt: Instant,
    /** How many people paid Stars to join it. */
    val paid: Int = 0,
)

/** A channel I run, for the account switcher. */
data class MyChannel(val id: ConversationId, val title: String, val followers: Int)

/** NEEDS_MORE: Relay asked the applicant for more ([ChannelRequest.reason] says what). */
enum class ChannelRequestStatus { PENDING, NEEDS_MORE, APPROVED, REJECTED }

/** My application for a channel. */
data class ChannelRequest(
    val id: String,
    val name: String,
    val about: String?,
    val status: ChannelRequestStatus,
    val reason: String?,
    val channel: ConversationId?,
    val createdAt: Instant,
    val kind: ChannelKind? = null,
    val why: String? = null,
    val link: String? = null,
    val idName: String? = null,
    val idType: IdType? = null,
)

/** An application, as a Relay admin sees it. */
data class ChannelApplication(
    val id: String,
    val applicant: Profile,
    val friends: Int,
    val name: String,
    val about: String?,
    val createdAt: Instant,
    val kind: ChannelKind? = null,
    val why: String? = null,
    val link: String? = null,
    val idName: String? = null,
    val idType: IdType? = null,
    /** The ID photos, while the application is open. */
    val idFront: MediaRef? = null,
    val idBack: MediaRef? = null,
    /** When the applicant's account was made. */
    val joinedAt: Instant? = null,
)

/**
 * Channels: one person posts to many followers. People apply; a Relay admin approves; the applicant's friends then
 * follow it. Anyone can find a channel by name and follow or unfollow it. Posts are not end-to-end encrypted.
 */
interface ChannelRepository {
    /** Uploads the ID photos and sends the application. */
    suspend fun apply(form: ChannelForm): AppResult<Unit>
    /** After Relay asked for more: sends it again; a null photo keeps the one sent before. */
    suspend fun resubmit(request: String, form: ChannelForm): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** My latest application, if any. */
    suspend fun myRequest(): AppResult<ChannelRequest?>
    suspend fun search(words: String): AppResult<List<ChannelInfo>>
    suspend fun info(id: ConversationId): AppResult<ChannelInfo?>
    suspend fun follow(id: ConversationId): AppResult<Unit>
    /** Follows it, paying [price] Stars; trying again never pays twice. Nothing is taken when the price is now another one ("priceChanged"). */
    suspend fun join(id: ConversationId, price: Int): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    suspend fun unfollow(id: ConversationId): AppResult<Unit>
    suspend fun setAbout(id: ConversationId, about: String?): AppResult<Unit>
    /** The channels I'm an admin of. Empty when the server doesn't know this yet. */
    suspend fun mine(): AppResult<List<MyChannel>> = AppResult.Success(emptyList())

    /** The page: photo, cover, countdown and announcement. Only the info when the server doesn't have pages yet. */
    suspend fun page(id: ConversationId): AppResult<ChannelPage?> = when (val r = info(id)) {
        is AppResult.Success -> AppResult.Success(r.value?.let { ChannelPage(it, null, null, null, null) })
        is AppResult.Failure -> r
    }
    /** Admins only, from here down. */
    suspend fun rename(id: ConversationId, title: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** A null source removes the photo. */
    suspend fun setPhoto(id: ConversationId, source: Uri?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** A null source removes the cover. */
    suspend fun setCover(id: ConversationId, source: Uri?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** A null title removes the countdown. */
    suspend fun setCountdown(id: ConversationId, title: String?, at: Instant?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Posts [text] and pins it as the announcement. */
    suspend fun announce(id: ConversationId, text: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** The owner only: what following costs, 0 to [JOIN_STARS_MAX]; 0 makes it free. */
    suspend fun setJoinStars(id: ConversationId, stars: Int): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** The owner only: the channel is on hold until a Relay admin decides. */
    suspend fun requestDeletion(id: ConversationId, reason: String?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** The owner only: keeps the channel after all. */
    suspend fun cancelDeletion(id: ConversationId): AppResult<Unit> = AppResult.Failure(AppError.Unknown)

    /** Relay admins only. */
    suspend fun applications(): AppResult<List<ChannelApplication>>
    suspend fun decide(application: String, approve: Boolean, reason: String?): AppResult<Unit>
    /** Sends the application back to the applicant, saying what is needed. */
    suspend fun askForMore(application: String, reason: String): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
    /** Channels waiting to be deleted. Empty when the server doesn't know this yet. */
    suspend fun deletions(): AppResult<List<ChannelDeletion>> = AppResult.Success(emptyList())
    /** Approving deletes the channel for good; turning it down puts it back to normal. */
    suspend fun decideDeletion(request: String, approve: Boolean, reason: String?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)

    companion object {
        const val NAME_MAX = 50
        const val ABOUT_MAX = 300
        const val COUNTDOWN_TITLE_MAX = 60
        const val JOIN_STARS_MAX = 10_000
    }
}
