package com.talkora.core.data

import com.talkora.core.contracts.ActiveConversation
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.LastMessage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessagePage
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.ReplyPreview
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

private const val EDIT_WINDOW_MS = 24 * 60 * 60 * 1000L

private fun kindOf(type: String?): MessageKind =
    MessageKind.entries.firstOrNull { it.name.equals(type, ignoreCase = true) } ?: MessageKind.TEXT

private fun statusOf(state: Int, seq: Long?, conversation: ConversationRow?): MessageStatus = when {
    state == MessageRow.FAILED -> MessageStatus.FAILED
    state == MessageRow.SENDING || seq == null -> MessageStatus.SENDING
    conversation != null && seq <= conversation.otherRead -> MessageStatus.READ
    conversation != null && seq <= conversation.otherDelivered -> MessageStatus.DELIVERED
    else -> MessageStatus.SENT
}

/** Time-ordered UUID (version 7), so new messages sit together in the server's index. */
internal fun newMessageId(now: Long = System.currentTimeMillis()): String {
    val random = ByteArray(16).also { SecureRandom().nextBytes(it) }
    for (i in 0 until 6) random[i] = (now ushr (40 - 8 * i)).toByte()
    random[6] = ((random[6].toInt() and 0x0f) or 0x70).toByte()
    random[8] = ((random[8].toInt() and 0x3f) or 0x80).toByte()
    val bits = LongArray(2) { half -> (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (random[half * 8 + i].toLong() and 0xff) } }
    return UUID(bits[0], bits[1]).toString()
}

internal class SupabaseConversationRepository(
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val engine: SyncEngine,
    private val account: Account,
) : ConversationRepository {
    override fun observeInbox(archived: Boolean): Flow<List<ConversationSummary>> =
        combine(dao.conversations(archived), dao.waiting()) { rows, waiting ->
            val newest = waiting.groupBy { it.conversationId }.mapValues { (_, list) -> list.last() }
            rows.map { summary(it, newest[it.id]) }.sortedWith(
                compareByDescending<ConversationSummary> { it.pinned }
                    .thenByDescending { it.lastMessage?.sentAt ?: Instant.EPOCH },
            )
        }.distinctUntilChanged()

    override fun observe(id: ConversationId): Flow<ConversationSummary?> =
        combine(dao.observeConversation(id.value), dao.waiting()) { row, waiting ->
            row?.let { summary(it, waiting.lastOrNull { m -> m.conversationId == it.id }) }
        }.distinctUntilChanged()

    override fun observeTotalUnread(): Flow<Int> =
        observeInbox(archived = false).map { list -> list.sumOf { it.unreadCount } }.distinctUntilChanged()

    override suspend fun openDirect(userId: UserId): AppResult<ConversationId> = attempt {
        val id = remote.openDirect(userId.value)
        if (dao.conversation(id) == null) engine.refresh()
        ConversationId(id)
    }

    override suspend fun setPinned(id: ConversationId, pinned: Boolean) = change(id) { it.copy(pinned = pinned) }

    override suspend fun setArchived(id: ConversationId, archived: Boolean) = change(id) { it.copy(archived = archived) }

    override suspend fun mute(id: ConversationId, until: Instant?) = change(id) { it.copy(mutedUntil = until?.toEpochMilli()) }

    private suspend fun change(id: ConversationId, block: (ConversationRow) -> ConversationRow): AppResult<Unit> {
        val row = dao.conversation(id.value) ?: return fail(AppError.NotFound)
        val new = block(row)
        return attempt {
            remote.setState(new.id, new.pinned, new.archived, new.mutedUntil)
            dao.setOwnState(new.id, new.pinned, new.archived, new.mutedUntil)
        }
    }

    private fun summary(row: ConversationRow, waiting: MessageRow?): ConversationSummary {
        val me = account.userId
        val last = when {
            waiting != null -> LastMessage(
                waiting.text.orEmpty(), kindOf(waiting.type), Instant.ofEpochMilli(waiting.sentAt), true,
                statusOf(waiting.state, null, row),
            )
            row.lastSentAt == null -> null
            else -> LastMessage(
                row.lastText.orEmpty(), kindOf(row.lastType), Instant.ofEpochMilli(row.lastSentAt),
                fromMe = row.lastSenderId == me,
                status = if (row.lastSenderId == me) statusOf(MessageRow.STORED, row.lastSeq, row) else null,
                unsent = row.lastUnsent,
            )
        }
        return ConversationSummary(
            id = ConversationId(row.id),
            title = row.title,
            photo = row.avatarPath?.let { MediaRef(it) },
            otherUser = row.otherUserId?.let { UserId(it) },
            lastMessage = last,
            unreadCount = if (row.readWanted >= row.lastSeq) 0 else row.unread,
            pinned = row.pinned,
            archived = row.archived,
            mutedUntil = row.mutedUntil?.let { Instant.ofEpochMilli(it) },
        )
    }
}

internal class SupabaseMessageRepository(
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val engine: SyncEngine,
    private val account: Account,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageRepository {
    private val shown = MutableStateFlow(emptyMap<String, Int>())
    private val loading = MutableStateFlow(emptySet<String>())
    private val errors = MutableStateFlow(emptyMap<String, AppError>())

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(id: ConversationId): Flow<MessagePage> {
        val limit = shown.map { it[id.value] ?: PAGE }.distinctUntilChanged()
        return limit.flatMapLatest { count ->
            combine(
                dao.messages(id.value, count + 1), dao.observeConversation(id.value), loading, errors, account.state,
            ) { rows, conversation, busy, failed, _ ->
                MessagePage(
                    messages = rows.take(count).map { toMessage(it, conversation) },
                    hasMore = rows.size > count || conversation?.hasOlder == true && conversation.syncedChange > 0,
                    loadingMore = id.value in busy,
                    error = failed[id.value],
                )
            }
        }.distinctUntilChanged()
    }

    override suspend fun loadOlder(id: ConversationId): AppResult<Unit> {
        if (id.value in loading.value) return done
        loading.update { it + id.value }
        val result = attempt { engine.loadOlder(id.value) }
        // Offline, whatever is already on the device is still shown.
        shown.update { it + (id.value to (it[id.value] ?: PAGE) + PAGE) }
        errors.update { if (result is AppResult.Failure) it + (id.value to result.error) else it - id.value }
        loading.update { it - id.value }
        return result
    }

    override suspend fun sendText(id: ConversationId, text: String, replyTo: MessageId?): AppResult<MessageId> {
        if (text.isBlank() || text.length > MAX_TEXT) return fail(AppError.InvalidInput("text"))
        return queue(id, text, replyTo, forwarded = false)
    }

    /** Media arrives in Phase 5. */
    override suspend fun sendMedia(
        id: ConversationId,
        items: List<OutgoingMedia>,
        replyTo: MessageId?,
    ): AppResult<List<MessageId>> = fail(AppError.UnsupportedType("media"))

    override suspend fun sendVoice(
        id: ConversationId,
        recording: VoiceRecording,
        replyTo: MessageId?,
    ): AppResult<MessageId> = fail(AppError.UnsupportedType("voice"))

    override suspend fun retry(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (dao.moveState(messageId.value, MessageRow.FAILED, MessageRow.SENDING) == 1) done else fail(AppError.NotFound)

    /** Too late once the server has it: use [deleteForEveryone] then. */
    override suspend fun cancelSending(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (dao.deleteWaiting(messageId.value) == 1) done else fail(AppError.NotFound)

    override suspend fun edit(id: ConversationId, messageId: MessageId, text: String): AppResult<Unit> {
        if (text.isBlank() || text.length > MAX_TEXT) return fail(AppError.InvalidInput("text"))
        return apply { remote.edit(messageId.value, text) }
    }

    override suspend fun deleteForMe(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (dao.deleteWaiting(messageId.value) == 1) done else apply { remote.hide(messageId.value) }

    /** Unsend. */
    override suspend fun deleteForEveryone(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        val row = dao.message(messageId.value) ?: return fail(AppError.NotFound)
        // A failed message never left; one being sent may have, so the server is asked.
        if (row.state == MessageRow.FAILED && dao.deleteWaiting(row.id) == 1) return done
        if (row.state == MessageRow.SENDING) return fail(AppError.Offline)
        return apply { remote.unsend(messageId.value) }
    }

    override suspend fun react(id: ConversationId, messageId: MessageId, emoji: String?): AppResult<Unit> =
        apply { remote.react(messageId.value, emoji) }

    override suspend fun forward(
        from: ConversationId,
        messageId: MessageId,
        to: List<ConversationId>,
    ): AppResult<Unit> {
        val row = dao.message(messageId.value) ?: return fail(AppError.NotFound)
        val text = row.text?.takeIf { row.type == "text" && !row.unsent } ?: return fail(AppError.NotFound)
        for (target in to) {
            val result = queue(target, text, null, forwarded = true)
            if (result is AppResult.Failure) return result
        }
        return done
    }

    override suspend fun markRead(id: ConversationId, upTo: MessageId) {
        val seq = dao.message(upTo.value)?.seq ?: return
        val row = dao.conversation(id.value) ?: return
        if (seq <= row.readWanted) return
        dao.wantRead(id.value, seq)
        if (attempt { engine.reportRead(id.value, seq) } is AppResult.Failure) engine.nudge()
    }

    override fun observeGallery(id: ConversationId): Flow<List<Message>> = flowOf(emptyList())

    private suspend fun queue(id: ConversationId, text: String, replyTo: MessageId?, forwarded: Boolean): AppResult<MessageId> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        if (dao.conversation(id.value) == null) return fail(AppError.NotFound)
        val reply = replyTo?.let { dao.message(it.value) }?.takeIf { it.state == MessageRow.STORED }
        if (replyTo != null && reply == null) return fail(AppError.NotFound)
        val row = MessageRow(
            id = newMessageId(now()), conversationId = id.value, seq = null, changeSeq = 0, senderId = me, type = "text",
            text = text, replyToId = reply?.id, replySenderId = reply?.senderId, replyType = reply?.type,
            replyText = reply?.text?.take(200), forwarded = forwarded, reactions = "{}", sentAt = now(),
            edited = false, unsent = false, hidden = false, state = MessageRow.SENDING,
        )
        dao.put(row)
        return AppResult.Success(MessageId(row.id))
    }

    private suspend fun apply(block: suspend () -> MessageCard): AppResult<Unit> = attempt {
        dao.storeAnswer(block().toRow())
        engine.nudge()
    }

    private fun toMessage(row: MessageRow, conversation: ConversationRow?): Message {
        val mine = row.senderId != null && row.senderId == account.userId
        val stored = row.state == MessageRow.STORED
        return Message(
            id = MessageId(row.id),
            senderId = UserId(row.senderId.orEmpty()),
            fromMe = mine,
            content = if (row.unsent) MessageContent.Deleted else MessageContent.Text(row.text.orEmpty()),
            replyTo = row.replyToId?.let {
                val name = when (row.replySenderId) {
                    null -> ""
                    account.userId -> (account.state.value as? AccountState.SignedIn)?.profile?.displayName.orEmpty()
                    else -> conversation?.title.orEmpty()
                }
                ReplyPreview(MessageId(it), name, kindOf(row.replyType), row.replyText.orEmpty())
            },
            forwarded = row.forwarded,
            reactions = reactions(row.reactions),
            sentAt = Instant.ofEpochMilli(row.sentAt),
            edited = row.edited,
            status = if (mine) statusOf(row.state, row.seq, conversation) else null,
            canEdit = mine && stored && !row.unsent && row.type == "text" && now() - row.sentAt < EDIT_WINDOW_MS,
            canDeleteForEveryone = mine && !row.unsent && row.state != MessageRow.SENDING,
        )
    }

    private fun reactions(text: String): Map<String, List<UserId>> =
        Json.parseToJsonElement(text).jsonObject.mapValues { (_, users) ->
            users.jsonArray.map { UserId(it.jsonPrimitive.content) }
        }

    private companion object {
        const val PAGE = 50
        const val MAX_TEXT = 4000
    }
}

/** Read by notifications in Phase 6. */
internal class CurrentConversation : ActiveConversation {
    private val _id = MutableStateFlow<ConversationId?>(null)
    val id: Flow<ConversationId?> = _id

    override fun set(id: ConversationId?) {
        _id.value = id
    }
}
