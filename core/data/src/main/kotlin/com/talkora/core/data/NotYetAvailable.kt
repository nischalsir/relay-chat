package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.VoicePlayer
import com.talkora.core.contracts.VoiceRecorder
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/*
 * Voice messages are not built yet. These refuse everything, and Features tells the UI to hide the
 * controls.
 */

private val notAvailable = fail(AppError.UnsupportedType("not available yet"))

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
