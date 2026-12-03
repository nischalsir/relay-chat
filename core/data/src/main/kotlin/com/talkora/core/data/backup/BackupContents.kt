package com.talkora.core.data.backup

import com.talkora.core.data.MessageRow
import com.talkora.core.data.RestoredRow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** One message as this phone reads it. The server has the rest (who, when, ticks, reactions, unsend). */
@Serializable
internal data class BackedMessage(
    val id: String,
    val conversationId: String,
    val type: String,
    val text: String? = null,
    val preview: String? = null,
    val media: String? = null,
)

@Serializable
internal data class BackupContents(
    val version: Int = 1,
    val user: String,
    val madeAt: Long,
    val messages: List<BackedMessage>,
    /** Names this person gave chats, by chat. */
    val nicknames: Map<String, String> = emptyMap(),
)

private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

internal object Backups {
    /**
     * Encrypted messages this phone can read, and nothing meant to vanish: not unsent or hidden ones, not disappearing
     * ones, and not view-once photos. Messages that came unencrypted are on the server already.
     */
    fun backs(row: MessageRow): Boolean =
        row.encrypted && row.state == MessageRow.STORED && !row.unsent && !row.hidden && row.type != "encrypted" &&
            row.expiresAt == null && row.media?.contains("\"once\":true") != true

    fun messageOf(row: MessageRow) = BackedMessage(row.id, row.conversationId, row.type, row.text, row.preview, row.media)
    fun messageOf(row: RestoredRow) = BackedMessage(row.id, row.conversationId, row.type, row.text, row.preview, row.media)
    fun rowOf(message: BackedMessage) =
        RestoredRow(message.id, message.conversationId, message.type, message.text, message.preview, message.media)

    /** This phone's messages, and those restored here that it has not shown yet (they stay in the next backup). */
    fun contents(user: String, now: Long, rows: List<MessageRow>, restored: List<RestoredRow>, nicknames: Map<String, String>): BackupContents {
        val here = rows.filter(::backs).associate { it.id to messageOf(it) }
        val kept = restored.filter { it.id !in here && it.type != "encrypted" }.map(::messageOf)
        return BackupContents(user = user, madeAt = now, messages = here.values + kept, nicknames = nicknames)
    }

    fun encode(contents: BackupContents): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { it.write(json.encodeToString(BackupContents.serializer(), contents).toByteArray()) }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): BackupContents {
        val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes().toString(Charsets.UTF_8) }
        return json.decodeFromString(BackupContents.serializer(), text)
    }
}
