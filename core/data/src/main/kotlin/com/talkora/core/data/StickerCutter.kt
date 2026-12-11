package com.talkora.core.data

import android.graphics.Bitmap
import android.graphics.Color
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.subject.SubjectSegmentation
import com.google.mlkit.vision.segmentation.subject.SubjectSegmenterOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Cuts the main person or thing out of a photo, on the phone, with Google's subject segmentation model. Null when
 * there's no clear subject, or the model isn't on the phone yet (Google Play services fetches it after install).
 */
internal object StickerCutter {
    private val segmenter by lazy {
        SubjectSegmentation.getClient(SubjectSegmenterOptions.Builder().enableForegroundBitmap().build())
    }

    suspend fun cutOut(photo: Bitmap): Bitmap? {
        val foreground = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine<Bitmap?> { waiting ->
                val task = runCatching { segmenter.process(InputImage.fromBitmap(photo, 0)) }.getOrNull()
                if (task == null) {
                    waiting.resume(null)
                    return@suspendCancellableCoroutine
                }
                task.addOnSuccessListener { waiting.resume(it.foregroundBitmap) }
                    .addOnFailureListener { waiting.resume(null) }
                    .addOnCanceledListener { waiting.resume(null) }
            }
        } ?: return null
        return try { trimmed(foreground) } finally { foreground.recycle() }
    }

    /** The subject alone, without the empty space around it; null if almost nothing was kept. */
    private fun trimmed(foreground: Bitmap): Bitmap? {
        val w = foreground.width
        val h = foreground.height
        val pixels = IntArray(w * h)
        foreground.getPixels(pixels, 0, w, 0, 0, w, h)
        var left = w; var top = h; var right = -1; var bottom = -1; var kept = 0
        for (y in 0 until h) for (x in 0 until w) {
            if (Color.alpha(pixels[y * w + x]) > 24) {
                kept++
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        // Less than 2% of the photo: not a subject worth a sticker.
        if (right < 0 || kept < w * h / 50) return null
        // createBitmap hands back the same bitmap when nothing is cut, and the caller recycles that one.
        if (left == 0 && top == 0 && right == w - 1 && bottom == h - 1) return foreground.copy(Bitmap.Config.ARGB_8888, false)
        return Bitmap.createBitmap(foreground, left, top, right - left + 1, bottom - top + 1)
    }
}
