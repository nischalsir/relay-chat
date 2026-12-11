package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.StickerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal class DeviceStickers(
    private val context: Context,
    private val files: StoredFiles,
    private val photos: MediaPreparer,
    private val folder: File = File(context.filesDir, "stickers"),
    private val emojiFolder: File = File(context.cacheDir, "emoji"),
) : StickerRepository {
    private val all = MutableStateFlow(list())

    override fun observe(): Flow<List<Uri>> = all

    override suspend fun fromPhoto(source: Uri): AppResult<Uri> = withContext(Dispatchers.IO) {
        val temporary = File(context.cacheDir, "sticker-" + UUID.randomUUID())
        try {
            val photo = photos.background(source, temporary)?.let { BitmapFactory.decodeFile(it.path) }
                ?: return@withContext fail(AppError.UnsupportedType(""))
            val sticker = try {
                // The person or thing cut out of its background, with a white edge; if there's nothing to cut out,
                // or the cutting model isn't on the phone yet, the whole photo with rounded corners.
                StickerCutter.cutOut(photo)?.let { subject -> try { outline(subject) } finally { subject.recycle() } } ?: cut(photo)
            } finally {
                photo.recycle()
            }
            val file = File(folder.apply { mkdirs() }, "${System.currentTimeMillis()}-${UUID.randomUUID()}.webp")
            try {
                write(sticker, file)
            } finally {
                sticker.recycle()
            }
            all.value = list()
            AppResult.Success(Uri.fromFile(file))
        } finally {
            temporary.deleteRecursively()
        }
    }

    override suspend fun fromMessage(ref: MediaRef): AppResult<Uri> = attempt {
        val source = files.get(ref.path)
        withContext(Dispatchers.IO) {
            // Only what really is a small picture.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(source.path, bounds)
            if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) throw MediaFailure(AppError.UnsupportedType(""))
            val file = File(folder.apply { mkdirs() }, "${System.currentTimeMillis()}-${UUID.randomUUID()}.webp")
            source.copyTo(file)
            all.value = list()
            Uri.fromFile(file)
        }
    }

    override suspend fun fromEmoji(emoji: String): AppResult<Uri> = withContext(Dispatchers.IO) {
        val name = emoji.codePoints().toArray().joinToString("-") { it.toString(16) }
        val file = File(emojiFolder.apply { mkdirs() }, "$name.webp")
        if (!file.exists()) {
            val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
            try {
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    textSize = SIZE * 0.8f
                    textAlign = Paint.Align.CENTER
                }
                val baseline = SIZE / 2f - (paint.ascent() + paint.descent()) / 2
                Canvas(bitmap).drawText(emoji, SIZE / 2f, baseline, paint)
                write(bitmap, file)
            } finally {
                bitmap.recycle()
            }
        }
        AppResult.Success(Uri.fromFile(file))
    }

    override suspend fun remove(sticker: Uri) = withContext(Dispatchers.IO) {
        val file = File(sticker.path.orEmpty())
        // Nothing outside the sticker folder.
        if (file.parentFile == folder) file.delete()
        all.value = list()
    }

    /** Part of signing out. */
    fun clear() {
        folder.deleteRecursively()
        emojiFolder.deleteRecursively()
        all.value = emptyList()
    }

    private fun list(): List<Uri> = folder.listFiles().orEmpty().sortedByDescending { it.name }.map { Uri.fromFile(it) }

    /** Fits the photo in, with round corners and a white edge like a real sticker. */
    private fun cut(photo: Bitmap): Bitmap {
        val scale = (SIZE - 2 * EDGE) / maxOf(photo.width, photo.height)
        val w = photo.width * scale
        val h = photo.height * scale
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val box = RectF((SIZE - w) / 2, (SIZE - h) / 2, (SIZE + w) / 2, (SIZE + h) / 2)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val layer = canvas.saveLayer(null, null)
        canvas.drawRoundRect(box, ROUND, ROUND, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(photo, null, box, paint)
        canvas.restoreToCount(layer)
        canvas.drawRoundRect(
            box, ROUND, ROUND,
            Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = EDGE; color = android.graphics.Color.WHITE },
        )
        return out
    }

    /** The cut-out subject, fitted into the sticker with a white edge that follows its shape. */
    private fun outline(subject: Bitmap): Bitmap {
        val scale = (SIZE - 2 * OUTLINE) / maxOf(subject.width, subject.height)
        val w = subject.width * scale
        val h = subject.height * scale
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val box = RectF((SIZE - w) / 2, (SIZE - h) / 2, (SIZE + w) / 2, (SIZE + h) / 2)
        val shape = subject.extractAlpha()
        val white = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = android.graphics.Color.WHITE }
        // The shape drawn in white all around, a little out from its edge.
        for (step in 0 until 24) {
            val angle = Math.PI * 2 * step / 24
            val dx = (Math.cos(angle) * OUTLINE * 0.7).toFloat()
            val dy = (Math.sin(angle) * OUTLINE * 0.7).toFloat()
            canvas.drawBitmap(shape, null, RectF(box.left + dx, box.top + dy, box.right + dx, box.bottom + dy), white)
        }
        shape.recycle()
        canvas.drawBitmap(subject, null, box, Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun write(bitmap: Bitmap, file: File) = file.outputStream().use {
        @Suppress("DEPRECATION") // WEBP_LOSSY needs API 30.
        bitmap.compress(Bitmap.CompressFormat.WEBP, 88, it)
    }

    private companion object {
        const val SIZE = 512
        const val EDGE = 12f
        const val ROUND = 70f
        const val OUTLINE = 14f
    }
}
