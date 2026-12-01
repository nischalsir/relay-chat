package com.talkora.core.data

import android.content.Context
import android.net.Uri
import android.view.View
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallRecord
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.CallVideoSurfaces
import com.talkora.core.contracts.MediaLimits
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.TransferState
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VoicePlayer
import com.talkora.core.contracts.VoiceRecorder
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/*
 * Media, voice and calls are not built yet. These refuse everything, and Features tells the UI to hide the
 * controls. Each is replaced by the real implementation in its phase.
 */

private val notAvailable = fail(AppError.UnsupportedType("not available yet"))

internal class NoMedia : MediaRepository {
    override fun createCaptureUri(kind: MessageKind): Uri = Uri.EMPTY
    override fun observeTransfer(ref: MediaRef): Flow<TransferState> = flowOf(TransferState.NotDownloaded)
    override suspend fun download(ref: MediaRef): AppResult<Uri> = notAvailable
    override suspend fun saveToDevice(ref: MediaRef, fileName: String): AppResult<Unit> = notAvailable
    override fun limits() = MediaLimits(0, 0, 0, 0)
}

internal class NoVoiceRecorder : VoiceRecorder {
    override val state: StateFlow<RecorderState> = MutableStateFlow(RecorderState.Idle)
    override suspend fun start(): AppResult<Unit> = notAvailable
    override suspend fun stop(): AppResult<VoiceRecording> = notAvailable
    override fun cancel() = Unit
}

internal class NoVoicePlayer : VoicePlayer {
    override val state: StateFlow<PlaybackState> =
        MutableStateFlow(PlaybackState(null, false, false, 0, 0, 1f, null))
    override fun play(messageId: MessageId, ref: MediaRef) = Unit
    override fun preview(recording: VoiceRecording) = Unit
    override fun pause() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun setSpeed(speed: Float) = Unit
    override fun stop() = Unit
}

internal class NoCalls : CallManager {
    override val current: StateFlow<CallState?> = MutableStateFlow(null)
    override suspend fun start(userId: UserId, video: Boolean): AppResult<CallId> = notAvailable
    override suspend fun accept(id: CallId): AppResult<Unit> = notAvailable
    override suspend fun decline(id: CallId): AppResult<Unit> = notAvailable
    override suspend fun end(id: CallId): AppResult<Unit> = notAvailable
    override fun setMicMuted(muted: Boolean) = Unit
    override fun setCameraOn(on: Boolean) = Unit
    override fun switchCamera() = Unit
    override fun setAudioRoute(route: AudioRoute) = Unit
    override fun observeHistory(): Flow<List<CallRecord>> = flowOf(emptyList())
}

internal class NoCallVideo : CallVideoSurfaces {
    override fun createLocalView(context: Context) = View(context)
    override fun createRemoteView(context: Context) = View(context)
    override fun release(view: View) = Unit
}
