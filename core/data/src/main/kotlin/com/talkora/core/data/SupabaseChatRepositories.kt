package com.talkora.core.data

import com.talkora.core.contracts.Gif
import com.talkora.core.contracts.GifKind
import com.talkora.core.contracts.LinkPreview
import com.talkora.core.contracts.Place
import com.talkora.core.contracts.MessageInfo
import com.talkora.core.contracts.ScheduledMessage
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.contentOrNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flow
import android.net.Uri
import com.talkora.core.contracts.ActiveConversation
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.GroupSummary
import com.talkora.core.contracts.ChannelSummary
import com.talkora.core.contracts.LastMessage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessagePage
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.OpenedOnce
import com.talkora.core.contracts.MessageEdit
import com.talkora.core.contracts.StarredMessage
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.ReplyPreview
import com.talkora.core.contracts.TransferState
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID

/** Messages can be edited for 15 minutes after sending, an hour with Relay Verified (the server checks the same). */
internal const val EDIT_WINDOW_MS = 15 * 60 * 1000L
internal const val VERIFIED_EDIT_WINDOW_MS = 60 * 60 * 1000L

/** `@name` as a whole word, any case (a longer @namexyz is someone else). */
internal fun mentionRegex(username: String): Regex =
    Regex("(?<![A-Za-z0-9_])@" + Regex.escape(username) + "(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

private fun kindOf(type: String?): MessageKind =
    MessageKind.entries.firstOrNull { it.name.equals(type, ignoreCase = true) } ?: MessageKind.TEXT

private fun statusOf(state: Int, seq: Long?, conversation: ConversationRow?): MessageStatus = when {
    state == MessageRow.FAILED -> MessageStatus.FAILED
    state == MessageRow.SENDING || seq == null -> MessageStatus.SENDING
    conversation != null && seq <= conversation.otherRead -> MessageStatus.READ
    conversation != null && seq <= conversation.otherDelivered -> MessageStatus.DELIVERED
    else -> MessageStatus.SENT
}

/** KLIPY's addresses only: anything else could be someone's tracking picture. The server checks readable ones. */
internal val KLIPY_URL = Regex("^https://([a-z0-9-]+\\.)*klipy\\.com/[A-Za-z0-9/_.~%=&?+-]{1,400}$")

internal fun gifOf(row: MessageRow): Gif? {
    val m = row.media?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
    // An encrypted message is checked here, as the server cannot.
    if (row.encrypted && listOfNotNull(m["url"]?.jsonPrimitive?.contentOrNull, m["gif"]?.jsonPrimitive?.contentOrNull).any { !KLIPY_URL.matches(it) }) return null
    return Gif(
        kind = GifKind.entries.firstOrNull { it.name.equals(m["kind"]?.jsonPrimitive?.contentOrNull, ignoreCase = true) } ?: GifKind.GIF,
        url = m["url"]?.jsonPrimitive?.contentOrNull ?: return null,
        gifUrl = m["gif"]?.jsonPrimitive?.contentOrNull,
        width = m["width"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null,
        height = m["height"]?.jsonPrimitive?.content?.toIntOrNull() ?: return null,
        slug = m["slug"]?.jsonPrimitive?.contentOrNull,
        title = m["title"]?.jsonPrimitive?.contentOrNull,
    )
}

private fun MessageRow.shownKind(): MessageKind {
    val info = media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() }
    return when {
        info?.once == true -> MessageKind.VIEW_ONCE
        info?.sticker == true -> MessageKind.STICKER
        type == "gif" -> if (gifOf(this)?.kind == GifKind.STICKER) MessageKind.STICKER else MessageKind.GIF
        else -> kindOf(type)
    }
}

private fun MessageRow.fileName(): String? =
    media?.takeIf { type == "file" }?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it).fileName }.getOrNull() }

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
    private val pins: PinTimes? = null,
) : ConversationRepository {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val pinTimes: Flow<Map<String, Long>> = account.state
        .map { (it as? AccountState.SignedIn)?.userId }
        .distinctUntilChanged()
        .flatMapLatest { id -> if (id == null || pins == null) flowOf(emptyMap()) else pins.observe(id) }

    override fun observeInbox(archived: Boolean): Flow<List<ConversationSummary>> =
        combine(dao.conversations(archived), dao.waiting(), dao.people(), pinTimes) { rows, waiting, people, times ->
            val newest = waiting.groupBy { it.conversationId }.mapValues { (_, list) -> list.last() }
            val names = people.associate { it.id to it.name }
            val mergedPins = HashMap<String, Long>(times.size + rows.size).apply {
                putAll(times)
                for (row in rows) {
                    if (!row.pinned) continue
                    val persisted = row.pinnedAt ?: 0L
                    if (persisted > (this[row.id] ?: 0L)) put(row.id, persisted)
                }
            }
            rows.map { summary(it, newest[it.id], names) }.sortedWith(
                pinOrder({ it.pinned }, { it.id.value }, { it.lastMessage?.sentAt?.toEpochMilli() ?: 0L }, mergedPins),
            )
        }.distinctUntilChanged()

    override fun observeRequests(): Flow<List<ConversationSummary>> =
        dao.requests().map { rows -> rows.map { summary(it, null) }.sortedByDescending { it.lastMessage?.sentAt ?: Instant.EPOCH } }
            .distinctUntilChanged()

    override suspend fun accept(id: ConversationId): AppResult<Unit> = attempt {
        remote.accept(id.value)
        dao.setAccepted(id.value)
        engine.nudge()
    }

    override suspend fun decline(id: ConversationId): AppResult<Unit> = attempt {
        remote.decline(id.value)
        dao.deleteMessagesOf(id.value)
        dao.deleteConversation(id.value)
    }

    override suspend fun setNickname(id: ConversationId, name: String?): AppResult<Unit> {
        val wanted = name?.trim()?.ifEmpty { null }
        if (wanted != null && wanted.length > 50) return fail(AppError.InvalidInput("nickname"))
        return attempt {
            remote.setNickname(id.value, wanted)
            dao.setNickname(id.value, wanted)
        }
    }

    override fun observe(id: ConversationId): Flow<ConversationSummary?> =
        combine(dao.observeConversation(id.value), dao.waiting(), dao.people()) { row, waiting, people ->
            row?.let { summary(it, waiting.lastOrNull { m -> m.conversationId == it.id }, people.associate { p -> p.id to p.name }) }
        }.distinctUntilChanged()

    override fun observeTotalUnread(): Flow<Int> =
        observeInbox(archived = false).map { list -> list.sumOf { it.unreadCount } }.distinctUntilChanged()

    override suspend fun openSaved(): AppResult<ConversationId> {
        val opened = attempt {
            val id = remote.openSaved()
            if (dao.conversation(id) == null) engine.refresh()
            id
        }
        if (opened is AppResult.Failure) return opened
        val id = (opened as AppResult.Success).value
        if (dao.conversation(id) == null) return fail(AppError.Unknown)
        return AppResult.Success(ConversationId(id))
    }

    override suspend fun openDirect(userId: UserId): AppResult<ConversationId> {
        val opened = attempt {
            val id = remote.openDirect(userId.value)
            val existing = dao.conversation(id)
            if (existing == null || !existing.accepted) engine.refresh()
            id
        }
        if (opened is AppResult.Failure) return opened
        val id = (opened as AppResult.Success).value
        // Never open a chat this phone doesn't have: it would have no name and couldn't send.
        if (dao.conversation(id) == null) return fail(AppError.Unknown)
        return AppResult.Success(ConversationId(id))
    }

    override suspend fun setPinned(id: ConversationId, pinned: Boolean): AppResult<Unit> {
        val now = System.currentTimeMillis()
        // Noted first, so the chat lands on top of the pins as soon as it shows as pinned.
        account.userId?.let { pins?.set(it, id.value, pinned, now) }
        return change(id) { it.copy(pinned = pinned, pinnedAt = if (pinned) now else null) }
    }

    override suspend fun setArchived(id: ConversationId, archived: Boolean) = change(id) { it.copy(archived = archived) }

    override suspend fun mute(id: ConversationId, until: Instant?) = change(id) { it.copy(mutedUntil = until?.toEpochMilli()) }

    override suspend fun clear(id: ConversationId, remove: Boolean): AppResult<Unit> = attempt {
        remote.clear(id.value, remove)
        dao.deleteMessagesOf(id.value)
        if (remove) dao.deleteConversation(id.value)
        engine.nudge()
    }

    override suspend fun setDisappearing(id: ConversationId, seconds: Int?): AppResult<Unit> {
        if (seconds != null && seconds !in setOf(86_400, 604_800, 7_776_000)) return fail(AppError.InvalidInput("seconds"))
        val row = dao.conversation(id.value) ?: return fail(AppError.NotFound)
        return attempt {
            remote.setDisappearing(id.value, seconds)
            dao.put(row.copy(disappearSeconds = seconds))
            engine.nudge()
        }
    }

    private suspend fun change(id: ConversationId, block: (ConversationRow) -> ConversationRow): AppResult<Unit> {
        val row = dao.conversation(id.value) ?: return fail(AppError.NotFound)
        val new = block(row)
        return attempt {
            remote.setState(new.id, new.pinned, new.archived, new.mutedUntil)
            dao.setOwnState(new.id, new.pinned, new.pinnedAt, new.archived, new.mutedUntil)
        }
    }

    private fun summary(row: ConversationRow, waiting: MessageRow?, names: Map<String, String> = emptyMap()): ConversationSummary {
        val me = account.userId
        val last = when {
            waiting != null -> LastMessage(
                waiting.text ?: waiting.fileName().orEmpty(), waiting.shownKind(), Instant.ofEpochMilli(waiting.sentAt), true,
                statusOf(waiting.state, null, row),
            )
            row.lastSentAt == null -> null
            else -> LastMessage(
                // A group's notices are kept as they came, and told with names here.
                if (row.lastText?.startsWith("group:") == true) {
                    noticeText(row.lastText, if (row.lastSenderId == me) "you" else names[row.lastSenderId], me)
                } else row.lastText.orEmpty(),
                kindOf(row.lastType), Instant.ofEpochMilli(row.lastSentAt),
                fromMe = row.lastSenderId == me,
                status = if (row.lastSenderId == me) statusOf(MessageRow.STORED, row.lastSeq, row) else null,
                unsent = row.lastUnsent,
                senderName = if (row.group && row.lastSenderId != me && row.lastType != "notice") names[row.lastSenderId] else null,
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
            nickname = row.nickname,
            realName = row.realName.ifEmpty { row.title },
            accepted = row.accepted,
            otherAccepted = row.otherAccepted,
            pinnedMessage = row.pinnedMessageId?.let(::MessageId),
            disappearSeconds = row.disappearSeconds,
            group = if (row.group) GroupSummary(row.memberIds().map(::UserId), row.admin, row.hasLeft) else null,
            channel = if (row.channel) ChannelSummary(admin = row.admin) else null,
            saved = row.saved,
        )
    }
}

internal class SupabaseMessageRepository(
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val engine: SyncEngine,
    private val account: Account,
    private val preparer: MediaPreparer,
    private val outbox: MediaOutbox,
    private val e2e: com.talkora.core.data.e2e.E2e? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : MessageRepository {
    private val shown = MutableStateFlow(emptyMap<String, Int>())
    private val loading = MutableStateFlow(emptySet<String>())
    private val errors = MutableStateFlow(emptyMap<String, AppError>())

    override suspend fun mentionsOfMe(): AppResult<List<com.talkora.core.contracts.Mention>> = attempt {
        val me = account.userId ?: throw ServerCodeException("not_signed_in")
        val username = (account.state.value as? AccountState.SignedIn)?.profile?.username?.trim().orEmpty()
        if (username.length < 3) return@attempt emptyList()
        val token = mentionRegex(username)
        val escaped = username.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        val people = dao.allPeople().associate { it.id to it.name }
        val chats = HashMap<String, ConversationRow?>()
        dao.textFromOthers(me, "%@$escaped%").mapNotNull { row ->
            val text = row.text ?: return@mapNotNull null
            if (!token.containsMatchIn(text)) return@mapNotNull null
            val chat = chats.getOrPut(row.conversationId) { dao.conversation(row.conversationId) } ?: return@mapNotNull null
            if (chat.story) return@mapNotNull null
            com.talkora.core.contracts.Mention(
                conversation = ConversationId(row.conversationId),
                message = MessageId(row.id),
                chatTitle = chat.title,
                senderName = row.senderId?.let { people[it] }?.ifBlank { null } ?: "Someone",
                text = text,
                sentAt = java.time.Instant.ofEpochMilli(row.sentAt),
            )
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(id: ConversationId): Flow<MessagePage> {
        val limit = shown.map { it[id.value] ?: PAGE }.distinctUntilChanged()
        return limit.flatMapLatest { count ->
            combine(
                dao.messages(id.value, count + 1), dao.observeConversation(id.value), combine(loading, errors, ::Pair), dao.people(),
                combine(account.state, outbox.changes, expiryClock(id)) { _, change, _ -> change },
            ) { rows, conversation, (busy, failed), people, _ ->
                val names = people.associate { it.id to it.name }
                val progress = outbox.progress.value
                val now = now()
                MessagePage(
                    // Gone at their time, even before the server removes them.
                    messages = rows.take(count).filterNot { it.expiresAt != null && (it.expiresAt <= now || it.unsent) }
                        .map { toMessage(it, conversation, progress, names) },
                    hasMore = rows.size > count || conversation?.hasOlder == true && (conversation.syncedChange > 0 || rows.isNotEmpty()),
                    loadingMore = id.value in busy,
                    error = failed[id.value],
                )
            }
        }.distinctUntilChanged()
    }

    override suspend fun loadOlder(id: ConversationId): AppResult<Unit> {
        if (id.value in loading.value) return done
        loading.update { it + id.value }
        return try {
            val result = attempt { engine.loadOlder(id.value) }
            // Offline, whatever is already on the device is still shown.
            shown.update { it + (id.value to (it[id.value] ?: PAGE) + PAGE) }
            errors.update { if (result is AppResult.Failure) it + (id.value to result.error) else it - id.value }
            result
        } finally {
            loading.update { it - id.value }
        }
    }

    override suspend fun sendText(id: ConversationId, text: String, replyTo: MessageId?, preview: LinkPreview?): AppResult<MessageId> {
        if (text.isBlank() || text.length > MAX_TEXT) return fail(AppError.InvalidInput("text"))
        return queue(id, text, replyTo, forwarded = false, preview = preview?.takeIf { it.url in text })
    }

    override suspend fun sendLocation(id: ConversationId, place: Place, replyTo: MessageId?): AppResult<MessageId> =
        postLocation(id, place, replyTo, forwarded = false)

    /** A live location: only ever encrypted, since its message carries the key its moves are sealed with. */
    internal suspend fun sendLiveLocation(id: ConversationId, place: Place, until: Instant, key: String, replyTo: MessageId?): AppResult<MessageId> =
        postLocation(id, place, replyTo, forwarded = false, live = until to key)

    private suspend fun postLocation(
        id: ConversationId, place: Place, replyTo: MessageId?, forwarded: Boolean, live: Pair<Instant, String>? = null,
    ): AppResult<MessageId> {
        if (place.latitude !in -90.0..90.0 || place.longitude !in -180.0..180.0) return fail(AppError.InvalidInput("place"))
        val messageId = newMessageId(now())
        val where = buildJsonObject {
            put("lat", place.latitude)
            put("lng", place.longitude)
            place.accuracyMeters?.let { put("accuracy", it) }
            place.address?.take(200)?.let { put("address", it) }
            live?.let { (until, key) -> put("live_until", until.toEpochMilli().toString()); put("live_key", key) }
        }
        // A place waits with its clock like a text and goes out in its chat's lane.
        if (live == null) return queueWithMedia(messageId, id, "location", where, replyTo, forwarded)
        return attempt {
            val card = sendEncrypted(messageId, id, "location", where, replyTo, forwarded = forwarded)
                ?: throw ServerCodeException("encrypted_only")
            engine.store(card)
            engine.nudge()
            MessageId(messageId)
        }
    }

    /** A GIF or a place, written to wait like a text: the sending lane delivers it and retries on a weak network. */
    private suspend fun queueWithMedia(
        messageId: String, id: ConversationId, type: String, what: kotlinx.serialization.json.JsonObject, replyTo: MessageId?, forwarded: Boolean,
    ): AppResult<MessageId> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        if (dao.conversation(id.value) == null) return fail(AppError.NotFound)
        val reply = replyTo?.let { dao.message(it.value) }?.takeIf { it.state == MessageRow.STORED }
        if (replyTo != null && reply == null) return fail(AppError.NotFound)
        dao.put(waiting(messageId, id, me, type, null, reply, forwarded).copy(media = what.toString()))
        return AppResult.Success(MessageId(messageId))
    }

    override suspend fun sendGif(id: ConversationId, gif: Gif, replyTo: MessageId?): AppResult<MessageId> =
        postGif(id, gif, replyTo, forwarded = false)

    private suspend fun postGif(id: ConversationId, gif: Gif, replyTo: MessageId?, forwarded: Boolean): AppResult<MessageId> {
        if (!KLIPY_URL.matches(gif.url) || gif.gifUrl?.let { !KLIPY_URL.matches(it) } == true || gif.width !in 1..4000 || gif.height !in 1..4000) {
            return fail(AppError.InvalidInput("gif"))
        }
        return queueWithMedia(newMessageId(now()), id, "gif", gifJson(gif), replyTo, forwarded)
    }

    /** A live location, end-to-end encrypted when the chat is; null when it can't be. */
    private suspend fun sendEncrypted(
        messageId: String, id: ConversationId, type: String, what: kotlinx.serialization.json.JsonObject, replyTo: MessageId?, forwarded: Boolean,
    ): MessageRow? {
        val e2e = e2e ?: return null
        if (!e2e.willEncrypt(id.value)) return null
        val me = account.userId ?: throw ServerCodeException("not_signed_in")
        val row = waiting(messageId, id, me, type, null, replyTo?.let { dao.message(it.value) }, forwarded)
            .copy(media = what.toString(), encrypted = true)
        dao.put(row)
        val content = buildJsonObject {
            put("v", 1)
            put("t", type)
            put("media", what)
        }
        val card = try {
            e2e.send(row, content, null)
        } catch (t: Throwable) {
            dao.deleteWaiting(messageId)
            throw t
        } ?: run {
            dao.deleteWaiting(messageId)
            if (dao.conversation(id.value)?.group == true) throw ServerCodeException("encrypted_only")
            throw java.io.IOException("e2e_send_failed")
        }
        return card.toRow().copy(type = type, media = what.toString(), encrypted = true)
    }

    private fun gifJson(gif: Gif) = buildJsonObject {
        put("kind", gif.kind.name.lowercase())
        put("url", gif.url)
        gif.gifUrl?.let { put("gif", it) }
        put("width", gif.width)
        put("height", gif.height)
        gif.slug?.let { put("slug", it) }
        gif.title?.let { put("title", it) }
    }

    override suspend fun info(id: ConversationId, messageId: MessageId): AppResult<MessageInfo> = attempt {
        val found = remote.info(messageId.value)
        MessageInfo(Instant.ofEpochMilli(millis(found.sentAt)), found.deliveredAt?.let { Instant.ofEpochMilli(millis(it)) },
            found.readAt?.let { Instant.ofEpochMilli(millis(it)) })
    }

    override suspend fun schedule(id: ConversationId, text: String, at: Instant, replyTo: MessageId?): AppResult<Unit> {
        if (text.isBlank() || text.length > MAX_TEXT) return fail(AppError.InvalidInput("text"))
        val messageId = newMessageId(now())
        return attempt {
            val crypto = e2e
            if (crypto != null && crypto.willEncrypt(id.value)) {
                val encrypted = crypto.schedule(messageId, id.value, text, at.toString(), replyTo?.value)
                if (!encrypted) {
                    if (dao.conversation(id.value)?.group == true) throw ServerCodeException("encrypted_only")
                    throw java.io.IOException("e2e_schedule_failed")
                }
            } else {
                if (dao.conversation(id.value)?.group == true) throw ServerCodeException("encrypted_only")
                remote.schedule(messageId, id.value, text, at.toString(), replyTo?.value)
            }
        }
    }

    override suspend fun cancelScheduled(id: ConversationId, messageId: MessageId): AppResult<Unit> = attempt { remote.cancelScheduled(messageId.value) }

    override suspend fun scheduled(id: ConversationId): AppResult<List<ScheduledMessage>> = attempt {
        // Encrypted ones are known to the server only as envelopes; this phone kept their words.
        val kept = e2e?.scheduledHere(id.value).orEmpty()
        remote.scheduled(id.value).map {
            ScheduledMessage(MessageId(it.id), it.body ?: kept[it.id] ?: "Scheduled on another phone", Instant.ofEpochMilli(millis(it.sendAt)), it.failed)
        }
    }

    /** Shown at once; compressed and uploaded in the background. */
    override suspend fun sendMedia(
        id: ConversationId,
        items: List<OutgoingMedia>,
        replyTo: MessageId?,
    ): AppResult<List<MessageId>> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        if (dao.conversation(id.value) == null) return fail(AppError.NotFound)
        for (item in items) {
            if (item.kind !in setOf(MessageKind.IMAGE, MessageKind.VIDEO, MessageKind.FILE, MessageKind.VOICE)) return fail(AppError.InvalidInput("kind"))
            if (item.caption.length > MAX_TEXT) return fail(AppError.InvalidInput("caption"))
        }
        val reply = replyTo?.let { dao.message(it.value) }?.takeIf { it.state == MessageRow.STORED }
        // Photos and videos sent in one go share a mark, so only they are drawn as one album.
        val batch = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        // All of them are in the chat before the first is copied.
        val rows = items.mapIndexed { index, item ->
            val info = MediaInfo(
                hd = item.hd && item.kind != MessageKind.FILE, sticker = item.sticker && item.kind == MessageKind.IMAGE,
                once = item.once && item.kind != MessageKind.FILE,
                durationMs = item.durationMs, waveform = item.waveform?.take(64)?.map { it.coerceIn(0, 100) },
                album = batch.takeIf { (item.kind == MessageKind.IMAGE || item.kind == MessageKind.VIDEO) && !item.round },
                round = item.round && item.kind == MessageKind.VIDEO,
            )
            waiting(newMessageId(now()), id, me, item.kind.name.lowercase(), item.caption.ifBlank { null }, reply.takeIf { index == 0 }, false).copy(
                media = mediaJson.encodeToString(MediaInfo.serializer(), info), localPath = item.source.toString(),
                state = MessageRow.PREPARING, sentAt = now() + index,
            )
        }
        dao.putAll(rows)
        val sent = mutableListOf<MessageId>()
        var problem: AppResult<Nothing>? = null
        // Leaving the chat must not lose what was sent.
        withContext(NonCancellable) {
            for ((row, item) in rows.zip(items)) {
                when (val copy = preparer.copy(item.source, row.id, item.kind)) {
                    is AppResult.Success -> {
                        val info = mediaJson.decodeFromString(MediaInfo.serializer(), row.media!!)
                            .copy(mimeType = copy.value.mimeType, sizeBytes = copy.value.file.length(), fileName = copy.value.name)
                        val ready = row.copy(
                            media = mediaJson.encodeToString(MediaInfo.serializer(), info), localPath = copy.value.file.path, state = MessageRow.SENDING,
                        )
                        // Cancelled meanwhile?
                        if (dao.message(row.id) == null) preparer.discard(row.id) else dao.put(ready)
                        sent += MessageId(row.id)
                    }
                    is AppResult.Failure -> {
                        dao.deleteWaiting(row.id)
                        problem = copy as AppResult<Nothing>
                    }
                }
            }
        }
        problem?.let { return it }
        return AppResult.Success(sent)
    }

    override suspend fun sendVoice(
        id: ConversationId,
        recording: VoiceRecording,
        replyTo: MessageId?,
        once: Boolean,
    ): AppResult<MessageId> = when (
        val sent = sendMedia(id, listOf(OutgoingMedia(recording.uri, MessageKind.VOICE, durationMs = recording.durationMs, waveform = recording.waveform, once = once)), replyTo)
    ) {
        is AppResult.Success -> AppResult.Success(sent.value.single())
        is AppResult.Failure -> sent
    }

    override suspend fun retry(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (dao.moveState(messageId.value, MessageRow.FAILED, MessageRow.SENDING) == 1) done else fail(AppError.NotFound)

    /** Too late once the server has it: use [deleteForEveryone] then. */
    override suspend fun cancelSending(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (discard(messageId.value)) done else fail(AppError.NotFound)

    private suspend fun discard(messageId: String): Boolean {
        if (dao.deleteWaiting(messageId) != 1) return false
        preparer.discard(messageId)
        return true
    }

    override suspend fun edit(id: ConversationId, messageId: MessageId, text: String): AppResult<Unit> {
        if (text.isBlank() || text.length > MAX_TEXT) return fail(AppError.InvalidInput("text"))
        val row = dao.message(messageId.value)
        if (row != null && row.encrypted) {
            val e2e = e2e ?: return fail(AppError.Unknown)
            return attempt { engine.store(e2e.edit(row, text.trim())) }
        }
        return apply { remote.edit(messageId.value, text) }
    }

    override suspend fun deleteForMe(id: ConversationId, messageId: MessageId): AppResult<Unit> =
        if (discard(messageId.value)) done else apply { remote.hide(messageId.value) }

    /** Unsend. */
    override suspend fun deleteForEveryone(id: ConversationId, messageId: MessageId): AppResult<Unit> {
        val row = dao.message(messageId.value) ?: return fail(AppError.NotFound)
        // A failed message never left; one being sent may have, so the server is asked.
        if (row.state == MessageRow.FAILED && discard(row.id)) return done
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
        if (row.unsent || row.hidden || row.state != MessageRow.STORED) return fail(AppError.NotFound)
        if (row.type == "gif") {
            val gif = gifOf(row) ?: return fail(AppError.NotFound)
            for (target in to) {
                val result = postGif(target, gif, null, forwarded = true)
                if (result is AppResult.Failure) return result
            }
            return done
        }
        if (row.type == "location") {
            val m = row.media?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
                ?: return fail(AppError.NotFound)
            val lat = m["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return fail(AppError.NotFound)
            val lng = m["lng"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: return fail(AppError.NotFound)
            val place = Place(
                latitude = lat,
                longitude = lng,
                accuracyMeters = m["accuracy"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt(),
                address = m["address"]?.jsonPrimitive?.contentOrNull,
            )
            for (target in to) {
                val result = postLocation(target, place, null, forwarded = true)
                if (result is AppResult.Failure) return result
            }
            return done
        }
        if (row.type != "text") return forwardMedia(row, to)
        val text = row.text ?: return fail(AppError.NotFound)
        for (target in to) {
            val result = queue(target, text, null, forwarded = true)
            if (result is AppResult.Failure) return result
        }
        return done
    }

    private suspend fun forwardMedia(row: MessageRow, to: List<ConversationId>): AppResult<Unit> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        if (row.media == null) return fail(AppError.NotFound)
        if (runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), row.media).once }.getOrDefault(false)) return fail(AppError.PermissionDenied)
        for (target in to) {
            if (dao.conversation(target.value) == null) return fail(AppError.NotFound)
            val id = newMessageId(now())
            val (media, file) = when (val copy = attempt { outbox.copyFor(row, id) }) {
                is AppResult.Success -> copy.value
                is AppResult.Failure -> return copy
            }
            dao.put(waiting(id, target, me, row.type, row.text, null, true).copy(media = media, localPath = file.path))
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

    override suspend fun openOnce(id: ConversationId, messageId: MessageId): AppResult<OpenedOnce> {
        val row = dao.message(messageId.value) ?: return fail(AppError.NotFound)
        val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: return fail(AppError.NotFound)
        if (!info.once || info.opened || info.path.isEmpty() || row.senderId == account.userId) return fail(AppError.NotFound)
        val video = row.type == "video"
        val voice = row.type == "voice"
        val fullPath = "${MediaOutbox.BUCKET}/${info.path}"
        // Fetched first: a lost connection must not use up the one look.
        val file = when (val taken = attempt { outbox.takeOnce(fullPath, if (video) ".mp4" else if (voice) (if (info.mimeType == "audio/ogg") ".ogg" else ".m4a") else ".jpg") }) {
            is AppResult.Success -> taken.value
            is AppResult.Failure -> return taken
        }
        return when (val opened = attempt { remote.openOnce(messageId.value).toRow() }) {
            is AppResult.Success -> {
                outbox.finishOnce(fullPath)
                engine.store(opened.value)
                AppResult.Success(OpenedOnce(Uri.fromFile(file), video, voice))
            }
            is AppResult.Failure -> {
                file.delete()
                opened
            }
        }
    }

    override fun closeOnce(opened: OpenedOnce) {
        opened.file.path?.let { File(it).delete() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun expiryClock(id: ConversationId): Flow<Long> = dao.observeConversation(id.value)
        .map { it?.disappearSeconds != null }.distinctUntilChanged()
        .flatMapLatest { on -> if (!on) flowOf(0L) else flow { while (true) { emit(now()); delay(60_000) } } }

    override suspend fun star(id: ConversationId, messageId: MessageId, starred: Boolean): AppResult<Unit> {
        if (dao.message(messageId.value)?.state != MessageRow.STORED) return fail(AppError.NotFound)
        return apply { remote.star(messageId.value, starred) }
    }

    override suspend fun pin(id: ConversationId, messageId: MessageId?): AppResult<Unit> = attempt {
        remote.pin(id.value, messageId?.value)
        dao.setPinned(id.value, messageId?.value)
    }

    override suspend fun starred(): AppResult<List<StarredMessage>> = attempt {
        val people = names()
        remote.starred().map { found ->
            val conversation = dao.conversation(found.conversationId)
            val remoteRow = found.card.toRow()
            val row = if (remoteRow.type == "encrypted" && !remoteRow.unsent) {
                val local = dao.message(remoteRow.id)?.takeIf { it.type != "encrypted" }
                if (local != null) {
                    remoteRow.copy(
                        type = local.type,
                        text = local.text,
                        preview = local.preview,
                        media = local.media,
                        localPath = local.localPath,
                        encrypted = true,
                        e2eTries = local.e2eTries,
                    )
                } else {
                    remoteRow
                }
            } else {
                remoteRow
            }
            StarredMessage(ConversationId(found.conversationId), conversation?.title.orEmpty(), toMessage(row, conversation, emptyMap(), people))
        }
    }

    override suspend fun search(id: ConversationId, words: String): AppResult<List<Message>> {
        val wanted = words.trim()
        if (wanted.length < 2) return AppResult.Success(emptyList())
        return attempt {
            val conversation = dao.conversation(id.value)
            val people = names()
            // Encrypted messages can only be searched here, on the phone; older ones the server can still find.
            val pattern = "%" + wanted.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            val here = dao.searchHere(id.value, pattern)
            val there = runCatching { remote.search(id.value, wanted).map { it.toRow() } }.getOrDefault(emptyList())
            (here + there.filter { t -> here.none { it.id == t.id } })
                .sortedByDescending { it.sentAt }
                .map { toMessage(it, conversation, emptyMap(), people) }
        }
    }

    override suspend fun searchEverywhere(words: String): AppResult<List<StarredMessage>> {
        val wanted = words.trim()
        if (wanted.length < 2) return AppResult.Success(emptyList())
        return attempt {
            val people = names()
            val pattern = "%" + wanted.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
            val chats = HashMap<String, ConversationRow?>()
            dao.searchEverywhere(pattern).map { row ->
                val conversation = chats.getOrPut(row.conversationId) { dao.conversation(row.conversationId) }
                StarredMessage(ConversationId(row.conversationId), conversation?.title.orEmpty(), toMessage(row, conversation, emptyMap(), people))
            }
        }
    }

    override suspend fun editHistory(id: ConversationId, messageId: MessageId): List<MessageEdit> =
        runCatching { dao.editsOf(messageId.value).map { MessageEdit(it.text, java.time.Instant.ofEpochMilli(it.replacedAt)) } }.getOrDefault(emptyList())

    override fun observeGallery(id: ConversationId): Flow<List<Message>> =
        combine(dao.gallery(id.value), dao.observeConversation(id.value), dao.people()) { rows, conversation, people ->
            val names = people.associate { it.id to it.name }
            rows.map { toMessage(it, conversation, emptyMap(), names) }
        }.distinctUntilChanged()

    override fun observeSharedFiles(id: ConversationId): Flow<List<Message>> =
        combine(dao.sharedFiles(id.value), dao.observeConversation(id.value), dao.people()) { rows, conversation, people ->
            val names = people.associate { it.id to it.name }
            rows.map { toMessage(it, conversation, emptyMap(), names) }
        }.distinctUntilChanged()

    override fun observeSharedLinks(id: ConversationId): Flow<List<Message>> =
        combine(dao.sharedLinks(id.value), dao.observeConversation(id.value), dao.people()) { rows, conversation, people ->
            val names = people.associate { it.id to it.name }
            rows.map { toMessage(it, conversation, emptyMap(), names) }
        }.distinctUntilChanged()

    private suspend fun queue(id: ConversationId, text: String, replyTo: MessageId?, forwarded: Boolean, preview: LinkPreview? = null): AppResult<MessageId> {
        val me = account.userId ?: return fail(AppError.NotSignedIn)
        if (dao.conversation(id.value) == null) return fail(AppError.NotFound)
        val reply = replyTo?.let { dao.message(it.value) }?.takeIf { it.state == MessageRow.STORED }
        if (replyTo != null && reply == null) return fail(AppError.NotFound)
        val row = waiting(newMessageId(now()), id, me, "text", text, reply, forwarded).copy(
            preview = preview?.let {
                buildJsonObject {
                    put("url", it.url)
                    it.title?.let { v -> put("title", v) }
                    it.description?.let { v -> put("description", v) }
                    it.site?.let { v -> put("site", v) }
                    it.localImage?.path?.let { v -> put("local_image", v) }
                }.toString()
            },
        )
        dao.put(row)
        return AppResult.Success(MessageId(row.id))
    }

    private fun waiting(
        messageId: String, id: ConversationId, me: String, type: String, text: String?, reply: MessageRow?, forwarded: Boolean,
    ) = MessageRow(
        id = messageId, conversationId = id.value, seq = null, changeSeq = 0, senderId = me, type = type,
        text = text, replyToId = reply?.id, replySenderId = reply?.senderId, replyType = reply?.type,
        replyText = (reply?.text ?: reply?.fileName())?.take(200), forwarded = forwarded, reactions = "{}", sentAt = now(),
        edited = false, unsent = false, hidden = false, state = MessageRow.SENDING,
    )

    private suspend fun apply(block: suspend () -> MessageCard): AppResult<Unit> = attempt {
        engine.store(block().toRow())
        engine.nudge()
    }

    private fun attachment(row: MessageRow, progress: Map<String, Float>): Attachment {
        val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: MediaInfo()
        val stored = row.state == MessageRow.STORED
        val mine = row.senderId != null && row.senderId == account.userId
        return Attachment(
            // A view-once picture is reached only by opening it.
            ref = if (stored && !info.once) MediaRef("${MediaOutbox.BUCKET}/${info.path}") else null,
            localPreview = row.localPath?.takeIf { !info.once || !mine }?.let { if ("://" in it) Uri.parse(it) else Uri.fromFile(File(it)) },
            thumbnail = info.thumbPath?.let { MediaRef("${MediaOutbox.BUCKET}/$it") },
            fileName = info.fileName,
            mimeType = info.mimeType,
            sizeBytes = info.sizeBytes,
            width = info.width,
            height = info.height,
            durationMs = info.durationMs,
            hd = info.hd,
            sticker = info.sticker,
            once = info.once,
            opened = info.opened,
            album = info.album,
            round = info.round,
            transfer = when (row.state) {
                MessageRow.SENDING, MessageRow.PREPARING -> TransferState.InProgress(progress[row.id] ?: 0f)
                MessageRow.FAILED -> TransferState.Failed(AppError.Unknown)
                // Fetched when wanted, so the bubble can offer it, show it coming, or say it has expired.
                else -> if (fetchedWhenWanted(row.type, info)) outbox.transfer("${MediaOutbox.BUCKET}/${info.path}") else TransferState.Ready
            },
        )
    }

    private fun content(row: MessageRow, progress: Map<String, Float>, who: String): MessageContent = when {
        row.unsent -> MessageContent.Deleted
        row.type == "image" -> MessageContent.Image(attachment(row, progress), row.text.orEmpty())
        row.type == "video" -> MessageContent.Video(attachment(row, progress), row.text.orEmpty())
        row.type == "file" -> MessageContent.File(attachment(row, progress))
        row.type == "voice" -> attachment(row, progress).let { MessageContent.Voice(it, info(row).waveform.orEmpty()) }
        row.type == "call" -> callOf(row)
        row.type == "location" -> row.media?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }?.let { m ->
            MessageContent.Location(
                Place(
                    m["lat"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0, m["lng"]?.jsonPrimitive?.content?.toDoubleOrNull() ?: 0.0,
                    m["accuracy"]?.jsonPrimitive?.content?.toDoubleOrNull()?.toInt(), m["address"]?.jsonPrimitive?.contentOrNull,
                ),
                liveUntil = m["live_until"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let(Instant::ofEpochMilli),
            )
        } ?: MessageContent.Deleted
        row.type == "gif" -> gifOf(row)?.let { MessageContent.Gif(it) } ?: MessageContent.Deleted
        row.type == "encrypted" && row.e2eTries >= MessageRow.E2E_LOST -> MessageContent.Unavailable
        row.type == "encrypted" -> MessageContent.Waiting
        row.type == "notice" -> MessageContent.System(noticeText(row.text, who, account.userId))
        row.type == "relay" -> MessageContent.Official(officialOf(row.text, row.media))
        else -> MessageContent.Text(row.text.orEmpty())
    }

    /** Longer for Relay Verified; the server makes the final call. */
    private fun editWindow(): Long =
        if ((account.state.value as? AccountState.SignedIn)?.profile?.verifiedAt != null) VERIFIED_EDIT_WINDOW_MS else EDIT_WINDOW_MS

    private fun previewOf(row: MessageRow): LinkPreview? {
        if (row.unsent || row.hidden || row.type != "text") return null
        val p = row.preview?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() } ?: return null
        val url = p["url"]?.jsonPrimitive?.contentOrNull ?: return null
        // As the server requires of readable ones: an https link that is really in the words.
        if (row.encrypted && (!url.startsWith("https://") || row.text?.contains(url) != true)) return null
        return LinkPreview(
            url = url,
            title = p["title"]?.jsonPrimitive?.contentOrNull,
            description = p["description"]?.jsonPrimitive?.contentOrNull,
            site = p["site"]?.jsonPrimitive?.contentOrNull,
            image = p["image_path"]?.jsonPrimitive?.contentOrNull?.let { MediaRef("${MediaOutbox.BUCKET}/$it") },
            localImage = p["local_image"]?.jsonPrimitive?.contentOrNull?.let { Uri.fromFile(File(it)) },
        )
    }

    private fun info(row: MessageRow) = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: MediaInfo()

    private fun callOf(row: MessageRow): MessageContent.Call {
        val media = row.media?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        val outcome = CallOutcome.entries.firstOrNull { it.name.equals(media?.get("outcome")?.jsonPrimitive?.content, ignoreCase = true) }
            ?: CallOutcome.FAILED
        val mine = row.senderId == account.userId
        return MessageContent.Call(
            video = media?.get("video")?.jsonPrimitive?.content == "true",
            // To the person called, a call they never answered is a missed one.
            outcome = if (!mine && (outcome == CallOutcome.CANCELLED || outcome == CallOutcome.BUSY)) CallOutcome.MISSED else outcome,
            durationSeconds = media?.get("duration_seconds")?.jsonPrimitive?.content?.toIntOrNull() ?: 0,
        )
    }

    private suspend fun names(): Map<String, String> = dao.allPeople().associate { it.id to it.name }

    private fun toMessage(row: MessageRow, conversation: ConversationRow?, progress: Map<String, Float>, names: Map<String, String> = emptyMap()): Message {
        val mine = row.senderId != null && row.senderId == account.userId
        val stored = row.state == MessageRow.STORED
        val group = conversation?.group == true
        return Message(
            id = MessageId(row.id),
            senderId = UserId(row.senderId.orEmpty()),
            fromMe = mine,
            content = content(row, progress, if (mine) "you" else if (group) names[row.senderId] ?: "someone" else "they"),
            senderName = if (group && !mine && row.type != "notice") names[row.senderId] ?: "Someone" else null,
            replyTo = row.replyToId?.let {
                val name = when (row.replySenderId) {
                    null -> ""
                    account.userId -> (account.state.value as? AccountState.SignedIn)?.profile?.displayName.orEmpty()
                    else -> if (group) names[row.replySenderId].orEmpty() else conversation?.title.orEmpty()
                }
                ReplyPreview(MessageId(it), name, kindOf(row.replyType), row.replyText.orEmpty())
            },
            forwarded = row.forwarded,
            reactions = reactions(row.reactions),
            sentAt = Instant.ofEpochMilli(row.sentAt),
            edited = row.edited,
            status = if (mine && row.type != "call") statusOf(row.state, row.seq, conversation) else null,
            canEdit = mine && stored && !row.unsent && row.type == "text" && now() - row.sentAt < editWindow(),
            canDeleteForEveryone = mine && !row.unsent && row.type != "call" && (row.state == MessageRow.STORED || row.state == MessageRow.FAILED),
            starred = row.starred,
            preview = previewOf(row),
        )
    }

    private fun reactions(text: String): Map<String, List<UserId>> = runCatching {
        Json.parseToJsonElement(text).jsonObject.mapValues { (_, users) ->
            users.jsonArray.map { UserId(it.jsonPrimitive.content) }
        }
    }.getOrDefault(emptyMap())

    private companion object {
        const val PAGE = 50
        const val MAX_TEXT = 4000
    }
}

internal class CurrentConversation : ActiveConversation, OpenChat {
    private val _id = MutableStateFlow<ConversationId?>(null)
    override val id: StateFlow<ConversationId?> = _id

    override fun set(id: ConversationId?) {
        _id.value = id
    }
}

/** Photos, videos, voice and documents wait for a tap. Stickers load by themselves; view once has its own way. */
internal fun fetchedWhenWanted(type: String, info: MediaInfo): Boolean =
    type in setOf("image", "video", "voice", "file") && !info.sticker && !info.once
