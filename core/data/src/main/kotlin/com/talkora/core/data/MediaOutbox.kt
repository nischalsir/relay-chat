package com.talkora.core.data

import kotlinx.coroutines.async
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MessageKind
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.storage.UploadStatus
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.ktor.http.ContentType
import com.talkora.core.contracts.TransferState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
internal data class MediaInfo(
    val path: String = "",
    @SerialName("thumb_path") val thumbPath: String? = null,
    @SerialName("mime_type") val mimeType: String = "",
    @SerialName("size_bytes") val sizeBytes: Long = 0,
    @SerialName("file_name") val fileName: String = "",
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("duration_ms") val durationMs: Long? = null,
    val hd: Boolean = false,
    val sticker: Boolean = false,
    val once: Boolean = false,
    val opened: Boolean = false,
    val waveform: List<Int>? = null,
    /** Encrypted files only: their keys and checksums. Never sent to the server readable. */
    val key: String? = null,
    val digest: String? = null,
    @SerialName("thumb_key") val thumbKey: String? = null,
    @SerialName("thumb_digest") val thumbDigest: String? = null,
)

internal val mediaJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Compresses, uploads and sends one waiting photo, video or document. */
internal class MediaOutbox(
    private val client: SupabaseClient,
    private val remote: ChatRemote,
    private val preparer: MediaPreparer,
    private val files: StoredFiles,
    private val e2e: com.talkora.core.data.e2e.E2e? = null,
) {
    private val _progress = MutableStateFlow(emptyMap<String, Float>())

    /** Message ID to how much is uploaded, 0 to 1. */
    val progress: StateFlow<Map<String, Float>> = _progress

    suspend fun send(row: MessageRow): AppResult<MessageRow> {
        val source = row.localPath?.let(::File)?.takeIf { it.exists() } ?: return fail(AppError.NotFound)
        val info = row.media?.let { mediaJson.decodeFromString(MediaInfo.serializer(), it) } ?: return fail(AppError.NotFound)
        val kind = MessageKind.valueOf(row.type.uppercase())
        return try {
            _progress.update { it + (row.id to 0f) }
            val ready = if (info.path.isNotEmpty() || info.sticker) preparer.reused(row, info)
            else preparer.prepare(PickedFile(source, info.fileName, info.mimeType), row.id, kind, info.hd)
            // Nothing of a view-once picture may be seen before it is opened.
            val media = if (info.once) ready.copy(thumbnail = null) else ready
            val folder = "${row.conversationId}/${row.senderId}/${row.id}"
            sendEncrypted(row, info, media, folder)?.let { return AppResult.Success(it) }
            val path = "$folder/" + when (kind) {
                MessageKind.IMAGE -> "photo"; MessageKind.VIDEO -> "video"; MessageKind.VOICE -> "voice"; else -> "file"
            }
            val thumbPath = media.thumbnail?.let { "$folder/thumb.jpg" }
            coroutineScope {
                media.thumbnail?.let { launch { upload(thumbPath!!, it, "image/jpeg") {} } }
                upload(path, media.file, media.mimeType) { done -> _progress.update { it + (row.id to done) } }
            }
            val card = remote.sendMedia(
                row,
                MediaInfo(path, thumbPath, media.mimeType, media.file.length(), media.name, media.width, media.height, media.durationMs ?: info.durationMs, info.hd,
                    info.sticker, info.once, waveform = info.waveform),
            )
            // What was just sent need not be downloaded again.
            if (!info.once) files.keep("$BUCKET/$path", media.file)
            media.thumbnail?.let { files.keep("$BUCKET/$thumbPath", it) }
            preparer.discard(row.id)
            AppResult.Success(card.toRow())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: MediaFailure) {
            fail(e.error)
        } catch (e: OutOfMemoryError) {
            fail(AppError.TooLarge(MediaPreparer.MAX_FILE))
        } catch (e: Exception) {
            fail(e.toAppError())
        } finally {
            _progress.update { it - row.id }
        }
    }

    /**
     * End-to-end encrypted, when the chat is: the files are encrypted here and uploaded under neutral names; their
     * description and keys go inside the encrypted message. Null means it goes the old way.
     */
    private suspend fun sendEncrypted(row: MessageRow, info: MediaInfo, media: PreparedMedia, folder: String): MessageRow? {
        val e2e = e2e ?: return null
        if (!e2e.willEncrypt(row.conversationId)) return null
        val path = "$folder/f1"
        val thumbPath = media.thumbnail?.let { "$folder/f2" }
        val (key, thumbKey) = coroutineScope {
            val thumb = media.thumbnail?.let { t -> async<com.talkora.core.data.e2e.FileKey> { e2e.upload(thumbPath!!, t) } }
            e2e.upload(path, media.file) { done -> _progress.update { it + (row.id to done) } } to thumb?.await()
        }
        val sent = MediaInfo(
            path, thumbPath, media.mimeType, media.file.length(), media.name, media.width, media.height, media.durationMs ?: info.durationMs,
            info.hd, info.sticker, info.once, waveform = info.waveform,
            key = key.text, digest = key.digestText, thumbKey = thumbKey?.text, thumbDigest = thumbKey?.digestText,
        )
        val described = mediaJson.encodeToString(MediaInfo.serializer(), sent)
        val content = kotlinx.serialization.json.buildJsonObject {
            put("v", kotlinx.serialization.json.JsonPrimitive(1))
            put("t", kotlinx.serialization.json.JsonPrimitive(row.type))
            row.text?.takeIf { it.isNotBlank() }?.let { put("text", kotlinx.serialization.json.JsonPrimitive(it)) }
            put("media", kotlinx.serialization.json.Json.parseToJsonElement(described))
        }
        val where = kotlinx.serialization.json.buildJsonObject {
            put("path", kotlinx.serialization.json.JsonPrimitive(path))
            thumbPath?.let { put("thumb_path", kotlinx.serialization.json.JsonPrimitive(it)) }
            if (info.once) put("once", kotlinx.serialization.json.JsonPrimitive(true))
        }
        val card = e2e.send(row, content, where) ?: return null
        e2e.remember(com.talkora.core.data.e2e.E2e.fileKeysOf(kotlinx.serialization.json.Json.parseToJsonElement(described) as kotlinx.serialization.json.JsonObject, null))
        if (!info.once) files.keep("$BUCKET/$path", media.file)
        media.thumbnail?.let { files.keep("$BUCKET/$thumbPath", it) }
        preparer.discard(row.id)
        return card.toRow().copy(type = row.type, text = row.text, media = described, encrypted = true)
    }

    suspend fun fetchAhead(row: MessageRow) {
        val info = row.media?.let { mediaJson.decodeFromString(MediaInfo.serializer(), it) } ?: return
        if (info.path.isNotEmpty() && info.sizeBytes <= AHEAD_BYTES) files.get("$BUCKET/${info.path}")
    }

    suspend fun takeOnce(path: String, extension: String): File = files.takeOnce(path, extension)

    /** Whether the file is already on this device, or on its way. */
    fun transfer(path: String): TransferState = when {
        files.kept(path) != null -> TransferState.Ready
        else -> files.transfers.value[path] ?: TransferState.NotDownloaded
    }

    /** Changes whenever [transfer] or [progress] may answer differently. */
    val changes: Flow<Any> = combine(progress, files.version, files.transfers) { a, b, c -> Triple(a, b, c) }

    /** Queues a copy of [from] for another chat. It is not compressed again. */
    suspend fun copyFor(from: MessageRow, id: String): Pair<String, File> {
        val info = mediaJson.decodeFromString(MediaInfo.serializer(), from.media!!)
        val file = files.get("$BUCKET/${info.path}")
        val thumb = info.thumbPath?.let { files.get("$BUCKET/$it") }
        return from.media to preparer.reuse(id, file, thumb)
    }

    /** Removes this device's copies of an unsent or hidden message's files. */
    fun forget(row: MessageRow) {
        val info = row.media?.let { mediaJson.decodeFromString(MediaInfo.serializer(), it) } ?: return
        listOfNotNull(info.path, info.thumbPath).filter { it.isNotEmpty() }.forEach { files.remove("$BUCKET/$it") }
    }

    private suspend fun upload(path: String, file: File, mime: String, progress: (Float) -> Unit) {
        try {
            client.storage.from(BUCKET).uploadAsFlow(path, file) { contentType = ContentType.parse(mime) }.collect { status ->
                if (status is UploadStatus.Progress && status.contentLength > 0) {
                    progress((status.totalBytesSend.toFloat() / status.contentLength).coerceIn(0f, 1f))
                }
            }
        } catch (e: RestException) {
            // An earlier attempt already got it there.
            if (e.statusCode != 409 && !e.message.orEmpty().contains("already exists", ignoreCase = true)) throw e
        }
    }

    companion object {
        const val BUCKET = "chat-media"
        private const val AHEAD_BYTES = 12L * 1024 * 1024
    }
}
