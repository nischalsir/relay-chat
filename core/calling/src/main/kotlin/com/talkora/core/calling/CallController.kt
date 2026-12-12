package com.talkora.core.calling

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.CallRecord
import com.talkora.core.contracts.CallState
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
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import org.webrtc.PeerConnection
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

/** Sound: routes, focus and ringing. */
internal interface CallAudio {
    data class Routes(val current: AudioRoute, val available: List<AudioRoute>)

    val routes: StateFlow<Routes>

    /** Asks to mute while a phone call has the microphone. */
    val interrupted: StateFlow<Boolean>
    fun start(video: Boolean)
    fun stop()
    fun select(route: AudioRoute)
    fun ring()
    fun ringback()
    fun quiet()
}

/** What the rest of the phone sees of a call. */
internal interface CallPlatform {
    /** Whether the app is on screen. */
    val visible: Flow<Boolean>
    fun missingPermission(video: Boolean): String?

    /** An active call: keeps the microphone while the app is not on screen. */
    fun show(call: CallState)
    fun showIncoming(call: CallState)
    fun showMissed(call: CallState)
    fun clear()
    /** True once the phone lets this app capture the screen (its call service has taken the screen-capture type). */
    suspend fun awaitScreenShareReady(): Boolean { delay(120); return true }
}

/**
 * One call at a time. Everything runs on one thread, so a state never changes halfway through a step;
 * only suspending calls let another step in, and each re-checks that its call is still current.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class CallController(
    private val server: CallServer,
    hints: Flow<CallHint>,
    me: Flow<UserId?>,
    private val newSession: (List<IceServerInfo>, Boolean) -> RtcSession,
    private val audio: CallAudio,
    private val platform: CallPlatform,
    private val scope: CoroutineScope,
    private val sealing: CallSealing = CallSealing.None,
    /** Whether data saver is on and the phone is on mobile data right now. */
    private val savingData: () -> Boolean = { false },
    /** Noise cancelling, kept on this phone. */
    private val noisePrefs: NoisePrefs = NoisePrefs.Memory(),
) : CallManager {
    /** This run of the app. After a restart a call can't be picked up again. */
    private val device = UUID.randomUUID().toString()
    private val thread = Dispatchers.Default.limitedParallelism(1)

    private val _current = MutableStateFlow<CallState?>(null)
    override val current: StateFlow<CallState?> = _current

    private val _session = MutableStateFlow<RtcSession?>(null)

    /** For the video views. */
    val session: StateFlow<RtcSession?> = _session

    private val history = MutableStateFlow(emptyList<CallRecord>())
    private var myId: String? = null
    private var active: Active? = null

    private inner class Active(val id: CallId, val outgoing: Boolean, var video: Boolean, parent: Job, val peer: String) {
        /** The call's own key once known; then setup goes sealed both ways and nothing readable is taken. */
        var key: ByteArray? = null
        /** The key locked for the other person's phones; it goes with every offer. */
        var wrap: String? = null
        /** Callee: whether the caller's phones all seal setup, so readable setup can't be theirs. */
        var expected: Boolean? = null
        val job = SupervisorJob(parent)
        val scope = CoroutineScope(thread + job)
        val wake = Channel<Unit>(Channel.CONFLATED)
        var checkCard = false
        var accepted = false
        var session: RtcSession? = null
        var lastSignal = 0L
        var lastAlive = 0L
        var micMuted = false
        var cameraOn = video
        var ringing: Job? = null
        var recovery: Job? = null
        var connecting: Job? = null
        var quality: Job? = null
        val offerSent = CompletableDeferred<Unit>()
        val pendingSealed = mutableListOf<Signal>()
        var over = false
        /** Whether the other person's camera is on. */
        var remoteCamera = false
        /** Whether the sound moved to the speaker only because the call turned into video; it moves back with voice. */
        var speakerForVideo = false
        /**
         * Screen sharing is wanted or under way. Every update of the call's notification keeps the screen-capture
         * type while this is on: Android stops a screen capture the moment that type is dropped.
         */
        var sharing = false
    }

    init {
        scope.launch(thread) {
            me.distinctUntilChanged().collectLatest { user ->
                active?.let { finish(it, CallOutcome.COMPLETED, tell = true) }
                myId = user?.value
                history.value = emptyList()
                if (user != null) {
                    look()
                    hints.collect { hint ->
                        val call = active
                        if (hint == CallHint.CALL) call?.checkCard = true
                        call?.wake?.trySend(Unit)
                        if (hint == CallHint.CALL && call == null) launch {
                            look()
                            // Someone may have called and given up before this phone could ring.
                            refreshHistory()
                        }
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
            platform.visible.distinctUntilChanged().collect { visible ->
                val call = active ?: return@collect
                applyCamera(call, visible)
                if (visible && _current.value?.phase == CallPhase.INCOMING_RINGING) platform.clear()
            }
        }
    }

    // What the app asks for --------------------------------------------------------------------------

    override suspend fun start(userId: UserId, video: Boolean): AppResult<CallId> = withContext(thread) {
        val my = myId ?: return@withContext AppResult.Failure(AppError.NotSignedIn)
        if (active != null) return@withContext AppResult.Failure(AppError.PermissionDenied)
        if (com.talkora.core.contracts.AppWindow.inGroupCall.value) return@withContext AppResult.Failure(AppError.InvalidInput("busy"))
        platform.missingPermission(video)?.let { return@withContext AppResult.Failure(AppError.PermissionMissing(it)) }
        val id = CallId(UUID.randomUUID().toString())
        val call = Active(id, true, video, scope.coroutineContext.job, peer = userId.value)
        active = call // Nothing else may start meanwhile.
        val card = when (val result = attempt { server.start(id.value, userId.value, video, device) }) {
            is AppResult.Success -> result.value
            is AppResult.Failure -> {
                if (active === call) active = null
                call.job.cancel()
                return@withContext result
            }
        }
        if (active !== call) return@withContext AppResult.Failure(AppError.NotSignedIn)
        if (card.callerId != my) {
            // They were already calling.
            active = null
            call.job.cancel()
            incoming(card, my)
            return@withContext when (val accepted = accept(CallId(card.id))) {
                is AppResult.Success -> AppResult.Success(CallId(card.id))
                is AppResult.Failure -> accepted
            }
        }
        put(call, card, my, CallPhase.OUTGOING_RINGING)
        if (card.ended) {
            finish(call, outcome(card), tell = false)
            return@withContext AppResult.Success(id)
        }
        audio.start(video)
        audio.ringback()
        showPlatform(call)
        startRingingTimeout(call)
        call.scope.launch { watch(call) }
        call.scope.launch { connect(call) }
        AppResult.Success(id)
    }

    override suspend fun accept(id: CallId): AppResult<Unit> = withContext(thread) {
        val call = active?.takeIf { it.id == id && !it.outgoing && !it.over }
            ?: return@withContext AppResult.Failure(AppError.NotFound)
        if (call.accepted) return@withContext AppResult.Success(Unit)
        // Still ringing: the person can allow it and try again.
        platform.missingPermission(call.video)?.let { return@withContext AppResult.Failure(AppError.PermissionMissing(it)) }
        call.accepted = true
        call.ringing?.cancel()
        audio.quiet()
        audio.start(call.video)
        change(call) { it.copy(phase = CallPhase.CONNECTING, cameraOn = call.video) }
        showPlatform(call)
        when (val result = attempt { server.accept(id.value, device) }) {
            is AppResult.Success -> {
                if (call.over) return@withContext AppResult.Failure(AppError.NotFound)
                startConnecting(call)
                call.scope.launch { connect(call) }
                AppResult.Success(Unit)
            }
            is AppResult.Failure -> {
                finish(call, CallOutcome.FAILED, tell = false)
                result
            }
        }
    }

    override suspend fun decline(id: CallId): AppResult<Unit> = end(id)

    override suspend fun end(id: CallId): AppResult<Unit> = withContext(thread) {
        val call = active?.takeIf { it.id == id } ?: return@withContext AppResult.Success(Unit)
        val outcome = when {
            _current.value?.connectedAt != null || call.accepted -> CallOutcome.COMPLETED
            call.outgoing -> CallOutcome.CANCELLED
            else -> CallOutcome.DECLINED
        }
        finish(call, outcome, tell = true)
        AppResult.Success(Unit)
    }

    override fun setMicMuted(muted: Boolean) = onCall { call ->
        call.micMuted = muted
        applyMic(call)
        change(call) { it.copy(micMuted = muted) }
    }

    override fun setNoiseCancelling(on: Boolean) = onCall { call ->
        noisePrefs.on = on
        withContext(Dispatchers.IO) { call.session?.setNoiseCancelling(on) }
        change(call) { it.copy(noiseCancelling = on) }
    }

    override fun setCameraOn(on: Boolean) = onCall { call ->
        if (on && !call.video) return@onCall startVideo(call)
        call.cameraOn = on
        withContext(Dispatchers.IO) { call.session?.setCamera(on) }
        change(call) { it.copy(cameraOn = call.session?.let { s -> on && s.cameraWorks } ?: on) }
        if (!on) backToVoiceIfNoPicture(call)
    }

    private fun toSpeakerForVideo(call: Active) {
        if (audio.routes.value.current == AudioRoute.EARPIECE) {
            audio.select(AudioRoute.SPEAKER)
            call.speakerForVideo = true
        }
    }

    /** Neither camera on and no screen shared: the call goes back to a voice call, and the sound back to the earpiece if it moved. */
    private fun backToVoiceIfNoPicture(call: Active) {
        if (call.over || !call.video || call.cameraOn || call.remoteCamera) return
        if (_current.value?.screenSharing == true) return
        call.video = false
        if (call.speakerForVideo && audio.routes.value.current == AudioRoute.SPEAKER) audio.select(AudioRoute.EARPIECE)
        call.speakerForVideo = false
        change(call) { it.copy(video = false, cameraOn = false, remoteVideoOn = false) }
        showPlatform(call)
    }

    override fun turnIntoVideo() = onCall(::startVideo)

    override fun sendReaction(emoji: String) = onCall { call ->
        val clean = emoji.trim().take(16)
        if (clean.isEmpty()) return@onCall
        call.session?.sendReaction(clean)
        change(call) { it.copy(lastReaction = com.talkora.core.contracts.CallReaction(clean, fromMe = true)) }
    }

    override fun startScreenShare(permissionData: android.content.Intent) = onCall { call ->
        val session = call.session ?: return@onCall
        if (!session.canSendVideo) {
            android.util.Log.w("RelayShare", "screen share: this call has no picture channel")
            return@onCall
        }
        // Android 10+ (and strictly 14+) wants the call service to hold the screen-capture type BEFORE the capture
        // starts, and to keep it for as long as it runs; [Active.sharing] keeps it on every later update.
        call.sharing = true
        showPlatform(call)
        val ready = platform.awaitScreenShareReady()
        if (!ready) android.util.Log.w("RelayShare", "screen share: call service not ready for capture")
        if (call.over || call.session !== session) return@onCall
        val started = ready && withContext(Dispatchers.IO) {
            session.startScreenShare(permissionData) { stopScreenShare() }
        }
        if (call.over) return@onCall
        if (started) {
            call.video = true
            change(call) { it.copy(video = true, screenSharing = true) }
            call.scope.launch {
                while (!call.over && call.session === session && call.sharing) {
                    delay(3_000)
                    session.logPicture()
                }
            }
        } else {
            call.sharing = false
            showPlatform(call)
        }
    }

    override fun stopScreenShare() = onCall { call ->
        val session = call.session ?: return@onCall
        if (!call.sharing && _current.value?.screenSharing != true) return@onCall
        call.sharing = false
        withContext(Dispatchers.IO) { session.stopScreenShare() }
        if (call.over) return@onCall
        change(call) { it.copy(screenSharing = false) }
        showPlatform(call)
        backToVoiceIfNoPicture(call)
    }

    /** An audio call becomes a video call: the camera comes on, and the sound moves to the speaker. */
    private suspend fun startVideo(call: Active) {
        val session = call.session ?: return
        if (platform.missingPermission(true) != null || !session.canSendVideo) return
        call.video = true
        call.cameraOn = true
        withContext(Dispatchers.IO) { session.setCamera(true) }
        if (call.over) return
        toSpeakerForVideo(call)
        change(call) { it.copy(video = true, cameraOn = session.cameraWorks) }
        showPlatform(call)
    }

    override fun switchCamera() = onCall { call ->
        call.session?.switchCamera { front -> call.scope.launch { change(call) { it.copy(frontCamera = front) } } }
    }

    override fun setAudioRoute(route: AudioRoute) = audio.select(route)

    /** Gone from the list at once; the server is told, and the list is read again if that fails. */
    override suspend fun deleteHistory(ids: Collection<CallId>?): AppResult<Unit> = withContext(thread) {
        val before = history.value
        history.value = if (ids == null) emptyList() else before.filterNot { it.id in ids }
        val result = attempt { server.forget(ids?.map { it.value }) }
        if (result is AppResult.Failure) {
            history.value = before
            refreshHistory()
        }
        result
    }

    override fun observeHistory(): Flow<List<CallRecord>> = history.onStart { scope.launch(thread) { refreshHistory() } }

    /** A push or the app opening: is somebody calling? */
    fun nudge() {
        scope.launch(thread) {
            active?.let {
                it.checkCard = true
                it.wake.trySend(Unit)
            } ?: run {
                look()
                refreshHistory()
            }
        }
    }

    private fun onCall(block: suspend (Active) -> Unit) {
        scope.launch(thread) {
            val call = active?.takeIf { !it.over } ?: return@launch
            call.scope.launch {
                if (!call.over) block(call)
            }
        }
    }

    private fun showPlatform(call: Active, transform: (CallState) -> CallState = { it }) {
        if (call.over) return
        _current.value?.takeIf { it.id == call.id && it.phase != CallPhase.ENDED }?.let {
            val next = transform(it)
            platform.show(if (call.sharing) next.copy(video = true, screenSharing = true) else next)
        }
    }

    // Incoming ---------------------------------------------------------------------------------------

    private suspend fun look() {
        val my = myId ?: return
        val card = (attempt { server.live() } as? AppResult.Success)?.value ?: return
        // A group call is under way here: this phone doesn't ring over it, and the caller sees a missed call.
        if (com.talkora.core.contracts.AppWindow.inGroupCall.value) return
        if (active == null && myId == my && card.ringing && card.calleeId == my) incoming(card, my)
    }

    private suspend fun incoming(card: CallCard, my: String) {
        val call = Active(CallId(card.id), false, card.video, scope.coroutineContext.job, peer = card.callerId)
        active = call
        audio.ring()
        put(call, card, my, CallPhase.INCOMING_RINGING)
        call.scope.launch {
            // Leaving the app while it rings moves the ringing to a notification.
            platform.visible.distinctUntilChanged().collect { shown ->
                val state = _current.value
                if (!shown && state?.id == call.id && state.phase == CallPhase.INCOMING_RINGING) platform.showIncoming(state)
            }
        }
        startRingingTimeout(call)
        call.scope.launch { watch(call) }
        // While it rings, fetch the relay access, so answering connects without waiting for it.
        call.scope.launch { runCatching { server.iceServers() } }
    }

    // Keeping in step with the server ------------------------------------------------------------------

    private suspend fun watch(call: Active) {
        while (!call.over) {
            val connected = _current.value?.phase == CallPhase.ACTIVE
            if (withTimeoutOrNull(if (connected) ALIVE_MS else POLL_MS) { call.wake.receive() } == null) call.checkCard = true
            if (call.checkCard) {
                call.checkCard = false
                check(call)
            }
            if (!call.over && call.session != null) pull(call)
        }
    }

    private suspend fun check(call: Active) {
        val keepAlive = call.accepted && System.currentTimeMillis() - call.lastAlive > ALIVE_MS / 2
        val result = attempt { if (keepAlive) server.alive(call.id.value) else server.get(call.id.value) }
        if (call.over || result !is AppResult.Success) return // Offline: the connection itself decides.
        if (keepAlive) call.lastAlive = System.currentTimeMillis()
        val card = result.value ?: return
        when {
            card.ended -> finish(call, outcome(card), tell = false)
            card.accepted && call.outgoing && !call.accepted -> {
                call.accepted = true
                call.ringing?.cancel()
                audio.quiet()
                startConnecting(call)
                change(call) { if (it.phase == CallPhase.OUTGOING_RINGING) it.copy(phase = CallPhase.CONNECTING) else it }
            }
            // Answered on another device.
            card.accepted && !call.outgoing && card.calleeDevice != device -> finish(call, null, tell = false)
        }
    }

    private suspend fun pull(call: Active) {
        while (!call.over) {
            val signals = (attempt { server.signals(call.id.value, call.lastSignal) } as? AppResult.Success)?.value ?: return
            if (signals.isEmpty()) return
            for (signal in signals) {
                if (signal.id <= call.lastSignal) continue
                val session = call.session ?: return
                // A broken signal must not end a call that works.
                attempt { receive(call, session, signal) }
                call.lastSignal = signal.id
            }
        }
    }

    private suspend fun receive(call: Active, session: RtcSession, signal: Signal) {
        if (!call.outgoing && call.key == null) {
            val parsed = SealedSignals.parse(signal.payload)
            if (parsed != null && parsed.wrap == null) {
                if (call.pendingSealed.size < MAX_PENDING_SEALED) call.pendingSealed += signal
                return
            }
        }
        val hadKey = call.key != null
        val payload = opened(call, signal) ?: return
        when (signal.kind) {
            "offer" -> if (!call.outgoing) sendUntilDone(call, "answer", session.answer(payload))
            "answer" -> if (call.outgoing) session.answered(payload)
            "candidate" -> session.candidates(callJson.decodeFromString(ListSerializer(CandidateInfo.serializer()), payload))
            "restart" -> if (call.outgoing) sendUntilDone(call, "offer", session.offer(restart = true))
        }
        if (!hadKey && call.key != null && call.pendingSealed.isNotEmpty() && !call.over) {
            val buffered = call.pendingSealed.toList()
            call.pendingSealed.clear()
            for (early in buffered) {
                if (call.over) break
                attempt { receive(call, session, early) }
            }
        }
    }

    /** What the other side sent, unsealed; null if it must be ignored (changed, not for this call, or readable when it should not be). */
    private suspend fun opened(call: Active, signal: Signal): String? {
        val sealed = SealedSignals.parse(signal.payload)
        if (sealed == null) {
            // Once a call is sealed, readable setup can only have come from someone else.
            if (call.key != null) return null
            if (!call.outgoing && (call.expected ?: sealing.expected(call.peer).also { call.expected = it })) return null
            return signal.payload
        }
        if (call.key == null && !call.outgoing && sealed.wrap != null) call.key = sealing.open(call.peer, sealed.wrap)
        val key = call.key ?: return null
        return runCatching { SealedSignals.open(key, call.id.value, signal.kind, fromCaller = !call.outgoing, box = sealed.box) }.getOrNull()
    }

    private suspend fun sendUntilDone(call: Active, kind: String, plain: String) {
        val key = call.key
        val payload = if (key == null) plain
        else SealedSignals.seal(key, call.id.value, kind, fromCaller = call.outgoing, plain = plain, wrap = call.wrap.takeIf { kind == "offer" })
        while (!call.over) {
            val result = attempt { server.send(call.id.value, kind, payload) }
            if (result is AppResult.Success || (result as AppResult.Failure).error != AppError.Offline) return
            delay(1_000)
        }
    }

    // The connection -----------------------------------------------------------------------------------

    private suspend fun connect(call: Active) {
        val servers = server.iceServers()
        if (call.over) return
        val created = AtomicReference<RtcSession?>(null)
        try {
            val session = try {
                withContext(Dispatchers.IO) {
                    newSession(servers, call.video).also(created::set)
                        .also { runCatching { it.saveData(savingData()) } }
                        .also { runCatching { it.setNoiseCancelling(noisePrefs.on) } }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // A WebRTC library that can't load (UnsatisfiedLinkError and the like) ends the call, not the app.
                finish(call, CallOutcome.FAILED, tell = true)
                return
            }
            if (call.over) return
            noisePrefs.on.let { quiet -> change(call) { if (it.noiseCancelling == quiet) it else it.copy(noiseCancelling = quiet) } }
            // Before any setup is made: the caller's key, locked for the other person's phones.
            if (call.outgoing && call.key == null) {
                sealing.start(call.peer)?.let { (key, wrap) ->
                    call.key = key
                    call.wrap = wrap
                }
                if (call.over) return
            }
            call.session = session
            created.set(null) // Ownership transferred to call.session (closed by finish()).
            _session.value = session
            applyMic(call)
            if (call.video) withContext(Dispatchers.IO) { session.setCamera(call.cameraOn) }
            call.scope.launch { listen(call, session) }
            if (call.outgoing) {
                when (val offer = attempt { session.offer(restart = false) }) {
                    is AppResult.Success -> {
                        sendUntilDone(call, "offer", offer.value)
                        call.offerSent.complete(Unit)
                    }
                    is AppResult.Failure -> finish(call, CallOutcome.FAILED, tell = true)
                }
            }
            call.wake.trySend(Unit)
        } finally {
            created.getAndSet(null)?.let { orphan ->
                withContext(NonCancellable + Dispatchers.IO) { orphan.close() }
            }
        }
    }

    private suspend fun listen(call: Active, session: RtcSession) {
        for (event in session.events) {
            when (event) {
                is RtcEvent.Candidate -> {
                    // Those that come together travel together.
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
                        if (call.outgoing) call.offerSent.await()
                        sendUntilDone(
                            call, "candidate", callJson.encodeToString(ListSerializer(CandidateInfo.serializer()), batch),
                        )
                    }
                    later.forEach { handle(call, session, it) }
                }
                else -> handle(call, session, event)
            }
        }
    }

    private suspend fun monitorQuality(call: Active, session: RtcSession) {
        while (!call.over && call.session === session) {
            val rtt = runCatching { withTimeoutOrNull(2_000) { session.roundTripMs() } }.getOrNull()
            val loss = runCatching { withTimeoutOrNull(2_000) { session.videoLoss() } }.getOrNull() ?: 0.0
            if (rtt != null && !call.over) {
                val q = when {
                    rtt > 350 || loss > 0.10 -> com.talkora.core.contracts.CallQuality.POOR
                    rtt > 150 || loss > 0.03 -> com.talkora.core.contracts.CallQuality.FAIR
                    else -> com.talkora.core.contracts.CallQuality.GOOD
                }
                val saving = runCatching { savingData() }.getOrDefault(false)
                session.saveData(saving)
                change(call) { if (it.quality == q && it.savingData == saving) it else it.copy(quality = q, savingData = saving) }
                // A weak network gets a lighter picture; it goes back to full quality only once the network is good,
                // so it doesn't flip back and forth.
                when (q) {
                    com.talkora.core.contracts.CallQuality.POOR -> session.fitNetwork(slow = true)
                    com.talkora.core.contracts.CallQuality.GOOD -> session.fitNetwork(slow = false)
                    else -> Unit
                }
            }
            delay(3_000)
        }
    }

    private fun handle(call: Active, session: RtcSession, event: RtcEvent) {
        when (event) {
            is RtcEvent.RemoteCamera -> {
                // They turned their camera on during an audio call: show them, and offer ours.
                if (event.on && !call.video) {
                    call.video = true
                    call.cameraOn = false
                    toSpeakerForVideo(call)
                }
                call.remoteCamera = event.on
                if (event.on) call.scope.launch {
                    // Twenty seconds of what arrives, so a missing picture shows up in the log.
                    repeat(7) {
                        delay(3_000)
                        if (call.over || call.session !== session || !call.remoteCamera) return@launch
                        session.logPicture()
                    }
                }
                change(call) { it.copy(remoteVideoOn = event.on, video = call.video, cameraOn = call.cameraOn && session.cameraWorks) }
                if (!event.on) backToVoiceIfNoPicture(call)
            }
            is RtcEvent.Hangup -> finish(call, CallOutcome.COMPLETED, tell = false)
            is RtcEvent.Reaction -> {
                change(call) { it.copy(lastReaction = com.talkora.core.contracts.CallReaction(event.emoji, fromMe = false)) }
            }
            is RtcEvent.Connection -> when (event.state) {
                PeerConnection.PeerConnectionState.CONNECTED -> {
                    call.ringing?.cancel()
                    call.recovery?.cancel()
                    call.connecting?.cancel()
                    call.accepted = true
                    audio.quiet()
                    change(call) { it.copy(phase = CallPhase.ACTIVE, connectedAt = it.connectedAt ?: Instant.now(), canAddVideo = session.canSendVideo) }
                    showPlatform(call)
                    call.quality?.cancel()
                    call.quality = call.scope.launch { monitorQuality(call, session) }
                }
                PeerConnection.PeerConnectionState.DISCONNECTED -> {
                    // They may simply have hung up: look at the call on the server now, not at the next keep-alive.
                    call.checkCard = true
                    call.wake.trySend(Unit)
                    change(call) { it.copy(quality = com.talkora.core.contracts.CallQuality.POOR) }
                    recover(call, session, wait = 3_000)
                }
                PeerConnection.PeerConnectionState.FAILED -> {
                    call.checkCard = true
                    call.wake.trySend(Unit)
                    change(call) { it.copy(quality = com.talkora.core.contracts.CallQuality.POOR) }
                    recover(call, session, wait = 0)
                }
                else -> Unit
            }
            is RtcEvent.Candidate -> Unit
        }
    }

    /** The caller makes every restart offer, so the two sides never collide. */
    private fun recover(call: Active, session: RtcSession, wait: Long) {
        if (call.recovery?.isActive == true) return
        val started = _current.value?.phase == CallPhase.ACTIVE || _current.value?.phase == CallPhase.RECONNECTING
        call.recovery = call.scope.launch {
            if (started) change(call) { it.copy(phase = CallPhase.RECONNECTING) }
            delay(wait)
            val gaveUp = withTimeoutOrNull(RECOVER_MS) {
                while (true) {
                    if (call.outgoing) {
                        val offer = attempt { session.offer(restart = true) }
                        if (offer is AppResult.Success) sendUntilDone(call, "offer", offer.value)
                    } else {
                        sendUntilDone(call, "restart", "{}")
                    }
                    delay(8_000)
                }
            } == null
            if (gaveUp && !call.over) finish(call, CallOutcome.FAILED, tell = true)
        }
    }

    private fun startConnecting(call: Active) {
        if (call.connecting != null) return
        call.connecting = call.scope.launch {
            delay(CONNECT_MS)
            if (_current.value?.connectedAt == null) finish(call, CallOutcome.FAILED, tell = true)
        }
    }

    private fun startRingingTimeout(call: Active) {
        if (call.ringing != null) return
        call.ringing = call.scope.launch {
            delay(RING_MS)
            val phase = _current.value?.takeIf { it.id == call.id }?.phase
            if (!call.over && (phase == CallPhase.INCOMING_RINGING || phase == CallPhase.OUTGOING_RINGING)) {
                finish(call, CallOutcome.MISSED, tell = call.outgoing)
            }
        }
    }

    // Ending -------------------------------------------------------------------------------------------

    /** [outcome] null: it goes on elsewhere, so nothing is shown. */
    private fun finish(call: Active, outcome: CallOutcome?, tell: Boolean) {
        if (call.over) return
        call.over = true
        if (call.sharing) android.util.Log.w("RelayShare", "call ended while sharing: outcome=$outcome tell=$tell", Throwable("ended from"))
        val wasIncoming = _current.value?.phase == CallPhase.INCOMING_RINGING
        audio.quiet()
        audio.stop()
        platform.clear()
        val session = call.session
        // The other phone hears at once that the call is over, even before the server is told.
        if (tell) runCatching { session?.sendBye() }
        call.session = null
        _session.value = null
        change(call, evenIfOver = true) {
            it.copy(phase = CallPhase.ENDED, outcome = outcome, cameraOn = false, remoteVideoOn = false)
        }
        if (wasIncoming && (outcome == CallOutcome.MISSED || outcome == CallOutcome.CANCELLED)) {
            _current.value?.let(platform::showMissed)
        }
        // Cancelled last: this may be running inside it.
        scope.launch(thread) {
            call.job.cancelAndJoin()
            withContext(NonCancellable + Dispatchers.IO) {
                delay(VIEW_RELEASE_MS) // Views let go of the tracks first.
                session?.close()
            }
        }
        if (tell) scope.launch(thread) {
            repeat(5) {
                val result = attempt { server.end(call.id.value, outcome == CallOutcome.FAILED) }
                if (result is AppResult.Success || (result as AppResult.Failure).error != AppError.Offline) return@launch
                delay(2_000)
            }
        }
        scope.launch(thread) {
            if (outcome != null) delay(SHOW_END_MS)
            if (active === call) {
                active = null
                _current.value = null
                refreshHistory()
                look()
            }
        }
    }

    private suspend fun refreshHistory() {
        val my = myId ?: return
        val cards = (attempt { server.history() } as? AppResult.Success)?.value ?: return
        if (myId == my) history.value = cards.map { it.toRecord(my) }
    }

    // State --------------------------------------------------------------------------------------------

    private fun put(call: Active, card: CallCard, my: String, phase: CallPhase) {
        val routes = audio.routes.value
        _current.value = CallState(
            id = call.id, peer = card.peer(my), video = call.video, outgoing = call.outgoing, phase = phase, outcome = null,
            connectedAt = null, micMuted = false, cameraOn = call.video && call.outgoing, frontCamera = true,
            remoteVideoOn = false, audioRoute = routes.current, availableRoutes = routes.available,
        )
    }

    private fun change(call: Active, evenIfOver: Boolean = false, block: (CallState) -> CallState) {
        if (call.over && !evenIfOver) return
        _current.update { if (it?.id == call.id) block(it) else it }
    }

    private fun applyMic(call: Active) {
        call.session?.setMic(!call.micMuted && !audio.interrupted.value)
    }

    /** A phone in a pocket should not film (unless actively sharing screen). */
    private suspend fun applyCamera(call: Active, visible: Boolean) {
        val session = call.session ?: return
        if (_current.value?.screenSharing == true) return
        if (call.video) withContext(Dispatchers.IO) { session.setCamera(visible && call.cameraOn) }
    }

    companion object {
        private const val POLL_MS = 2_500L
        private const val ALIVE_MS = 20_000L
        private const val RING_MS = 50_000L
        // A slow network can take a while to connect or to come back, so the call waits longer before giving up.
        private const val CONNECT_MS = 40_000L
        private const val RECOVER_MS = 45_000L
        private const val SHOW_END_MS = 1_800L
        private const val VIEW_RELEASE_MS = 300L
        private const val MAX_PENDING_SEALED = 64

        fun outcome(card: CallCard): CallOutcome =
            CallOutcome.entries.firstOrNull { it.name.equals(card.outcome, ignoreCase = true) } ?: CallOutcome.FAILED

        fun CallCard.toRecord(my: String): CallRecord {
            val outgoing = callerId == my
            val result = outcome(this)
            return CallRecord(
                id = CallId(id), peer = peer(my), video = video, outgoing = outgoing,
                // Someone who hung up before an answer, or found you busy, is a missed call here.
                outcome = if (!outgoing && (result == CallOutcome.CANCELLED || result == CallOutcome.BUSY)) CallOutcome.MISSED else result,
                startedAt = instant(createdAt),
                durationSeconds = if (acceptedAt != null && endedAt != null) {
                    Duration.between(instant(acceptedAt), instant(endedAt)).seconds.toInt().coerceAtLeast(0)
                } else {
                    0
                },
            )
        }
    }
}
