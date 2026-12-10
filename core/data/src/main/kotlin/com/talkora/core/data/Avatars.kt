package com.talkora.core.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Profile pictures for notifications. */
interface Avatars {
    /** A picture with rounded corners, or null if there is none or it does not arrive in time. [path] is like a MediaRef's. */
    suspend fun round(path: String?): Bitmap?
}

internal class StoredAvatars(private val files: StoredFiles) : Avatars {
    override suspend fun round(path: String?): Bitmap? {
        if (path.isNullOrBlank() || !path.startsWith("avatars/") || path == "avatars/") return null
        return try {
            withTimeoutOrNull(3_000) {
                val file = files.get(path)
                withContext(Dispatchers.Default) { BitmapFactory.decodeFile(file.path)?.let(::rounded) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun rounded(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val scale = SIZE.toFloat() / minOf(source.width, source.height)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((SIZE - source.width * scale) / 2, (SIZE - source.height * scale) / 2)
                },
            )
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader }
        // A rounded square, as the owner wants pictures in notifications; the app's logo sits round at its corner.
        val corner = SIZE * 0.26f
        Canvas(out).drawRoundRect(android.graphics.RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), corner, corner, paint)
        return out
    }

    private companion object {
        const val SIZE = 192
    }
}
