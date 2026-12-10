package com.talkora.core.testing

import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.view.View
import com.talkora.core.contracts.*
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import java.util.UUID

/** Capture and download are not simulated: they need real files. */
class InMemoryMediaRepository : MediaRepository {
    /** A file in the app's temporary folder, so the camera has somewhere to save. */
    override fun createCaptureUri(kind: MessageKind): Uri =
        Uri.fromFile(java.io.File(System.getProperty("java.io.tmpdir"), "capture-${java.util.UUID.randomUUID()}.${if (kind == MessageKind.VIDEO) "mp4" else "jpg"}"))
    override fun observeTransfer(ref: MediaRef): Flow<TransferState> = flowOf(TransferState.Ready)
    override suspend fun download(ref: MediaRef): AppResult<Uri> = fail(AppError.NotFound)
    override suspend fun saveToDevice(ref: MediaRef, fileName: String): AppResult<Unit> = fail(AppError.NotFound)
    override fun limits() = MediaLimits(10 * MB, 50 * MB, 50 * MB, 10 * MB)

    private companion object {
        const val MB = 1024L * 1024
    }
}

/** Simulates the timer and level only; no microphone is used. */
class InMemoryVoiceRecorder(private val b: InMemoryBackend) : VoiceRecorder {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    override val state: StateFlow<RecorderState> = _state
    private var job: Job? = null
    private var elapsed = 0L

    override suspend fun start(): AppResult<Unit> {
        cancel()
        _state.value = RecorderState.Recording(0, 0f)
        job = b.scope.launch {
            while (true) {
                delay(TICK)
                elapsed += TICK
                val level = InMemoryBackend.waveform[(elapsed / TICK % 64).toInt()] / 100f
                _state.value = RecorderState.Recording(elapsed, level)
            }
        }
        return ok
    }

    override suspend fun stop(): AppResult<VoiceRecording> {
        if (_state.value !is RecorderState.Recording) return fail(AppError.NotFound)
        job?.cancel()
        val recording = VoiceRecording(Uri.EMPTY, elapsed, InMemoryBackend.waveform)
        _state.value = RecorderState.Recorded(recording)
        return AppResult.Success(recording)
    }

    override fun cancel() {
        job?.cancel()
        elapsed = 0
        _state.value = RecorderState.Idle
    }
}

/** Simulates progress only; no sound is played. */
class InMemoryVoicePlayer(private val b: InMemoryBackend) : VoicePlayer {
    private val idle = PlaybackState(null, false, false, 0, 0, 1f, null)
    private val _state = MutableStateFlow(idle)
    override val state: StateFlow<PlaybackState> = _state
    private var job: Job? = null

    override fun play(messageId: MessageId, ref: MediaRef) = start(messageId, InMemoryBackend.VOICE_MS)
    override fun preview(recording: VoiceRecording) = start(null, recording.durationMs)
    override fun seekTo(positionMs: Long) = _state.update { it.copy(positionMs = positionMs.coerceIn(0, it.durationMs)) }
    override fun setSpeed(speed: Float) = _state.update { it.copy(speed = speed) }

    override fun pause() {
        job?.cancel()
        _state.update { it.copy(playing = false) }
    }

    override fun stop() {
        job?.cancel()
        _state.value = idle
    }

    private fun start(id: MessageId?, duration: Long) {
        job?.cancel()
        _state.update {
            val from = if (it.messageId == id && it.positionMs < it.durationMs) it.positionMs else 0
            it.copy(messageId = id, playing = true, positionMs = from, durationMs = duration)
        }
        job = b.scope.launch {
            while (_state.value.positionMs < duration) {
                delay(TICK)
                _state.update {
                    it.copy(positionMs = (it.positionMs + (TICK * it.speed).toLong()).coerceAtMost(duration))
                }
            }
            _state.update { it.copy(playing = false) }
        }
    }
}

/** Simulates call states only; no audio or video is sent. */
class InMemoryCallManager(private val b: InMemoryBackend) : CallManager {
    override val current: StateFlow<CallState?> = b.call
    private var job: Job? = null

    override suspend fun start(userId: UserId, video: Boolean): AppResult<CallId> {
        if (userId in b.blocked.value) return fail(AppError.Blocked)
        val peer = b.people.firstOrNull { it.id == userId } ?: return fail(AppError.NotFound)
        val call = newCall(peer, video, outgoing = true)
        b.call.value = call
        job?.cancel()
        job = b.scope.launch {
            delay(2500)
            connect(call.id)
        }
        return AppResult.Success(call.id)
    }

    /** For tests and previews: pretend someone is calling. */
    fun simulateIncoming(peer: Profile, video: Boolean) {
        b.call.value = newCall(peer, video, outgoing = false)
    }

    override suspend fun accept(id: CallId): AppResult<Unit> {
        if (b.call.value?.id != id) return fail(AppError.NotFound)
        job?.cancel()
        job = b.scope.launch { connect(id) }
        return ok
    }

    override suspend fun decline(id: CallId): AppResult<Unit> = finish(id, CallOutcome.DECLINED)

    override suspend fun end(id: CallId): AppResult<Unit> =
        finish(id, if (b.call.value?.connectedAt == null) CallOutcome.CANCELLED else CallOutcome.COMPLETED)

    override fun setMicMuted(muted: Boolean) = change { it.copy(micMuted = muted) }
    override fun setCameraOn(on: Boolean) = change { it.copy(cameraOn = on) }
    override fun turnIntoVideo() = change { it.copy(video = true, cameraOn = true) }
    override fun switchCamera() = change { it.copy(frontCamera = !it.frontCamera) }
    override fun setAudioRoute(route: AudioRoute) =
        change { if (route in it.availableRoutes) it.copy(audioRoute = route) else it }
    override fun sendReaction(emoji: String) = change { it.copy(lastReaction = CallReaction(emoji, fromMe = true)) }
    override fun startScreenShare(permissionData: android.content.Intent) = change { it.copy(screenSharing = true) }
    override fun stopScreenShare() = change { it.copy(screenSharing = false) }

    override fun observeHistory(): Flow<List<CallRecord>> = b.callHistory

    override suspend fun deleteHistory(ids: Collection<CallId>?): AppResult<Unit> {
        b.callHistory.value = if (ids == null) emptyList() else b.callHistory.value.filterNot { it.id in ids }
        return AppResult.Success(Unit)
    }

    private suspend fun connect(id: CallId) {
        change { if (it.id == id) it.copy(phase = CallPhase.CONNECTING) else it }
        delay(1000)
        change {
            if (it.id != id) it
            else it.copy(phase = CallPhase.ACTIVE, connectedAt = Instant.now(), remoteVideoOn = it.video)
        }
    }

    private fun finish(id: CallId, outcome: CallOutcome): AppResult<Unit> {
        val call = b.call.value?.takeIf { it.id == id } ?: return fail(AppError.NotFound)
        job?.cancel()
        val seconds = call.connectedAt?.let { Duration.between(it, Instant.now()).seconds.toInt() } ?: 0
        val record = CallRecord(id, call.peer, call.video, call.outgoing, outcome, Instant.now(), seconds)
        b.callHistory.update { listOf(record) + it }
        change { it.copy(phase = CallPhase.ENDED, outcome = outcome) }
        job = b.scope.launch {
            delay(1500)
            b.call.update { if (it?.id == id) null else it }
        }
        return ok
    }

    private fun change(block: (CallState) -> CallState) = b.call.update { it?.let(block) }

    private fun newCall(peer: Profile, video: Boolean, outgoing: Boolean) = CallState(
        id = CallId(UUID.randomUUID().toString()),
        peer = peer,
        video = video,
        outgoing = outgoing,
        phase = if (outgoing) CallPhase.OUTGOING_RINGING else CallPhase.INCOMING_RINGING,
        outcome = null,
        connectedAt = null,
        micMuted = false,
        cameraOn = video,
        frontCamera = true,
        remoteVideoOn = false,
        audioRoute = if (video) AudioRoute.SPEAKER else AudioRoute.EARPIECE,
        availableRoutes = listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER),
    )
}

class InMemoryCallVideoSurfaces : CallVideoSurfaces {
    override fun createLocalView(context: Context, small: Boolean): View = View(context).apply { setBackgroundColor(Color.DKGRAY) }
    override fun createRemoteView(context: Context, small: Boolean): View = View(context).apply { setBackgroundColor(Color.BLACK) }
    override fun release(view: View) = Unit
}

private const val TICK = 100L
