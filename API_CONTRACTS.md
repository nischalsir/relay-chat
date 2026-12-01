# API Contracts (v0.5)

The boundary between Antigravity (`:ui`) and Claude (everything below). They are now Kotlin files in
`:core:contracts`, which win if this document differs. Until v1.0 they may change; changes are listed at the end.

## 1. Rules for UI code

- Inject these interfaces with Hilt. Never import Supabase or Firebase.
- `Flow`s are cold, main-safe and never throw; errors arrive as values.
- `suspend` functions are main-safe and return `AppResult`.
- The UI renders state; it does not compute receipts, unread counts or permissions to edit.
- The UI asks for Android runtime permissions; services report `PermissionMissing` if one is absent.

## 2. Common types

```kotlin
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

sealed interface AppError {
    data object Offline : AppError
    data object NotSignedIn : AppError
    data object EmailNotVerified : AppError
    data object PermissionDenied : AppError            // server said no
    data object NotFound : AppError
    data object Blocked : AppError
    data object InvalidCredentials : AppError
    data object InvalidCode : AppError                 // wrong or expired email code
    data object EmailInUse : AppError                  // may never be returned; see security doc
    data object UsernameTaken : AppError
    data object WeakPassword : AppError
    data object RequiresRecentLogin : AppError
    data class RateLimited(val retryAfterSeconds: Int?) : AppError
    data class TooLarge(val maxBytes: Long) : AppError
    data class UnsupportedType(val mimeType: String) : AppError
    data class PermissionMissing(val permission: String) : AppError
    data class InvalidInput(val field: String) : AppError
    data object Unknown : AppError
}

@JvmInline value class UserId(val value: String)
@JvmInline value class ConversationId(val value: String)
@JvmInline value class MessageId(val value: String)
@JvmInline value class CallId(val value: String)

/** Opaque handle to a stored file. Load with Coil; a fetcher is provided. */
@JvmInline value class MediaRef(val path: String)
```

## 3. Authentication and profile

```kotlin
sealed interface SessionState {
    data object Loading : SessionState
    data object SignedOut : SessionState
    data class NeedsEmailVerification(val email: String) : SessionState
    data class NeedsProfile(val userId: UserId) : SessionState      // no username yet
    data class Ready(val userId: UserId) : SessionState
}

interface AuthRepository {
    val session: StateFlow<SessionState>
    suspend fun register(email: String, password: String): AppResult<Unit>
    suspend fun signIn(email: String, password: String): AppResult<Unit>
    suspend fun verifyEmail(email: String, code: String): AppResult<Unit>       // 6-digit code from email
    suspend fun resendVerification(email: String): AppResult<Unit>
    suspend fun sendPasswordReset(email: String): AppResult<Unit>    // same result for unknown emails
    suspend fun resetPassword(email: String, code: String, newPassword: String): AppResult<Unit>
    suspend fun reauthenticate(password: String): AppResult<Unit>
    suspend fun changePassword(new: String): AppResult<Unit>
    suspend fun signOut(): AppResult<Unit>
    suspend fun signOutEverywhere(): AppResult<Unit>
    suspend fun deleteAccount(): AppResult<Unit>                     // needs recent login
}

data class Profile(
    val id: UserId, val username: String, val displayName: String,
    val bio: String, val photo: MediaRef?,
)

interface ProfileRepository {
    fun observeMe(): Flow<Profile?>
    fun observe(userId: UserId): Flow<Profile?>
    suspend fun claimUsername(username: String): AppResult<Unit>
    suspend fun update(displayName: String, bio: String): AppResult<Unit>
    suspend fun setPhoto(source: Uri): AppResult<Unit>
    suspend fun removePhoto(): AppResult<Unit>
    suspend fun search(usernamePrefix: String): AppResult<List<Profile>>  // min 3 characters; debounce
    fun observeBlocked(): Flow<List<Profile>>
    suspend fun block(userId: UserId): AppResult<Unit>
    suspend fun unblock(userId: UserId): AppResult<Unit>
    suspend fun report(userId: UserId, messageId: MessageId?, reason: String): AppResult<Unit>
}

data class UserSettings(
    val messageNotifications: Boolean, val callNotifications: Boolean, val showPreview: Boolean,
    val shareLastSeen: Boolean, val shareReadReceipts: Boolean,
)

interface SettingsRepository {
    fun observe(): Flow<UserSettings>
    suspend fun update(settings: UserSettings): AppResult<Unit>
}
```

`android.net.Uri` is the one Android type allowed in contracts, for files the user picked.

## 4. Conversations

```kotlin
data class ConversationSummary(
    val id: ConversationId, val title: String, val photo: MediaRef?,
    val otherUser: UserId?,                       // null for groups, later
    val lastMessage: LastMessage?, val unreadCount: Int,   // 100 means 99+
    val pinned: Boolean, val archived: Boolean, val mutedUntil: Instant?,
)

data class LastMessage(
    val text: String, val kind: MessageKind, val sentAt: Instant,
    val fromMe: Boolean, val status: MessageStatus?,       // null when not from me
)

interface ConversationRepository {
    fun observeInbox(archived: Boolean = false): Flow<List<ConversationSummary>>  // pinned first
    fun observe(id: ConversationId): Flow<ConversationSummary?>
    fun observeTotalUnread(): Flow<Int>
    suspend fun openDirect(userId: UserId): AppResult<ConversationId>
    suspend fun setPinned(id: ConversationId, pinned: Boolean): AppResult<Unit>
    suspend fun setArchived(id: ConversationId, archived: Boolean): AppResult<Unit>
    suspend fun mute(id: ConversationId, until: Instant?): AppResult<Unit>        // null unmutes
}
```

## 5. Messages

```kotlin
enum class MessageKind { TEXT, IMAGE, VIDEO, FILE, VOICE, CALL, SYSTEM }
enum class MessageStatus { SENDING, FAILED, SENT, DELIVERED, READ }

data class Message(
    val id: MessageId, val senderId: UserId, val fromMe: Boolean,
    val content: MessageContent, val replyTo: ReplyPreview?, val forwarded: Boolean,
    val reactions: Map<String, List<UserId>>,     // emoji -> people
    val sentAt: Instant, val edited: Boolean,
    val status: MessageStatus?,                   // null when not from me
    val canEdit: Boolean, val canDeleteForEveryone: Boolean,
)

sealed interface MessageContent {
    data class Text(val text: String) : MessageContent
    data class Image(val media: Attachment, val caption: String) : MessageContent
    data class Video(val media: Attachment, val caption: String) : MessageContent
    data class File(val media: Attachment) : MessageContent
    data class Voice(val media: Attachment, val waveform: List<Int>) : MessageContent
    data class Call(val video: Boolean, val outcome: CallOutcome, val durationSeconds: Int) : MessageContent
    data class System(val text: String) : MessageContent
    data object Deleted : MessageContent
}

data class Attachment(
    val ref: MediaRef?,                           // null while uploading
    val localPreview: Uri?, val thumbnail: MediaRef?,
    val fileName: String, val mimeType: String, val sizeBytes: Long,
    val width: Int?, val height: Int?, val durationMs: Long?,
    val transfer: TransferState,
)

sealed interface TransferState {
    data object NotDownloaded : TransferState
    data class InProgress(val fraction: Float) : TransferState
    data object Ready : TransferState
    data class Failed(val error: AppError) : TransferState
}

data class ReplyPreview(val messageId: MessageId, val senderName: String,
                        val kind: MessageKind, val text: String)

data class MessagePage(val messages: List<Message>,   // newest first; outbox items included
                       val hasMore: Boolean, val loadingMore: Boolean, val error: AppError?)

interface MessageRepository {
    fun observe(id: ConversationId): Flow<MessagePage>
    suspend fun loadOlder(id: ConversationId): AppResult<Unit>
    suspend fun sendText(id: ConversationId, text: String, replyTo: MessageId? = null): AppResult<MessageId>
    suspend fun sendMedia(id: ConversationId, items: List<OutgoingMedia>,
                          replyTo: MessageId? = null): AppResult<List<MessageId>>
    suspend fun sendVoice(id: ConversationId, recording: VoiceRecording,
                          replyTo: MessageId? = null): AppResult<MessageId>
    suspend fun retry(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun cancelSending(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun edit(id: ConversationId, messageId: MessageId, text: String): AppResult<Unit>
    suspend fun deleteForMe(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun deleteForEveryone(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun react(id: ConversationId, messageId: MessageId, emoji: String?): AppResult<Unit> // null removes
    suspend fun forward(from: ConversationId, messageId: MessageId,
                        to: List<ConversationId>): AppResult<Unit>
    suspend fun markRead(id: ConversationId, upTo: MessageId)        // call when visible; debounced
    fun observeGallery(id: ConversationId): Flow<List<Message>>
}

data class OutgoingMedia(val source: Uri, val kind: MessageKind, val caption: String = "")

interface PresenceRepository {
    fun observe(userId: UserId): Flow<Presence>
    fun observeTyping(id: ConversationId): Flow<List<UserId>>
    fun setTyping(id: ConversationId, typing: Boolean)               // safe on every keystroke
}

sealed interface Presence {
    data object Online : Presence
    data class LastSeen(val at: Instant) : Presence
    data object Hidden : Presence
}

/** Tells notifications which chat is on screen. */
interface ActiveConversation { fun set(id: ConversationId?) }
```

## 6. Media and voice

```kotlin
interface MediaRepository {
    fun createCaptureUri(kind: MessageKind): Uri                      // for TakePicture / CaptureVideo
    fun observeTransfer(ref: MediaRef): Flow<TransferState>
    suspend fun download(ref: MediaRef): AppResult<Uri>               // local content URI
    suspend fun saveToDevice(ref: MediaRef, fileName: String): AppResult<Unit>
    fun limits(): MediaLimits
}

data class MediaLimits(val imageBytes: Long, val videoBytes: Long, val fileBytes: Long, val voiceBytes: Long)

sealed interface RecorderState {
    data object Idle : RecorderState
    data class Recording(val elapsedMs: Long, val amplitude: Float) : RecorderState
    data class Recorded(val recording: VoiceRecording) : RecorderState   // preview before sending
    data class Failed(val error: AppError) : RecorderState
}

data class VoiceRecording(val uri: Uri, val durationMs: Long, val waveform: List<Int>)

interface VoiceRecorder {
    val state: StateFlow<RecorderState>
    suspend fun start(): AppResult<Unit>
    suspend fun stop(): AppResult<VoiceRecording>
    fun cancel()                                                       // deletes the file
}

data class PlaybackState(val messageId: MessageId?, val playing: Boolean, val buffering: Boolean,
                         val positionMs: Long, val durationMs: Long, val speed: Float, val error: AppError?)

interface VoicePlayer {                                                // one voice message at a time
    val state: StateFlow<PlaybackState>
    fun play(messageId: MessageId, ref: MediaRef)
    fun preview(recording: VoiceRecording)
    fun pause(); fun seekTo(positionMs: Long); fun setSpeed(speed: Float); fun stop()
}
```

Gallery selection uses Android's Photo Picker in the UI, which needs no storage permission.

## 7. Calls

```kotlin
enum class CallPhase { OUTGOING_RINGING, INCOMING_RINGING, CONNECTING, ACTIVE, RECONNECTING, ENDED }
enum class CallOutcome { COMPLETED, MISSED, DECLINED, CANCELLED, BUSY, FAILED }
enum class AudioRoute { EARPIECE, SPEAKER, BLUETOOTH, WIRED }

data class CallState(
    val id: CallId, val peer: Profile, val video: Boolean, val outgoing: Boolean,
    val phase: CallPhase, val outcome: CallOutcome?, val connectedAt: Instant?,
    val micMuted: Boolean, val cameraOn: Boolean, val frontCamera: Boolean, val remoteVideoOn: Boolean,
    val audioRoute: AudioRoute, val availableRoutes: List<AudioRoute>,
)

interface CallManager {
    val current: StateFlow<CallState?>
    suspend fun start(userId: UserId, video: Boolean): AppResult<CallId>
    suspend fun accept(id: CallId): AppResult<Unit>
    suspend fun decline(id: CallId): AppResult<Unit>
    suspend fun end(id: CallId): AppResult<Unit>
    fun setMicMuted(muted: Boolean)
    fun setCameraOn(on: Boolean)
    fun switchCamera()
    fun setAudioRoute(route: AudioRoute)
    fun observeHistory(): Flow<List<CallRecord>>
}

data class CallRecord(val id: CallId, val peer: Profile, val video: Boolean, val outgoing: Boolean,
                      val outcome: CallOutcome, val startedAt: Instant, val durationSeconds: Int)
```

Video comes as Android views from `CallVideoSurfaces` (`createLocalView`, `createRemoteView`, `release`).
Host them with Compose `AndroidView` and call `release` in `onRelease`. WebRTC owns the surface.

## 8. Navigation entry points

`:ui` exposes one function for `:app`:

```kotlin
@Composable fun ChatApp(startTarget: StartTarget?, onTargetConsumed: () -> Unit)

sealed interface StartTarget {
    data class Conversation(val id: ConversationId, val message: MessageId?) : StartTarget
    data class Call(val id: CallId) : StartTarget
}
```

## 9. What Antigravity needs to design

Not in the mockup but required: sign-in, register, enter email code, reset password with code; profile setup, profile, settings,
blocked users; search and new chat; reply, reaction, edit, delete and forward; typing and last seen; media
picker, preview, viewer, gallery; voice recording, preview and playback; incoming, outgoing, audio and
video call screens; call history; permission explanations; and empty, loading, offline, failed and retry
states.

Hide for now: group creation, Updates tab, story row, the Groups/Work/community filters.
Favorites can map to pinned chats. The header needs an audio-call button beside the video one.

Do not add to `:ui`: Supabase, Firebase, Room, WebRTC, FCM, permissions in the manifest, or Gradle changes outside `:ui`.

## 10. Changes

- v0.1 (2026-12-01): first draft.
- v0.2 (2026-12-01): backend is Supabase. Email verification and password reset use codes. Conversations and
  messages are available offline; `observe` functions read the local copy, so first load shows saved history.
  `MediaLimits.videoBytes` is 50 MB. No other contract changed.
- v0.3 (2026-12-01): written as Kotlin. Call video is `CallVideoSurfaces` views, so contracts need no Compose.
- Notes (no code change): after `resetPassword` the user is signed out everywhere and must sign in. Choosing the old
  password again returns `InvalidInput("password")`. `register` succeeds for an existing email, so never say "email in use".
- v0.4: `AuthRepository.email`; `NotificationChannels`.
- v0.5: `Features` (hide what a build cannot do); `AppStartup`; `LastMessage.unsent`. `deleteForEveryone` is Unsend.
  Every `observe` stream emits a first value at once.
