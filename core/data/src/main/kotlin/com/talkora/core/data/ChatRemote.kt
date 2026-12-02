package com.talkora.core.data

import io.github.jan.supabase.storage.storage
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

@Serializable
internal data class MessageCard(
    val id: String,
    @SerialName("conversation_id") val conversationId: String,
    val seq: Long,
    @SerialName("change_seq") val changeSeq: Long,
    @SerialName("sender_id") val senderId: String? = null,
    val type: String,
    val text: String? = null,
    @SerialName("reply_to_id") val replyToId: String? = null,
    @SerialName("reply_sender_id") val replySenderId: String? = null,
    @SerialName("reply_type") val replyType: String? = null,
    @SerialName("reply_text") val replyText: String? = null,
    val forwarded: Boolean = false,
    val reactions: JsonObject = JsonObject(emptyMap()),
    @SerialName("sent_at") val sentAt: String,
    @SerialName("edited_at") val editedAt: String? = null,
    @SerialName("deleted_at") val deletedAt: String? = null,
    val hidden: Boolean = false,
    val media: JsonObject? = null,
    val starred: Boolean = false,
    @SerialName("expires_at") val expiresAt: String? = null,
    val preview: JsonObject? = null,
) {
    fun flag(name: String) = media?.get(name)?.jsonPrimitive?.contentOrNull == "true"

    fun toRow() = MessageRow(
        id, conversationId, seq, changeSeq, senderId, type, text, replyToId, replySenderId, replyType, replyText,
        forwarded, reactions.toString(), millis(sentAt), editedAt != null, deletedAt != null, hidden, MessageRow.STORED, media?.toString(), starred = starred,
        expiresAt = expiresAt?.let(::millis),
        preview = preview?.toString(),
    )
}

@Serializable
internal data class InboxCard(
    @SerialName("conversation_id") val id: String,
    @SerialName("change_counter") val changeCounter: Long,
    @SerialName("other_user_id") val otherUserId: String? = null,
    @SerialName("other_username") val otherUsername: String? = null,
    @SerialName("other_display_name") val otherDisplayName: String? = null,
    @SerialName("other_avatar_path") val otherAvatarPath: String? = null,
    @SerialName("other_delivered_seq") val otherDelivered: Long = 0,
    @SerialName("other_read_seq") val otherRead: Long = 0,
    @SerialName("last_message") val last: MessageCard? = null,
    @SerialName("unread_count") val unread: Int = 0,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    @SerialName("muted_until") val mutedUntil: String? = null,
    val accepted: Boolean = true,
    @SerialName("other_accepted") val otherAccepted: Boolean = true,
    val nickname: String? = null,
    @SerialName("pinned_message_id") val pinnedMessageId: String? = null,
    @SerialName("disappear_seconds") val disappearSeconds: Int? = null,
) {
    fun toRow() = ConversationRow(
        id = id,
        otherUserId = otherUserId,
        title = nickname ?: ownName,
        avatarPath = otherAvatarPath?.let { "avatars/$it" },
        otherDelivered = otherDelivered,
        otherRead = otherRead,
        unread = unread,
        pinned = pinned,
        archived = archived,
        mutedUntil = mutedUntil?.let(::millis),
        lastSeq = last?.seq ?: 0,
        lastSenderId = last?.senderId,
        lastType = when {
            last?.flag("once") == true -> "view_once"
            last?.flag("sticker") == true -> "sticker"
            last?.type == "gif" -> if (last.media?.get("kind")?.jsonPrimitive?.contentOrNull == "sticker") "sticker" else "gif"
            else -> last?.type
        },
        // A document is listed by its name.
        lastText = if (last?.type == "gif") (if (last.media?.get("kind")?.jsonPrimitive?.contentOrNull == "meme") "Meme" else null) else if (last?.type == "notice") noticeText(last.text, null) else if (last?.type == "location") last.media?.get("address")?.jsonPrimitive?.contentOrNull ?: "Location" else if (last?.type == "call") (if (last.flag("video")) "Video call" else "Audio call") else last?.text ?: last?.media?.takeIf { last.type == "file" }?.get("file_name")?.jsonPrimitive?.contentOrNull,
        lastSentAt = last?.sentAt?.let(::millis),
        lastUnsent = last?.deletedAt != null,
        changeCounter = changeCounter,
        accepted = accepted,
        otherAccepted = otherAccepted,
        nickname = nickname,
        realName = ownName,
        pinnedMessageId = pinnedMessageId,
        disappearSeconds = disappearSeconds,
    )

    private val ownName get() = otherDisplayName?.ifEmpty { null } ?: otherUsername.orEmpty()
}

@Serializable
internal data class StarredCard(@SerialName("conversation_id") val conversationId: String, val card: MessageCard)

@Serializable
internal data class InfoCard(
    @SerialName("sent_at") val sentAt: String,
    @SerialName("delivered_at") val deliveredAt: String? = null,
    @SerialName("read_at") val readAt: String? = null,
)

@Serializable
internal data class ScheduledCard(val id: String, val body: String? = null, @SerialName("send_at") val sendAt: String, val failed: String? = null)

/** Postgres timestamps, with or without a zone offset. */
internal fun millis(text: String): Long = OffsetDateTime.parse(text.replace(' ', 'T')).toInstant().toEpochMilli()

/** The messaging functions on the server. */
internal class ChatRemote(private val client: SupabaseClient) {
    suspend fun inbox(): List<InboxCard> = rpc("get_inbox").decodeList()

    suspend fun openDirect(userId: String): String =
        rpc("open_direct_conversation") { put("user_id", userId) }.decodeAs()

    suspend fun sync(conversation: String, after: Long, rows: Int): List<MessageCard> = rpc("sync_messages") {
        put("conversation_id", conversation)
        put("after_change", after)
        put("max_rows", rows)
    }.decodeList()

    suspend fun page(conversation: String, before: Long?, rows: Int): List<MessageCard> = rpc("page_messages") {
        put("conversation_id", conversation)
        put("before_seq", before)
        put("max_rows", rows)
    }.decodeList()

    suspend fun send(row: MessageRow): MessageCard {
        val preview = row.preview?.let { runCatching { Json.parseToJsonElement(it).jsonObject }.getOrNull() }
        if (preview == null || row.forwarded) {
            return rpc("send_message") {
                put("message_id", row.id)
                put("conversation_id", row.conversationId)
                put("body", row.text)
                put("reply_to_id", row.replyToId)
                put("forwarded", row.forwarded)
            }.decodeSingle()
        }
        // The picture goes first, next to where the message will be.
        val image = preview["local_image"]?.jsonPrimitive?.contentOrNull?.let(::File)?.takeIf { it.isFile }?.let { file ->
            val path = "${row.conversationId}/${row.senderId}/${row.id}/preview"
            runCatching {
                client.awaitSession()
                try {
                    client.storage.from(MediaOutbox.BUCKET).upload(path, file.readBytes()) { contentType = io.ktor.http.ContentType.Image.JPEG }
                } catch (e: io.github.jan.supabase.exceptions.RestException) {
                    if (e.statusCode != 409 && !e.message.orEmpty().contains("already exists", ignoreCase = true)) throw e
                }
                path
            }.getOrNull()
        }
        return rpc("send_text") {
            put("message_id", row.id)
            put("conversation_id", row.conversationId)
            put("body", row.text)
            put("reply_to_id", row.replyToId)
            put("preview", buildJsonObject {
                for (key in listOf("url", "title", "description", "site")) preview[key]?.jsonPrimitive?.contentOrNull?.let { put(key, it) }
                image?.let { put("image_path", it) }
            })
        }.decodeSingle()
    }

    suspend fun sendLocation(message: String, conversation: String, place: JsonObject, replyTo: String?): MessageCard = rpc("send_location") {
        put("message_id", message)
        put("conversation_id", conversation)
        put("place", place)
        put("reply_to_id", replyTo)
    }.decodeSingle()

    suspend fun sendGif(message: String, conversation: String, gif: JsonObject, replyTo: String?, forwarded: Boolean): MessageCard = rpc("send_gif") {
        put("message_id", message)
        put("conversation_id", conversation)
        put("gif", gif)
        put("reply_to_id", replyTo)
        put("forwarded", forwarded)
    }.decodeSingle()

    suspend fun info(message: String): InfoCard = rpc("message_info") { put("message_id", message) }.decodeSingle()

    suspend fun schedule(message: String, conversation: String, body: String, at: String, replyTo: String?) {
        rpc("schedule_message") {
            put("message_id", message)
            put("conversation_id", conversation)
            put("body", body)
            put("send_at", at)
            put("reply_to_id", replyTo)
        }
    }

    suspend fun cancelScheduled(message: String) {
        rpc("cancel_scheduled") { put("message_id", message) }
    }

    suspend fun scheduled(conversation: String): List<ScheduledCard> = rpc("list_scheduled") { put("conversation_id", conversation) }.decodeList()

    suspend fun clear(conversation: String, remove: Boolean) {
        rpc("clear_chat") {
            put("conversation_id", conversation)
            put("remove", remove)
        }
    }

    suspend fun sendMedia(row: MessageRow, media: MediaInfo): MessageCard = rpc("send_media_message") {
        put("message_id", row.id)
        put("conversation_id", row.conversationId)
        put("kind", row.type)
        put("media", mediaJson.encodeToJsonElement(MediaInfo.serializer(), media))
        put("caption", row.text)
        put("reply_to_id", row.replyToId)
        put("forwarded", row.forwarded)
    }.decodeSingle()

    suspend fun edit(id: String, text: String): MessageCard = rpc("edit_message") {
        put("message_id", id)
        put("body", text)
    }.decodeSingle()

    suspend fun unsend(id: String): MessageCard = rpc("unsend_message") { put("message_id", id) }.decodeSingle()

    suspend fun hide(id: String): MessageCard = rpc("hide_message") { put("message_id", id) }.decodeSingle()

    suspend fun react(id: String, emoji: String?): MessageCard = rpc("set_reaction") {
        put("message_id", id)
        put("emoji", emoji)
    }.decodeSingle()

    suspend fun markDelivered(conversation: String, seq: Long) {
        rpc("mark_delivered") {
            put("conversation_id", conversation)
            put("up_to", seq)
        }
    }

    suspend fun markRead(conversation: String, seq: Long) {
        rpc("mark_read") {
            put("conversation_id", conversation)
            put("up_to", seq)
        }
    }

    suspend fun setState(conversation: String, pinned: Boolean, archived: Boolean, mutedUntil: Long?) {
        rpc("set_conversation_state") {
            put("conversation_id", conversation)
            put("pinned", pinned)
            put("archived", archived)
            put("muted_until", mutedUntil?.let { Instant.ofEpochMilli(it).toString() })
        }
    }

    suspend fun openOnce(id: String): MessageCard = rpc("open_once") { put("message_id", id) }.decodeSingle()

    suspend fun star(id: String, starred: Boolean): MessageCard = rpc("set_star") {
        put("message_id", id)
        put("star", starred)
    }.decodeSingle()

    suspend fun pin(conversation: String, message: String?) {
        rpc("pin_message") {
            put("conversation_id", conversation)
            put("message_id", message)
        }
    }

    suspend fun starred(): List<StarredCard> = rpc("get_starred").decodeList()

    suspend fun search(conversation: String, words: String): List<MessageCard> = rpc("search_messages") {
        put("conversation_id", conversation)
        put("words", words)
    }.decodeList()

    suspend fun setDisappearing(conversation: String, seconds: Int?) {
        rpc("set_disappearing") {
            put("conversation_id", conversation)
            put("seconds", seconds)
        }
    }

    suspend fun accept(id: String) {
        rpc("accept_request") { put("conversation_id", id) }
    }

    suspend fun decline(id: String) {
        rpc("decline_request") { put("conversation_id", id) }
    }

    suspend fun setNickname(id: String, name: String?) {
        rpc("set_nickname") {
            put("conversation_id", id)
            put("nickname", name)
        }
    }

    suspend fun touchLastSeen() {
        rpc("touch_last_seen")
    }

    suspend fun lastSeen(userId: String): Instant? =
        rpc("get_last_seen") { put("user_id", userId) }.decodeAs<String?>()?.let { Instant.ofEpochMilli(millis(it)) }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}

/** "disappear:604800" from the server, said in words. [who] is null in the chat list. */
internal fun noticeText(raw: String?, who: String?): String {
    val seconds = raw?.removePrefix("disappear:")?.toIntOrNull() ?: 0
    val lead = if (who == null) "" else "$who "
    return when (seconds) {
        0 -> "${lead}turned off disappearing messages".replaceFirstChar { it.uppercase() }
        else -> "${lead}set messages to disappear after ${disappearLabel(seconds)}".replaceFirstChar { it.uppercase() }
    }
}

internal fun disappearLabel(seconds: Int) = when (seconds) {
    86_400 -> "24 hours"
    604_800 -> "7 days"
    7_776_000 -> "90 days"
    else -> "${seconds / 86_400} days"
}
