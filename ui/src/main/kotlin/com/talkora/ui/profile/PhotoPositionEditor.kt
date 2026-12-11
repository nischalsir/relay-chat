package com.talkora.ui.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The frame a picked photo is positioned in before upload. */
enum class PhotoFrame(val aspect: Float, val circle: Boolean, val maxOutput: Int, val title: String) {
    /** Square, shown as a circle everywhere. */
    Avatar(1f, true, 1024, "Move and scale"),
    /** Matches the Settings / profile cover banner (full width x 176 dp on a typical phone). */
    Cover(2.3f, false, 1600, "Position cover photo"),
}

/**
 * Opens the photo picker and then the "Move and scale" editor. [onReady] gets a file Uri holding
 * exactly what was inside the frame, ready for the existing upload (which re-encodes it).
 */
@Composable
fun rememberPositionedPhotoPicker(frame: PhotoFrame, onReady: (Uri) -> Unit): () -> Unit {
    val ready by rememberUpdatedState(onReady)
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) pending = uri.toString()
    }
    pending?.let { picked ->
        PhotoPositionEditor(
            source = Uri.parse(picked),
            frame = frame,
            onCancel = { pending = null },
            onDone = { cropped ->
                pending = null
                ready(cropped)
            },
        )
    }
    return remember(launcher) {
        { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    }
}

@Composable
fun PhotoPositionEditor(
    source: Uri,
    frame: PhotoFrame,
    onCancel: () -> Unit,
    onDone: (Uri) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val loaded by produceState<Result<Bitmap>?>(null, source) {
        value = withContext(Dispatchers.IO) { runCatching { decodeUpright(context, source, MAX_EDIT_SIDE) } }
    }
    var saving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            val bitmap = loaded?.getOrNull()
            when {
                loaded == null -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                bitmap == null -> Text(
                    "Couldn't open this photo. Try another one.",
                    color = Color.White,
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                )
                else -> PositionCanvas(
                    bitmap = bitmap,
                    frame = frame,
                    saving = saving,
                    onCancel = onCancel,
                    onSave = { crop ->
                        saving = true
                        scope.launch {
                            val out = withContext(Dispatchers.IO) {
                                runCatching { saveCrop(context, bitmap, crop, frame.maxOutput) }.getOrNull()
                            }
                            saving = false
                            if (out != null) onDone(out) else onCancel()
                        }
                    },
                )
            }
            if (bitmap == null) {
                TextButton(
                    onClick = onCancel,
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(8.dp),
                ) { Text("Cancel", color = Color.White) }
            }
        }
    }
}

@Composable
private fun PositionCanvas(
    bitmap: Bitmap,
    frame: PhotoFrame,
    saving: Boolean,
    onCancel: () -> Unit,
    onSave: (android.graphics.Rect) -> Unit,
) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val viewW = with(density) { maxWidth.toPx() }
        val viewH = with(density) { maxHeight.toPx() }
        val margin = with(density) { 20.dp.toPx() }
        val frameW = min(viewW - margin * 2, (viewH * 0.6f) * frame.aspect)
        val frameH = frameW / frame.aspect
        val frameRect = Rect(
            offset = Offset((viewW - frameW) / 2f, (viewH - frameH) / 2f),
            size = Size(frameW, frameH),
        )
        // Smallest scale where the photo still fills the frame.
        val baseScale = max(frameW / bitmap.width, frameH / bitmap.height)

        fun clamp(o: Offset, z: Float): Offset {
            val s = baseScale * z
            val maxX = ((bitmap.width * s) - frameW).coerceAtLeast(0f) / 2f
            val maxY = ((bitmap.height * s) - frameH).coerceAtLeast(0f) / 2f
            return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
        }

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(bitmap, frameW) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        val z = (zoom * gestureZoom).coerceIn(1f, MAX_ZOOM)
                        zoom = z
                        offset = clamp(offset + pan, z)
                    }
                },
        ) {
            val s = baseScale * zoom
            val w = bitmap.width * s
            val h = bitmap.height * s
            val left = frameRect.center.x + offset.x - w / 2f
            val top = frameRect.center.y + offset.y - h / 2f
            drawImage(
                image = image,
                dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                dstSize = IntSize(w.roundToInt(), h.roundToInt()),
            )
            // Dim everything outside the frame.
            val hole = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(Rect(Offset.Zero, size))
                if (frame.circle) addOval(frameRect) else addRoundRect(RoundRect(frameRect, CornerRadius(18.dp.toPx())))
            }
            drawPath(hole, Color.Black.copy(alpha = 0.62f))
            if (frame.circle) {
                drawOval(Color.White, frameRect.topLeft, frameRect.size, style = Stroke(1.5.dp.toPx()))
            } else {
                drawRoundRect(Color.White, frameRect.topLeft, frameRect.size, CornerRadius(18.dp.toPx()), style = Stroke(1.5.dp.toPx()))
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onCancel, enabled = !saving) { Text("Cancel", color = Color.White) }
            Text(
                frame.title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            TextButton(
                enabled = !saving,
                onClick = {
                    val s = baseScale * zoom
                    val imgLeft = frameRect.center.x + offset.x - bitmap.width * s / 2f
                    val imgTop = frameRect.center.y + offset.y - bitmap.height * s / 2f
                    onSave(cropRect(bitmap.width, bitmap.height, frameRect, imgLeft, imgTop, s))
                },
            ) {
                if (saving) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Text("Done", color = Color(0xFF4FC3F7), fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("Drag to move · Pinch to zoom", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** The part of the bitmap (in its own pixels) that sits inside [frame] on screen. */
internal fun cropRect(
    bitmapW: Int,
    bitmapH: Int,
    frame: Rect,
    imageLeft: Float,
    imageTop: Float,
    scale: Float,
): android.graphics.Rect {
    val l = ((frame.left - imageLeft) / scale).roundToInt().coerceIn(0, bitmapW - 1)
    val t = ((frame.top - imageTop) / scale).roundToInt().coerceIn(0, bitmapH - 1)
    val w = (frame.width / scale).roundToInt().coerceIn(1, bitmapW - l)
    val h = (frame.height / scale).roundToInt().coerceIn(1, bitmapH - t)
    return android.graphics.Rect(l, t, l + w, t + h)
}

private fun saveCrop(context: Context, bitmap: Bitmap, crop: android.graphics.Rect, maxOutput: Int): Uri {
    val longest = max(crop.width(), crop.height())
    val scale = min(1f, maxOutput.toFloat() / longest)
    val matrix = Matrix().apply { postScale(scale, scale) }
    val out = Bitmap.createBitmap(bitmap, crop.left, crop.top, crop.width(), crop.height(), matrix, true)
    val dir = File(context.cacheDir, "photo_edit").apply { mkdirs() }
    val cutoff = System.currentTimeMillis() - 10 * 60_000L
    dir.listFiles()?.forEach { if (it.lastModified() < cutoff) it.delete() }
    val file = File(dir, "edit_${System.currentTimeMillis()}.jpg")
    file.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    if (out !== bitmap) out.recycle()
    return Uri.fromFile(file)
}

/** Decodes [uri] upright (EXIF applied) with its longest side at most [maxSide]. */
private fun decodeUpright(context: Context, uri: Uri, maxSide: Int): Bitmap {
    val resolver = context.contentResolver
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        // ImageDecoder applies EXIF rotation itself.
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val longest = max(info.size.width, info.size.height)
            if (longest > maxSide) {
                val s = maxSide.toFloat() / longest
                decoder.setTargetSize(
                    (info.size.width * s).roundToInt().coerceAtLeast(1),
                    (info.size.height * s).roundToInt().coerceAtLeast(1),
                )
            }
        }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    val opts = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (max(bounds.outWidth, bounds.outHeight) / (inSampleSize * 2) >= maxSide) inSampleSize *= 2
    }
    val raw = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        ?: error("undecodable")
    val degrees = resolver.openInputStream(uri)?.use {
        when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } ?: 0f
    if (degrees == 0f) return raw
    val rotated = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(degrees) }, true)
    if (rotated !== raw) raw.recycle()
    return rotated
}

private const val MAX_EDIT_SIDE = 2560
private const val MAX_ZOOM = 5f
