package com.talkora.core.notifications

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader

/**
 * Relay's own picture, drawn on the phone as a rounded square: the white infinity of two bubbles on deep navy with a violet glow, as in
 * the app. Its stored picture is private and may not arrive in the few seconds a notification waits.
 */
internal object RelayPicture {
    /** Pictures in notifications are rounded squares, this much of their side rounded at each corner. */
    const val CORNER = 0.26f

    @Volatile
    private var made: Bitmap? = null

    fun of(context: Context): Bitmap? = made ?: runCatching { draw(context) }.getOrNull()?.also { made = it }

    private fun draw(context: Context): Bitmap {
        val size = 192f
        val out = Bitmap.createBitmap(size.toInt(), size.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val half = size / 2f
        val tile = RectF(0f, 0f, size, size)
        val corner = size * CORNER
        canvas.drawRoundRect(tile, corner, corner, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF08173C.toInt() })
        canvas.drawRoundRect(
            tile, corner, corner,
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    size * 0.80f, size * 0.16f, size * 0.78f,
                    intArrayOf(0xA05B56B8.toInt(), 0x305B56B8, 0x00000000), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
                )
            },
        )
        val mark = BitmapFactory.decodeResource(context.resources, R.drawable.relay_picture_mark)
        val w = size * 0.66f
        val h = w * mark.height / mark.width
        canvas.drawBitmap(mark, null, RectF(half - w / 2f, half - h / 2f, half + w / 2f, half + h / 2f), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        mark.recycle()
        return out
    }
}
