package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MyChannel
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import java.time.Instant

/** Channels on the server; after following or unfollowing the chat list is read again. */
internal class SupabaseChannelRepository(
    private val remote: ChatRemote,
    private val engine: SyncEngine,
    private val account: Account,
) : ChannelRepository {
    override suspend fun apply(name: String, about: String?): AppResult<Unit> {
        val title = name.trim()
        val words = about?.trim()?.ifEmpty { null }
        if (title.isEmpty() || title.length > ChannelRepository.NAME_MAX) return fail(AppError.InvalidInput("groupName"))
        if ((words?.length ?: 0) > ChannelRepository.ABOUT_MAX) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn { remote.applyChannel(title, words) }
    }

    override suspend fun myRequest(): AppResult<ChannelRequest?> = signedIn {
        remote.myChannelRequest()?.let {
            ChannelRequest(
                id = it.id, name = it.name, about = it.about,
                status = when (it.status) {
                    "approved" -> ChannelRequestStatus.APPROVED
                    "rejected" -> ChannelRequestStatus.REJECTED
                    else -> ChannelRequestStatus.PENDING
                },
                reason = it.reason, channel = it.channelId?.let(::ConversationId),
                createdAt = Instant.ofEpochMilli(millis(it.createdAt)),
            )
        }
    }

    override suspend fun search(words: String): AppResult<List<ChannelInfo>> {
        val text = words.trim()
        if (text.length < 2) return AppResult.Success(emptyList())
        return signedIn { remote.searchChannels(text).map { it.toInfo() } }
    }

    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = signedIn { remote.channel(id.value)?.toInfo() }

    override suspend fun follow(id: ConversationId): AppResult<Unit> = signedIn {
        remote.followChannel(id.value)
        engine.refresh()
    }

    override suspend fun unfollow(id: ConversationId): AppResult<Unit> = signedIn {
        remote.unfollowChannel(id.value)
        engine.refresh()
    }

    override suspend fun mine(): AppResult<List<MyChannel>> = signedIn {
        remote.myChannels().map { MyChannel(ConversationId(it.id), it.title.orEmpty(), it.followers) }
    }

    override suspend fun setAbout(id: ConversationId, about: String?): AppResult<Unit> {
        val words = about?.trim()?.ifEmpty { null }
        if ((words?.length ?: 0) > ChannelRepository.ABOUT_MAX) return fail(AppError.InvalidInput("invalidInput"))
        return signedIn { remote.setChannelAbout(id.value, words) }
    }

    override suspend fun applications(): AppResult<List<ChannelApplication>> = signedIn {
        remote.channelRequests("pending").map {
            ChannelApplication(
                id = it.id,
                applicant = Profile(
                    id = UserId(it.userId), username = it.username.orEmpty(),
                    displayName = it.displayName?.ifBlank { null } ?: it.username.orEmpty(), bio = "",
                    photo = it.avatarPath?.let { p -> MediaRef("avatars/$p") },
                ),
                friends = it.friends, name = it.name, about = it.about,
                createdAt = Instant.ofEpochMilli(millis(it.createdAt)),
            )
        }
    }

    override suspend fun decide(application: String, approve: Boolean, reason: String?): AppResult<Unit> = signedIn {
        remote.decideChannel(application, approve, reason?.trim()?.ifEmpty { null })
    }

    private suspend fun <T> signedIn(block: suspend () -> T): AppResult<T> {
        if (account.userId == null) return fail(AppError.NotSignedIn)
        return attempt(block)
    }

    private fun ChannelCard.toInfo() = ChannelInfo(
        id = ConversationId(id), title = title?.ifBlank { null } ?: "Channel", about = about,
        followers = followers, following = following, admin = admin,
    )
}
