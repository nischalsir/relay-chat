package com.talkora.core.contracts

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/** Where I am in a group call. */
enum class GroupCallPhase {
    /** Someone started a call in one of my groups and my phone is ringing. */
    RINGING,

    /** I pressed Join or started the call; nobody is connected yet. */
    JOINING,

    /** At least one other person is connected, or I'm in the call waiting for others. */
    ACTIVE,

    /** Shown for a moment after I leave, or when the call ends. */
    ENDED,
}

/** Where someone else is in the call. */
enum class GroupMemberState { RINGING, CONNECTING, CONNECTED, LEFT, DECLINED, MISSED }

/** [cameraOn]: their picture is coming through, so their tile shows it instead of their photo. */
data class GroupCallMember(val profile: Profile, val state: GroupMemberState, val cameraOn: Boolean = false)

/** A call in a group chat: voice, with each person's camera on or off as they like. */
data class GroupCallState(
    val id: CallId,
    val conversation: ConversationId,
    /** The group's name. */
    val title: String,
    val phase: GroupCallPhase,
    /** Everyone else the call reached, in the order they joined. */
    val members: List<GroupCallMember>,
    val startedBy: UserId,
    /** When I joined. */
    val connectedAt: Instant? = null,
    val micMuted: Boolean = false,
    val audioRoute: AudioRoute = AudioRoute.EARPIECE,
    val availableRoutes: List<AudioRoute> = emptyList(),
    val noiseCancelling: Boolean = true,
    /** My camera is filming and going to everyone in the call. */
    val cameraOn: Boolean = false,
    /** The front camera, so my own picture is shown like a mirror. */
    val frontCamera: Boolean = true,
    /** Why it ended for me, when it ended without my pressing Leave: "The call is full" and the like. */
    val endedReason: String? = null,
) {
    val inCall: List<GroupCallMember> get() = members.filter { it.state == GroupMemberState.CONNECTED || it.state == GroupMemberState.CONNECTING }
}

/** A call going on in one of my groups, which I could join. */
data class LiveGroupCall(
    val id: CallId,
    val conversation: ConversationId,
    val title: String,
    /** How many people are in it now. */
    val people: Int,
)

interface GroupCallManager {
    val current: StateFlow<GroupCallState?>

    /** Calls going on now in my groups. */
    val live: StateFlow<List<LiveGroupCall>>

    /** Starts a call in [conversation], or joins the one already going there; [video] turns my camera on. */
    suspend fun start(conversation: ConversationId, video: Boolean = false): AppResult<CallId>
    suspend fun join(id: CallId): AppResult<Unit>
    suspend fun decline(id: CallId): AppResult<Unit>
    suspend fun leave(): AppResult<Unit>
    fun setMicMuted(muted: Boolean)
    fun setAudioRoute(route: AudioRoute)
    fun setNoiseCancelling(on: Boolean)

    /** Needs the camera permission; the camera goes to everyone in the call. */
    fun setCamera(on: Boolean)
    fun switchCamera()

    /** Asks the server about calls now (after a push, or when a group chat opens). */
    fun look()

    /** For tests and previews: no group calls. */
    object None : GroupCallManager {
        override val current: StateFlow<GroupCallState?> = MutableStateFlow(null)
        override val live: StateFlow<List<LiveGroupCall>> = MutableStateFlow(emptyList())
        override suspend fun start(conversation: ConversationId, video: Boolean): AppResult<CallId> = AppResult.Failure(AppError.Unknown)
        override suspend fun join(id: CallId): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
        override suspend fun decline(id: CallId): AppResult<Unit> = AppResult.Success(Unit)
        override suspend fun leave(): AppResult<Unit> = AppResult.Success(Unit)
        override fun setMicMuted(muted: Boolean) = Unit
        override fun setAudioRoute(route: AudioRoute) = Unit
        override fun setNoiseCancelling(on: Boolean) = Unit
        override fun setCamera(on: Boolean) = Unit
        override fun switchCamera() = Unit
        override fun look() = Unit
    }
}

/** The pictures in a group call. Used on the main thread; a view may be made before its picture exists. */
interface GroupCallVideo {
    /** My own camera, mirrored when it is the front one. */
    fun createLocalView(context: android.content.Context): android.view.View

    /** [user]'s camera, while they are in the call. */
    fun createMemberView(context: android.content.Context, user: UserId): android.view.View
    fun release(view: android.view.View)

    /** For tests and previews: plain dark boxes. */
    object None : GroupCallVideo {
        override fun createLocalView(context: android.content.Context) = android.view.View(context)
        override fun createMemberView(context: android.content.Context, user: UserId) = android.view.View(context)
        override fun release(view: android.view.View) = Unit
    }
}
