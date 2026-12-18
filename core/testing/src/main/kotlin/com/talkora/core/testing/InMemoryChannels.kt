package com.talkora.core.testing

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.ConversationId
import java.time.Instant

/** Channels for previews and tests: a few to find, and my application kept in memory. */
class InMemoryChannels : ChannelRepository {
    private val channels = mutableListOf(
        ChannelInfo(ConversationId("channel-bakery"), "Corner Bakery", "Fresh bread every morning", 214, following = true),
        ChannelInfo(ConversationId("channel-school"), "Sunrise School", "Notices for parents", 1380, following = false),
    )
    private var request: ChannelRequest? = null

    override suspend fun apply(form: com.talkora.core.contracts.ChannelForm): AppResult<Unit> {
        request = ChannelRequest(
            "req-1", form.name.trim(), form.about.trim(), ChannelRequestStatus.PENDING, null, null, Instant.now(),
            kind = form.kind, why = form.why.trim(), idName = form.idName.trim(), idType = form.idType,
        )
        return AppResult.Success(Unit)
    }

    override suspend fun myRequest(): AppResult<ChannelRequest?> = AppResult.Success(request)

    override suspend fun search(words: String): AppResult<List<ChannelInfo>> =
        AppResult.Success(channels.filter { it.title.contains(words.trim(), ignoreCase = true) })

    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = AppResult.Success(channels.firstOrNull { it.id == id })

    override suspend fun follow(id: ConversationId): AppResult<Unit> = toggle(id, true)

    override suspend fun unfollow(id: ConversationId): AppResult<Unit> = toggle(id, false)

    override suspend fun setAbout(id: ConversationId, about: String?): AppResult<Unit> {
        channels.replaceAll { if (it.id == id) it.copy(about = about) else it }
        return AppResult.Success(Unit)
    }

    override suspend fun applications(): AppResult<List<ChannelApplication>> = AppResult.Success(emptyList())

    override suspend fun decide(application: String, approve: Boolean, reason: String?): AppResult<Unit> = AppResult.Success(Unit)

    private fun toggle(id: ConversationId, on: Boolean): AppResult<Unit> {
        channels.replaceAll {
            if (it.id == id && it.following != on) it.copy(following = on, followers = it.followers + if (on) 1 else -1) else it
        }
        return AppResult.Success(Unit)
    }
}
