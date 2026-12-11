package com.talkora.core.contracts

import android.content.Context
import android.view.View
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

enum class CallPhase { OUTGOING_RINGING, INCOMING_RINGING, CONNECTING, ACTIVE, RECONNECTING, ENDED }

enum class CallOutcome { COMPLETED, MISSED, DECLINED, CANCELLED, BUSY, FAILED }

enum class AudioRoute { EARPIECE, SPEAKER, BLUETOOTH, WIRED }

enum class CallQuality { UNKNOWN, GOOD, FAIR, POOR }

data class CallReaction(
    val emoji: String,
    val fromMe: Boolean,
    val id: Long = System.nanoTime(),
)

data class CallState(
    val id: CallId,
    val peer: Profile,
    val video: Boolean,
    val outgoing: Boolean,
    val phase: CallPhase,
    val outcome: CallOutcome?,
    val connectedAt: Instant?,
    val micMuted: Boolean,
    val cameraOn: Boolean,
    val frontCamera: Boolean,
    val remoteVideoOn: Boolean,
    val audioRoute: AudioRoute,
    val availableRoutes: List<AudioRoute>,
    /** An audio call can become a video call: both phones have this version of the app. */
    val canAddVideo: Boolean = false,
    val quality: CallQuality = CallQuality.UNKNOWN,
    val lastReaction: CallReaction? = null,
    val screenSharing: Boolean = false,
    /** Data saver is on and the phone is on mobile data: the call uses a lighter picture and sound. */
    val savingData: Boolean = false,
    /** Traffic, fan and other steady noise around me is filtered out of what I send. */
    val noiseCancelling: Boolean = true,
)

data class CallRecord(
    val id: CallId,
    val peer: Profile,
    val video: Boolean,
    val outgoing: Boolean,
    val outcome: CallOutcome,
    val startedAt: Instant,
    val durationSeconds: Int,
)

interface CallManager {
    val current: StateFlow<CallState?>
    suspend fun start(userId: UserId, video: Boolean): AppResult<CallId>
    suspend fun accept(id: CallId): AppResult<Unit>
    suspend fun decline(id: CallId): AppResult<Unit>
    suspend fun end(id: CallId): AppResult<Unit>
    fun setMicMuted(muted: Boolean)
    fun setCameraOn(on: Boolean)
    /** Turns an audio call into a video call. */
    fun turnIntoVideo()
    fun switchCamera()
    fun setAudioRoute(route: AudioRoute)
    fun sendReaction(emoji: String) {}
    /** Filters steady background noise out of my microphone. Kept on this phone for later calls. */
    fun setNoiseCancelling(on: Boolean) {}
    fun startScreenShare(permissionData: android.content.Intent) {}
    fun stopScreenShare() {}
    fun observeHistory(): Flow<List<CallRecord>>
    /** Removes calls from my call history only; null removes every finished call. Chat call entries stay. */
    suspend fun deleteHistory(ids: Collection<CallId>?): AppResult<Unit>
}

/** Host these with Compose's AndroidView, and pass the view to [release] in onRelease. */
interface CallVideoSurfaces {
    /** [small]: a picture shown on top of another one, clipped to rounded corners. */
    fun createLocalView(context: Context, small: Boolean = false): View
    fun createRemoteView(context: Context, small: Boolean = false): View
    fun release(view: View)
}
