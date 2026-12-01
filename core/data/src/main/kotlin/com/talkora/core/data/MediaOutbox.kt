package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MessageKind
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.exceptions.RestException
import io.github.jan.supabase.storage.UploadStatus
import io.github.jan.supabase.storage.storage
import io.github.jan.supabase.storage.uploadAsFlow
import io.ktor.http.ContentType
import kotlinx.coroutines.flow.MutableStateFlow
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
            val media = preparer.prepare(PickedFile(source, info.fileName, info.mimeType), row.id, kind)
            val folder = "${row.conversationId}/${row.senderId}/${row.id}"
            val path = "$folder/${if (kind == MessageKind.FILE) "file" else media.file.name}"
            val thumbPath = media.thumbnail?.let { "$folder/thumb.jpg" }
            media.thumbnail?.let { upload(thumbPath!!, it, "image/jpeg") {} }
            upload(path, media.file, media.mimeType) { done -> _progress.update { it + (row.id to done) } }
            val card = remote.sendMedia(
                row,
                MediaInfo(path, thumbPath, media.mimeType, media.file.length(), media.name, media.width, media.height, media.durationMs),
            )
            // What was just sent need not be downloaded again.
            files.keep("$BUCKET/$path", media.file)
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
    }
}
