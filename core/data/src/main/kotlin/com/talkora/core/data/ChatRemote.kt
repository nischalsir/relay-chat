package com.talkora.core.data

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.result.PostgrestResult
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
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

/** One live location: [body] is the sender's last position, sealed with the key in their message. */
@Serializable
internal data class LiveRow(
    @SerialName("message_id") val messageId: String,
    @SerialName("sender_id") val senderId: String,
    val body: String? = null,
    @SerialName("ends_at") val endsAt: String,
    @SerialName("stopped_at") val stoppedAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
internal data class GroupMemberCard(
    @SerialName("user_id") val userId: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val admin: Boolean = false,
) {
    val name get() = displayName?.ifEmpty { null } ?: username.orEmpty()
}

@Serializable
internal data class ReceiptCard(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val name: String? = null,
    @SerialName("delivered_at") val deliveredAt: String? = null,
    @SerialName("read_at") val readAt: String? = null,
)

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
    val type: String = "direct",
    val title: String? = null,
    @SerialName("member_ids") val memberIds: List<String>? = null,
    @SerialName("is_admin") val isAdmin: Boolean? = null,
    @SerialName("has_left") val hasLeft: Boolean? = null,
    @SerialName("pinned_at") val pinnedAt: String? = null,
) {
    private val group get() = type == "group"
    private val channel get() = type == "channel"
    private val saved get() = type == "saved"

    fun toRow() = ConversationRow(
        id = id,
        otherUserId = otherUserId,
        title = if (group) title?.ifBlank { null } ?: "Group" else if (channel) title?.ifBlank { null } ?: "Channel" else if (saved) "Saved messages" else nickname ?: ownName,
        avatarPath = otherAvatarPath?.takeUnless { group }?.let { "avatars/$it" },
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
        // A document is listed by its name; a round video shows as "Video message".
        lastText = if (last?.type == "gif") (if (last.media?.get("kind")?.jsonPrimitive?.contentOrNull == "meme") "Meme" else null) else if (last?.type == "notice") (last.text?.takeIf { it.startsWith("group:") } ?: noticeText(last.text, null)) else if (last?.type == "location") last.media?.get("address")?.jsonPrimitive?.contentOrNull ?: "Location" else if (last?.type == "call") (if (last.flag("video")) "Video call" else "Voice call") else if (last?.type == "video" && last.flag("round")) "Video message" else last?.text ?: last?.media?.takeIf { last.type == "file" }?.get("file_name")?.jsonPrimitive?.contentOrNull,
        lastSentAt = last?.sentAt?.let(::millis),
        lastUnsent = last?.deletedAt != null,
        changeCounter = changeCounter,
        accepted = accepted,
        otherAccepted = otherAccepted,
        nickname = nickname,
        realName = ownName,
        pinnedMessageId = pinnedMessageId,
        disappearSeconds = disappearSeconds,
        kind = if (group) "group" else if (channel) "channel" else if (saved) "saved" else if (type == "story") (if (title == "close_friends") "story_cf" else "story") else "direct",
        members = memberIds?.joinToString(","),
        admin = isAdmin == true,
        hasLeft = hasLeft == true,
        pinnedAt = if (pinned) pinnedAt?.let(::millis) else null,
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
internal data class ReplayCard(@SerialName("user_id") val userId: String, val replays: Int)

@Serializable
internal data class ChannelCard(
    val id: String,
    val title: String? = null,
    val about: String? = null,
    val followers: Int = 0,
    val following: Boolean = false,
    val admin: Boolean = false,
    val photo: String? = null,
    val price: Int = 0,
)

/** A paid group waiting for me to join. */
@Serializable
internal data class GroupInviteCard(
    @SerialName("conversation_id") val conversationId: String,
    val title: String? = null,
    val members: Int = 0,
    val price: Int = 0,
    @SerialName("invited_by") val invitedBy: String? = null,
)

@Serializable
internal data class ChannelRequestCard(
    val id: String,
    val name: String,
    val about: String? = null,
    val status: String,
    val reason: String? = null,
    @SerialName("channel_id") val channelId: String? = null,
    @SerialName("created_at") val createdAt: String,
    val kind: String? = null,
    val why: String? = null,
    val link: String? = null,
    @SerialName("id_name") val idName: String? = null,
    @SerialName("id_type") val idType: String? = null,
)

@Serializable
internal data class ChannelRequestAdminCard(
    val id: String,
    @SerialName("user_id") val userId: String,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val friends: Int = 0,
    val name: String,
    val about: String? = null,
    val status: String,
    val reason: String? = null,
    @SerialName("created_at") val createdAt: String,
    @SerialName("joined_at") val joinedAt: String? = null,
    val kind: String? = null,
    val why: String? = null,
    val link: String? = null,
    @SerialName("id_name") val idName: String? = null,
    @SerialName("id_type") val idType: String? = null,
    @SerialName("id_front") val idFront: String? = null,
    @SerialName("id_back") val idBack: String? = null,
)

@Serializable
internal data class ChannelDeletionCard(
    val id: String,
    val title: String,
    @SerialName("user_id") val userId: String? = null,
    val username: String? = null,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_path") val avatarPath: String? = null,
    val followers: Int = 0,
    val posts: Int = 0,
    val reason: String? = null,
    @SerialName("created_at") val createdAt: String,
    val paid: Int = 0,
)

/** The written parts of a channel application, trimmed, as the server names them. */
internal data class ApplicationFields(
    val name: String, val kind: String, val about: String, val why: String, val link: String?,
    val idName: String, val idType: String,
) {
    fun putInto(b: JsonObjectBuilder) {
        b.put("name", name); b.put("kind", kind); b.put("about", about); b.put("why", why); b.put("link", link)
        b.put("id_name", idName); b.put("id_type", idType)
    }
}

/** The server doesn't have [function] yet (its migration isn't applied). */
internal fun missingFunction(e: Throwable, function: String): Boolean {
    val text = e.message.orEmpty()
    return text.contains(function) && (text.contains("PGRST202") || text.contains("Could not find the function"))
}

@Serializable
internal data class ScheduledCard(val id: String, val body: String? = null, @SerialName("send_at") val sendAt: String, val failed: String? = null)

/** Postgres timestamps, with or without a zone offset. */
internal fun millis(text: String): Long =
    OffsetDateTime.parse(text.replace(' ', 'T').replace(Regex("([+-]\\d\\d)$"), "$1:00")).toInstant().toEpochMilli()

/** The messaging functions on the server. */
internal class ChatRemote(private val client: SupabaseClient, private val r2: R2Files) {
    /** Until the server has channels (get_inbox_v2), the old list. */
    @Volatile private var oldInbox = false

    suspend fun inbox(): List<InboxCard> {
        if (!oldInbox) {
            try {
                return rpc("get_inbox_v2").decodeList()
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "get_inbox_v2")) throw e
                oldInbox = true
            }
        }
        return rpc("get_inbox").decodeList()
    }

    suspend fun applyChannel(f: ApplicationFields, front: String, back: String?): String = rpc("apply_channel_v2") {
        f.putInto(this)
        put("id_front", front)
        put("id_back", back)
    }.decodeAs()

    /** Null photos keep what was sent; an empty back removes it. */
    suspend fun resubmitChannel(request: String, f: ApplicationFields, front: String?, back: String?) {
        rpc("resubmit_channel") {
            put("request_id", request)
            f.putInto(this)
            put("id_front", front)
            put("id_back", back)
        }
    }

    suspend fun askChannelMore(request: String, why: String) {
        rpc("relay_admin_channel_more") { put("request_id", request); put("why", why) }
    }

    /** Empty on a server without my_channels yet. */
    suspend fun myChannels(): List<ChannelCard> = try {
        rpc("my_channels").decodeList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "my_channels")) throw e
        emptyList()
    }

    suspend fun myChannelRequest(): ChannelRequestCard? = try {
        rpc("my_channel_request_v2").decodeList<ChannelRequestCard>().firstOrNull()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "my_channel_request_v2")) throw e
        rpc("my_channel_request").decodeList<ChannelRequestCard>().firstOrNull()
    }

    /** With prices where the server has search_channels_v3. */
    suspend fun searchChannels(words: String): List<ChannelCard> = try {
        rpc("search_channels_v3") { put("words", words) }.decodeList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "search_channels_v3")) throw e
        searchChannelsV2(words)
    }

    /** With photos where the server has search_channels_v2. */
    private suspend fun searchChannelsV2(words: String): List<ChannelCard> = try {
        rpc("search_channels_v2") { put("words", words) }.decodeList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "search_channels_v2")) throw e
        rpc("search_channels") { put("words", words) }.decodeList()
    }

    /** Null when the server has no channel pages yet. */
    suspend fun channelPage(id: String): JsonObject? = try {
        rpc("get_channel_page") { put("conversation_id", id) }.decodeAs<JsonElement>() as? JsonObject
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "get_channel_page")) throw e
        null
    }

    suspend fun setJoinStars(id: String, stars: Int) {
        rpc("set_join_stars") { put("conversation_id", id); put("stars", stars) }
    }

    /** The server pays once per person and chat, so a retry needs no id of its own. */
    suspend fun joinWithStars(id: String, expected: Int) {
        rpc("join_with_stars") { put("conversation_id", id); put("expected", expected); put("tx_id", java.util.UUID.randomUUID().toString()) }
    }

    /** Null when the server has no prices yet. */
    suspend fun joinSettings(id: String): JsonObject? = try {
        rpc("get_join_settings") { put("conversation_id", id) }.decodeAs<JsonElement>() as? JsonObject
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "get_join_settings")) throw e
        null
    }

    /** Empty when the server has no invites yet. */
    suspend fun groupInvites(): List<GroupInviteCard> = try {
        rpc("my_group_invites").decodeList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "my_group_invites")) throw e
        emptyList()
    }

    /** Mine when [user] is null. */
    suspend fun removeGroupInvite(id: String, user: String?) {
        rpc("remove_group_invite") { put("conversation_id", id); put("user_id", user) }
    }

    suspend fun setChannelTitle(id: String, title: String) {
        rpc("set_channel_title") { put("conversation_id", id); put("title", title) }
    }

    suspend fun setChannelPhoto(id: String, path: String?) {
        rpc("set_channel_photo") { put("conversation_id", id); put("path", path) }
    }

    suspend fun setChannelCover(id: String, path: String?) {
        rpc("set_channel_cover") { put("conversation_id", id); put("path", path) }
    }

    suspend fun setChannelCountdown(id: String, title: String?, at: String?) {
        rpc("set_channel_countdown") { put("conversation_id", id); put("title", title); put("at", at) }
    }

    /** A plain text post, sent straight away (not through the outbox), so it can be pinned at once. */
    suspend fun postText(message: String, conversation: String, body: String): MessageCard = rpc("send_message") {
        put("message_id", message)
        put("conversation_id", conversation)
        put("body", body)
    }.decodeSingle()

    suspend fun channel(id: String): ChannelCard? = rpc("get_channel") { put("conversation_id", id) }.decodeList<ChannelCard>().firstOrNull()

    suspend fun followChannel(id: String) { rpc("follow_channel") { put("conversation_id", id) } }

    suspend fun unfollowChannel(id: String) { rpc("unfollow_channel") { put("conversation_id", id) } }

    suspend fun setChannelAbout(id: String, about: String?) {
        rpc("set_channel_about") {
            put("conversation_id", id)
            put("about", about)
        }
    }

    suspend fun channelRequests(status: String): List<ChannelRequestAdminCard> =
        try {
            rpc("relay_admin_channel_requests_v2") { put("wanted", status) }.decodeList()
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "relay_admin_channel_requests_v2")) throw e
            rpc("relay_admin_channel_requests") { put("wanted", status) }.decodeList()
        }

    suspend fun decideChannel(requestId: String, approve: Boolean, reason: String?) {
        rpc("relay_admin_decide_channel") {
            put("request_id", requestId)
            put("approve", approve)
            put("reason", reason)
        }
    }

    suspend fun requestChannelDeletion(id: String, reason: String?) {
        rpc("request_channel_deletion") { put("conversation_id", id); put("reason", reason) }
    }

    suspend fun cancelChannelDeletion(id: String) { rpc("cancel_channel_deletion") { put("conversation_id", id) } }

    /** Empty on a server without channel deletion yet. */
    suspend fun channelDeletions(): List<ChannelDeletionCard> = try {
        rpc("relay_admin_channel_deletions").decodeList()
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException || !missingFunction(e, "relay_admin_channel_deletions")) throw e
        emptyList()
    }

    suspend fun decideChannelDeletion(requestId: String, approve: Boolean, reason: String?) {
        rpc("relay_admin_decide_channel_deletion") {
            put("request_id", requestId)
            put("approve", approve)
            put("reason", reason)
        }
    }

    /** My own chat for notes, links and files; made the first time. */
    suspend fun openSaved(): String = rpc("open_saved_messages").decodeAs()

    suspend fun openDirect(userId: String): String =
        rpc("open_direct_conversation") { put("user_id", userId) }.decodeAs()

    private fun ids(list: List<String>) = kotlinx.serialization.json.JsonArray(list.map { kotlinx.serialization.json.JsonPrimitive(it) })

    suspend fun createGroup(id: String, name: String, members: List<String>): String = rpc("create_group") {
        put("group_id", id)
        put("name", name)
        put("members", ids(members))
    }.decodeAs()

    suspend fun groupMembers(conversation: String): List<GroupMemberCard> =
        rpc("get_group_members") { put("conversation_id", conversation) }.decodeList()

    suspend fun addGroupMembers(conversation: String, members: List<String>) {
        rpc("add_group_members") { put("conversation_id", conversation); put("members", ids(members)) }
    }

    suspend fun removeGroupMember(conversation: String, member: String) {
        rpc("remove_group_member") { put("conversation_id", conversation); put("user_id", member) }
    }

    suspend fun leaveGroup(conversation: String) {
        rpc("leave_group") { put("conversation_id", conversation) }
    }

    suspend fun renameGroup(conversation: String, name: String) {
        rpc("rename_group") { put("conversation_id", conversation); put("name", name) }
    }

    suspend fun setGroupAdmin(conversation: String, member: String, admin: Boolean) {
        rpc("set_group_admin") { put("conversation_id", conversation); put("user_id", member); put("make", admin) }
    }

    suspend fun stories(): List<InboxCard> = rpc("get_stories").decodeList()

    suspend fun myStory(): String = rpc("my_story").decodeAs()
    suspend fun myCloseStory(): String = rpc("my_close_story").decodeAs()

    suspend fun storyReplay(message: String) {
        rpc("relay_story_replay") { put("p_message", message) }
    }

    suspend fun storyReplays(message: String): List<ReplayCard> =
        rpc("relay_story_replays") { put("p_message", message) }.decodeList()

    suspend fun groupReceipts(message: String): List<ReceiptCard> =
        rpc("group_message_info") { put("message_id", message) }.decodeList()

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
                r2.upload(path, file, "image/jpeg") {}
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

    suspend fun liveStart(message: String, endsAt: Instant) {
        rpc("live_start") { put("message", message); put("ends_at", endsAt.toString()) }
    }

    suspend fun liveMove(message: String, sealed: String) {
        rpc("live_move") { put("message", message); put("sealed", sealed) }
    }

    suspend fun liveStop(message: String) {
        rpc("live_stop") { put("message", message) }
    }

    suspend fun livePositions(conversation: String): List<LiveRow> = rpc("live_positions") { put("conversation", conversation) }.decodeList()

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

    /** Signing out: friends see this person offline at once, not when the last heartbeat runs out. */
    suspend fun goOffline() {
        rpc("go_offline")
    }

    /** When the person was last here, and whether the server still counts them online; null when hidden. */
    suspend fun presence(userId: String): Pair<Instant, Boolean>? {
        val o = rpc("get_presence") { put("target", userId) }.decodeAs<kotlinx.serialization.json.JsonObject?>() ?: return null
        val at = (o["at"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return null
        val online = (o["online"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
        return Instant.ofEpochMilli(millis(at)) to online
    }

    private suspend fun rpc(name: String, arguments: JsonObjectBuilder.() -> Unit = {}): PostgrestResult {
        client.awaitSession()
        return client.postgrest.rpc(name, buildJsonObject(arguments))
    }
}

/** "disappear:604800" from the server, said in words. [who] is null in the chat list. */
/**
 * What a notice in a chat says. [who] did it ("you", a name, or null when not known); [me] is this account, so a
 * notice about me says "you".
 */
internal fun noticeText(raw: String?, who: String?, me: String? = null): String {
    if (raw != null && raw.startsWith("group:")) return groupNotice(raw.removePrefix("group:"), who, me)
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

private fun groupNotice(json: String, who: String?, me: String?): String {
    val o = runCatching { Json.parseToJsonElement(json).jsonObject }.getOrNull() ?: return "The group changed"
    fun text(k: String) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
    val name = text("name").orEmpty()
    val subject = if (me != null && text("user") == me) "you" else name.ifBlank { "someone" }
    val text = when (text("k")) {
        "created" -> if (who != null) "$who created the group \u201c$name\u201d" else "Group \u201c$name\u201d created"
        "added" -> if (who != null) "$who added $subject" else "$subject joined"
        "removed" -> if (who != null) "$who removed $subject" else "$subject was removed"
        "left" -> "${who ?: "someone"} left"
        "renamed" -> if (who != null) "$who renamed the group to \u201c$name\u201d" else "Group renamed to \u201c$name\u201d"
        "admin" -> if (who != null) "$who made $subject an admin" else "$subject is now an admin"
        "not_admin" -> if (who != null) "$who removed $subject as admin" else "$subject is no longer an admin"
        else -> "The group changed"
    }
    return text.replaceFirstChar { it.uppercase() }
}

