package com.talkora.core.testing

import com.talkora.core.contracts.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.Instant

class InMemoryConversationRepository(private val b: InMemoryBackend) : ConversationRepository {
    override fun observeInbox(archived: Boolean): Flow<List<ConversationSummary>> = b.conversations.map { list ->
        list.filter { it.archived == archived && it.accepted }.sortedWith(
            compareByDescending<ConversationSummary> { it.pinned }
                .thenByDescending { it.lastMessage?.sentAt ?: Instant.EPOCH },
        )
    }

    override fun observe(id: ConversationId): Flow<ConversationSummary?> =
        b.conversations.map { list -> list.firstOrNull { it.id == id } }

    override fun observeTotalUnread(): Flow<Int> = b.conversations.map { list -> list.filter { it.accepted }.sumOf { it.unreadCount } }

    override fun observeRequests(): Flow<List<ConversationSummary>> = b.conversations.map { list -> list.filter { !it.accepted } }

    override suspend fun accept(id: ConversationId): AppResult<Unit> {
        b.changeConversation(id) { it.copy(accepted = true) }
        return ok
    }

    override suspend fun decline(id: ConversationId): AppResult<Unit> {
        b.conversations.update { list -> list.filterNot { it.id == id } }
        return ok
    }

    override suspend fun setNickname(id: ConversationId, name: String?): AppResult<Unit> {
        val wanted = name?.trim()?.ifEmpty { null }
        b.changeConversation(id) { it.copy(nickname = wanted, title = wanted ?: it.realName) }
        return ok
    }

    override suspend fun openDirect(userId: UserId): AppResult<ConversationId> {
        if (userId in b.blocked.value) return fail(AppError.Blocked)
        val person = b.people.firstOrNull { it.id == userId } ?: return fail(AppError.NotFound)
        val id = b.conversationIdFor(userId)
        b.conversations.update { list -> if (list.any { it.id == id }) list else list + b.summary(person) }
        return AppResult.Success(id)
    }

    override suspend fun setPinned(id: ConversationId, pinned: Boolean): AppResult<Unit> {
        b.changeConversation(id) { it.copy(pinned = pinned) }
        return ok
    }

    override suspend fun setArchived(id: ConversationId, archived: Boolean): AppResult<Unit> {
        b.changeConversation(id) { it.copy(archived = archived) }
        return ok
    }

    override suspend fun clear(id: ConversationId, remove: Boolean): AppResult<Unit> {
        // Deleting takes the chat off this phone, as the real one does.
        if (remove) b.conversations.update { list -> list.filterNot { it.id == id } }
        return ok
    }

    override suspend fun setDisappearing(id: ConversationId, seconds: Int?): AppResult<Unit> {
        b.changeConversation(id) { it.copy(disappearSeconds = seconds) }
        return ok
    }

    override suspend fun mute(id: ConversationId, until: Instant?): AppResult<Unit> {
        b.changeConversation(id) { it.copy(mutedUntil = until) }
        return ok
    }
}

class InMemoryMessageRepository(private val b: InMemoryBackend) : MessageRepository {
    private val shown = MutableStateFlow(emptyMap<ConversationId, Int>())
    private val loading = MutableStateFlow(emptySet<ConversationId>())

    override fun observe(id: ConversationId): Flow<MessagePage> =
        combine(b.messages, shown, loading) { all, limits, busy ->
            val list = all[id].orEmpty()
            val limit = limits[id] ?: PAGE
            MessagePage(list.take(limit), hasMore = list.size > limit, loadingMore = id in busy, error = null)
        }

    override suspend fun loadOlder(id: ConversationId): AppResult<Unit> {
        loading.update { it + id }
        delay(500)
        shown.update { it + (id to (it[id] ?: PAGE) + PAGE) }
        loading.update { it - id }
        return ok
    }

    override suspend fun sendText(id: ConversationId, text: String, replyTo: MessageId?, preview: com.talkora.core.contracts.LinkPreview?): AppResult<MessageId> =
        if (text.isBlank() || text.length > 4000) fail(AppError.InvalidInput("text"))
        else AppResult.Success(send(id, MessageContent.Text(text), replyTo))

    override suspend fun sendMedia(
        id: ConversationId,
        items: List<OutgoingMedia>,
        replyTo: MessageId?,
    ): AppResult<List<MessageId>> {
        val contents = items.map { item ->
            when (item.kind) {
                MessageKind.IMAGE -> MessageContent.Image(picked("photo.jpg", "image/jpeg", item), item.caption)
                MessageKind.VIDEO -> MessageContent.Video(picked("video.mp4", "video/mp4", item), item.caption)
                MessageKind.FILE -> MessageContent.File(picked("file.pdf", "application/pdf", item))
                else -> return fail(AppError.InvalidInput("kind"))
            }
        }
        return AppResult.Success(contents.map { send(id, it, replyTo) })
    }

    override suspend fun sendLocation(id: ConversationId, place: com.talkora.core.contracts.Place, replyTo: MessageId?): AppResult<MessageId> =
        AppResult.Success(send(id, MessageContent.Location(place), replyTo))

    override suspend fun sendGif(id: ConversationId, gif: com.talkora.core.contracts.Gif, replyTo: MessageId?): AppResult<MessageId> =
        AppResult.Success(send(id, MessageContent.Gif(gif), replyTo))

    override suspend fun info(id: ConversationId, messageId: MessageId): AppResult<com.talkora.core.contracts.MessageInfo> =
        AppResult.Success(com.talkora.core.contracts.MessageInfo(java.time.Instant.now(), java.time.Instant.now(), null))

    override suspend fun schedule(id: ConversationId, text: String, at: java.time.Instant, replyTo: MessageId?): AppResult<Unit> = ok

    override suspend fun cancelScheduled(id: ConversationId, messageId: MessageId): AppResult<Unit> = ok

    override suspend fun scheduled(id: ConversationId): AppResult<List<com.talkora.core.contracts.ScheduledMessage>> = AppResult.Success(emptyList())

    override suspend fun sendVoice(
        id: ConversationId,
        recording: VoiceRecording,
        replyTo: MessageId?,
        once: Boolean,
    ): AppResult<MessageId> {
        val media = b.attachment("voice.m4a", "audio/mp4", recording.durationMs).copy(localPreview = recording.uri, once = once)
        return AppResult.Success(send(id, MessageContent.Voice(media, recording.waveform), replyTo))
    }

    override suspend fun retry(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        if (b.find(id, messageId)?.status != MessageStatus.FAILED) return fail(AppError.NotFound)
        b.change(id, messageId) { it.copy(status = MessageStatus.SENDING) }
        b.deliver(id, messageId)
        return ok
    }

    override suspend fun cancelSending(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        b.change(id, messageId) { m ->
            m.takeUnless { it.status == MessageStatus.SENDING || it.status == MessageStatus.FAILED }
        }
        return ok
    }

    override suspend fun edit(id: ConversationId, messageId: MessageId, text: String): AppResult<Unit> {
        if (b.find(id, messageId)?.canEdit != true) return fail(AppError.PermissionDenied)
        b.change(id, messageId) { it.copy(content = MessageContent.Text(text), edited = true) }
        return ok
    }

    override suspend fun deleteForMe(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        b.change(id, messageId) { null }
        return ok
    }

    override suspend fun deleteForEveryone(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        if (b.find(id, messageId)?.canDeleteForEveryone != true) return fail(AppError.PermissionDenied)
        b.change(id, messageId) {
            it.copy(
                content = MessageContent.Deleted, reactions = emptyMap(), replyTo = null,
                canEdit = false, canDeleteForEveryone = false,
            )
        }
        return ok
    }

    override suspend fun react(id: ConversationId, messageId: MessageId, emoji: String?): AppResult<Unit> {
        b.change(id, messageId) { m ->
            val others = m.reactions.mapValues { (_, users) -> users - b.me.id }.filterValues { it.isNotEmpty() }
            m.copy(reactions = if (emoji == null) others else others + (emoji to others[emoji].orEmpty() + b.me.id))
        }
        return ok
    }

    override suspend fun forward(
        from: ConversationId,
        messageId: MessageId,
        to: List<ConversationId>,
    ): AppResult<Unit> {
        val source = b.find(from, messageId) ?: return fail(AppError.NotFound)
        to.forEach { send(it, source.content, replyTo = null, forwarded = true) }
        return ok
    }

    override suspend fun markRead(id: ConversationId, upTo: MessageId) =
        b.changeConversation(id) { it.copy(unreadCount = 0) }

    override suspend fun star(id: ConversationId, messageId: MessageId, starred: Boolean): AppResult<Unit> {
        b.change(id, messageId) { it.copy(starred = starred) }
        return ok
    }

    override suspend fun pin(id: ConversationId, messageId: MessageId?): AppResult<Unit> {
        b.changeConversation(id) { it.copy(pinnedMessage = messageId) }
        return ok
    }

    override suspend fun starred(): AppResult<List<StarredMessage>> = AppResult.Success(
        b.messages.value.flatMap { (id, list) -> list.filter { it.starred }.map { StarredMessage(id, id.value, it) } },
    )

    override suspend fun search(id: ConversationId, words: String): AppResult<List<Message>> = AppResult.Success(
        b.messages.value[id].orEmpty().filter { (it.content as? MessageContent.Text)?.text?.contains(words, ignoreCase = true) == true },
    )

    override suspend fun openOnce(id: ConversationId, messageId: MessageId): AppResult<OpenedOnce> = fail(AppError.NotFound)

    override fun closeOnce(opened: OpenedOnce) = Unit

    override fun observeGallery(id: ConversationId): Flow<List<Message>> = b.messages.map { all ->
        all[id].orEmpty().filter { it.content is MessageContent.Image || it.content is MessageContent.Video }
    }

    private fun picked(name: String, mime: String, item: OutgoingMedia) =
        b.attachment(name, mime).copy(localPreview = item.source)

    private fun send(
        id: ConversationId,
        content: MessageContent,
        replyTo: MessageId?,
        forwarded: Boolean = false,
    ): MessageId {
        val reply = replyTo?.let { b.find(id, it) }?.let {
            val text = (it.content as? MessageContent.Text)?.text.orEmpty()
            ReplyPreview(it.id, b.profile(it.senderId)?.displayName.orEmpty(), it.content.kind, text)
        }
        val message = b.message(b.me.id, content, status = MessageStatus.SENDING, replyTo = reply, forwarded = forwarded)
        b.add(id, message)
        b.deliver(id, message.id)
        return message.id
    }

    private companion object {
        const val PAGE = 50
    }
}

class InMemoryPresenceRepository(private val b: InMemoryBackend) : PresenceRepository {
    override fun observe(userId: UserId): Flow<Presence> = flowOf(
        when (userId) {
            b.people[0].id -> Presence.Online
            b.people[3].id -> Presence.Hidden
            else -> Presence.LastSeen(Instant.now().minusSeconds(3600))
        },
    )

    override fun observeTyping(id: ConversationId): Flow<List<UserId>> = b.typing.map { it[id].orEmpty() }
    override fun setTyping(id: ConversationId, typing: Boolean) = Unit
}

class InMemoryActiveConversation : ActiveConversation {
    var current: ConversationId? = null
        private set

    override fun set(id: ConversationId?) {
        current = id
    }
}
