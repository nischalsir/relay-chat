package com.talkora.core.calling

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupCallManager
import com.talkora.core.contracts.GroupCallMember
import com.talkora.core.contracts.GroupCallPhase
import com.talkora.core.contracts.GroupCallState
import com.talkora.core.contracts.GroupMemberState
import com.talkora.core.contracts.LiveGroupCall
import com.talkora.core.contracts.UserId
import com.talkora.core.data.CallHint
import com.talkora.core.data.attempt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import org.webrtc.PeerConnection
import org.webrtc.VideoTrack
import java.time.Instant
import java.util.UUID

/** What the rest of the phone sees of a group call. */
internal interface GroupCallPlatform {
    val visible: Flow<Boolean>
    fun missingPermission(): String?
    fun showRinging(call: GroupCallState)
    fun showOngoing(call: GroupCallState)
    fun clear()
}

/**
 * Calls in a group, up to 8 people, each with their camera on or off. Every phone films with one [SharedCamera]
 * that each connection sends. Every pair of phones talks directly (a mesh): the phone with
 * the smaller user id makes the offer, so two phones never offer to each other at once. The sound is
 * encrypted between phones by WebRTC. Everything runs on one thread, like [CallController].
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class GroupCallController(
    private val server: GroupCallServer,
    private val iceServers: suspend () -> List<IceServerInfo>,
    hints: Flow<CallHint>,
    me: Flow<UserId?>,
    private val newSession: (List<IceServerInfo>, SharedCamera) -> RtcSession,
    private val newCamera: () -> SharedCamera,
    private val audio: CallAudio,
    private val platform: GroupCallPlatform,
    private val scope: CoroutineScope,
    /** Whether a one-to-one call is ringing or under way. */
    private val inDirectCall: () -> Boolean = { false },
    private val savingData: () -> Boolean = { false },
    private val noisePrefs: NoisePrefs = NoisePrefs.Memory(),
) : GroupCallManager {
    private val device = UUID.randomUUID().toString()
    private val thread = Dispatchers.Default.limitedParallelism(1)

    private val _current = MutableStateFlow<GroupCallState?>(null)
    override val current: StateFlow<GroupCallState?> = _current
    private val _live = MutableStateFlow<List<LiveGroupCall>>(emptyList())
    override val live: StateFlow<List<LiveGroupCall>> = _live

    /** Each other person's connection, for their picture. */
    private val _sessions = MutableStateFlow<Map<String, RtcSession>>(emptyMap())
    val sessions: StateFlow<Map<String, RtcSession>> = _sessions

    /** My own picture while my camera is on. */
    private val _localVideo = MutableStateFlow<VideoTrack?>(null)
    val localVideo: StateFlow<VideoTrack?> = _localVideo

    private var myId: String? = null
    private var active: Active? = null
    /** Calls I declined or let ring out: they don't ring again while the server catches up. */
    private val stopped = mutableSetOf<String>()

    private inner class Peer(val user: String, val joinedAt: String?, val offerer: Boolean, val session: RtcSession) {
        val offerSent = CompletableDeferred<Unit>()
        var connected = false
        /** They say their camera is on. */
        var cameraOn = false
        var recovery: Job? = null
        var closed = false
    }

    private inner class Active(val id: CallId, var conversation: ConversationId, parent: Job) {
        val job = SupervisorJob(parent)
        val scope = CoroutineScope(thread + job)
        val wake = Channel<Unit>(Channel.CONFLATED)
        var joined = false
        var over = false
        var servers: List<IceServerInfo>? = null
        val peers = HashMap<String, Peer>()
        var lastSignal = 0L
        var micMuted = false
        /** Made with the first connection, or when I turn my camera on. */
        var camera: SharedCamera? = null
        var cameraOn = false
        var card: GroupCallCard? = null
        var watching: Job? = null
        var checkCard = true
    }

    init {
        scope.launch(thread) {
            me.distinctUntilChanged().collectLatest { user ->
                active?.let { finish(it, reason = null, tell = true) }
                myId = user?.value
                _live.value = emptyList()
                if (user != null) {
                    lookNow()
                    hints.collect { hint ->
                        val call = active
                        if (call != null) {
                            if (hint == CallHint.CALL) call.checkCard = true
                            call.wake.trySend(Unit)
                        }
                        if (hint == CallHint.CALL && call == null) launch { lookNow() }
                    }
                }
            }
        }
        scope.launch(thread) {
            audio.routes.collect { routes ->
                _current.update { it?.copy(audioRoute = routes.current, availableRoutes = routes.available) }
            }
        }
        scope.launch(thread) { audio.interrupted.collect { active?.let(::applyMic) } }
        scope.launch(thread) {
            _current.collect { com.talkora.core.contracts.AppWindow.inGroupCall.value = it != null && it.phase != GroupCallPhase.ENDED }
        }
    }

    // What the app asks for --------------------------------------------------------------------------

    override suspend fun start(conversation: ConversationId, video: Boolean): AppResult<CallId> = withContext(thread) {
        val result = startNow(conversation)
        if (video && result is AppResult.Success) active?.takeIf { it.id == result.value }?.let { turnCamera(it, true) }
        result
    }

    private suspend fun startNow(conversation: ConversationId): AppResult<CallId> {
        if (myId == null) return AppResult.Failure(AppError.NotSignedIn)
        active?.let { call ->
            if (call.conversation == conversation && call.joined && !call.over) return AppResult.Success(call.id)
            if (!call.joined && !call.over && call.conversation == conversation) return join(call.id).map { call.id }
            return AppResult.Failure(AppError.InvalidInput("busy"))
        }
        if (inDirectCall()) return AppResult.Failure(AppError.InvalidInput("busy"))
        platform.missingPermission()?.let { return AppResult.Failure(AppError.PermissionMissing(it)) }
        val id = UUID.randomUUID().toString()
        val call = Active(CallId(id), conversation, scope.coroutineContext.job)
        active = call // Nothing else may start meanwhile.
        put(call, title = "", startedBy = myId!!, phase = GroupCallPhase.JOINING)
        return when (val result = attempt { server.start(id, conversation.value, device) }) {
            is AppResult.Success -> {
                val card = result.value
                if (active !== call) return AppResult.Failure(AppError.NotSignedIn)
                if (card.id != id) {
                    // Someone started one first: this joins theirs.
                    active = null
                    call.job.cancel()
                    _current.value = null
                    val joined = Active(CallId(card.id), conversation, scope.coroutineContext.job)
                    active = joined
                    enter(joined, card)
                    return AppResult.Success(joined.id)
                }
                enter(call, card)
                AppResult.Success(call.id)
            }
            is AppResult.Failure -> {
                if (active === call) {
                    active = null
                    _current.value = null
                }
                call.job.cancel()
                result
            }
        }
    }

    override suspend fun join(id: CallId): AppResult<Unit> = withContext(thread) {
        if (myId == null) return@withContext AppResult.Failure(AppError.NotSignedIn)
        val existing = active
        if (existing != null && existing.id == id && existing.joined && !existing.over) return@withContext AppResult.Success(Unit)
        if (existing != null && existing.id != id && !existing.over) return@withContext AppResult.Failure(AppError.InvalidInput("busy"))
        if (inDirectCall()) return@withContext AppResult.Failure(AppError.InvalidInput("busy"))
        platform.missingPermission()?.let { return@withContext AppResult.Failure(AppError.PermissionMissing(it)) }
        val conversation = existing?.conversation
            ?: _live.value.firstOrNull { it.id == id }?.conversation
            ?: ConversationId("")
        val call = existing?.takeIf { it.id == id && !it.over } ?: Active(id, conversation, scope.coroutineContext.job).also { active = it }
        audio.quiet()
        platform.clear()
        _current.update { if (it?.id == id) it.copy(phase = GroupCallPhase.JOINING) else it }
        when (val result = attempt { server.join(id.value, device) }) {
            is AppResult.Success -> {
                if (active !== call || call.over) return@withContext AppResult.Failure(AppError.NotFound)
                enter(call, result.value)
                AppResult.Success(Unit)
            }
            is AppResult.Failure -> {
                finish(call, reason = reasonFor(result.error), tell = false)
                result
            }
        }
    }

    override suspend fun decline(id: CallId): AppResult<Unit> = withContext(thread) {
        val call = active?.takeIf { it.id == id && !it.joined } ?: return@withContext AppResult.Success(Unit)
        stopped += id.value
        finish(call, reason = null, tell = false, show = false)
        scope.launch(thread) { retry { server.decline(id.value) } }
        AppResult.Success(Unit)
    }

    override suspend fun leave(): AppResult<Unit> = withContext(thread) {
        val call = active ?: return@withContext AppResult.Success(Unit)
        if (!call.joined) return@withContext decline(call.id)
        finish(call, reason = null, tell = true)
        AppResult.Success(Unit)
    }

    override fun setMicMuted(muted: Boolean) {
        scope.launch(thread) {
            val call = active?.takeIf { it.joined && !it.over } ?: return@launch
            call.micMuted = muted
            applyMic(call)
            change(call) { it.copy(micMuted = muted) }
        }
    }

    override fun setAudioRoute(route: AudioRoute) = audio.select(route)

    override fun setCamera(on: Boolean) {
        scope.launch(thread) { active?.let { turnCamera(it, on) } }
    }

    override fun switchCamera() {
        scope.launch(thread) {
            val call = active?.takeIf { it.cameraOn && !it.over } ?: return@launch
            val camera = call.camera ?: return@launch
            withContext(Dispatchers.IO) {
                camera.switch { front -> scope.launch(thread) { change(call) { it.copy(frontCamera = front) } } }
            }
        }
    }

    private suspend fun turnCamera(call: Active, on: Boolean) {
        if (call.over || !call.joined) return
        val camera = cameraOf(call)
        val filming = withContext(Dispatchers.IO) { runCatching { camera.set(on) }.getOrDefault(false) }
        if (call.over) return
        call.cameraOn = filming
        call.peers.values.forEach { runCatching { it.session.setCamera(filming) } }
        _localVideo.value = if (filming) camera.track else null
        // A picture is watched at arm's length, so the sound comes out of the speaker.
        if (filming && _current.value?.audioRoute == AudioRoute.EARPIECE) audio.select(AudioRoute.SPEAKER)
        change(call) { it.copy(cameraOn = filming, frontCamera = camera.front) }
        showOngoing(call)
    }

    /** On the call's thread, so only one is ever made. */
    private fun cameraOf(call: Active): SharedCamera = call.camera ?: newCamera().also { call.camera = it }

    override fun setNoiseCancelling(on: Boolean) {
        scope.launch(thread) {
            noisePrefs.on = on
            val call = active?.takeIf { !it.over } ?: return@launch
            val sessions = call.peers.values.map { it.session }
            withContext(Dispatchers.IO) { sessions.forEach { runCatching { it.setNoiseCancelling(on) } } }
            change(call) { it.copy(noiseCancelling = on) }
        }
    }

    override fun look() {
        scope.launch(thread) {
            val call = active
            if (call != null) {
                call.checkCard = true
                call.wake.trySend(Unit)
            } else {
                lookNow()
            }
        }
    }

    // Incoming ---------------------------------------------------------------------------------------

    private suspend fun lookNow() {
        val my = myId ?: return
        val cards = (attempt { server.mine() } as? AppResult.Success)?.value ?: return
        if (myId != my) return
        _live.value = cards.filter { !it.ended }.map { card ->
            LiveGroupCall(CallId(card.id), ConversationId(card.conversationId), card.title, card.people.count { it.state == "joined" })
        }
        if (active != null || inDirectCall()) return
        val ringing = cards.firstOrNull { !it.ended && it.me == "ringing" && it.id !in stopped } ?: return
        ring(ringing, my)
    }

    private fun ring(card: GroupCallCard, my: String) {
        val call = Active(CallId(card.id), ConversationId(card.conversationId), scope.coroutineContext.job)
        active = call
        call.card = card
        audio.ring()
        put(call, card.title, card.startedBy, GroupCallPhase.RINGING)
        reflect(call, card, my)
        call.scope.launch {
            // Subscribe per ringing call so an app already in the background receives visible=false immediately.
            var showedRinging = false
            platform.visible.distinctUntilChanged().collect { visible ->
                val state = _current.value
                if (state?.id != call.id || state.phase != GroupCallPhase.RINGING) return@collect
                if (!visible) {
                    platform.showRinging(state)
                    showedRinging = true
                } else if (showedRinging) {
                    platform.clear()
                    showedRinging = false
                }
            }
        }
        call.watching = call.scope.launch { watch(call) }
        call.scope.launch {
            // Nobody answered: the server marks it missed and sends the missed-call notice.
            delay(RING_MS)
            if (!call.joined && !call.over) {
                stopped += call.id.value
                finish(call, reason = null, tell = false, show = false)
            }
        }
    }

    // In the call ----------------------------------------------------------------------------------------

    private suspend fun enter(call: Active, card: GroupCallCard) {
        val my = myId ?: return
        call.joined = true
        call.card = card
        call.conversation = ConversationId(card.conversationId)
        audio.quiet()
        audio.start(false)
        _current.update { state ->
            val base = state?.takeIf { it.id == call.id } ?: newState(call, card.title, card.startedBy)
            base.copy(
                conversation = call.conversation, title = card.title, phase = GroupCallPhase.ACTIVE, connectedAt = base.connectedAt ?: Instant.now(),
                noiseCancelling = noisePrefs.on,
            )
        }
        reflect(call, card, my)
        showOngoing(call)
        if (call.watching == null) call.watching = call.scope.launch { watch(call) }
        call.checkCard = true
        call.wake.trySend(Unit)
    }

    /** Keeps in step with the server: who is in the call, and what their phones sent. */
    private suspend fun watch(call: Active) {
        var lastCheck = 0L
        while (!call.over) {
            val busy = call.joined && call.peers.values.any { !it.connected }
            withTimeoutOrNull(if (!call.joined) RING_POLL_MS else if (busy) BUSY_POLL_MS else QUIET_POLL_MS) { call.wake.receive() }
            if (call.over) return
            val now = System.currentTimeMillis()
            if (call.checkCard || now - lastCheck >= (if (call.joined) ALIVE_MS else RING_POLL_MS)) {
                call.checkCard = false
                lastCheck = now
                check(call)
            }
            if (!call.over && call.joined) pull(call)
        }
    }

    private suspend fun check(call: Active) {
        val my = myId ?: return
        // In the call: "I'm still here", which also brings back who else is. Ringing: is it still ringing for me?
        val result: AppResult<GroupCallCard?> = if (call.joined) {
            attempt { server.alive(call.id.value) }.map { it }
        } else {
            attempt { server.mine().firstOrNull { it.id == call.id.value } }
        }
        if (call.over) return
        when (result) {
            is AppResult.Failure -> {
                // Offline: the connections themselves decide.
                if (result.error == AppError.Offline) return
                if (result.error == AppError.NotFound || result.error == AppError.PermissionDenied) {
                    finish(call, reason = "The call ended", tell = false, show = call.joined)
                }
            }
            is AppResult.Success -> {
                val card = result.value
                if (card == null) return finish(call, reason = null, tell = false, show = false)
                call.card = card
                when {
                    card.ended -> finish(call, reason = "The call ended", tell = false, show = call.joined)
                    // Answered or declined on another of my phones.
                    !call.joined && card.me != "ringing" -> finish(call, reason = null, tell = false, show = false)
                    // The server let me go after a long silence.
                    call.joined && card.me != "joined" -> finish(call, reason = "Lost connection to the call", tell = false)
                    else -> {
                        reflect(call, card, my)
                        if (call.joined) syncPeers(call, card, my)
                    }
                }
            }
        }
    }

    /** One phone for each other person in the call; gone when they leave, new when they come back. */
    private suspend fun syncPeers(call: Active, card: GroupCallCard, my: String) {
        val joined = card.people.filter { it.state == "joined" && it.userId != my }.associateBy { it.userId }
        for ((user, peer) in call.peers.toMap()) {
            val now = joined[user]
            if (now == null || now.joinedAt != peer.joinedAt) drop(call, peer)
        }
        for ((user, person) in joined) {
            if (call.over) return
            if (call.peers[user] == null) connect(call, user, person.joinedAt)
        }
        showOngoing(call)
    }

    private suspend fun connect(call: Active, user: String, joinedAt: String?) {
        val my = myId ?: return
        val servers = call.servers ?: iceServers().also { call.servers = it }
        if (call.over || call.peers[user] != null) return
        val camera = cameraOf(call)
        val session = try {
            withContext(Dispatchers.IO) {
                newSession(servers, camera).also {
                    runCatching { it.saveData(savingData()) }
                    runCatching { it.setNoiseCancelling(noisePrefs.on) }
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Throwable) {
            return // This person can't be reached from this phone now; the next check tries again.
        }
        if (call.over || call.peers[user] != null) {
            withContext(NonCancellable + Dispatchers.IO) { session.close() }
            return
        }
        val peer = Peer(user, joinedAt, offerer = my < user, session = session)
        call.peers[user] = peer
        _sessions.update { it + (user to session) }
        session.setMic(!call.micMuted && !audio.interrupted.value)
        if (call.cameraOn) session.setCamera(true)
        call.scope.launch { listen(call, peer) }
        if (peer.offerer) {
            when (val offer = attempt { session.offer(restart = false) }) {
                is AppResult.Success -> {
                    send(call, peer, "offer", offer.value)
                    peer.offerSent.complete(Unit)
                }
                is AppResult.Failure -> drop(call, peer)
            }
        }
        refreshMembers(call)
    }

    private suspend fun drop(call: Active, peer: Peer) {
        if (peer.closed) return
        peer.closed = true
        peer.recovery?.cancel()
        if (call.peers[peer.user] === peer) call.peers.remove(peer.user)
        _sessions.update { if (it[peer.user] === peer.session) it - peer.user else it }
        scope.launch(NonCancellable + Dispatchers.IO) {
            delay(VIEW_RELEASE_MS)
            peer.session.close()
        }
        refreshMembers(call)
    }

    private suspend fun pull(call: Active) {
        while (!call.over) {
            val signals = (attempt { server.signals(call.id.value, call.lastSignal) } as? AppResult.Success)?.value ?: return
            if (signals.isEmpty()) return
            for (signal in signals) {
                if (call.over) return
                if (signal.id <= call.lastSignal) continue
                var peer = call.peers[signal.senderId]
                if (peer == null && signal.kind == "offer") {
                    // They joined after my last look: find out who is in the call first.
                    check(call)
                    peer = call.peers[signal.senderId]
                }
                if (peer != null && !peer.closed) attempt { receive(call, peer, signal) }
                call.lastSignal = signal.id
            }
        }
    }

    private suspend fun receive(call: Active, peer: Peer, signal: GroupSignal) {
        val session = peer.session
        when (signal.kind) {
            "offer" -> if (!peer.offerer) send(call, peer, "answer", session.answer(signal.payload))
            "answer" -> if (peer.offerer) session.answered(signal.payload)
            "candidate" -> session.candidates(callJson.decodeFromString(ListSerializer(CandidateInfo.serializer()), signal.payload))
            "restart" -> if (peer.offerer) send(call, peer, "offer", session.offer(restart = true))
        }
    }

    private suspend fun send(call: Active, peer: Peer, kind: String, payload: String) {
        repeat(SEND_TRIES) {
            if (call.over || peer.closed) return
            val result = attempt { server.send(call.id.value, peer.user, kind, payload) }
            if (result is AppResult.Success || (result as AppResult.Failure).error != AppError.Offline) return
            delay(1_000)
        }
    }

    private suspend fun listen(call: Active, peer: Peer) {
        val session = peer.session
        for (event in session.events) {
            if (call.over || peer.closed) return
            when (event) {
                is RtcEvent.Candidate -> {
                    delay(50)
                    val batch = mutableListOf(event.value)
                    val later = mutableListOf<RtcEvent>()
                    while (true) {
                        when (val next = session.events.tryReceive().getOrNull() ?: break) {
                            is RtcEvent.Candidate -> batch += next.value
                            else -> later += next
                        }
                    }
                    call.scope.launch {
                        if (peer.offerer) peer.offerSent.await()
                        send(call, peer, "candidate", callJson.encodeToString(ListSerializer(CandidateInfo.serializer()), batch))
                    }
                    later.forEach { handle(call, peer, it) }
                }
                else -> handle(call, peer, event)
            }
        }
    }

    private fun handle(call: Active, peer: Peer, event: RtcEvent) {
        if (event is RtcEvent.RemoteCamera) {
            peer.cameraOn = event.on
            call.scope.launch { refreshMembers(call) }
            return
        }
        if (event !is RtcEvent.Connection) return
        when (event.state) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                peer.recovery?.cancel()
                peer.connected = true
                call.scope.launch { refreshMembers(call) }
            }
            PeerConnection.PeerConnectionState.DISCONNECTED -> recover(call, peer, wait = 3_000)
            PeerConnection.PeerConnectionState.FAILED -> recover(call, peer, wait = 0)
            else -> Unit
        }
    }

    /** The phone that made the offer makes every restart offer too, so the two never collide. */
    private fun recover(call: Active, peer: Peer, wait: Long) {
        if (peer.recovery?.isActive == true || peer.closed) return
        peer.connected = false
        call.scope.launch { refreshMembers(call) }
        peer.recovery = call.scope.launch {
            delay(wait)
            val back = withTimeoutOrNull(RECOVER_MS) {
                while (!peer.connected) {
                    if (peer.offerer) {
                        val offer = attempt { peer.session.offer(restart = true) }
                        if (offer is AppResult.Success) send(call, peer, "offer", offer.value)
                    } else {
                        send(call, peer, "restart", "{}")
                    }
                    delay(8_000)
                }
            }
            if (back == null && !call.over) {
                // Start again with this person if they're still in the call.
                drop(call, peer)
                call.wake.trySend(Unit)
            }
        }
    }

    // Ending -------------------------------------------------------------------------------------------

    private fun finish(call: Active, reason: String?, tell: Boolean, show: Boolean = true) {
        if (call.over) return
        call.over = true
        val wasJoined = call.joined
        audio.quiet()
        if (wasJoined) audio.stop()
        platform.clear()
        val sessions = call.peers.values.map { it.session }
        call.peers.clear()
        _sessions.value = emptyMap()
        _localVideo.value = null
        val camera = call.camera
        call.camera = null
        _current.update { if (it?.id == call.id) it.copy(phase = GroupCallPhase.ENDED, endedReason = reason, cameraOn = false) else it }
        scope.launch(NonCancellable + Dispatchers.IO) {
            delay(VIEW_RELEASE_MS)
            sessions.forEach { runCatching { it.close() } }
            // Only once nothing sends it any more.
            camera?.let { runCatching { it.release() } }
        }
        call.job.cancel()
        if (tell) scope.launch(thread) { retry { server.leave(call.id.value) } }
        scope.launch(thread) {
            if (show && wasJoined) delay(SHOW_END_MS)
            if (active === call) {
                active = null
                _current.value = null
            }
            lookNow()
        }
    }

    private suspend fun retry(block: suspend () -> Unit) {
        repeat(5) {
            val result = attempt { block() }
            if (result is AppResult.Success || (result as AppResult.Failure).error != AppError.Offline) return
            delay(2_000)
        }
    }

    // State --------------------------------------------------------------------------------------------

    private fun newState(call: Active, title: String, startedBy: String): GroupCallState {
        val routes = audio.routes.value
        return GroupCallState(
            id = call.id, conversation = call.conversation, title = title, phase = GroupCallPhase.JOINING, members = emptyList(),
            startedBy = UserId(startedBy), audioRoute = routes.current, availableRoutes = routes.available,
            noiseCancelling = noisePrefs.on,
        )
    }

    private fun put(call: Active, title: String, startedBy: String, phase: GroupCallPhase) {
        _current.value = newState(call, title, startedBy).copy(phase = phase)
    }

    /** Who is in the call, as the server and this phone's connections see it. */
    private fun reflect(call: Active, card: GroupCallCard, my: String) {
        val order = listOf("joined", "ringing", "left", "declined", "missed")
        val members = card.people.filter { it.userId != my }
            .sortedWith(compareBy({ order.indexOf(it.state).let { i -> if (i < 0) order.size else i } }, { it.joinedAt ?: "" }))
            .map { person ->
                val state = when (person.state) {
                    "joined" -> if (call.peers[person.userId]?.connected == true) GroupMemberState.CONNECTED else GroupMemberState.CONNECTING
                    "ringing" -> GroupMemberState.RINGING
                    "declined" -> GroupMemberState.DECLINED
                    "missed" -> GroupMemberState.MISSED
                    else -> GroupMemberState.LEFT
                }
                val peer = call.peers[person.userId]
                GroupCallMember(person.profile, state, cameraOn = state == GroupMemberState.CONNECTED && peer?.cameraOn == true)
            }
        change(call) { it.copy(title = card.title, members = members) }
    }

    private fun refreshMembers(call: Active) {
        val my = myId ?: return
        call.card?.let { reflect(call, it, my) }
        showOngoing(call)
    }

    private fun showOngoing(call: Active) {
        if (call.over || !call.joined) return
        _current.value?.takeIf { it.id == call.id && it.phase != GroupCallPhase.ENDED }?.let(platform::showOngoing)
    }

    private fun change(call: Active, block: (GroupCallState) -> GroupCallState) {
        if (call.over) return
        _current.update { if (it?.id == call.id) block(it) else it }
    }

    private fun applyMic(call: Active) {
        val on = !call.micMuted && !audio.interrupted.value
        call.peers.values.forEach { runCatching { it.session.setMic(on) } }
    }

    private fun reasonFor(error: AppError): String? = when {
        error is AppError.InvalidInput && error.field == "callFull" -> "The call is full"
        error is AppError.InvalidInput && error.field == "busy" -> "You're in another call"
        error == AppError.NotFound -> "The call has ended"
        else -> null
    }

    private fun <T, R> AppResult<T>.map(block: (T) -> R): AppResult<R> = when (this) {
        is AppResult.Success -> AppResult.Success(block(value))
        is AppResult.Failure -> this
    }

    companion object {
        private const val RING_MS = 45_000L
        private const val RING_POLL_MS = 3_000L
        private const val BUSY_POLL_MS = 1_000L
        private const val QUIET_POLL_MS = 4_000L
        private const val ALIVE_MS = 10_000L
        private const val RECOVER_MS = 30_000L
        private const val SHOW_END_MS = 1_800L
        private const val VIEW_RELEASE_MS = 300L
        private const val SEND_TRIES = 15
    }
}
