package com.talkora.core.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/** Centre-cropped square of at most 512 px. Re-encoding also drops metadata such as location. */
internal class BitmapPhotoEncoder(private val context: Context) : PhotoEncoder {
    override suspend fun encode(source: Uri): AppResult<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(source).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0) return@withContext unsupported(source)
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (minOf(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= SIZE) inSampleSize *= 2
            }
            val bitmap = open(source).use { BitmapFactory.decodeStream(it, null, options) }
                ?: return@withContext unsupported(source)
            val rotation = open(source).use { degrees(ExifInterface(it)) }
            val side = minOf(bitmap.width, bitmap.height)
            val scale = minOf(1f, SIZE.toFloat() / side)
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation)
            }
            val square = Bitmap.createBitmap(
                bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side, matrix, true,
            )
            if (square !== bitmap) bitmap.recycle()
            val out = ByteArrayOutputStream()
            @Suppress("DEPRECATION") // WEBP_LOSSY needs API 30.
            square.compress(Bitmap.CompressFormat.WEBP, 92, out)
            square.recycle()
            AppResult.Success(out.toByteArray())
        } catch (_: IOException) {
            fail(AppError.NotFound)
        } catch (_: SecurityException) {
            fail(AppError.PermissionDenied)
        }
    }

    private fun open(source: Uri): InputStream =
        context.contentResolver.openInputStream(source) ?: throw IOException("no stream")

    private fun unsupported(source: Uri) =
        fail(AppError.UnsupportedType(context.contentResolver.getType(source).orEmpty()))

    private fun degrees(exif: ExifInterface): Float =
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

    private companion object {
        const val SIZE = 768
    }
}

/** A photo up to [maxDim] px on its long side (covers 1920, ID cards 1600), EXIF-rotated and compressed to WebP. */
internal class CoverPhotoEncoder(private val context: Context, private val maxDim: Int = MAX_DIM) : PhotoEncoder {
    override suspend fun encode(source: Uri): AppResult<ByteArray> = withContext(Dispatchers.IO) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open(source).use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0) return@withContext unsupported(source)
            val options = BitmapFactory.Options().apply {
                inSampleSize = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= maxDim) inSampleSize *= 2
            }
            val bitmap = open(source).use { BitmapFactory.decodeStream(it, null, options) }
                ?: return@withContext unsupported(source)
            val rotation = open(source).use { degrees(ExifInterface(it)) }
            val scale = minOf(1f, maxDim.toFloat() / maxOf(bitmap.width, bitmap.height))
            val matrix = Matrix().apply {
                postScale(scale, scale)
                postRotate(rotation)
            }
            val finalBitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (finalBitmap !== bitmap) bitmap.recycle()
            val out = ByteArrayOutputStream()
            @Suppress("DEPRECATION") // WEBP_LOSSY needs API 30.
            finalBitmap.compress(Bitmap.CompressFormat.WEBP, 92, out)
            finalBitmap.recycle()
            AppResult.Success(out.toByteArray())
        } catch (_: IOException) {
            fail(AppError.NotFound)
        } catch (_: SecurityException) {
            fail(AppError.PermissionDenied)
        }
    }

    private fun open(source: Uri): InputStream =
        context.contentResolver.openInputStream(source) ?: throw IOException("no stream")

    private fun unsupported(source: Uri) =
        fail(AppError.UnsupportedType(context.contentResolver.getType(source).orEmpty()))

    private fun degrees(exif: ExifInterface): Float =
        when (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }

    private companion object {
        const val MAX_DIM = 1920
    }
}
