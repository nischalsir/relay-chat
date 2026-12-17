package com.talkora.core.data

import kotlinx.coroutines.async
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MessageKind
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
    /** Photos and videos picked and sent together share this; the chat draws only those as one album. */
    val album: String? = null,
    /** A video message, shown as a circle. */
    val round: Boolean = false,
)

/**
 * Whether a message that just arrived has its file fetched straight away, so it opens or plays without a wait. Voice
 * messages and photos always (they are small); videos and documents only on Wi-Fi and up to [ARRIVAL_BYTES_WIFI].
 * Never one's own, a sticker, view once (that has its own way), a removed one, or anything older than [ARRIVAL_WINDOW_MS]
 * (a chat's history coming down again after a reinstall is not "arriving"). With data saver on mobile data
 * ([savingData]), photos wait for a tap as well; voice messages still come, since they are small.
 */
internal fun fetchesOnArrival(row: MessageRow, me: String, now: Long, wifi: Boolean, savingData: Boolean = false): Boolean {
    if (row.senderId == me || row.unsent || row.hidden || row.type == "encrypted") return false
    if (now - row.sentAt > ARRIVAL_WINDOW_MS) return false
    val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: return false
    if (info.path.isEmpty() || info.sticker || info.once) return false
    return when (row.type) {
        "voice" -> info.sizeBytes <= ARRIVAL_BYTES
        "image" -> !savingData && info.sizeBytes <= ARRIVAL_BYTES
        "video", "file" -> wifi && info.sizeBytes in 1..ARRIVAL_BYTES_WIFI
        else -> false
    }
}

internal const val ARRIVAL_WINDOW_MS = 3L * 24 * 60 * 60 * 1000
internal const val ARRIVAL_BYTES = 16L * 1024 * 1024
internal const val ARRIVAL_BYTES_WIFI = 40L * 1024 * 1024

internal val mediaJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Compresses, uploads and sends one waiting photo, video or document. */
internal class MediaOutbox(
    private val remote: ChatRemote,
    private val preparer: MediaPreparer,
    private val files: StoredFiles,
    private val e2e: com.talkora.core.data.e2e.E2e? = null,
    private val r2: R2Files,
    /** Save to gallery, when it is on. */
    private val gallery: DeviceGallery? = null,
    /** Locked chats: their photos never go to the gallery. */
    private val lockedChats: () -> Set<String> = { emptySet() },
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
            else preparer.prepare(PickedFile(source, info.fileName, info.mimeType), row.id, kind, info.hd, round = info.round)
            // Nothing of a view-once picture may be seen before it is opened.
            val media = if (info.once) ready.copy(thumbnail = null) else ready
            val folder = "${row.conversationId}/${row.senderId}/${row.id}"
            val crypto = e2e
            if (crypto != null && crypto.willEncrypt(row.conversationId)) {
                return AppResult.Success(sendEncrypted(crypto, row, info, media, folder))
            }
            if (crypto?.isGroup(row.conversationId) == true) throw ServerCodeException("encrypted_only")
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
                    info.sticker, info.once, waveform = info.waveform, album = info.album, round = info.round),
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
     * End-to-end encrypted: the files are encrypted here and uploaded under neutral names; their description and keys
     * go inside the encrypted message. Throws rather than returning null so an expected E2E upload never downgrades to plaintext.
     */
    private suspend fun sendEncrypted(
        e2e: com.talkora.core.data.e2e.E2e,
        row: MessageRow,
        info: MediaInfo,
        media: PreparedMedia,
        folder: String,
    ): MessageRow {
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
            album = info.album, round = info.round,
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
        val card = e2e.send(row, content, where)
            ?: throw if (e2e.isGroup(row.conversationId)) ServerCodeException("encrypted_only") else java.io.IOException("e2e_send_failed")
        e2e.remember(com.talkora.core.data.e2e.E2e.fileKeysOf(kotlinx.serialization.json.Json.parseToJsonElement(described) as kotlinx.serialization.json.JsonObject, null))
        if (!info.once) files.keep("$BUCKET/$path", media.file)
        media.thumbnail?.let { files.keep("$BUCKET/$thumbPath", it) }
        preparer.discard(row.id)
        return card.toRow().copy(type = row.type, text = row.text, media = described, encrypted = true)
    }

    suspend fun fetchAhead(row: MessageRow) {
        val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: return
        if (info.path.isNotEmpty() && info.sizeBytes <= AHEAD_BYTES) files.get("$BUCKET/${info.path}", confirmReceipt = !info.once)
    }

    /** A voice message or photo that just arrived, fetched before anyone taps it; see [fetchesOnArrival]. */
    suspend fun fetchOnArrival(row: MessageRow) {
        val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: return
        if (info.path.isNotEmpty() && files.kept("$BUCKET/${info.path}") == null && !files.gone("$BUCKET/${info.path}")) {
            files.get("$BUCKET/${info.path}")
        }
        val saver = gallery ?: return
        if (!saver.on.value || row.type !in setOf("image", "video") || info.sticker || info.once) return
        if (row.conversationId in lockedChats()) return
        val file = files.kept("$BUCKET/${info.path}") ?: return
        runCatching { saver.keep(file, info.mimeType, info.fileName, row.id) }
    }

    suspend fun takeOnce(path: String, extension: String): File = files.takeOnce(path, extension)

    suspend fun finishOnce(path: String) = files.finishOnce(path)

    /** Whether the file is already on this device, or on its way. */
    fun transfer(path: String): TransferState = when {
        files.kept(path) != null -> TransferState.Ready
        files.gone(path) -> TransferState.Expired
        else -> files.transfers.value[path] ?: TransferState.NotDownloaded
    }

    /** Changes whenever [transfer] or [progress] may answer differently. */
    val changes: Flow<Any> = combine(progress, files.version, files.transfers) { a, b, c -> Triple(a, b, c) }

    /** Queues a copy of [from] for another chat. It is not compressed again. */
    suspend fun copyFor(from: MessageRow, id: String): Pair<String, File> {
        val info = mediaJson.decodeFromString(MediaInfo.serializer(), from.media!!)
        // A file the server no longer has, and this phone never got, cannot be passed on.
        val (file, thumb) = try {
            files.get("$BUCKET/${info.path}") to info.thumbPath?.let { files.get("$BUCKET/$it") }
        } catch (_: MediaGone) {
            throw MediaFailure(com.talkora.core.contracts.AppError.NotFound)
        }
        return from.media to preparer.reuse(id, file, thumb)
    }

    /** Removes this device's copies of an unsent or hidden message's files. */
    fun forget(row: MessageRow) {
        val info = row.media?.let { runCatching { mediaJson.decodeFromString(MediaInfo.serializer(), it) }.getOrNull() } ?: return
        listOfNotNull(info.path, info.thumbPath).filter { it.isNotEmpty() }.forEach { files.remove("$BUCKET/$it") }
    }

    private suspend fun upload(path: String, file: File, mime: String, progress: (Float) -> Unit) =
        r2.upload(path, file, mime, progress)

    companion object {
        const val BUCKET = "chat-media"
        private const val AHEAD_BYTES = 12L * 1024 * 1024
    }
}
