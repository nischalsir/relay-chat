package com.talkora.ui.conversation

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.MirrorMode
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileDescriptorOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.components.formatDurationSeconds
import kotlinx.coroutines.delay
import java.util.concurrent.atomic.AtomicBoolean

/** The longest video message. */
private const val NOTE_MAX_MS = 60_000L

/** Shorter than this was a slip of the finger, and is not sent. */
private const val NOTE_MIN_MS = 800L

private val Recording_ = Color(0xFFE5383B)

/**
 * Records a video message: the front camera in a circle, a tap to start and a tap to send, up to a minute. The
 * file goes to [onRecorded] once it is complete; [newFile] makes somewhere to put it.
 */
@Composable
internal fun VideoNoteRecorder(newFile: (MessageKind) -> Uri, onClose: () -> Unit, onRecorded: (Uri) -> Unit) {
    val context = LocalContext.current
    fun has(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    var camera by remember { mutableStateOf(has(Manifest.permission.CAMERA)) }
    var mic by remember { mutableStateOf(has(Manifest.permission.RECORD_AUDIO)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        camera = has(Manifest.permission.CAMERA)
        mic = has(Manifest.permission.RECORD_AUDIO)
    }
    LaunchedEffect(Unit) {
        if (!camera || !mic) ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color(0xF20B0C0F))) {
            if (camera && mic) {
                NoteCamera(newFile, onClose, onRecorded)
            } else {
                Column(
                    Modifier.align(Alignment.Center).padding(36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(TalkoraIcons.Video, contentDescription = null, tint = Color.White, modifier = Modifier.size(42.dp))
                    Text(
                        "Allow the camera and microphone to record a video message.", color = Color.White,
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                    Surface(
                        onClick = { ask.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)) },
                        shape = CircleShape, color = Color.White,
                    ) {
                        Text("Allow", color = Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp))
                    }
                }
                CloseButton(Modifier.statusBarsPadding().padding(16.dp), onClose)
            }
        }
    }
}

@SuppressLint("MissingPermission") // Only shown once the microphone is allowed.
@Composable
private fun NoteCamera(newFile: (MessageKind) -> Uri, onClose: () -> Unit, onRecorded: (Uri) -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val main = remember { ContextCompat.getMainExecutor(context) }
    val done by rememberUpdatedState(onRecorded)
    var front by remember { mutableStateOf(true) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var startedAt by remember { mutableStateOf(0L) }
    var elapsed by remember { mutableFloatStateOf(0f) }
    var problem by remember { mutableStateOf<String?>(null) }
    // Closing throws the recording away instead of sending it.
    val discard = remember { AtomicBoolean(false) }

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.VIDEO_CAPTURE)
            // Small is plenty: it is cut to a 480 square before it is sent.
            videoCaptureQualitySelector = QualitySelector.from(Quality.SD, FallbackStrategy.higherQualityOrLowerThan(Quality.SD))
            // People see themselves as in a mirror, and the video should look like what they saw.
            videoCaptureMirrorMode = MirrorMode.MIRROR_MODE_ON_FRONT_ONLY
        }
    }
    // Which cameras there are is known only once the camera service has answered.
    var ready by remember { mutableStateOf(false) }
    var cameras by remember { mutableStateOf(0) }
    DisposableEffect(controller) {
        controller.initializationFuture.addListener({ ready = true }, main)
        onDispose { }
    }
    DisposableEffect(owner) {
        runCatching { controller.bindToLifecycle(owner) }.onFailure { problem = "The camera could not be opened." }
        onDispose {
            discard.set(true)
            recording?.stop()
            controller.unbind()
        }
    }
    LaunchedEffect(front, ready) {
        if (!ready) return@LaunchedEffect
        val hasFront = runCatching { controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) }.getOrDefault(false)
        val hasBack = runCatching { controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) }.getOrDefault(false)
        cameras = listOf(hasFront, hasBack).count { it }
        // The front camera when there is one; a phone or tablet with only one camera uses that.
        val useFront = if (front) hasFront else !hasBack
        if (front && !hasFront) front = false
        runCatching { controller.cameraSelector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA }
    }
    LaunchedEffect(recording) {
        elapsed = 0f
        while (recording != null) {
            val ms = SystemClock.elapsedRealtime() - startedAt
            elapsed = ms.toFloat()
            if (ms >= NOTE_MAX_MS) {
                recording?.stop()
                break
            }
            delay(50)
        }
    }
    LaunchedEffect(problem) { if (problem != null) { delay(3_000); problem = null } }

    fun start() {
        discard.set(false)
        val target = newFile(MessageKind.VIDEO)
        val file: ParcelFileDescriptor = runCatching { context.contentResolver.openFileDescriptor(target, "rw") }.getOrNull()
            ?: return run { problem = "The video could not be recorded." }
        startedAt = SystemClock.elapsedRealtime()
        recording = runCatching {
            controller.startRecording(FileDescriptorOutputOptions.Builder(file).build(), AudioConfig.create(true), main) { event ->
                if (event !is VideoRecordEvent.Finalize) return@startRecording
                recording = null
                runCatching { file.close() }
                val long = SystemClock.elapsedRealtime() - startedAt
                val failed = event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE &&
                    event.error != VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED
                when {
                    discard.get() -> runCatching { context.contentResolver.delete(target, null, null) }
                    failed -> {
                        runCatching { context.contentResolver.delete(target, null, null) }
                        problem = "The video could not be recorded."
                    }
                    long < NOTE_MIN_MS -> {
                        runCatching { context.contentResolver.delete(target, null, null) }
                        problem = "Too short. Tap to start, and tap again to send."
                    }
                    else -> done(target)
                }
            }
        }.onFailure {
            runCatching { file.close() }
            runCatching { context.contentResolver.delete(target, null, null) }
            problem = "The camera is still starting. Try again."
        }.getOrNull()
    }

    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            CloseButton(Modifier) {
                discard.set(true)
                recording?.stop()
                onClose()
            }
            Text(
                if (recording != null) formatDurationSeconds((elapsed / 1000).toInt()) else "Video message",
                color = if (recording != null) Recording_ else Color.White, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleMedium,
            )
            // Turning the camera round mid-recording would stop it, so only before.
            if (recording == null && cameras > 1) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable { front = !front }
                        .semantics { contentDescription = "Switch camera" },
                    contentAlignment = Alignment.Center,
                ) { Icon(TalkoraIcons.CameraSwitch, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp)) }
            } else Spacer(Modifier.size(44.dp))
        }

        BoxWithConstraints(Modifier.align(Alignment.Center).padding(horizontal = 28.dp)) {
            // As big as fits, up to a size where the face still reads as a video message.
            val side = minOf(maxWidth, maxHeight * 0.62f, 340.dp)
            Box(Modifier.size(side), contentAlignment = Alignment.Center) {
                AndroidView(
                    factory = {
                        PreviewView(it).apply {
                            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            this.controller = controller
                        }
                    },
                    onRelease = { it.controller = null },
                    modifier = Modifier.size(side - 14.dp).clip(CircleShape),
                )
                // How much of the minute is used.
                Canvas(Modifier.size(side)) {
                    val stroke = 5.dp.toPx()
                    drawCircle(Color.White.copy(alpha = 0.16f), radius = size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
                    if (recording != null) {
                        drawArc(
                            Recording_, startAngle = -90f, sweepAngle = 360f * (elapsed / NOTE_MAX_MS).coerceIn(0f, 1f), useCenter = false,
                            topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                }
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            problem?.let {
                Surface(shape = RoundedCornerShape(14.dp), color = Color.Black.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 14.dp)) {
                    Text(it, color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            val inner by animateDpAsState(if (recording != null) 28.dp else 62.dp, label = "noteShutter")
            Box(
                Modifier.size(80.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape)
                    .clickable { if (recording != null) recording?.stop() else start() }
                    .semantics { contentDescription = if (recording != null) "Send video message" else "Record video message" },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(inner).clip(if (recording != null) RoundedCornerShape(8.dp) else CircleShape).background(Recording_))
            }
            Spacer(Modifier.height(12.dp))
            Text(
                if (recording != null) "Tap to send" else "Tap to record, up to a minute",
                color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun CloseButton(modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).clickable(onClick = onClick)
            .semantics { contentDescription = "Close" },
        contentAlignment = Alignment.Center,
    ) { Icon(TalkoraIcons.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp)) }
}
