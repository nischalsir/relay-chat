package com.talkora.core.data

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.UserId
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcast
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.presenceDataFlow
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap

@Serializable
internal data class TypingEvent(val user: String, val typing: Boolean)

internal class SupabasePresenceRepository(
    private val client: SupabaseClient,
    private val remote: ChatRemote,
    private val account: Account,
    private val scope: CoroutineScope,
) : PresenceRepository {
    private val rooms = ConcurrentHashMap<String, TypingRoom>()
    private val people = ConcurrentHashMap<String, Flow<Presence>>()

    override fun observe(userId: UserId): Flow<Presence> = people.getOrPut("${account.userId}/${userId.value}") {
        channelFlow {
            val channel = client.channel("presence:${userId.value}") { isPrivate = true }
            try {
                coroutineScope {
                    var live = false
                    launch {
                        channel.presenceDataFlow<JsonObject>().collect { present ->
                            live = present.isNotEmpty()
                            send(if (live) Presence.Online else lastSeen(userId))
                        }
                    }
                    send(lastSeen(userId))
                    launch {
                        // Online also with the app closed while the phone has internet: its heartbeat keeps last
                        // seen fresh. Looked at again each minute, so it turns to last seen once the heartbeats stop.
                        while (true) {
                            delay(60_000)
                            if (!live) send(lastSeen(userId))
                        }
                    }
                    launch {
                        // Without a connection nobody can be said to be online.
                        channel.status.collectLatest {
                            if (it != RealtimeChannel.Status.SUBSCRIBED) {
                                delay(10_000)
                                send(lastSeen(userId))
                            }
                        }
                    }
                    // Refused by the server while this person cannot be seen.
                    channel.stayJoined(client)
                }
            } finally {
                withContext(NonCancellable) { attempt { client.realtime.removeChannel(channel) } }
            }
        }.onStart { emit(Presence.Hidden) } // Screens wait for a first value.
            .distinctUntilChanged()
            .shareIn(scope, SharingStarted.WhileSubscribed(2_000, 0), replay = 1)
    }

    override fun observeTyping(id: ConversationId): Flow<List<UserId>> = room(id).typing

    override fun setTyping(id: ConversationId, typing: Boolean) = room(id).set(typing)

    private fun room(id: ConversationId) = rooms.getOrPut("${account.userId}/${id.value}") { TypingRoom(id.value) }

    // The server says who is online: a heartbeat keeps someone online for 20 minutes, and signing out ends it.
    // Before it knew that, a person who had signed out still looked online until their last heartbeat ran out.
    private suspend fun lastSeen(userId: UserId): Presence =
        when (val result = attempt { remote.presence(userId.value) }) {
            is AppResult.Success -> result.value?.let { (at, online) -> if (online) Presence.Online else Presence.LastSeen(at) }
                ?: Presence.Hidden
            is AppResult.Failure -> when (val old = attempt { remote.lastSeen(userId.value) }) {
                is AppResult.Success -> old.value?.let {
                    if (System.currentTimeMillis() - it.toEpochMilli() < ONLINE_WINDOW_MS) Presence.Online else Presence.LastSeen(it)
                } ?: Presence.Hidden
                is AppResult.Failure -> Presence.Hidden
            }
        }

    /** One channel per conversation on screen. */
    private inner class TypingRoom(private val conversation: String) {
        @Volatile private var open: RealtimeChannel? = null
        @Volatile private var lastSent = 0L
        @Volatile private var wasTyping = false

        val typing: Flow<List<UserId>> = channelFlow {
            val channel = client.channel("conversation:$conversation") { isPrivate = true }
            open = channel
            val active = linkedMapOf<UserId, Job>()
            val lock = Any()
            try {
                coroutineScope {
                    launch {
                        channel.broadcastFlow<TypingEvent>("typing").collect { event ->
                            if (event.user == account.userId) return@collect
                            val uid = UserId(event.user)
                            val snapshot = synchronized(lock) {
                                active.remove(uid)?.cancel()
                                if (event.typing) {
                                    active[uid] = launch {
                                        delay(EXPIRES_MS) // The other device may have vanished mid-word.
                                        val after = synchronized(lock) {
                                            active.remove(uid)
                                            active.keys.toList()
                                        }
                                        send(after)
                                    }
                                }
                                active.keys.toList()
                            }
                            send(snapshot)
                        }
                    }
                    channel.stayJoined(client)
                }
            } finally {
                synchronized(lock) {
                    active.values.forEach { it.cancel() }
                    active.clear()
                }
                open = null
                withContext(NonCancellable) { attempt { client.realtime.removeChannel(channel) } }
            }
        }.onStart { emit(emptyList()) } // Screens wait for a first value.
            .distinctUntilChanged()
            .shareIn(scope, SharingStarted.WhileSubscribed(2_000, 0), replay = 1)

        fun set(typing: Boolean) {
            val channel = open?.takeIf { it.status.value == RealtimeChannel.Status.SUBSCRIBED } ?: return
            val me = account.userId ?: return
            val now = System.currentTimeMillis()
            if (typing == wasTyping && (!typing || now - lastSent < REPEAT_MS)) return
            wasTyping = typing
            lastSent = now
            scope.launch { attempt { channel.broadcast("typing", TypingEvent(me, typing)) } }
        }
    }

    private companion object {
        const val EXPIRES_MS = 6_000L
        const val REPEAT_MS = 3_000L
    }
}
