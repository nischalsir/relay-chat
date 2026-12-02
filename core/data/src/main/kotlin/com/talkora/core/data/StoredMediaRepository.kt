package com.talkora.core.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaLimits
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.TransferState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID

internal class StoredMediaRepository(
    private val context: Context,
    private val files: StoredFiles,
    private val dao: ChatDao,
) : MediaRepository {
    private val authority = context.packageName + ".files"

    override fun createCaptureUri(kind: MessageKind): Uri {
        val folder = File(context.cacheDir, "capture").apply { mkdirs() }
        val extension = if (kind == MessageKind.VIDEO) "mp4" else "jpg"
        return FileProvider.getUriForFile(context, authority, File(folder, "${UUID.randomUUID()}.$extension"))
    }

    override fun observeTransfer(ref: MediaRef): Flow<TransferState> = files.transfers.map {
        it[ref.path] ?: when {
            files.kept(ref.path) != null -> TransferState.Ready
            files.gone(ref.path) -> TransferState.Expired
            else -> TransferState.NotDownloaded
        }
    }.distinctUntilChanged()

    /** A link other apps can open, under the file's own name so they recognise its type. */
    override suspend fun download(ref: MediaRef): AppResult<Uri> = attempt {
        val file = files.get(ref.path)
        withContext(Dispatchers.IO) {
            val folder = files.sharedFolder(ref.path).apply { mkdirs() }
            val named = File(folder, safeName(nameOf(ref)))
            if (!named.exists()) file.copyTo(named)
            FileProvider.getUriForFile(context, authority, named)
        }
    }

    override suspend fun saveToDevice(ref: MediaRef, fileName: String): AppResult<Unit> = attempt<Unit> {
        val file = files.get(ref.path)
        val name = safeName(fileName)
        withContext(Dispatchers.IO) {
            if (Build.VERSION.SDK_INT >= 29) {
                val mime = MimeTypeMap.getSingleton()
                    .getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
                val (collection, folder) = when {
                    mime.startsWith("image/") ->
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
                    mime.startsWith("video/") ->
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
                    else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Relay")
                }
                val target = context.contentResolver.insert(collection, values) ?: throw IOException("no target")
                (context.contentResolver.openOutputStream(target) ?: throw IOException("no stream")).use { out ->
                    file.inputStream().use { it.copyTo(out) }
                }
            } else {
                // The app's own folder needs no permission on older versions.
                val folder = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: throw IOException("no storage")
                file.copyTo(File(folder, name), overwrite = true)
            }
        }
    }

    override fun limits() = MediaLimits(
        imageBytes = MediaPreparer.MAX_FILE,
        videoBytes = MediaPreparer.MAX_SOURCE_VIDEO,
        fileBytes = MediaPreparer.MAX_FILE,
        voiceBytes = 0,
    )

    private suspend fun nameOf(ref: MediaRef): String =
        dao.mediaNamed("%" + ref.path.substringAfter('/') + "%")
            ?.let { mediaJson.decodeFromString(MediaInfo.serializer(), it).fileName }
            ?: ref.path.substringAfterLast('/')

    /** A name from another person must not be able to choose a folder. */
    private fun safeName(name: String): String =
        name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_")
            .trim('.', ' ').ifEmpty { "file" }.takeLast(120)
}
