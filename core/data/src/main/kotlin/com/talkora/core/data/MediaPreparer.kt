package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MessageKind
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume

/** A picked file copied into the app, before compression. */
internal data class PickedFile(val file: File, val name: String, val mimeType: String)

/** Ready to upload. */
internal data class PreparedMedia(
    val file: File,
    val mimeType: String,
    val name: String,
    val thumbnail: File?,
    val width: Int?,
    val height: Int?,
    val durationMs: Long?,
)

internal class MediaFailure(val error: AppError) : Exception()

/** Photos and videos are made smaller. Documents are never changed. */
internal class MediaPreparer(
    private val context: Context,
    private val outbox: File = File(context.filesDir, "outbox"),
) {

    /** Access to a picked file can end at any time, so it is copied first. */
    suspend fun copy(source: Uri, id: String, kind: MessageKind): AppResult<PickedFile> = withContext(Dispatchers.IO) {
        try {
            val resolver = context.contentResolver
            var name = source.lastPathSegment?.substringAfterLast('/').orEmpty()
            var size = -1L
            resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst()) {
                    it.getString(0)?.let { found -> name = found }
                    if (!it.isNull(1)) size = it.getLong(1)
                }
            }
            val mime = if (kind == MessageKind.VOICE) voiceMime(name) else resolver.getType(source)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
                ?: "application/octet-stream"
            val wrong = when (kind) {
                MessageKind.IMAGE -> !mime.startsWith("image/")
                MessageKind.VIDEO -> !mime.startsWith("video/")
                else -> false
            }
            if (wrong) return@withContext fail(AppError.UnsupportedType(mime))
            val limit = if (kind == MessageKind.VIDEO) MAX_SOURCE_VIDEO else MAX_FILE
            if (size > limit) return@withContext fail(AppError.TooLarge(limit))
            val folder = File(outbox, id).apply { mkdirs() }
            val file = File(folder, "source")
            val copied = (resolver.openInputStream(source) ?: throw IOException("no stream")).use { input ->
                file.outputStream().use { output -> input.copyLimited(output, limit) }
            }
            if (!copied) {
                discard(id)
                return@withContext fail(AppError.TooLarge(limit))
            }
            AppResult.Success(PickedFile(file, name.ifBlank { "file" }.take(200), mime))
        } catch (_: IOException) {
            discard(id)
            fail(AppError.NotFound)
        } catch (_: SecurityException) {
            discard(id)
            fail(AppError.PermissionDenied)
        }
    }

    /** [round]: a video message, cut to a small square. */
    suspend fun prepare(picked: PickedFile, id: String, kind: MessageKind, hd: Boolean = false, round: Boolean = false): PreparedMedia = withContext(Dispatchers.IO) {
        val folder = File(outbox, id)
        when (kind) {
            MessageKind.IMAGE -> image(picked, folder, if (hd) HD_PHOTO_SIDE else PHOTO_SIDE, if (hd) HD_PHOTO_QUALITY else PHOTO_QUALITY)
            MessageKind.VIDEO -> video(picked, folder, hd && !round, round)
            else -> PreparedMedia(picked.file, picked.mimeType, picked.name, null, null, null, null)
        }
    }

    /** A file that is already small enough, from a message being forwarded. */
    suspend fun reuse(id: String, source: File, thumbnail: File?): File = withContext(Dispatchers.IO) {
        val folder = File(outbox, id).apply { mkdirs() }
        thumbnail?.copyTo(File(folder, "thumb.jpg"), overwrite = true)
        source.copyTo(File(folder, "source"), overwrite = true)
    }

    /** What [reuse] kept. */
    fun reused(row: MessageRow, info: MediaInfo): PreparedMedia = PreparedMedia(
        File(outbox, row.id + "/source"), if (info.sticker) "image/webp" else info.mimeType, info.fileName,
        File(outbox, row.id + "/thumb.jpg").takeIf { it.exists() }, info.width, info.height, info.durationMs,
    )

    /** A picked photo as a chat background, or null if it is not a picture. */
    suspend fun background(source: Uri, folder: File): File? = withContext(Dispatchers.IO) {
        val id = "background"
        try {
            val picked = (copy(source, id, MessageKind.IMAGE) as? AppResult.Success)?.value ?: return@withContext null
            val small = image(picked.copy(mimeType = "image/jpeg"), picked.file.parentFile!!).file
            folder.mkdirs()
            small.copyTo(File(folder, java.util.UUID.randomUUID().toString() + ".jpg"))
        } catch (_: MediaFailure) {
            null
        } catch (_: IOException) {
            null
        } catch (_: OutOfMemoryError) {
            null
        } finally {
            discard(id)
        }
    }

    fun discard(id: String) {
        File(outbox, id).deleteRecursively()
    }

    fun discardAll() {
        outbox.deleteRecursively()
    }

    // Photos ---------------------------------------------------------------------------------------

    private fun image(picked: PickedFile, folder: File, side: Int = PHOTO_SIDE, quality: Int = PHOTO_QUALITY): PreparedMedia {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(picked.file.path, bounds)
        if (bounds.outWidth <= 0) throw MediaFailure(AppError.UnsupportedType(picked.mimeType))
        val options = BitmapFactory.Options().apply {
            inSampleSize = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= side) inSampleSize *= 2
        }
        val decoded = BitmapFactory.decodeFile(picked.file.path, options)
            ?: throw MediaFailure(AppError.UnsupportedType(picked.mimeType))
        val upright = decoded.upright(picked.file)
        if (upright !== decoded) decoded.recycle()
        val photo = upright.fitInside(side)
        if (photo !== upright) upright.recycle()
        return try {
            val thumbBmp = photo.fitInside(THUMB_SIDE)
            val thumb = try {
                File(folder, "thumb.jpg").also { thumbBmp.writeJpeg(it, THUMB_QUALITY) }
            } finally {
                if (thumbBmp !== photo) thumbBmp.recycle()
            }

            // An animation would stop moving, so a small one is sent as it is.
            if (picked.mimeType == "image/gif" && picked.file.length() <= MAX_GIF) {
                PreparedMedia(picked.file, "image/gif", picked.name, thumb, bounds.outWidth, bounds.outHeight, null)
            } else {
                // Writing it again also removes metadata such as where it was taken.
                val out = File(folder, "photo.jpg").also { photo.writeJpeg(it, quality) }
                PreparedMedia(out, "image/jpeg", picked.name.withExtension("jpg"), thumb, photo.width, photo.height, null)
            }
        } finally {
            photo.recycle()
        }
    }

    private fun Bitmap.upright(file: File): Bitmap {
        val orientation = try {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            else -> return this
        }
        return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
    }

    private fun Bitmap.fitInside(side: Int): Bitmap {
        val scale = side.toFloat() / maxOf(width, height)
        if (scale >= 1f) return this
        return Bitmap.createScaledBitmap(
            this, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), true,
        )
    }

    private fun Bitmap.writeJpeg(file: File, quality: Int) {
        // JPEG has no transparency: without this it would turn black.
        val flat = if (!hasAlpha()) this else Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                drawColor(Color.WHITE)
                drawBitmap(this@writeJpeg, 0f, 0f, null)
            }
        }
        try {
            file.outputStream().use { flat.compress(Bitmap.CompressFormat.JPEG, quality, it) }
        } finally {
            if (flat !== this) flat.recycle()
        }
    }

    // Videos ---------------------------------------------------------------------------------------

    private suspend fun video(picked: PickedFile, folder: File, hd: Boolean, round: Boolean = false): PreparedMedia {
        // Avoid double-transcoding already compact MP4 exports (e.g. StoryEditor outputs).
        val maxShortSide = if (hd) HD_VIDEO_SHORT_SIDE else VIDEO_SHORT_SIDE
        // A video message is always cut to its square, so it is never sent as it is.
        val skipCompress = !round && picked.mimeType == "video/mp4" && picked.file.length() in 1..(25L * MB) && runCatching {
            val probe = MediaMetadataRetriever()
            try {
                probe.setDataSource(picked.file.path)
                val w = probe.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                val h = probe.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                minOf(w, h) in 1..maxShortSide
            } finally {
                probe.release()
            }
        }.getOrDefault(false)
        val out = File(folder, "video.mp4")
        val converted = if (skipCompress) false else compress(picked.file, out, hd, round)
        val original = picked.file.length()
        val file = when {
            skipCompress -> picked.file
            round && converted -> out
            // Already small: compressing made it bigger.
            converted && out.length() in 1 until original -> out
            picked.mimeType == "video/mp4" -> picked.file
            converted -> out
            else -> throw MediaFailure(AppError.UnsupportedType(picked.mimeType))
        }
        if (file !== out) out.delete()
        if (file.length() > MAX_FILE) throw MediaFailure(AppError.TooLarge(MAX_FILE))

        var width: Int? = null
        var height: Int? = null
        var duration: Long? = null
        var thumb: File? = null
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(file.path)
            fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull()
            val turned = (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0) % 180 != 0L
            val w = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt()
            val h = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt()
            width = if (turned) h else w
            height = if (turned) w else h
            duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            thumb = reader.getFrameAtTime(0)?.let { frame ->
                try {
                    val scaled = frame.fitInside(THUMB_SIDE)
                    try {
                        File(folder, "thumb.jpg").also { scaled.writeJpeg(it, THUMB_QUALITY) }
                    } finally {
                        if (scaled !== frame) scaled.recycle()
                    }
                } finally {
                    frame.recycle()
                }
            }
        } catch (_: RuntimeException) {
            // A thumbnail is nice to have.
        } finally {
            reader.release()
        }
        return PreparedMedia(file, "video/mp4", picked.name.withExtension("mp4"), thumb, width, height, duration)
    }

    /** Media3 must be driven from a thread with a looper. */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun compress(source: File, target: File, hd: Boolean, round: Boolean = false): Boolean = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { waiting: CancellableContinuation<Boolean> ->
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context)
                        .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(if (round) ROUND_VIDEO_BITRATE else if (hd) HD_VIDEO_BITRATE else VIDEO_BITRATE).build())
                        .build(),
                )
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, result: ExportResult) {
                        if (waiting.isActive) waiting.resume(true)
                    }

                    override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                        target.delete()
                        if (waiting.isActive) waiting.resume(false)
                    }
                })
                .build()
            val size = if (round) Presentation.createForWidthAndHeight(ROUND_SIDE, ROUND_SIDE, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
            else Presentation.createForShortSide(if (hd) HD_VIDEO_SHORT_SIDE else VIDEO_SHORT_SIDE)
            val effects = Effects(emptyList(), listOf(size))
            transformer.start(
                EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(source))).setEffects(effects).build(),
                target.path,
            )
            waiting.invokeOnCancellation {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    transformer.cancel()
                    target.delete()
                }
            }
        }
    }

    private fun String.withExtension(extension: String) = substringBeforeLast('.', this).take(190) + "." + extension

    private fun java.io.InputStream.copyLimited(output: java.io.OutputStream, limit: Long): Boolean {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) return true
            total += count
            if (total > limit) return false
            output.write(buffer, 0, count)
        }
    }

    companion object {
        private const val MB = 1024L * 1024
        const val MAX_FILE = 50 * MB
        const val MAX_SOURCE_VIDEO = 500 * MB
        private const val MAX_GIF = 8 * MB
        private const val PHOTO_SIDE = 2560
        private const val HD_PHOTO_SIDE = 4096
        private const val PHOTO_QUALITY = 92
        private const val HD_PHOTO_QUALITY = 96
        private const val THUMB_SIDE = 480
        private const val THUMB_QUALITY = 82
        private const val VIDEO_SHORT_SIDE = 1080
        /** A video message: a 480 square is sharp in its circle and small to send. */
        private const val ROUND_SIDE = 480
        private const val ROUND_VIDEO_BITRATE = 1_200_000
        private const val VIDEO_BITRATE = 5_000_000
        private const val HD_VIDEO_SHORT_SIDE = 1080
        private const val HD_VIDEO_BITRATE = 10_000_000
    }
}

/** Voice messages are Ogg/Opus from phones that record it, AAC in MP4 from the rest. */
internal fun voiceMime(name: String): String = if (name.lowercase().endsWith(".ogg")) "audio/ogg" else "audio/mp4"
