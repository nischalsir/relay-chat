package com.talkora.core.data

import com.talkora.core.contracts.AppWindow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.transformLatest
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.status.SessionStatus
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** Keeps the device's copy in step with the server, and sends waiting messages. */
internal class SyncEngine(
    private val client: SupabaseClient,
    private val remote: ChatRemote,
    private val database: LocalDatabase,
    private val account: Account,
    private val media: MediaOutbox,
    /** Whether the app is on screen. */
    private val foreground: Flow<Boolean>,
    private val scope: CoroutineScope,
    private val e2e: com.talkora.core.data.e2e.E2e,
    /** Whether data saver is on and the phone is on mobile data: then photos wait for a tap too. */
    private val savingData: () -> Boolean = { false },
    /** Whether the phone is on Wi-Fi (or another connection that isn't metered). */
    private val wifi: () -> Boolean = { false },
    /** Emits when a network becomes available again. */
    private val networkBack: Flow<Unit> = MutableSharedFlow(),
    /** Asks for the background job that finishes sending if the app is closed first. */
    private val wantBackgroundSend: () -> Unit = {},
) : CallHints, PushSync {
    /** Chats a push or a live hint named: caught up before everything else, so their new messages show at once. */
    private val hot: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    /** A few files at a time, so arrivals don't crowd out what someone taps. */
    private val arrivals = kotlinx.coroutines.sync.Semaphore(2)
    /** When this phone last checked its encryption keys. */
    @Volatile private var keysCheckedAt = 0L
    @Volatile private var keysCheckedFor: String? = null
    private val callHints = MutableSharedFlow<CallHint>(extraBufferCapacity = 64)
    /** Friends or requests changed (true), or realtime came back and they may have (false). */
    val friendHints = MutableSharedFlow<Boolean>(extraBufferCapacity = 8)
    /** A live location in this chat moved or stopped. */
    val liveHints = MutableSharedFlow<String>(extraBufferCapacity = 16)
    override val calls: Flow<CallHint> = callHints
    private val dao = database.chats()
    private val inboxLock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    /** Chats whose catch-up failed, each waiting on its own. */
    private val retry = ChatRetry()
    /** The one pending wake-up for a chat whose wait ends. */
    @Volatile private var retryWake: kotlinx.coroutines.Job? = null
    /** When stories were last fetched. */
    @Volatile private var storiesAt = 0L
    private val ready = MutableStateFlow<String?>(null)

    init {
        scope.launch { dao.dropPreparing() }
        scope.launch {
            account.state.map { (it as? AccountState.SignedIn)?.takeIf { s -> s.profile?.username != null }?.userId }
                .distinctUntilChanged()
                .collectLatest { me ->
                    ready.value = null
                    if (me == null) return@collectLatest
                    takeOwnership(me)
                    ready.value = me
                    // What is on the phone shows already; the rest waits for the sign-in to be renewed.
                    client.auth.sessionStatus.first { it !is SessionStatus.Initializing }
                    coroutineScope {
                        // Only while someone could be looking, or a call needs it; pushes cover the rest.
                        launch { live().collectLatest { on -> if (on) listen(me) } }
                        launch { sendOutgoing(me) }
                        launch { send(dao.observeNextMedia()) { media.send(it) } }
                        launch { announce(me) }
                        launch { keepUp(me) }
                    }
                }
        }
    }

    /** Removes everything from the device. Call after signing out. */
    suspend fun wipe() {
        withTimeoutOrNull(5_000) { ready.first { it == null } }
        withContext(kotlinx.coroutines.Dispatchers.IO) { database.clearAllTables() }
    }

    override suspend fun opened(messageId: String): String? = withTimeoutOrNull(10_000) {
        nudge()
        while (true) {
            val row = dao.message(messageId)
            if (row != null && row.type != "encrypted") {
                val raw = row.text.orEmpty()
                val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() }
                val gif = if (row.type == "gif") row.media?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject }.getOrNull() } else null
                val gifKind = (gif?.get("kind") as? kotlinx.serialization.json.JsonPrimitive)?.content
                return@withTimeoutOrNull when {
                    info?.once == true -> "View-once photo"
                    info?.sticker == true || gifKind == "sticker" -> "Sticker"
                    info?.round == true -> "Video message"
                    raw.startsWith("[relay-story-reply:mention-") -> "📸 Mentioned you in their story"
                    raw.startsWith("[relay-story-reply:") -> {
                        val body = raw.substringAfter(']', "").trim()
                        val what = if (raw.startsWith("[relay-story-reply:note:")) "note" else "story"
                        if (body.isNotEmpty()) "Replied to your $what: $body" else "Replied to your $what"
                    }
                    com.talkora.core.contracts.GiftText.readable(raw) != null -> com.talkora.core.contracts.GiftText.readable(raw)
                    raw.startsWith("[relay-poll:") -> {
                        val q = raw.lineSequence().drop(1).firstOrNull()?.trim().orEmpty()
                        if (q.isNotEmpty()) "📊 Poll: $q" else "📊 Poll"
                    }
                    raw.isNotBlank() -> raw
                    row.type == "image" -> "📷 Photo"
                    row.type == "video" -> "🎥 Video"
                    row.type == "voice" -> "🎤 Voice message"
                    row.type == "gif" -> if (gifKind == "meme") "Meme" else "GIF"
                    row.type == "location" -> "📍 Location"
                    row.type == "file" -> info?.fileName?.takeIf { it.isNotBlank() }?.let { "📎 $it" } ?: "📎 File"
                    else -> row.text
                }
            }
            delay(400)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** Asks for a sync soon. */
    override suspend fun delivered(conversation: String, seq: Long) {
        // A phone woken from nothing may need a while to renew its sign-in.
        client.awaitSession(8_000)
        for (pause in listOf(0L, 1_500, 3_000)) {
            delay(pause)
            if (attempt { remote.markDelivered(conversation, seq) } is AppResult.Success) {
                dao.deliveredSent(conversation, seq)
                return
            }
        }
    }

    override fun nudge() {
        wake.trySend(Unit)
    }

    override suspend fun heartbeat() {
        heartbeatIfSignedIn()
    }

    override suspend fun heartbeatIfSignedIn(): Boolean {
        // Woken from the background, the account may still be loading.
        val status = withTimeoutOrNull(10_000) { client.auth.sessionStatus.first { it !is SessionStatus.Initializing } }
            ?: return false
        if (status is SessionStatus.NotAuthenticated) return false
        if (withTimeoutOrNull(10_000) { ready.first { it != null } } == null) return false
        // On screen, the foreground loop already keeps last seen current: one heartbeat, not two.
        if (foreground.first()) return true
        attempt { remote.touchLastSeen() }
        return true
    }

    /** Forces key registration/refill on the next sync (e.g. if a global sign-out failed mid-teardown). */
    fun recheckKeys() {
        keysCheckedAt = 0L
        keysCheckedFor = null
        nudge()
    }

    override suspend fun drainOutbox(maxMs: Long): Boolean = withTimeoutOrNull(maxMs) {
        // Woken from nothing: the engine starts its lanes once the account is loaded.
        if (withTimeoutOrNull(30_000) { ready.first { it != null } } == null) return@withTimeoutOrNull account.userId == null
        // The lanes run from the waiting rows themselves; no refresh pass is needed to start them.
        dao.observeOutgoing().first { it.isEmpty() }
        true
    } ?: false

    override fun heartbeatSoon() {
        scope.launch { heartbeat() }
    }

    override fun hurry(conversation: String) {
        if (conversation.isNotBlank()) hot += conversation
        nudge()
    }

    override suspend fun arrived(messageId: String) {
        while (dao.message(messageId) == null) delay(250)
    }

    /** One account per database: another account's leftovers are removed first. */
    private suspend fun takeOwnership(me: String) {
        if (dao.owner() == me) return
        withContext(kotlinx.coroutines.Dispatchers.IO) { database.clearAllTables() }
        dao.putOwner(OwnerRow(userId = me))
    }

    private suspend fun keepUp(me: String) = coroutineScope {
        nudge()
        launch {
            // In case a hint was missed; never in the background, where it would only use the battery.
            foreground.distinctUntilChanged().collectLatest { shown ->
                while (shown) {
                    delay(SAFETY_SYNC_MS)
                    nudge()
                }
            }
        }
        launch {
            var callsAskedAt = 0L
            foreground.distinctUntilChanged().filter { it }.collect {
                nudge()
                // Back on screen: is a call ringing? Not again within 30 s of the last time this asked.
                val now = System.currentTimeMillis()
                if (dueAgain(callsAskedAt, now, FOREGROUND_CALLS_EVERY)) {
                    callsAskedAt = now
                    callHints.emit(CallHint.CALL)
                }
            }
        }
        // The network came back: catch up at once.
        launch { networkBack.collect { nudge() } }
        var wait = 1_000L
        while (isActive) {
            wake.receive()
            if (attempt { refresh(me) } is AppResult.Success) {
                wait = 1_000
            } else {
                // The network coming back ends the wait at once.
                withTimeoutOrNull(wait) { networkBack.first() }
                wait = (wait * 2).coerceAtMost(30_000)
                nudge()
            }
        }
    }

    /** Reads the chat list, then whatever changed in each chat. */
    suspend fun refresh(me: String = requireNotNull(account.userId)) {
        // Not before another account's leftovers are gone, or they would be removed afterwards.
        ready.first { it == me }
        inboxLock.withLock { refreshLocked(me) }
    }

    private suspend fun refreshLocked(me: String) {
        flushReads()
        // Keys are needed before anything encrypted can be opened; otherwise their top-up waits until the end.
        if (e2e.device() == null) checkKeys(me)
        // The chat a push or a live hint named: one small request, and its new message is on the phone. A chat this
        // phone doesn't have yet is listed by the full pass below.
        var storyHint = false
        for (id in hot.toList()) {
            hot -= id
            val here = dao.conversation(id)
            // Unknown here: it may be a new story, so stories are asked for too.
            if (here == null || here.story) storyHint = true
            here?.let { attempt { catchUp(it) } }
        }
        val before = dao.allConversations().associateBy { it.id }
        // The list first: written as soon as it arrives, with the stories already here, so chats show even if
        // nothing else gets through. Only this call failing fails the pass.
        val inbox = remote.inbox().map { it.toRow() }
        val storiesHere = before.values.filter { it.story }
        dao.replaceInbox((inbox + storiesHere).map { withOpenedLast(it) })
        attempt { learnPeople(before, inbox) }
        // Stories now and then, or when a hint may be about one; if they can't be fetched, the ones here stay.
        val now = System.currentTimeMillis()
        if (storyHint || storiesAt == 0L || now - storiesAt >= STORIES_EVERY) {
            val stories = attempt { remote.stories().map { it.toRow() } }
            if (stories is AppResult.Success) {
                storiesAt = now
                dao.replaceInbox((inbox + stories.value).map { withOpenedLast(it) })
            }
        }
        // Each chat catches up on its own: one that fails waits a while, and the rest carry on.
        val currentAll = dao.allConversations()
        for (row in currentAll) {
            if (row.syncedChange >= row.changeCounter) {
                retry.succeeded(row.id)
            } else if (retry.due(row.id)) {
                if (attempt { catchUp(row) } is AppResult.Success) retry.succeeded(row.id) else retry.failed(row.id)
            }
            attempt { confirmDelivery(row.id, me) }
        }
        // Encrypted messages that couldn't open inline are retried here, and resend requests are answered.
        attempt { e2e.openWaiting(me) }
        attempt { e2e.answerRequests() }
        for (row in currentAll) {
            if (row.lastType == "encrypted") listOpened(row.id)
        }
        checkKeys(me)
        // A chat left waiting is tried again when its wait is over, even if nothing else wakes the engine.
        retry.retainOnly(currentAll.map { it.id }.toSet())
        retry.wakeAt()?.let { at ->
            retryWake?.cancel()
            retryWake = scope.launch {
                delay(at - System.currentTimeMillis())
                nudge()
            }
        }
    }

    /** Voice messages and photos that just came in are fetched now, so they play or open without a wait. */
    private fun fetchOnArrival(rows: List<MessageRow>) {
        val me = account.userId ?: return
        val now = System.currentTimeMillis()
        val onWifi = runCatching { wifi() }.getOrDefault(false)
        val saving = runCatching { savingData() }.getOrDefault(false)
        rows.filter { fetchesOnArrival(it, me, now, onWifi, saving) }
            // The newest first: that's the one about to be looked at.
            .sortedByDescending { it.sentAt }
            .forEach { row -> scope.launch { arrivals.withPermit { attempt { media.fetchOnArrival(row) } } } }
    }

    /** Once the newest message of a chat is opened, the chat list says what it is. */
    private suspend fun listOpened(conversation: String) {
        val row = dao.conversation(conversation) ?: return
        if (row.lastType == "encrypted") withOpenedLast(row).takeIf { it != row }?.let { dao.put(it) }
    }

    /** The chat list shows the newest message as this phone opened it; the server only knows it was encrypted. */
    private suspend fun withOpenedLast(row: ConversationRow, fresh: List<MessageRow> = emptyList()): ConversationRow {
        if (row.lastType != "encrypted" || row.lastUnsent) return row
        val opened = fresh.firstOrNull { it.seq == row.lastSeq } ?: dao.messageAt(row.id, row.lastSeq)
        if (opened?.type == "encrypted" && opened.e2eTries >= MessageRow.E2E_LOST) return row.copy(lastText = "Message unavailable on this phone")
        if (opened == null || opened.type == "encrypted") return row.copy(lastText = "Waiting for this message")
        // Described the way the server describes readable ones.
        val info = opened.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() }
        val gif = if (opened.type == "gif") opened.media?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject }.getOrNull() } else null
        val gifKind = (gif?.get("kind") as? kotlinx.serialization.json.JsonPrimitive)?.content
        return when {
            info?.once == true -> row.copy(lastType = "view_once", lastText = null)
            info?.sticker == true || gifKind == "sticker" -> row.copy(lastType = "sticker", lastText = null)
            info?.round == true -> row.copy(lastType = "video", lastText = VIDEO_MESSAGE)
            opened.type == "gif" -> row.copy(lastType = "gif", lastText = if (gifKind == "meme") "Meme" else null)
            opened.type == "location" -> row.copy(lastType = "location", lastText = gif?.get("address")?.toString()?.trim('"')
                ?: opened.media?.let { runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(it) as kotlinx.serialization.json.JsonObject)["address"]?.toString()?.trim('"') }.getOrNull() } ?: "Location")
            opened.type == "file" -> row.copy(lastType = "file", lastText = info?.fileName)
            else -> row.copy(lastType = opened.type, lastText = opened.text)
        }
    }

    /** Keys are made on first sign-in and topped up now and then. A failure is tried again at the next sync. */
    private suspend fun checkKeys(me: String) {
        val now = System.currentTimeMillis()
        // Signing out takes this phone's keys away: whoever signs in next needs new ones straight away.
        if (keysCheckedFor == me && now - keysCheckedAt < KEYS_EVERY && e2e.device() != null) return
        if (attempt { e2e.ensure(me) } is AppResult.Success) {
            keysCheckedAt = now
            keysCheckedFor = me
        }
    }

    /** Encrypted when the other person's phones have keys; otherwise the old way, for older versions of the app. */
    private suspend fun sendText(row: MessageRow, me: String): MessageRow {
        val chat = dao.conversation(row.conversationId)
        val hasMembers = if (chat?.group == true) true else chat?.otherUserId != null
        if (hasMembers) {
            e2e.sendText(row)?.let { return it }
            if (chat?.group == true) throw ServerCodeException("encrypted_only")
        }
        return remote.send(row).toRow()
    }

    /** One waiting message to the server: a text, or a GIF or a place. */
    suspend fun deliver(row: MessageRow, me: String): MessageRow = when (row.type) {
        "gif", "location" -> sendWithMedia(row)
        else -> sendText(row, me)
    }

    /** A GIF or a place: encrypted when the chat is, otherwise the old way (never in a group). */
    private suspend fun sendWithMedia(row: MessageRow): MessageRow {
        val what = row.media?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
            ?: throw ServerCodeException("invalid_media")
        val group = dao.conversation(row.conversationId)?.group == true
        if (e2e.willEncrypt(row.conversationId)) {
            val content = kotlinx.serialization.json.buildJsonObject {
                put("v", kotlinx.serialization.json.JsonPrimitive(1))
                put("t", kotlinx.serialization.json.JsonPrimitive(row.type))
                put("media", what)
            }
            val card = e2e.send(row, content, null)
                ?: throw if (group) ServerCodeException("encrypted_only") else java.io.IOException("e2e_send_failed")
            return card.toRow().copy(type = row.type, media = row.media, encrypted = true)
        }
        if (group) throw ServerCodeException("encrypted_only")
        return when (row.type) {
            "gif" -> remote.sendGif(row.id, row.conversationId, what, row.replyToId, row.forwarded).toRow()
            else -> remote.sendLocation(row.id, row.conversationId, what, row.replyToId).toRow()
        }
    }

    /** Names of people in groups, for who sent what; fetched when a group's members change or a name is missing. */
    private suspend fun learnPeople(before: Map<String, ConversationRow>, now: List<ConversationRow>) {
        val known = dao.allPeople().map { it.id }.toSet()
        for (row in now.filter { it.group && !it.hasLeft }) {
            if (row.members == before[row.id]?.members && row.memberIds().all { it in known }) continue
            val members = runCatching { remote.groupMembers(row.id) }.getOrNull() ?: continue
            dao.putPeople(members.map { PersonRow(it.userId, it.name, it.avatarPath?.let { p -> "avatars/$p" }) })
        }
    }

    private data class OpenedBatch(
        val rows: List<MessageRow>,
        val ackIds: List<String> = emptyList(),
        val outgoingIds: List<String> = emptyList(),
    )

    /**
     * The server keeps nothing readable of an encrypted message, so what this phone has already opened (or wrote)
     * is kept when the server's copy comes back; everything else (ticks, reactions, unsend) is the server's.
     */
    private suspend fun keepOpened(rows: List<MessageRow>): OpenedBatch {
      // Unsent in this same batch: not quoted any more.
      val gone = rows.filter { it.unsent }.map { it.id }.toSet()
      return rows.map { incoming ->
        // A reply to an encrypted message quotes this phone's copy of it (a document by its name).
        val quoted = if (incoming.replyToId != null && incoming.replyText == null && incoming.replyType == "encrypted" && incoming.replyToId !in gone) {
            dao.message(incoming.replyToId)?.takeIf { it.type != "encrypted" && !it.unsent }
        } else null
        val quote = quoted?.let { q -> q.text ?: q.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it).fileName }.getOrNull() } }
        val row = if (quoted == null) incoming else incoming.copy(replyText = quote?.take(200), replyType = quoted.type)
        if (row.type != "encrypted") return@map row
        // A restored backup stands in for this phone's own copy until it has one.
        val known = dao.message(row.id)?.takeIf { it.type != "encrypted" }
            ?: dao.restored(row.id)?.takeIf { !row.unsent }?.let { r ->
                val mObj = r.media?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                val pObj = r.preview?.let { runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                e2e.remember(com.talkora.core.data.e2e.E2e.fileKeysOf(mObj, pObj))
                row.copy(type = r.type, text = r.text, preview = r.preview, media = r.media, localPath = null, e2eTries = 0)
            }
            ?: dao.message(row.id)
        if (row.unsent) dao.forgetRestored(listOf(row.id))
        when {
            row.unsent -> row.copy(encrypted = true)
            known == null -> row
            // A view-once one that was opened: nothing of it is kept, here either.
            known.type != "encrypted" && row.media?.contains("\"opened\":true") == true -> row.copy(
                type = known.type, text = null, preview = null, localPath = null, encrypted = true, e2eTries = known.e2eTries,
                media = mediaJson.encodeToString(MediaInfo.serializer(), MediaInfo(once = true, opened = true, mimeType = known.media?.let {
                    runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it).mimeType }.getOrNull()
                }.orEmpty())),
            )
            known.type != "encrypted" -> row.copy(type = known.type, text = known.text, preview = known.preview, media = known.media,
                localPath = known.localPath, encrypted = true, e2eTries = known.e2eTries)
            else -> row.copy(e2eTries = known.e2eTries)
        }
    }.let { merged ->
        val me = account.userId ?: return@let OpenedBatch(merged)
        val opened = attempt { e2e.openIncoming(merged, me) }
        if (opened is AppResult.Success) {
            val batch = opened.value
            // A view-once picture just opened is fetched now, so opening it later does not wait.
            batch.rows.filter { it.encrypted && it.senderId != me && it.media?.contains("\"once\":true") == true && it.media.contains("\"opened\":true").not() }
                .forEach { row -> scope.launch { attempt { media.fetchAhead(row) } } }
            OpenedBatch(batch.rows, batch.ackIds, batch.outgoingIds)
        } else OpenedBatch(merged)
    }
    }

    private suspend fun catchUp(row: ConversationRow) {
        if (row.syncedChange == 0L) {
            val page = remote.page(row.id, null, PAGE)
            val batch = keepOpened(page.map { it.toRow() })
            dao.storeFirstPage(row.id, batch.rows, row.changeCounter, more = page.size == PAGE)
            e2e.confirmOpened(batch.ackIds, batch.outgoingIds)
            listOpened(row.id)
            fetchAhead(page)
            fetchOnArrival(batch.rows)
            return
        }
        var after = row.syncedChange
        while (true) {
            val changes = remote.sync(row.id, after, SYNC_ROWS)
            if (changes.isEmpty()) {
                // Conversation-level bumps (e.g. pin_message) raise change_counter without touching message rows;
                // advance syncedChange so we don't re-poll sync_messages indefinitely.
                if (row.changeCounter > after) dao.storeChanges(row.id, emptyList(), row.changeCounter)
                break
            }
            val last = changes.last().changeSeq
            // A full answer may end in the middle of one change, so that change is asked for again.
            val complete = if (changes.size == SYNC_ROWS && changes.first().changeSeq < last) last - 1 else last
            changes.filter { it.deletedAt != null || it.hidden }.forEach { gone -> dao.message(gone.id)?.let(media::forget) }
            // Changes to history older than what is loaded wait for that page. Opening them now would use up their
            // envelopes (an edit is sent once to each phone) for rows that are then not kept.
            val floor = dao.conversation(row.id)?.floorSeq ?: 0
            val batch = keepOpened(changes.map { it.toRow() }.filter { (it.seq ?: 0) >= floor })
            dao.storeChanges(row.id, batch.rows, complete)
            e2e.confirmOpened(batch.ackIds, batch.outgoingIds)
            listOpened(row.id)
            fetchAhead(changes)
            fetchOnArrival(batch.rows)
            if (changes.size < SYNC_ROWS) break
            after = complete
        }
    }

    /** A view-once picture is fetched before it is opened, so that opening it does not wait. */
    private fun fetchAhead(cards: List<MessageCard>) {
        val me = account.userId ?: return
        // Not an encrypted one: its key is only known once the message is opened.
        cards.filter { it.type != "encrypted" && it.flag("once") && !it.flag("opened") && it.senderId != me && !it.hidden && it.deletedAt == null }
            .forEach { card -> scope.launch { attempt { media.fetchAhead(card.toRow()) } } }
    }

    private suspend fun confirmDelivery(id: String, me: String) {
        val row = dao.conversation(id) ?: return
        val newest = dao.newestFromOthers(id, me) ?: return
        if (newest <= row.deliveredSent) return
        remote.markDelivered(id, newest)
        dao.deliveredSent(id, newest)
    }

    /** Reads made offline are reported once the network is back. */
    private suspend fun flushReads() {
        for (row in dao.allConversations()) {
            if (row.readWanted > row.readSent) reportRead(row.id, row.readWanted)
        }
    }

    /** A single answer from the server, with any files it removed. */
    suspend fun store(answer: MessageRow) {
        if (answer.unsent || answer.hidden) dao.message(answer.id)?.let(media::forget)
        val batch = keepOpened(listOf(answer))
        dao.storeAnswer(batch.rows.single())
        e2e.confirmOpened(batch.ackIds, batch.outgoingIds)
        listOpened(answer.conversationId)
    }

    suspend fun reportRead(id: String, seq: Long) {
        remote.markRead(id, seq)
        dao.readSent(id, seq)
    }

    suspend fun loadOlder(id: String) {
        val row = dao.conversation(id) ?: return
        if (!row.hasOlder || row.syncedChange == 0L) return
        val page = remote.page(id, row.floorSeq, PAGE)
        val batch = keepOpened(page.map { it.toRow() })
        dao.storeOlder(id, batch.rows, more = page.size == PAGE)
        e2e.confirmOpened(batch.ackIds, batch.outgoingIds)
    }

    private suspend fun listen(me: String) {
        val topic = "user:$me"
        while (true) {
            val channel = client.channel(topic) { isPrivate = true }
            try {
                coroutineScope {
                    launch {
                        merge(channel.broadcastFlow<JsonObject>("message"), channel.broadcastFlow<JsonObject>("receipt"))
                            .collect { hint ->
                                val chat = (hint["conversation_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content
                                if (chat != null) hurry(chat) else nudge()
                            }
                    }
                    launch { channel.broadcastFlow<JsonObject>("call").collect { callHints.emit(CallHint.CALL) } }
                    launch { channel.broadcastFlow<JsonObject>("signal").collect { callHints.emit(CallHint.SIGNAL) } }
                    launch { channel.broadcastFlow<JsonObject>("friends").collect { friendHints.emit(true) } }
                    launch {
                        channel.broadcastFlow<JsonObject>("live").collect { hint ->
                            (hint["conversation_id"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { liveHints.emit(it) }
                        }
                    }
                    launch {
                        // Catch up on whatever happened while disconnected.
                        channel.status.filter { it == RealtimeChannel.Status.SUBSCRIBED }.collect {
                            nudge()
                            callHints.emit(CallHint.CALL)
                            friendHints.emit(false)
                        }
                    }
                    attempt { channel.subscribe() }
                    waitUntilLost(channel)
                    throw Lost()
                }
            } catch (_: Lost) {
                delay(2_000)
            } finally {
                withContext(NonCancellable) { attempt { client.realtime.removeChannel(channel) } }
            }
        }
    }

    private class Lost : Exception()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun live(): Flow<Boolean> = combine(foreground, AppWindow.inCall) { shown, call -> shown || call }
        .distinctUntilChanged()
        .transformLatest { on ->
            if (on) emit(true) else {
                delay(LIVE_GRACE_MS)
                emit(false)
            }
        }
        .distinctUntilChanged()

    /** Returns when the channel has been down for a while. */
    private suspend fun waitUntilLost(channel: RealtimeChannel) {
        while (true) {
            val recovered = withTimeoutOrNull(15_000) { channel.status.first { it == RealtimeChannel.Status.SUBSCRIBED } }
            if (recovered == null) return
            channel.status.first { it != RealtimeChannel.Status.SUBSCRIBED }
        }
    }

    /**
     * Texts go out in one lane per chat: in order within a chat, and a chat waiting to try again never holds up
     * another. Once nothing is left waiting, one refresh pass runs (not one per message).
     */
    private suspend fun sendOutgoing(me: String) = coroutineScope {
        val lanes = SendLanes()
        val unknownTries = HashMap<String, Int>()
        val poke = Channel<Unit>(Channel.CONFLATED)
        launch { dao.observeOutgoing().collect { poke.trySend(Unit) } }
        launch {
            networkBack.collect {
                lanes.wakeAll()
                poke.trySend(Unit)
            }
        }
        // Leaving the app with something still waiting: the background job finishes it if the app is closed.
        launch {
            foreground.distinctUntilChanged().filter { !it }.collect {
                if (dao.observeOutgoing().first().isNotEmpty()) runCatching { wantBackgroundSend() }
            }
        }
        var queued = false
        var backstop = false
        fun askBackstop() {
            if (backstop) return
            backstop = true
            runCatching { wantBackgroundSend() }
        }
        while (true) {
            // Read fresh each time, so a message just answered is never picked again from an older list.
            val rows = dao.observeOutgoing().first()
            if (rows.isEmpty()) {
                if (queued) {
                    queued = false
                    nudge()
                }
                backstop = false
                unknownTries.clear()
                poke.receive()
                continue
            }
            queued = true
            val row = lanes.next(rows)
            if (row == null) {
                // Every chat with something waiting is resting: sleep until the first wait ends, a new message is
                // written, or the network comes back.
                val at = lanes.nextWakeAt()
                if (at == null) poke.receive() else withTimeoutOrNull((at - System.currentTimeMillis()).coerceAtLeast(1)) { poke.receive() }
                continue
            }
            when (val result = attempt { deliver(row, me) }) {
                is AppResult.Success -> {
                    dao.storeAnswer(result.value)
                    lanes.clear(row.conversationId)
                    unknownTries.remove(row.id)
                }
                is AppResult.Failure -> {
                    val tries = if (result.error == AppError.Unknown) (unknownTries[row.id] ?: 0) + 1 else 0
                    if (tries > 0) unknownTries[row.id] = tries
                    when (outcomeOf(result.error, tries)) {
                        SendOutcome.RETRY -> {
                            lanes.rest(row.conversationId)
                            askBackstop()
                        }
                        SendOutcome.FAIL -> {
                            unknownTries.remove(row.id)
                            dao.moveState(row.id, MessageRow.SENDING, MessageRow.FAILED)
                        }
                    }
                }
            }
        }
    }

    /** Sends waiting files one at a time, in order. */
    private suspend fun send(next: Flow<MessageRow?>, deliver: suspend (MessageRow) -> AppResult<MessageRow>) {
        var wait = 1_000L
        var refusals = 0
        var lastRowId: String? = null
        while (true) {
            val row = next.first { it != null } ?: continue
            if (row.id != lastRowId) {
                lastRowId = row.id
                refusals = 0
            }
            when (val result = deliver(row)) {
                is AppResult.Success -> {
                    dao.storeAnswer(result.value)
                    wait = 1_000
                    refusals = 0
                    nudge()
                }
                is AppResult.Failure -> when (result.error) {
                    AppError.Offline, AppError.NotSignedIn, is AppError.RateLimited -> {
                        // On a weak network a message tries again soon: a long wait felt like the app had stopped.
                        delay(wait)
                        wait = (wait * 2).coerceAtMost(SEND_RETRY_MAX_MS)
                    }
                    // Possibly a passing server fault.
                    AppError.Unknown -> if (++refusals < 3) delay(2_000) else {
                        refusals = 0
                        dao.moveState(row.id, MessageRow.SENDING, MessageRow.FAILED)
                    }
                    else -> dao.moveState(row.id, MessageRow.SENDING, MessageRow.FAILED)
                }
            }
        }
    }

    /** While the app is on screen: online, and last seen kept current. */
    private suspend fun announce(me: String) = foreground.distinctUntilChanged().collectLatest { visible ->
        if (!visible) return@collectLatest
        val channel = client.channel("presence:$me") { isPrivate = true }
        try {
            coroutineScope {
                // The library switches presence on only for channels that also listen for it.
                launch { channel.presenceChangeFlow().collect {} }
                launch {
                    channel.status.filter { it == RealtimeChannel.Status.SUBSCRIBED }
                        .collect { attempt { channel.track(JsonObject(emptyMap())) } }
                }
                // Refused by the server while last seen is switched off.
                attempt { channel.subscribe() }
                while (isActive) {
                    attempt { remote.touchLastSeen() }
                    delay(60_000)
                }
            }
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(3_000) {
                    attempt { client.realtime.removeChannel(channel) }
                    attempt { remote.touchLastSeen() }
                }
            }
        }
    }

    private companion object {
        const val KEYS_EVERY = 3_600_000L
        /** Coming back to the app asks about calls at most this often; call hints and reconnects always do. */
        const val FOREGROUND_CALLS_EVERY = 30_000L
        /** Stories are asked for at most this often, unless a hint may be about one. */
        const val STORIES_EVERY = 60_000L
        const val PAGE = 50
        const val SYNC_ROWS = 200
        const val SAFETY_SYNC_MS = 30_000L
        /** A quick look at another app keeps the connection. */
        const val LIVE_GRACE_MS = 60_000L
    }
}

/** How a video message is listed in the chats (see TalkoraFormatting). */
internal const val VIDEO_MESSAGE = "Video message"
