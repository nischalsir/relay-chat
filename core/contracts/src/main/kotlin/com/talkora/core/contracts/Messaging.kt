package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.Flow
import java.time.Instant

data class ConversationSummary(
    val id: ConversationId,
    val title: String,
    val photo: MediaRef?,
    /** Null for groups. */
    val otherUser: UserId?,
    val lastMessage: LastMessage?,
    /** 100 means "99+". */
    val unreadCount: Int,
    val pinned: Boolean,
    val archived: Boolean,
    val mutedUntil: Instant?,
    /** What I call them. [title] already uses it; only I see it. */
    val nickname: String? = null,
    /** Their own name. */
    val realName: String = title,
    /** False while this is a request I have not answered. */
    val accepted: Boolean = true,
    /** False while they have not answered mine: only a few text messages are allowed. */
    val otherAccepted: Boolean = true,
    /** Shown at the top of the chat, for both people. */
    val pinnedMessage: MessageId? = null,
    /** Null when messages stay. */
    val disappearSeconds: Int? = null,
    /** Set for a group chat. */
    val group: GroupSummary? = null,
    /** Set for a channel: its admins post, followers read and react. */
    val channel: ChannelSummary? = null,
    /** My own chat for notes, links and files. Nobody else is in it. */
    val saved: Boolean = false,
)

data class ChannelSummary(
    /** I can post. */
    val admin: Boolean,
)

data class GroupSummary(
    /** Everyone in it now, me included. */
    val members: List<UserId>,
    val admin: Boolean,
    /** I left or was removed: what came before stays readable, nothing can be sent. */
    val left: Boolean,
)

data class LastMessage(
    val text: String,
    val kind: MessageKind,
    val sentAt: Instant,
    val fromMe: Boolean,
    /** Null when not from me. */
    val status: MessageStatus?,
    /** The message was unsent; [text] is empty. */
    val unsent: Boolean = false,
    /** In a group, who sent it (not me). */
    val senderName: String? = null,
)

interface ConversationRepository {
    /** Pinned first, then newest. */
    fun observeInbox(archived: Boolean = false): Flow<List<ConversationSummary>>
    /** People waiting for an answer. Never part of the inbox or the unread total. */
    fun observeRequests(): Flow<List<ConversationSummary>>
    fun observe(id: ConversationId): Flow<ConversationSummary?>
    fun observeTotalUnread(): Flow<Int>
    suspend fun openDirect(userId: UserId): AppResult<ConversationId>
    /** Saved messages: my own chat, made the first time it is opened. */
    suspend fun openSaved(): AppResult<ConversationId> = AppResult.Failure(AppError.Unknown)
    suspend fun accept(id: ConversationId): AppResult<Unit>
    /** Removes the request. They are not told. */
    suspend fun decline(id: ConversationId): AppResult<Unit>
    /** Null or blank goes back to their own name. They are not told. */
    suspend fun setNickname(id: ConversationId, name: String?): AppResult<Unit>
    suspend fun setPinned(id: ConversationId, pinned: Boolean): AppResult<Unit>
    suspend fun setArchived(id: ConversationId, archived: Boolean): AppResult<Unit>
    /** Null unmutes. */
    suspend fun mute(id: ConversationId, until: Instant?): AppResult<Unit>
    /** 86400, 604800 or 7776000 seconds; null keeps messages. Both people see it change. */
    suspend fun setDisappearing(id: ConversationId, seconds: Int?): AppResult<Unit>
    /** For me only. [remove] also takes it off the list until a new message comes. */
    suspend fun clear(id: ConversationId, remove: Boolean): AppResult<Unit>
}

/** STICKER and VIEW_ONCE only describe a message in a list; they are sent as IMAGE or VIDEO. */
enum class MessageKind { TEXT, IMAGE, VIDEO, FILE, VOICE, CALL, SYSTEM, STICKER, VIEW_ONCE, LOCATION, GIF }

enum class MessageStatus { SENDING, FAILED, SENT, DELIVERED, READ }

data class Message(
    val id: MessageId,
    val senderId: UserId,
    val fromMe: Boolean,
    val content: MessageContent,
    val replyTo: ReplyPreview?,
    val forwarded: Boolean,
    /** Emoji to the people who reacted with it. */
    val reactions: Map<String, List<UserId>>,
    val sentAt: Instant,
    val edited: Boolean,
    /** Null when not from me. */
    val status: MessageStatus?,
    val canEdit: Boolean,
    val canDeleteForEveryone: Boolean,
    /** Starred by me; nobody else knows. */
    val starred: Boolean = false,
    val preview: LinkPreview? = null,
    /** In a group, who sent it (not me). */
    val senderName: String? = null,
)

sealed interface MessageContent {
    data class Text(val text: String) : MessageContent
    data class Image(val media: Attachment, val caption: String) : MessageContent
    data class Video(val media: Attachment, val caption: String) : MessageContent
    data class File(val media: Attachment) : MessageContent
    /** [waveform] has up to 64 values from 0 to 100. */
    data class Voice(val media: Attachment, val waveform: List<Int>) : MessageContent
    data class Call(val video: Boolean, val outcome: CallOutcome, val durationSeconds: Int) : MessageContent
    /** [liveUntil]: a live location, which follows its sender until then (see [LiveLocations]). */
    data class Location(val place: Place, val liveUntil: Instant? = null) : MessageContent
    data class Gif(val gif: com.talkora.core.contracts.Gif) : MessageContent
    data class System(val text: String) : MessageContent
    /** From Relay, the app's own account. Only the server can send these. */
    data class Official(val message: OfficialMessage) : MessageContent
    /** An end-to-end encrypted message this phone has not been able to open yet; it was asked for again. */
    data object Waiting : MessageContent
    /** An encrypted message no phone can send to this one again: it went out before this phone was set up. */
    data object Unavailable : MessageContent
    data object Deleted : MessageContent
}

data class Attachment(
    /** Null while uploading. */
    val ref: MediaRef?,
    val localPreview: Uri?,
    val thumbnail: MediaRef?,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
    val transfer: TransferState,
    val hd: Boolean = false,
    val sticker: Boolean = false,
    val once: Boolean = false,
    /** A view-once message that has been opened; nothing of it is left. */
    val opened: Boolean = false,
    /** Shared by photos and videos sent together; null on ones sent by older versions of Relay. */
    val album: String? = null,
    /** A video message: a short square video from the front camera, shown as a circle that plays in the chat. */
    val round: Boolean = false,
)

sealed interface TransferState {
    data object NotDownloaded : TransferState
    data class InProgress(val fraction: Float) : TransferState
    data object Ready : TransferState
    data class Failed(val error: AppError) : TransferState
    /** The server no longer has it (delivered elsewhere, or 30 days old) and this phone never got it. */
    data object Expired : TransferState
}

data class ReplyPreview(
    val messageId: MessageId,
    val senderName: String,
    val kind: MessageKind,
    val text: String,
)

/** [messages] are newest first and include messages still being sent. */
data class MessagePage(
    val messages: List<Message>,
    val hasMore: Boolean,
    val loadingMore: Boolean,
    val error: AppError?,
)

/** [hd] sends photos and videos larger and sharper. Documents are never changed. */
data class OutgoingMedia(
    val source: Uri,
    val kind: MessageKind,
    val caption: String = "",
    val hd: Boolean = false,
    /** Can be opened a single time, by the other person only. */
    val once: Boolean = false,
    val sticker: Boolean = false,
    /** Voice messages only. */
    val durationMs: Long? = null,
    val waveform: List<Int>? = null,
    /** A video message (see [Attachment.round]). */
    val round: Boolean = false,
)

/** A view-once picture or video, for as long as it is being looked at. */
data class OpenedOnce(val file: Uri, val video: Boolean, val voice: Boolean = false)

/** A message where a friend wrote my @username (the Verified mentions log). */
data class Mention(
    val conversation: ConversationId,
    val message: MessageId,
    val chatTitle: String,
    val senderName: String,
    val text: String,
    val sentAt: Instant,
)

interface MessageRepository {
    fun observe(id: ConversationId): Flow<MessagePage>
    /** Newest first: messages on this phone where someone else wrote my @username. */
    suspend fun mentionsOfMe(): AppResult<List<Mention>> = AppResult.Success(emptyList())
    suspend fun loadOlder(id: ConversationId): AppResult<Unit>
    suspend fun sendText(id: ConversationId, text: String, replyTo: MessageId? = null, preview: LinkPreview? = null): AppResult<MessageId>
    suspend fun sendLocation(id: ConversationId, place: Place, replyTo: MessageId? = null): AppResult<MessageId>
    suspend fun sendGif(id: ConversationId, gif: Gif, replyTo: MessageId? = null): AppResult<MessageId>
    /** When my message reached them and when they read it. */
    suspend fun info(id: ConversationId, messageId: MessageId): AppResult<MessageInfo>
    suspend fun schedule(id: ConversationId, text: String, at: Instant, replyTo: MessageId? = null): AppResult<Unit>
    suspend fun cancelScheduled(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun scheduled(id: ConversationId): AppResult<List<ScheduledMessage>>
    suspend fun sendMedia(
        id: ConversationId,
        items: List<OutgoingMedia>,
        replyTo: MessageId? = null,
    ): AppResult<List<MessageId>>
    suspend fun sendVoice(
        id: ConversationId,
        recording: VoiceRecording,
        replyTo: MessageId? = null,
        once: Boolean = false,
    ): AppResult<MessageId>
    suspend fun retry(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun cancelSending(id: ConversationId, messageId: MessageId): AppResult<Unit>
    suspend fun edit(id: ConversationId, messageId: MessageId, text: String): AppResult<Unit>
    suspend fun deleteForMe(id: ConversationId, messageId: MessageId): AppResult<Unit>
    /** Unsend: removes it for both people. No time limit. */
    suspend fun deleteForEveryone(id: ConversationId, messageId: MessageId): AppResult<Unit>
    /** A null [emoji] removes my reaction. */
    suspend fun react(id: ConversationId, messageId: MessageId, emoji: String?): AppResult<Unit>
    suspend fun forward(from: ConversationId, messageId: MessageId, to: List<ConversationId>): AppResult<Unit>
    /** Call when messages become visible; calls are debounced. */
    suspend fun markRead(id: ConversationId, upTo: MessageId)
    /** Opens a view-once message. It cannot be opened again, here or anywhere. Pass the result to [closeOnce]. */
    suspend fun openOnce(id: ConversationId, messageId: MessageId): AppResult<OpenedOnce>
    fun closeOnce(opened: OpenedOnce)
    suspend fun star(id: ConversationId, messageId: MessageId, starred: Boolean): AppResult<Unit>
    /** Null unpins. */
    suspend fun pin(id: ConversationId, messageId: MessageId?): AppResult<Unit>
    /** Everything I starred, newest first, fetched from the server. */
    suspend fun starred(): AppResult<List<StarredMessage>>
    /** At least two letters. Newest first, at most 50. */
    suspend fun search(id: ConversationId, words: String): AppResult<List<Message>>
    fun observeGallery(id: ConversationId): Flow<List<Message>>
    /** Documents shared in the chat, newest first. */
    fun observeSharedFiles(id: ConversationId): Flow<List<Message>> = kotlinx.coroutines.flow.flowOf(emptyList())
    /** Text messages that hold a web address, newest first. */
    fun observeSharedLinks(id: ConversationId): Flow<List<Message>> = kotlinx.coroutines.flow.flowOf(emptyList())
    /** Words in every chat on this phone, at least two letters. Newest first, at most 100. */
    suspend fun searchEverywhere(words: String): AppResult<List<StarredMessage>> = AppResult.Success(emptyList())
    /** What an edited message said before, oldest first, as far as this phone saw it. */
    suspend fun editHistory(id: ConversationId, messageId: MessageId): List<MessageEdit> = emptyList()
}

/** An earlier wording of an edited message, and when it was replaced. */
data class MessageEdit(val text: String, val replacedAt: Instant)

sealed interface Presence {
    data object Online : Presence
    data class LastSeen(val at: Instant) : Presence
    data object Hidden : Presence
}

interface PresenceRepository {
    fun observe(userId: UserId): Flow<Presence>
    fun observeTyping(id: ConversationId): Flow<List<UserId>>
    /** Safe to call on every keystroke. */
    fun setTyping(id: ConversationId, typing: Boolean)
}

/** Tells notifications which chat is on screen. */
interface ActiveConversation {
    fun set(id: ConversationId?)
}

data class StarredMessage(val conversationId: ConversationId, val chatTitle: String, val message: Message)

data class Place(val latitude: Double, val longitude: Double, val accuracyMeters: Int? = null, val address: String? = null)

/** What a link leads to, found by the sender's phone. [localImage] is only on that phone. */
data class LinkPreview(
    val url: String,
    val title: String?,
    val description: String?,
    val site: String?,
    val image: MediaRef? = null,
    val localImage: android.net.Uri? = null,
)

data class MessageInfo(val sentAt: Instant, val deliveredAt: Instant?, val readAt: Instant?)

data class ScheduledMessage(val id: MessageId, val text: String, val sendAt: Instant, val failed: String?)

/** Fetches a page's title and picture. Null when there is nothing worth showing. */
interface LinkPreviews {
    suspend fun fetch(url: String): LinkPreview?
}

enum class GifKind { GIF, STICKER, MEME }

/**
 * A GIF, sticker or meme found through KLIPY. Only its address travels; each phone loads it from KLIPY.
 * [url] is what is sent (animated WebP, or GIF on older phones; a still picture for a meme), [gifUrl] a GIF copy for phones
 * that cannot play WebP. [previewUrl] is a smaller copy, used only while choosing.
 */
data class Gif(
    val kind: GifKind,
    val url: String,
    val gifUrl: String?,
    val width: Int,
    val height: Int,
    val slug: String?,
    val title: String?,
    val previewUrl: String? = null,
    val previewWidth: Int? = null,
    val previewHeight: Int? = null,
)

data class GifPage(val items: List<Gif>, val hasNext: Boolean)

/** Finds GIFs, stickers and memes. */
interface GifSearch {
    /** False when the app was built without a KLIPY key. */
    val available: Boolean
    suspend fun trending(kind: GifKind, page: Int = 1): AppResult<GifPage>
    suspend fun search(kind: GifKind, query: String, page: Int = 1): AppResult<GifPage>
    /** Tells the provider one was sent, which helps its ranking. Never fails. */
    suspend fun shared(gif: Gif, query: String?)
}

interface DeviceLocation {
    suspend fun current(): AppResult<Place>
}

/** Where a live location's sender is now. [place] is null until their phone sends a first move. */
data class LivePosition(
    val place: Place?,
    val updatedAt: Instant?,
    val endsAt: Instant,
    val stopped: Boolean,
) {
    fun liveAt(now: Instant): Boolean = !stopped && now.isBefore(endsAt)
}

/**
 * Live location: a location message that keeps following its sender for 15 minutes to 8 hours. Each move is sealed on the
 * sender's phone with a key that travels only inside the encrypted message, so the server never sees where anyone is.
 */
interface LiveLocations {
    /** The live locations of this chat, by message, kept fresh while collected. */
    fun positions(id: ConversationId): Flow<Map<MessageId, LivePosition>>
    /** The ones this phone is sending now. */
    val sharing: kotlinx.coroutines.flow.StateFlow<Set<MessageId>>
    suspend fun start(id: ConversationId, place: Place, minutes: Int, replyTo: MessageId? = null): AppResult<MessageId>
    suspend fun stop(message: MessageId): AppResult<Unit>
}
