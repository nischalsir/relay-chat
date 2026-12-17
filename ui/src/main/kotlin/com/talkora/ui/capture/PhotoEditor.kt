package com.talkora.ui.capture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.talkora.ui.icons.TalkoraIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** A line drawn with a finger. Points and width are fractions of the picture's size. */
internal data class Stroke(val color: Int, val width: Float, val points: List<Offset>)

/** Words or an emoji placed on the picture, centred at ([x], [y]) as fractions of its size. */
internal data class Label(
    val id: Long, val text: String, val emoji: Boolean, val color: Int,
    val x: Float = 0.5f, val y: Float = 0.45f, val scale: Float = 1f, val rotation: Float = 0f,
    /** One of [labelFonts]. */
    val font: Int = 0,
    /** 0: plain words, 1: on a box of [color], 2: on a see-through dark box. */
    val boxed: Int = 0,
)

/** Typefaces words can be written in, with a short name for each. */
internal val labelFonts: List<Pair<String, Typeface>> by lazy {
    listOf(
        "Classic" to Typeface.create(Typeface.DEFAULT, Typeface.BOLD),
        "Modern" to Typeface.create("sans-serif-condensed", Typeface.BOLD),
        "Serif" to Typeface.create(Typeface.SERIF, Typeface.BOLD),
        "Typewriter" to Typeface.create(Typeface.MONOSPACE, Typeface.BOLD),
        "Script" to Typeface.create("cursive", Typeface.BOLD),
        "Casual" to Typeface.create("casual", Typeface.NORMAL),
    )
}

/** Dark words on a light box, light words on a dark one. */
internal fun Label.inkColor(): Int = when {
    boxed != 1 -> color
    androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.6 -> 0xFF111111.toInt()
    else -> android.graphics.Color.WHITE
}

/** The picture as it is being edited. Crop and rotate change [picture]; the rest stays separate until saved. */
internal data class Scene(val picture: Bitmap, val strokes: List<Stroke> = emptyList(), val labels: List<Label> = emptyList())

/** Draws a scene the same way on screen and in the saved file. */
internal object SceneArt {
    const val MAX_SIDE = 2048

    private fun size(label: Label, width: Float) = width * (if (label.emoji) 0.14f else 0.075f) * label.scale

    private fun paint(label: Label, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size(label, width)
        color = label.inkColor()
        textAlign = Paint.Align.CENTER
        typeface = if (label.emoji) Typeface.DEFAULT else labelFonts.getOrNull(label.font)?.second ?: labelFonts[0].second
        if (!label.emoji && label.boxed == 0) setShadowLayer(textSize * 0.09f, 0f, textSize * 0.03f, 0x73000000)
    }

    private fun wrappedLines(label: Label, paint: Paint, width: Float): List<String> {
        if (label.emoji) return label.text.split('\n')
        val maxWidth = (width * 0.86f).coerceAtLeast(1f)
        val out = mutableListOf<String>()
        for (paragraph in label.text.split('\n')) {
            if (paragraph.isBlank()) {
                out.add("")
                continue
            }
            var current = ""
            for (word in paragraph.split(' ')) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (paint.measureText(candidate) <= maxWidth) {
                    current = candidate
                } else {
                    if (current.isNotEmpty()) {
                        out.add(current)
                        current = ""
                    }
                    if (paint.measureText(word) <= maxWidth) {
                        current = word
                    } else {
                        var start = 0
                        while (start < word.length) {
                            val count = paint.breakText(word, start, word.length, true, maxWidth, null).coerceAtLeast(1)
                            val chunk = word.substring(start, start + count)
                            start += count
                            if (start < word.length) out.add(chunk) else current = chunk
                        }
                    }
                }
            }
            if (current.isNotEmpty()) out.add(current)
        }
        return if (out.isEmpty()) listOf("") else out
    }

    /** Half the width and height of a label before it is turned. */
    fun half(label: Label, width: Float): Pair<Float, Float> {
        val p = paint(label, width)
        val lines = wrappedLines(label, p, width)
        val w = lines.maxOf { p.measureText(it) }
        val h = (p.fontSpacing * lines.size)
        return (w / 2f + p.textSize * 0.2f) to (h / 2f + p.textSize * 0.15f)
    }

    fun hit(label: Label, at: Offset, width: Float, height: Float): Boolean {
        val dx = at.x - label.x * width
        val dy = at.y - label.y * height
        val r = Math.toRadians(-label.rotation.toDouble())
        val lx = dx * cos(r) - dy * sin(r)
        val ly = dx * sin(r) + dy * cos(r)
        val (hw, hh) = half(label, width)
        val slack = 12f
        return abs(lx) <= hw + slack && abs(ly) <= hh + slack
    }

    fun draw(canvas: android.graphics.Canvas, strokes: List<Stroke>, labels: List<Label>, width: Float, height: Float) {
        val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            pen.color = s.color
            pen.strokeWidth = s.width * width
            val path = Path()
            val first = s.points.first()
            path.moveTo(first.x * width, first.y * height)
            if (s.points.size == 1) path.lineTo(first.x * width + 0.1f, first.y * height + 0.1f)
            // Smoothed through the middle of each pair of points.
            for (i in 1 until s.points.size) {
                val a = s.points[i - 1]
                val b = s.points[i]
                path.quadTo(a.x * width, a.y * height, (a.x + b.x) / 2f * width, (a.y + b.y) / 2f * height)
            }
            s.points.last().let { path.lineTo(it.x * width, it.y * height) }
            canvas.drawPath(path, pen)
        }
        val box = Paint(Paint.ANTI_ALIAS_FLAG)
        for (l in labels) {
            val p = paint(l, width)
            val lines = wrappedLines(l, p, width)
            canvas.save()
            canvas.translate(l.x * width, l.y * height)
            canvas.rotate(l.rotation)
            val total = p.fontSpacing * lines.size
            if (l.boxed != 0 && !l.emoji) {
                // A rounded box behind each line, touching the next so they read as one.
                box.color = if (l.boxed == 1) l.color else 0x8C000000.toInt()
                val pad = p.textSize * 0.3f
                lines.forEachIndexed { i, line ->
                    if (line.isBlank()) return@forEachIndexed
                    val top = -total / 2f + p.fontSpacing * i
                    val half = p.measureText(line) / 2f + pad
                    canvas.drawRoundRect(-half, top - pad * 0.15f, half, top + p.fontSpacing + pad * 0.15f, p.textSize * 0.28f, p.textSize * 0.28f, box)
                }
            }
            lines.forEachIndexed { i, line ->
                val baseline = -total / 2f + p.fontSpacing * i - p.ascent()
                canvas.drawText(line, 0f, baseline, p)
            }
            canvas.restore()
        }
    }

    fun flatten(scene: Scene): Bitmap {
        if (scene.strokes.isEmpty() && scene.labels.isEmpty()) return scene.picture
        val out = scene.picture.copy(Bitmap.Config.ARGB_8888, true)
        draw(android.graphics.Canvas(out), scene.strokes, scene.labels, out.width.toFloat(), out.height.toFloat())
        return out
    }

    fun rotate(bitmap: Bitmap, degrees: Float): Bitmap =
        Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(degrees) }, true)

    /** [area] is left, top, right, bottom as fractions. */
    fun crop(bitmap: Bitmap, area: RectF): Bitmap {
        val l = (area.left * bitmap.width).roundToInt().coerceIn(0, bitmap.width - 1)
        val t = (area.top * bitmap.height).roundToInt().coerceIn(0, bitmap.height - 1)
        val r = (area.right * bitmap.width).roundToInt().coerceIn(l + 1, bitmap.width)
        val b = (area.bottom * bitmap.height).roundToInt().coerceIn(t + 1, bitmap.height)
        return Bitmap.createBitmap(bitmap, l, t, r - l, b - t)
    }

    /** Upright, and no bigger than [MAX_SIDE] on its long side. */
    fun load(context: Context, uri: Uri): Bitmap? = runCatching {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: return null
        val degrees = resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
        val upright = if (degrees != 0f) rotate(decoded, degrees).also { if (it !== decoded) decoded.recycle() } else decoded
        val long = max(upright.width, upright.height)
        if (long <= MAX_SIDE) upright
        else Bitmap.createScaledBitmap(upright, upright.width * MAX_SIDE / long, upright.height * MAX_SIDE / long, true)
            .also { if (it !== upright) upright.recycle() }
    }.getOrNull()

    /** A new file in the app's own cache; it is sent like any other photo. */
    fun save(context: Context, bitmap: Bitmap): Uri {
        val folder = File(context.cacheDir, "edits").apply { mkdirs() }
        // Old edits are not needed once sent.
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3_600_000L }?.forEach { it.delete() }
        val file = File(folder, UUID.randomUUID().toString() + ".jpg")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return Uri.fromFile(file)
    }
}

private enum class Tool { NONE, DRAW, CROP }

internal val palette = listOf(
    0xFFFFFFFF, 0xFF111111, 0xFFF2554A, 0xFFF08C1C, 0xFFFFD23F, 0xFF1FA855, 0xFF2F7BEA, 0xFF8B5CF6, 0xFFE84393,
).map { it.toInt() }

internal val editorEmoji = (
    "😀 😂 🤣 😍 🥰 😘 😎 🤩 🥳 😇 😜 🤪 😏 😴 🥺 😭 😤 😡 🤯 😱 🤔 🤫 🙄 😬 🤗 🫠 " +
        "👍 👎 👏 🙌 🙏 💪 ✌️ 🤞 👌 👋 🫶 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 💯 🔥 ✨ 🎉 🎂 🎁 🏆 ⚽ 🏏 🎮 🎵 ☕ 🍕 🍔 🍜 🥟 🍰 " +
        "🐶 🐱 🐼 🦁 🐸 🐵 🦄 🦋 🌸 🌹 🌈 ☀️ 🌙 ⭐ ⛰️ 🏖️ 🚗 ✈️ 🚀 💀 👻 🤖 👀 💬 ✅ ❌ ➡️ ⬅️ ⬆️ ⬇️"
    ).split(' ')

/**
 * Right after a photo is taken: the editing tools sit at the top, and a caption, view once and the send (or next)
 * button at the bottom, so there is no separate edit step. With [next], people are chosen after.
 */
class SendOptions(val next: Boolean = false, val onSend: (uri: Uri, caption: String, hd: Boolean, once: Boolean) -> Unit)

/**
 * Crop and turn a photo, draw on it, and add words and emoji. Gives back a new picture; the original is untouched.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotoEditor(source: Uri, onDone: (Uri) -> Unit, onCancel: () -> Unit, sending: SendOptions? = null) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var scene by remember { mutableStateOf<Scene?>(null) }
    val undo = remember { mutableStateListOf<Scene>() }
    var tool by remember { mutableStateOf(Tool.NONE) }
    var color by remember { mutableIntStateOf(palette[2]) }
    var pen by remember { mutableFloatStateOf(0.012f) }
    var writing by remember { mutableStateOf<Label?>(null) }
    var choosingEmoji by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var applyingCrop by remember { mutableStateOf(false) }
    var caption by remember { mutableStateOf("") }
    val verified = com.talkora.ui.relay.LocalVerified.current
    var hd by remember { mutableStateOf(verified.isVerified && com.talkora.ui.relay.VerifiedPrefs.hdDefault.value) }
    var once by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }

    LaunchedEffect(source) {
        val loaded = withContext(Dispatchers.IO) { SceneArt.load(context, source) }
        if (loaded == null) onCancel() else scene = Scene(loaded)
    }

    /** Keeps a few steps back, but not so many large pictures that memory runs out. */
    fun change(next: Scene) {
        scene?.let { undo.add(it) }
        while (undo.size > 20 || undo.map { it.picture }.distinct().size > 3) undo.removeAt(0)
        scene = next
    }

    fun write(label: Label?, edited: Label) {
        val now = scene ?: return
        change(now.copy(labels = now.labels.written(label, edited) ?: return))
    }

    fun requestClose() {
        when {
            writing != null -> writing = null
            choosingEmoji -> choosingEmoji = false
            tool != Tool.NONE -> tool = Tool.NONE
            undo.isNotEmpty() -> confirmDiscard = true
            else -> onCancel()
        }
    }

    Dialog(
        onDismissRequest = ::requestClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding().then(if (sending != null) Modifier.imePadding() else Modifier)) {
            val current = scene
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                EditorButton(TalkoraIcons.Close, "Cancel", false) { requestClose() }
                Spacer(Modifier.weight(1f))
                if (tool != Tool.CROP) {
                    if (sending != null) {
                        Surface(
                            onClick = { hd = !hd }, shape = CircleShape, color = if (hd) Color.White else Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.padding(end = 4.dp).semantics { contentDescription = if (hd) "HD quality is on" else "HD quality" },
                        ) {
                            Text("HD", color = if (hd) Color.Black else Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp))
                        }
                    }
                    if (undo.isNotEmpty() || sending == null) EditorButton(TalkoraIcons.Undo, "Undo", false, enabled = undo.isNotEmpty()) { scene = undo.removeAt(undo.lastIndex) }
                    EditorButton(TalkoraIcons.Crop, "Crop and rotate", false) { tool = Tool.CROP }
                    EditorButton(TalkoraIcons.Sticker, "Add emoji", false) { tool = Tool.NONE; choosingEmoji = true }
                    EditorButton(null, "Add text", false, glyph = "Aa") { tool = Tool.NONE; writing = Label(-1, "", false, color) }
                    EditorButton(TalkoraIcons.Edit, "Draw", tool == Tool.DRAW) { tool = if (tool == Tool.DRAW) Tool.NONE else Tool.DRAW }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    current == null -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(30.dp))
                    tool == Tool.CROP -> CropView(
                        scene = current,
                        onApply = { turns, area ->
                            if (applyingCrop) return@CropView
                            val cropped = area.left > 0.001f || area.top > 0.001f || area.right < 0.999f || area.bottom < 0.999f
                            if (turns != 0 || cropped) {
                                applyingCrop = true
                                scope.launch {
                                    try {
                                        val result = withContext(Dispatchers.Default) {
                                            var bitmap = SceneArt.flatten(current)
                                            if (turns != 0) {
                                                val turned = SceneArt.rotate(bitmap, -90f * turns)
                                                if (turned !== bitmap && bitmap !== current.picture) bitmap.recycle()
                                                bitmap = turned
                                            }
                                            if (cropped) {
                                                val cut = SceneArt.crop(bitmap, area)
                                                if (cut !== bitmap && bitmap !== current.picture) bitmap.recycle()
                                                bitmap = cut
                                            }
                                            bitmap
                                        }
                                        change(Scene(result))
                                        tool = Tool.NONE
                                    } finally {
                                        applyingCrop = false
                                    }
                                }
                            } else {
                                tool = Tool.NONE
                            }
                        },
                        onCancel = { if (!applyingCrop) tool = Tool.NONE },
                    )
                    else -> SceneView(
                        scene = current,
                        drawing = tool == Tool.DRAW,
                        color = color,
                        pen = pen,
                        onChange = ::change,
                        onLive = { scene = it },
                        onEditLabel = { writing = it },
                    )
                }
            }
            if (tool == Tool.DRAW) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    androidx.compose.foundation.lazy.LazyRow(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(palette.size, key = { palette[it] }) { i ->
                            val c = palette[i]
                            Swatch(c, c == color) { color = c }
                        }
                    }
                    // Three pen sizes.
                    val sizes = listOf(0.006f, 0.012f, 0.024f)
                    Surface(
                        onClick = { pen = sizes[(sizes.indexOf(pen) + 1) % sizes.size] },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(40.dp).semantics { contentDescription = "Pen size" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size((6 + sizes.indexOf(pen) * 6).dp)
                                    .clip(CircleShape)
                                    .background(Color(color))
                                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                            )
                        }
                    }
                }
            } else if (tool == Tool.NONE) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sending != null) {
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(26.dp)).background(Color.White.copy(alpha = 0.12f)).padding(start = 18.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                                if (caption.isEmpty()) Text(if (once) "Opens once, then it's gone" else "Add a caption...", color = Color.White.copy(alpha = 0.6f))
                                BasicTextField(
                                    value = caption, onValueChange = { caption = it.take(1000) }, maxLines = 4,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = Color.White), cursorBrush = SolidColor(Color.White),
                                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Caption" },
                                )
                            }
                            Surface(
                                onClick = { once = !once }, shape = CircleShape, color = if (once) Color.White else Color.Transparent,
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        TalkoraIcons.Once, contentDescription = if (once) "View once is on" else "View once",
                                        tint = if (once) Color.Black else Color.White, modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Surface(
                        onClick = {
                            val ready = scene ?: return@Surface
                            if (saving) return@Surface
                            saving = true
                            scope.launch {
                                // Untouched: the photo goes as it was taken.
                                val uri = if (sending != null && undo.isEmpty()) source
                                else withContext(Dispatchers.IO) { runCatching { SceneArt.save(context, SceneArt.flatten(ready)) }.getOrNull() }
                                saving = false
                                when {
                                    uri == null -> onCancel()
                                    sending != null -> sending.onSend(uri, caption.trim(), hd, once)
                                    else -> onDone(uri)
                                }
                            }
                        },
                        shape = CircleShape, color = if (sending != null) Color(0xFF22B573) else Color(0xFF2F7BEA),
                        modifier = Modifier.size(56.dp).semantics { contentDescription = if (sending == null) "Done" else if (sending.next) "Choose who to send to" else "Send" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (saving) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                            else Icon(
                                if (sending != null && !sending.next) TalkoraIcons.Send else TalkoraIcons.Check, contentDescription = null, tint = Color.White,
                                modifier = Modifier.size(if (sending != null && !sending.next) 22.dp else 26.dp),
                            )
                        }
                    }
                }
            }
        }
        writing?.let { label ->
            LabelEntry(
                start = label,
                onDone = { edited ->
                    write(label.takeIf { it.id >= 0 }, edited)
                    color = edited.color
                    writing = null
                },
            )
        }
        if (choosingEmoji) {
            ModalBottomSheet(onDismissRequest = { choosingEmoji = false }, containerColor = Color(0xFF1B1D22), shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
                LazyVerticalGrid(GridCells.Fixed(7), Modifier.fillMaxWidth().height(320.dp).padding(horizontal = 8.dp)) {
                    items(editorEmoji, key = { it }) { e ->
                        Box(
                            Modifier.size(48.dp).clip(CircleShape).clickable {
                                choosingEmoji = false
                                scene?.let { change(it.copy(labels = it.labels + Label(System.nanoTime(), e, true, android.graphics.Color.WHITE))) }
                            },
                            contentAlignment = Alignment.Center,
                        ) { Text(e, fontSize = 28.sp) }
                    }
                }
            }
        }
        if (confirmDiscard) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmDiscard = false },
                containerColor = Color(0xFF1B1D22),
                title = { Text("Discard edits?", color = Color.White) },
                text = { Text("Your edits to this photo will be lost.", color = Color.White.copy(alpha = 0.75f)) },
                confirmButton = {
                    androidx.compose.material3.TextButton(onClick = { confirmDiscard = false; onCancel() }) {
                        Text("Discard", color = Color(0xFFF2554A), fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    androidx.compose.material3.TextButton(onClick = { confirmDiscard = false }) {
                        Text("Keep editing", color = Color.White.copy(alpha = 0.8f))
                    }
                },
            )
        }
    }
}

@Composable
internal fun EditorButton(icon: ImageVector?, label: String, on: Boolean, enabled: Boolean = true, glyph: String? = null, onClick: () -> Unit) {
    Surface(
        onClick = onClick, enabled = enabled, shape = CircleShape,
        color = if (on) Color.White else Color.White.copy(alpha = 0.12f),
        modifier = Modifier.padding(horizontal = 3.dp).size(42.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            val tint = if (on) Color.Black else Color.White.copy(alpha = if (enabled) 1f else 0.35f)
            if (icon != null) Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
            else Text(glyph.orEmpty(), color = tint, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        }
    }
}

@Composable
internal fun Swatch(c: Int, chosen: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = "Colour" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (chosen) 28.dp else 24.dp)
                .clip(CircleShape)
                .background(Color(c))
                .border(if (chosen) 3.dp else 1.5.dp, Color.White, CircleShape),
        )
    }
}

/** Where a picture of this shape sits, centred, inside a box. */
private fun fit(pw: Int, ph: Int, bw: Float, bh: Float): RectF {
    val s = min(bw / pw, bh / ph)
    val w = pw * s
    val h = ph * s
    return RectF((bw - w) / 2f, (bh - h) / 2f, (bw + w) / 2f, (bh + h) / 2f)
}

@Composable
private fun SceneView(
    scene: Scene,
    drawing: Boolean,
    color: Int,
    pen: Float,
    onChange: (Scene) -> Unit,
    onLive: (Scene) -> Unit,
    onEditLabel: (Label) -> Unit,
) {
    val latest by rememberUpdatedState(scene)
    val live = remember { mutableStateListOf<Offset>() }
    var overTrash by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val trashZone = with(LocalDensity.current) { 96.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val area = fit(scene.picture.width, scene.picture.height, boxW, boxH)
        val bitmapPaint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
        androidx.compose.foundation.Canvas(
            Modifier.fillMaxSize().pointerInput(drawing, color, pen, area) {
                fun norm(p: Offset) = Offset((p.x - area.left) / area.width(), (p.y - area.top) / area.height())
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (drawing) {
                        live.clear()
                        live.add(norm(down.position))
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            live.add(norm(change.position))
                            change.consume()
                        }
                        if (live.isNotEmpty()) onChange(latest.copy(strokes = latest.strokes + Stroke(color, pen, live.toList())))
                        live.clear()
                        return@awaitEachGesture
                    }
                    val start = latest
                    val local = down.position - Offset(area.left, area.top)
                    var label = start.labels.lastOrNull { SceneArt.hit(it, local, area.width(), area.height()) } ?: return@awaitEachGesture
                    var moved = false
                    moving = true
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val pan = event.calculatePan()
                        val zoom = event.calculateZoom()
                        val turn = event.calculateRotation()
                        if (pan.getDistance() > 0.5f || abs(zoom - 1f) > 0.002f || abs(turn) > 0.1f) {
                            moved = true
                            label = label.copy(
                                x = label.x + pan.x / area.width(),
                                y = label.y + pan.y / area.height(),
                                scale = (label.scale * zoom).coerceIn(0.3f, 6f),
                                rotation = label.rotation + turn,
                            )
                            onLive(latest.copy(labels = latest.labels.map { if (it.id == label.id) label else it }))
                        }
                        overTrash = moved && (event.changes.firstOrNull()?.position?.y ?: 0f) > size.height - trashZone
                        event.changes.forEach { it.consume() }
                    }
                    moving = false
                    val dropped = overTrash
                    overTrash = false
                    when {
                        !moved -> {
                            onLive(start)
                            if (!label.emoji) onEditLabel(label)
                        }
                        dropped -> {
                            onLive(start)
                            onChange(start.copy(labels = start.labels.filterNot { it.id == label.id }))
                        }
                        else -> {
                            val end = latest
                            onLive(start)
                            onChange(end)
                        }
                    }
                }
            },
        ) {
            drawIntoCanvas { c ->
                val n = c.nativeCanvas
                n.drawBitmap(scene.picture, null, area, bitmapPaint)
                n.save()
                n.translate(area.left, area.top)
                n.clipRect(0f, 0f, area.width(), area.height())
                val inProgress = if (live.isNotEmpty()) listOf(Stroke(color, pen, live.toList())) else emptyList()
                SceneArt.draw(n, scene.strokes + inProgress, scene.labels, area.width(), area.height())
                n.restore()
            }
        }
        if (moving) {
            Surface(
                shape = CircleShape, color = if (overTrash) Color(0xFFF2554A) else Color.Black.copy(alpha = 0.55f),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(if (overTrash) 60.dp else 50.dp),
            ) {
                Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Trash, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(22.dp)) }
            }
        }
    }
}

/** Drag the corners or the middle. */
@Composable
private fun CropView(scene: Scene, onApply: (quarterTurns: Int, area: RectF) -> Unit, onCancel: () -> Unit) {
    var quarterTurns by remember(scene) { mutableIntStateOf(0) }
    var rect by remember(scene) { mutableStateOf(RectF(0f, 0f, 1f, 1f)) }
    var applying by remember(scene) { mutableStateOf(false) }
    val baseFlat by androidx.compose.runtime.produceState<Bitmap?>(initialValue = null, scene) {
        value = withContext(Dispatchers.Default) { SceneArt.flatten(scene) }
    }
    val flat by androidx.compose.runtime.produceState<Bitmap?>(initialValue = baseFlat, baseFlat, quarterTurns) {
        val base = baseFlat
        value = when {
            base == null -> null
            quarterTurns == 0 -> base
            else -> withContext(Dispatchers.Default) { SceneArt.rotate(base, -90f * quarterTurns) }
        }
    }
    val shown = flat ?: scene.picture
    val grab = with(LocalDensity.current) { 34.dp.toPx() }
    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
            val area = fit(shown.width, shown.height, constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
            androidx.compose.foundation.Canvas(
                Modifier.fillMaxSize().pointerInput(area) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = RectF(rect)
                        fun x(f: Float) = area.left + f * area.width()
                        fun y(f: Float) = area.top + f * area.height()
                        val p = down.position
                        val nearL = abs(p.x - x(start.left)) < grab
                        val nearR = abs(p.x - x(start.right)) < grab
                        val nearT = abs(p.y - y(start.top)) < grab
                        val nearB = abs(p.y - y(start.bottom)) < grab
                        val inside = p.x in x(start.left)..x(start.right) && p.y in y(start.top)..y(start.bottom)
                        if (!(nearL || nearR || nearT || nearB || inside)) return@awaitEachGesture
                        val edges = nearL || nearR || nearT || nearB
                        val minSize = 0.1f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val dx = (change.position.x - p.x) / area.width()
                            val dy = (change.position.y - p.y) / area.height()
                            rect = if (!edges) {
                                val w = start.width()
                                val h = start.height()
                                val l = (start.left + dx).coerceIn(0f, 1f - w)
                                val t = (start.top + dy).coerceIn(0f, 1f - h)
                                RectF(l, t, l + w, t + h)
                            } else {
                                RectF(
                                    if (nearL) (start.left + dx).coerceIn(0f, start.right - minSize) else start.left,
                                    if (nearT) (start.top + dy).coerceIn(0f, start.bottom - minSize) else start.top,
                                    if (nearR) (start.right + dx).coerceIn(start.left + minSize, 1f) else start.right,
                                    if (nearB) (start.bottom + dy).coerceIn(start.top + minSize, 1f) else start.bottom,
                                )
                            }
                            change.consume()
                        }
                    }
                },
            ) {
                drawIntoCanvas { c ->
                    val n = c.nativeCanvas
                    n.drawBitmap(shown, null, area, paint)
                    val l = area.left + rect.left * area.width()
                    val t = area.top + rect.top * area.height()
                    val r = area.left + rect.right * area.width()
                    val b = area.top + rect.bottom * area.height()
                    val shade = Paint().apply { color = 0x99000000.toInt() }
                    n.drawRect(area.left, area.top, area.right, t, shade)
                    n.drawRect(area.left, b, area.right, area.bottom, shade)
                    n.drawRect(area.left, t, l, b, shade)
                    n.drawRect(r, t, area.right, b, shade)
                    val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 3f }
                    n.drawRect(l, t, r, b, line)
                    // Thirds, to help line things up.
                    line.strokeWidth = 1f
                    line.alpha = 120
                    for (i in 1..2) {
                        n.drawLine(l + (r - l) * i / 3f, t, l + (r - l) * i / 3f, b, line)
                        n.drawLine(l, t + (b - t) * i / 3f, r, t + (b - t) * i / 3f, line)
                    }
                    val corner = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 9f }
                    val k = 46f
                    n.drawLines(floatArrayOf(l, t, l + k, t, l, t, l, t + k, r, t, r - k, t, r, t, r, t + k, l, b, l + k, b, l, b, l, b - k, r, b, r - k, b, r, b, r, b - k), corner)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CropText("Cancel", onClick = onCancel)
            Spacer(Modifier.weight(1f))
            EditorButton(TalkoraIcons.Rotate, "Rotate", false) {
                quarterTurns = (quarterTurns + 1) % 4
                rect = RectF(0f, 0f, 1f, 1f)
            }
            CropText("Square") {
                val ratio = shown.width.toFloat() / shown.height
                rect = if (ratio >= 1f) {
                    val w = 1f / ratio
                    RectF((1f - w) / 2f, 0f, (1f + w) / 2f, 1f)
                } else {
                    val h = ratio
                    RectF(0f, (1f - h) / 2f, 1f, (1f + h) / 2f)
                }
            }
            CropText("Reset") {
                quarterTurns = 0
                rect = RectF(0f, 0f, 1f, 1f)
            }
            Spacer(Modifier.weight(1f))
            CropText(
                "Done",
                bold = true,
                enabled = !applying,
                onClick = {
                    if (!applying) {
                        applying = true
                        onApply(quarterTurns, RectF(rect))
                    }
                },
            )
        }
    }
}

@Composable
internal fun CropText(text: String, bold: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    Text(
        text, color = Color.White.copy(alpha = if (enabled) 1f else 0.45f), fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, fontSize = 15.sp,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 10.dp),
    )
}

/**
 * Labels after [old] (null: a new one) became [edited]; null when nothing changed. Blank words remove the label.
 */
internal fun List<Label>.written(old: Label?, edited: Label): List<Label>? {
    val clean = edited.text.trimEnd().take(300)
    return when {
        old == null && clean.isNotBlank() -> this + edited.copy(id = System.nanoTime(), text = clean)
        old != null && clean.isBlank() -> filterNot { it.id == old.id }
        old != null -> map { if (it.id == old.id) edited.copy(id = old.id, text = clean) else it }
        else -> null
    }
}

/** Typing words onto the picture, over a dimmed view of it, with a typeface, a box and a colour to pick. */
@Composable
internal fun LabelEntry(start: Label, onDone: (Label) -> Unit) {
    var text by remember { mutableStateOf(start.text) }
    var color by remember { mutableIntStateOf(start.color) }
    var font by remember { mutableIntStateOf(start.font) }
    var boxed by remember { mutableIntStateOf(start.boxed) }
    val focus = remember { FocusRequester() }
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        // A dialog's window takes a moment to be ready for typing.
        kotlinx.coroutines.delay(120)
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    fun done() = onDone(start.copy(text = text, color = color, font = font, boxed = boxed))
    val shown = start.copy(color = color, boxed = boxed)
    Dialog(
        onDismissRequest = ::done,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.7f)).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                EditorButton(null, if (boxed == 0) "Add a box behind the words" else "Change the box", boxed != 0, glyph = "A") { boxed = (boxed + 1) % 3 }
                Spacer(Modifier.weight(1f))
                CropText("Done", bold = true, onClick = ::done)
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it.take(300) },
                    textStyle = MaterialTheme.typography.headlineMedium.copy(
                        color = Color(shown.inkColor()), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        fontFamily = androidx.compose.ui.text.font.FontFamily(labelFonts.getOrNull(font)?.second ?: labelFonts[0].second),
                        background = when (boxed) { 1 -> Color(color); 2 -> Color.Black.copy(alpha = 0.55f); else -> Color.Unspecified },
                    ),
                    cursorBrush = SolidColor(Color.White),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Words on the picture" },
                )
            }
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(labelFonts.size, key = { labelFonts[it].first }) { i ->
                    val chosen = i == font
                    Text(
                        labelFonts[i].first,
                        color = if (chosen) Color.Black else Color.White,
                        fontFamily = androidx.compose.ui.text.font.FontFamily(labelFonts[i].second),
                        fontSize = 15.sp,
                        modifier = Modifier.clip(CircleShape).background(if (chosen) Color.White else Color.White.copy(alpha = 0.16f))
                            .clickable { font = i }.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
            androidx.compose.foundation.lazy.LazyRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(palette.size, key = { palette[it] }) { i ->
                    val c = palette[i]
                    Swatch(c, c == color) { color = c }
                }
            }
        }
    }
}
