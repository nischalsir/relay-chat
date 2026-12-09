package com.talkora.core.testing

import com.talkora.core.contracts.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

/**
 * In-memory sample data for the uiPreview build and tests. It has no network, storage or security, and
 * is never part of a debug or release build of the app.
 */
class InMemoryBackend(val scope: CoroutineScope) {
    val me = Profile(UserId("me"), "you", "You", "", null)
    val people = listOf(
        Profile(UserId("u1"), "asha", "Asha R.", "Usually outdoors", null),
        Profile(UserId("u2"), "ben_t", "Ben T.", "", null),
        Profile(UserId("u3"), "carla", "Carla with a deliberately very long display name", "", null),
        Profile(UserId("u4"), "dev_k", "Dev K.", "Busy", null),
        Profile(UserId(RELAY_USER_ID), "relay", "Relay", "The official Relay account: updates, help and verification.", null),
    )

    val session = MutableStateFlow<SessionState>(SessionState.SignedOut)
    val myProfile = MutableStateFlow(me)
    val settings = MutableStateFlow(UserSettings(true, true, true, true, true))
    val blocked = MutableStateFlow(emptySet<UserId>())
    val conversations = MutableStateFlow(emptyList<ConversationSummary>())
    val messages = MutableStateFlow(emptyMap<ConversationId, List<Message>>())
    val typing = MutableStateFlow(emptyMap<ConversationId, List<UserId>>())
    val call = MutableStateFlow<CallState?>(null)
    val callHistory = MutableStateFlow(emptyList<CallRecord>())

    init {
        val t = Instant.now()
        val (asha, ben, carla) = people
        messages.value = mapOf(
            conversationIdFor(asha.id) to listOf(
                message(asha.id, MessageContent.Text("See you at six?"), t.minusSeconds(120)),
                message(
                    me.id, MessageContent.Voice(attachment("voice.m4a", "audio/mp4", VOICE_MS), waveform),
                    t.minusSeconds(900), MessageStatus.READ,
                ),
                message(
                    me.id, MessageContent.Image(attachment("trail.jpg", "image/jpeg"), "The trail"),
                    t.minusSeconds(1800), MessageStatus.READ,
                ),
                message(asha.id, MessageContent.Call(true, CallOutcome.MISSED, 0), t.minusSeconds(7200)),
                message(asha.id, MessageContent.Deleted, t.minusSeconds(90_000)),
            ),
            conversationIdFor(ben.id) to listOf(
                message(me.id, MessageContent.Text("This one failed to send"), t.minusSeconds(60), MessageStatus.FAILED),
                message(ben.id, MessageContent.File(attachment("plan.pdf", "application/pdf")), t.minusSeconds(4000)),
            ),
            conversationIdFor(people[3].id) to listOf(message(people[3].id, MessageContent.Text("Hi, we met at the trail"), t.minusSeconds(300))),
            conversationIdFor(UserId(RELAY_USER_ID)) to relaySample(t),
            conversationIdFor(carla.id) to (1..120).map {
                val sender = if (it % 3 == 0) me.id else carla.id
                message(sender, MessageContent.Text("Message number $it"), t.minusSeconds(it * 600L), MessageStatus.DELIVERED)
            },
        )
        conversations.value = listOf(
            summary(asha, unread = 1, pinned = true),
            summary(ben),
            summary(carla, unread = 100),
            summary(people[3], unread = 1).copy(accepted = false),
            summary(people[4], unread = 1),
        )
        callHistory.value = listOf(
            CallRecord(CallId("h1"), asha, true, false, CallOutcome.MISSED, t.minusSeconds(7200), 0),
            CallRecord(CallId("h2"), ben, false, true, CallOutcome.COMPLETED, t.minusSeconds(9000), 372),
        )
    }

    fun conversationIdFor(user: UserId) = ConversationId("c-${user.value}")

    /** What a Relay chat looks like after a while, newest first. */
    private fun relaySample(t: Instant): List<Message> {
        val relay = UserId(RELAY_USER_ID)
        fun official(m: OfficialMessage, ago: Long) = message(relay, MessageContent.Official(m), t.minusSeconds(ago))
        return listOf(
            official(OfficialMessage(OfficialKind.ANNOUNCEMENT, "Relay will be down for about 10 minutes tonight at 11pm for maintenance.",
                title = "Planned maintenance", announcement = AnnouncementCard("a1", "maintenance", pinned = true)), 200),
            official(OfficialMessage(OfficialKind.ADMIN, "Hi! Thanks for the report, we're looking into it."), 1_200),
            official(OfficialMessage(OfficialKind.AUTO, "Tap the paperclip next to the message box, then Gallery to pick photos or videos, or Camera to take one.",
                title = "How do I send photos?", chips = listOf("How do I send voice messages?", "Talk to a person")), 3_000),
            message(me.id, MessageContent.Text("how can I send a picture?"), t.minusSeconds(3_010), MessageStatus.READ),
            official(OfficialMessage(OfficialKind.ANNOUNCEMENT, "A new version is now available.\n\nWhat's new:\n- Stories with a full-screen camera\n- Faster sign-in",
                title = "New Relay update: Relay 0.18.2",
                announcement = AnnouncementCard("a0", "release", link = "https://github.com/nischalsir/relay-chat/releases")), 90_000),
            official(OfficialMessage(OfficialKind.SYSTEM, "Welcome to Relay!\nThis is the official Relay account. Here you get app updates and announcements, answers to questions, and account verification.\nAsk me anything, or type \"help\".",
                chips = listOf("Get verified", "Talk to a person")), 200_000),
        )
    }

    fun profile(id: UserId): Profile? = if (id == me.id) myProfile.value else people.firstOrNull { it.id == id }

    fun summary(person: Profile, unread: Int = 0, pinned: Boolean = false): ConversationSummary {
        val id = conversationIdFor(person.id)
        return ConversationSummary(
            id, person.displayName, person.photo, person.id, preview(id), unread, pinned,
            archived = false, mutedUntil = null,
        )
    }

    fun message(
        sender: UserId,
        content: MessageContent,
        at: Instant = Instant.now(),
        status: MessageStatus = MessageStatus.SENT,
        replyTo: ReplyPreview? = null,
        forwarded: Boolean = false,
    ): Message {
        val mine = sender == me.id
        return Message(
            id = MessageId(UUID.randomUUID().toString()),
            senderId = sender,
            fromMe = mine,
            content = content,
            replyTo = replyTo,
            forwarded = forwarded,
            reactions = emptyMap(),
            sentAt = at,
            edited = false,
            status = if (mine) status else null,
            canEdit = mine && content is MessageContent.Text,
            canDeleteForEveryone = mine && content !is MessageContent.Deleted,
        )
    }

    fun attachment(name: String, mime: String, durationMs: Long? = null) = Attachment(
        ref = MediaRef("sample/$name"), localPreview = null, thumbnail = null, fileName = name, mimeType = mime,
        sizeBytes = 240_000, width = 1200, height = 900, durationMs = durationMs, transfer = TransferState.Ready,
    )

    fun find(id: ConversationId, messageId: MessageId) = messages.value[id]?.firstOrNull { it.id == messageId }

    fun add(id: ConversationId, message: Message) {
        messages.update { it + (id to (listOf(message) + it[id].orEmpty())) }
        refresh(id)
    }

    /** Returning null removes the message. */
    fun change(id: ConversationId, messageId: MessageId, block: (Message) -> Message?) {
        messages.update { all ->
            all + (id to all[id].orEmpty().mapNotNull { if (it.id == messageId) block(it) else it })
        }
        refresh(id)
    }

    fun changeConversation(id: ConversationId, block: (ConversationSummary) -> ConversationSummary) =
        conversations.update { list -> list.map { if (it.id == id) block(it) else it } }

    /** Walks a sent message through its states. */
    fun deliver(id: ConversationId, messageId: MessageId) {
        scope.launch {
            for (status in listOf(MessageStatus.SENT, MessageStatus.DELIVERED, MessageStatus.READ)) {
                delay(800)
                change(id, messageId) { it.copy(status = status) }
            }
        }
    }

    private fun refresh(id: ConversationId) = changeConversation(id) { it.copy(lastMessage = preview(id)) }

    private fun preview(id: ConversationId): LastMessage? = messages.value[id]?.firstOrNull()?.let { m ->
        val text = when (val c = m.content) {
            is MessageContent.Text -> c.text
            is MessageContent.Image -> c.caption
            is MessageContent.Video -> c.caption
            is MessageContent.File -> c.media.fileName
            is MessageContent.System -> c.text
            is MessageContent.Official -> c.message.title ?: c.message.text
            is MessageContent.Location -> c.place.address ?: "Location"
            is MessageContent.Gif -> if (c.gif.kind == com.talkora.core.contracts.GifKind.MEME) "Meme" else ""
            is MessageContent.Voice, is MessageContent.Call, MessageContent.Deleted -> ""
            MessageContent.Waiting -> "Waiting for this message"
            MessageContent.Unavailable -> "Message unavailable on this phone"
        }
        LastMessage(text, m.content.kind, m.sentAt, m.fromMe, m.status, unsent = m.content is MessageContent.Deleted)
    }

    companion object {
        /** Accepted by verifyEmail and resetPassword in the preview. */
        const val CODE = "000000"
        const val VOICE_MS = 14_000L
        val waveform: List<Int> = List(64) { (it * 37) % 100 }
    }
}

val MessageContent.kind: MessageKind
    get() = when (this) {
        is MessageContent.Text, MessageContent.Deleted, MessageContent.Waiting, MessageContent.Unavailable -> MessageKind.TEXT
        is MessageContent.Image -> MessageKind.IMAGE
        is MessageContent.Video -> MessageKind.VIDEO
        is MessageContent.File -> MessageKind.FILE
        is MessageContent.Voice -> MessageKind.VOICE
        is MessageContent.Call -> MessageKind.CALL
        is MessageContent.System -> MessageKind.SYSTEM
        is MessageContent.Official -> MessageKind.TEXT
        is MessageContent.Location -> MessageKind.LOCATION
        is MessageContent.Gif -> if (gif.kind == com.talkora.core.contracts.GifKind.STICKER) MessageKind.STICKER else MessageKind.GIF
    }

internal val ok: AppResult<Unit> = AppResult.Success(Unit)

internal fun fail(error: AppError): AppResult<Nothing> = AppResult.Failure(error)
