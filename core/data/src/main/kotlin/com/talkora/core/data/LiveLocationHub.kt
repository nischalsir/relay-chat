package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.LiveLocations
import com.talkora.core.contracts.LivePosition
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.Place
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Duration
import java.time.Instant

/**
 * Live location on this phone: starts and stops sharing, hands each move to the server sealed (see [LiveSeal]), and reads
 * the moves of everyone sharing in a chat. [LiveLocationService] keeps it going while the app is closed.
 */
internal class LiveLocationHub(
    private val context: Context,
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val messages: MessageRepository,
    private val engine: SyncEngine,
    private val prefsName: () -> String,
    scope: CoroutineScope,
) : LiveLocations {
    @Serializable
    private data class Share(val message: String, val conversation: String, val key: String, val until: Long)

    private val shares = MutableStateFlow(emptyList<Share>())
    private val lock = Mutex()

    override val sharing: StateFlow<Set<MessageId>> =
        shares.map { list -> list.mapTo(mutableSetOf()) { MessageId(it.message) } }.stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** When the last of this phone's live locations ends. */
    val endsAt: Long? get() = shares.value.maxOfOrNull { it.until }

    /** This account's shares, after a start or an account switch. */
    fun reload() {
        val now = System.currentTimeMillis()
        shares.value = runCatching {
            prefs().getString(KEY, null)?.let { Json.decodeFromString(ListSerializer(Share.serializer()), it) }
        }.getOrNull().orEmpty().filter { it.until > now }
    }

    override suspend fun start(id: ConversationId, place: Place, minutes: Int, replyTo: MessageId?): AppResult<MessageId> {
        if (minutes !in 1..MAX_MINUTES) return fail(AppError.InvalidInput("minutes"))
        val repo = messages as? SupabaseMessageRepository ?: return fail(AppError.Unknown)
        val until = Instant.now().plus(Duration.ofMinutes(minutes.toLong()))
        val key = LiveSeal.newKey()
        val sent = repo.sendLiveLocation(id, place, until, key, replyTo)
        if (sent !is AppResult.Success) return sent
        val message = sent.value.value
        val started = attempt { remote.liveStart(message, until) }
        if (started is AppResult.Failure) {
            // A live location that can never move would mislead: take it back.
            messages.deleteForEveryone(id, sent.value)
            return started
        }
        lock.withLock {
            shares.value = shares.value + Share(message, id.value, key, until.toEpochMilli())
            save()
        }
        runCatching { remote.liveMove(message, LiveSeal.seal(key, message, place, System.currentTimeMillis())) }
        LiveLocationService.start(context)
        return sent
    }

    override suspend fun stop(message: MessageId): AppResult<Unit> {
        drop(message.value)
        return attempt { remote.liveStop(message.value) }
    }

    /** From the notification: stop all of them. */
    suspend fun stopAll() {
        shares.value.forEach { stop(MessageId(it.message)) }
    }

    /** The phone moved (or is still there, from time to time): tell every chat it is shared with. */
    suspend fun moved(place: Place) {
        val now = System.currentTimeMillis()
        for (share in shares.value) {
            if (share.until <= now) {
                drop(share.message)
                continue
            }
            try {
                remote.liveMove(share.message, LiveSeal.seal(share.key, share.message, place, now))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                // Stopped on another phone, unsent, or the chat is gone.
                if (listOf("ended", "not_found", "not_allowed").any { it in e.message.orEmpty() }) drop(share.message)
            }
        }
    }

    /** Drops the ones whose time is up. */
    suspend fun expire() {
        val now = System.currentTimeMillis()
        shares.value.filter { it.until <= now }.forEach { drop(it.message) }
    }

    private suspend fun drop(message: String) {
        lock.withLock {
            shares.value = shares.value.filterNot { it.message == message }
            save()
        }
        if (shares.value.isEmpty()) LiveLocationService.stop(context)
    }

    override fun positions(id: ConversationId): Flow<Map<MessageId, LivePosition>> = channelFlow {
        val poke = Channel<Unit>(Channel.CONFLATED)
        launch { engine.liveHints.filter { it == id.value }.collect { poke.trySend(Unit) } }
        val keys = HashMap<String, String>()
        while (true) {
            val rows = runCatching { remote.livePositions(id.value) }.getOrNull()
            var anyLive = false
            if (rows != null) {
                val now = Instant.now()
                send(
                    rows.associate { row ->
                        val key = keys[row.messageId] ?: keyOf(row.messageId)?.also { keys[row.messageId] = it }
                        val place = if (key != null && row.body != null) LiveSeal.open(key, row.messageId, row.body) else null
                        val position = LivePosition(
                            place = place,
                            updatedAt = row.updatedAt?.takeIf { place != null }?.let { Instant.ofEpochMilli(millis(it)) },
                            endsAt = Instant.ofEpochMilli(millis(row.endsAt)),
                            stopped = row.stoppedAt != null,
                        )
                        if (position.liveAt(now)) anyLive = true
                        MessageId(row.messageId) to position
                    },
                )
            }
            // A move comes with a hint; while someone shares, look again now and then in case one was missed.
            withTimeoutOrNull(if (anyLive || rows == null) 20_000L else 120_000L) { poke.receive() }
        }
    }

    /** The key inside a live location message, once this phone has opened it. */
    private suspend fun keyOf(message: String): String? = runCatching {
        dao.message(message)?.media?.let { Json.parseToJsonElement(it).jsonObject["live_key"]?.jsonPrimitive?.contentOrNull }
    }.getOrNull()

    private fun prefs() = context.getSharedPreferences(prefsName(), Context.MODE_PRIVATE)

    private fun save() {
        prefs().edit().putString(KEY, Json.encodeToString(ListSerializer(Share.serializer()), shares.value)).apply()
    }

    companion object {
        const val MAX_MINUTES = 8 * 60
        private const val KEY = "shares"
    }
}
