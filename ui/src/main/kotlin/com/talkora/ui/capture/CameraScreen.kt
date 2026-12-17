package com.talkora.ui.capture

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.components.formatDurationSeconds
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun Context.has(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/**
 * The camera, inside the app. [newFile] makes somewhere to put a photo or video; [onCaptured] gets it. With [onWords]
 * it makes a story: words on a colour can be chosen instead, and the latest photo opens the gallery.
 */
@Composable
fun CameraScreen(
    newFile: (MessageKind) -> Uri,
    startWithVideo: Boolean = false,
    onClose: () -> Unit,
    onWords: (() -> Unit)? = null,
    onCaptured: (Uri, MessageKind) -> Unit,
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.has(Manifest.permission.CAMERA)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (allowed) {
                Viewfinder(newFile, startWithVideo, onClose, onWords, onCaptured)
            } else {
                Column(
                    Modifier.align(Alignment.Center).padding(36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(TalkoraIcons.Camera, contentDescription = null, tint = Color.White, modifier = Modifier.size(42.dp))
                    Text(
                        "Allow the camera to take photos and videos here.", color = Color.White,
                        style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center,
                    )
                    Surface(onClick = { ask.launch(Manifest.permission.CAMERA) }, shape = CircleShape, color = Color.White) {
                        Text("Allow camera", color = Color.Black, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 24.dp, vertical = 14.dp))
                    }
                }
                RoundButton(TalkoraIcons.Close, "Close camera", Modifier.statusBarsPadding().padding(16.dp), onClose)
                if (onWords != null) WordsButton(Modifier.align(Alignment.CenterStart).padding(start = 16.dp), onWords)
            }
        }
    }
}

@SuppressLint("MissingPermission") // Sound is recorded only when the microphone is allowed.
@Composable
private fun Viewfinder(
    newFile: (MessageKind) -> Uri, startWithVideo: Boolean, onClose: () -> Unit, onWords: (() -> Unit)?, onCaptured: (Uri, MessageKind) -> Unit,
) {
    val story = onWords != null
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val main = remember { ContextCompat.getMainExecutor(context) }
    var video by remember { mutableStateOf(startWithVideo) }
    var front by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(ImageCapture.FLASH_MODE_OFF) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var seconds by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val cancelled = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    var pendingTapRecord by remember { mutableStateOf(false) }
    val blink = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }

    val controller = remember {
        LifecycleCameraController(context).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.VIDEO_CAPTURE)
            videoCaptureQualitySelector = QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.FHD))
            isPinchToZoomEnabled = true
            isTapToFocusEnabled = true
        }
    }
    DisposableEffect(owner) {
        runCatching { controller.bindToLifecycle(owner) }.onFailure { problem = "The camera could not be opened." }
        onDispose {
            cancelled.set(true)
            recording?.stop()
            controller.unbind()
        }
    }
    LaunchedEffect(front) {
        val wanted = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { controller.initializationFuture.get() }
            if (controller.hasCamera(wanted)) controller.cameraSelector = wanted
        }
    }
    LaunchedEffect(flash, recording) {
        controller.imageCaptureFlashMode = flash
        if (recording != null) controller.enableTorch(flash == ImageCapture.FLASH_MODE_ON)
    }
    LaunchedEffect(problem) { if (problem != null) { delay(3_000); problem = null } }
    LaunchedEffect(recording) {
        seconds = 0
        while (recording != null) {
            delay(1_000)
            seconds++
        }
    }

    fun photo() {
        if (busy) return
        cancelled.set(false)
        val target = newFile(MessageKind.IMAGE)
        val stream = runCatching { context.contentResolver.openOutputStream(target) }.getOrNull()
            ?: return run { problem = "The photo could not be taken." }
        busy = true
        scope.launch {
            blink.snapTo(0.85f)
            blink.animateTo(0f, tween(220))
        }
        // Tapped before the camera has started: nothing to take yet.
        if (runCatching { controller.takePicture(
            ImageCapture.OutputFileOptions.Builder(stream).build(), main,
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(results: ImageCapture.OutputFileResults) {
                    runCatching { stream.close() }
                    busy = false
                    if (cancelled.get()) {
                        runCatching { context.contentResolver.delete(target, null, null) }
                    } else {
                        onCaptured(target, MessageKind.IMAGE)
                    }
                }

                override fun onError(error: ImageCaptureException) {
                    runCatching { stream.close() }
                    runCatching { context.contentResolver.delete(target, null, null) }
                    busy = false
                    problem = "The photo could not be taken."
                }
            },
        ) }.isFailure) {
            runCatching { stream.close() }
            runCatching { context.contentResolver.delete(target, null, null) }
            busy = false
            problem = "The camera is still starting. Try again."
        }
    }

    fun record() {
        recording?.let {
            it.stop()
            return
        }
        cancelled.set(false)
        val target = newFile(MessageKind.VIDEO)
        val file: ParcelFileDescriptor = runCatching { context.contentResolver.openFileDescriptor(target, "rw") }.getOrNull()
            ?: return run { problem = "The video could not be recorded." }
        controller.enableTorch(flash == ImageCapture.FLASH_MODE_ON)
        recording = runCatching {
            controller.startRecording(
                FileDescriptorOutputOptions.Builder(file).build(), AudioConfig.create(context.has(Manifest.permission.RECORD_AUDIO)), main,
            ) { event ->
                if (event is VideoRecordEvent.Finalize) {
                    recording = null
                    controller.enableTorch(false)
                    runCatching { file.close() }
                    if (cancelled.get()) {
                        runCatching { context.contentResolver.delete(target, null, null) }
                    } else if (event.hasError() && event.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE) {
                        runCatching { context.contentResolver.delete(target, null, null) }
                        problem = "The video could not be recorded."
                    } else {
                        onCaptured(target, MessageKind.VIDEO)
                    }
                }
            }
        }.onFailure {
            runCatching { file.close() }
            runCatching { context.contentResolver.delete(target, null, null) }
            controller.enableTorch(false)
            problem = "The video could not be recorded."
        }.getOrNull()
    }
    val askSound = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val start = pendingTapRecord
        pendingTapRecord = false
        if (start) {
            if (!granted) problem = "Recording without sound — allow microphone access for audio."
            record()
        } else if (!granted) {
            problem = "Recording without sound — allow microphone access for audio."
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            val isVideo = context.contentResolver.getType(uri)?.startsWith("video/") == true
            onCaptured(uri, if (isVideo) MessageKind.VIDEO else MessageKind.IMAGE)
        }
    }
    val recent: RecentMediaViewModel = hiltViewModel()
    val strip by recent.strip.collectAsStateWithLifecycle()
    LaunchedEffect(story) { recent.loadStrip(limit = if (story) 1 else 40) }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = {
                PreviewView(it).apply {
                    implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    scaleType = PreviewView.ScaleType.FILL_CENTER
                    this.controller = controller
                }
            },
            onRelease = { it.controller = null },
            modifier = Modifier.fillMaxSize(),
        )
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = blink.value }.background(Color.Black))

        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp),
            horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(TalkoraIcons.Close, "Close camera", Modifier) {
                cancelled.set(true)
                recording?.stop()
                onClose()
            }
            if (recording != null) {
                Surface(shape = CircleShape, color = Color(0xFFE5383B)) {
                    Text(
                        formatDurationSeconds(seconds), color = Color.White, fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
            val on = flash == ImageCapture.FLASH_MODE_ON
            RoundButton(
                if (on) TalkoraIcons.FlashOn else TalkoraIcons.FlashOff, if (on) "Flash on" else "Flash off", Modifier.popOn(on, 0.7f, onFirst = false),
            ) { flash = if (on) ImageCapture.FLASH_MODE_OFF else ImageCapture.FLASH_MODE_ON }
        }

        if (onWords != null && recording == null) WordsButton(Modifier.align(Alignment.CenterStart).padding(start = 16.dp)) { onWords() }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                .navigationBarsPadding()
                .padding(top = 30.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            problem?.let {
                Text(it, color = Color.White, modifier = Modifier.clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 8.dp))
                Spacer(Modifier.height(10.dp))
            }
            if (!story && recording == null && strip.isNotEmpty()) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 6.dp),
                    modifier = Modifier.fillMaxWidth().height(70.dp),
                ) {
                    items(strip.take(40), key = { it.id }) { item ->
                        MediaThumb(
                            item,
                            Modifier.size(70.dp).clip(RoundedCornerShape(8.dp)).clickable { onCaptured(item.uri, item.kind) },
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 30.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                val latest = strip.firstOrNull()
                if (recording != null) {
                    Spacer(Modifier.size(50.dp))
                } else if (story && latest != null) {
                    // The newest photo, as a way into the gallery.
                    MediaThumb(
                        latest,
                        Modifier.size(50.dp).clip(RoundedCornerShape(12.dp))
                            .border(2.dp, Color.White, RoundedCornerShape(12.dp))
                            .clickable { gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                            .semantics { contentDescription = "Gallery" },
                    )
                } else {
                    RoundButton(TalkoraIcons.Image, "Gallery", Modifier) {
                        gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                    }
                }
                Shutter(
                    video, recording != null,
                    onTap = {
                        if (!video && recording == null) photo()
                        else if (recording != null || context.has(Manifest.permission.RECORD_AUDIO)) record()
                        else {
                            pendingTapRecord = true
                            askSound.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    // In photo mode, holding records a video until let go, as WhatsApp does.
                    onHold = {
                        if (!video && recording == null) {
                            if (context.has(Manifest.permission.RECORD_AUDIO)) record()
                            else {
                                pendingTapRecord = false
                                askSound.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    onRelease = { if (!video && recording != null) record() },
                )
                if (recording != null) {
                    Spacer(Modifier.size(50.dp))
                } else {
                    RoundButton(
                        TalkoraIcons.CameraSwitch, "Switch camera",
                        Modifier.graphicsLayer { rotationZ = turn.value },
                    ) {
                        front = !front
                        scope.launch {
                            turn.snapTo(0f)
                            turn.animateTo(180f, Bounce.soft())
                        }
                    }
                }
            }
            if (!video && recording == null) {
                Text(
                    "Hold for video, tap for photo", color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (story) {
                Text(
                    "STORY", color = Color.White, fontWeight = FontWeight.Bold, letterSpacing = 2.sp,
                    modifier = Modifier.padding(top = 12.dp, bottom = 22.dp),
                )
            } else Row(Modifier.padding(top = if (!video && recording == null) 6.dp else 18.dp, bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(true to "Video", false to "Photo").forEach { (mode, label) ->
                    val chosen = video == mode
                    val interaction = remember { MutableInteractionSource() }
                    val fill by animateColorAsState(if (chosen) Color.White.copy(alpha = 0.24f) else Color.Transparent, tween(160), label = "mode")
                    Surface(
                        onClick = { if (recording == null) video = mode }, interactionSource = interaction, shape = CircleShape,
                        color = fill, modifier = Modifier.pressScale(interaction, 0.92f),
                    ) {
                        Text(
                            label, color = Color.White, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp),
                        )
                    }
                }
            }
        }
    }
}

/** Words on a colour instead of a photo. */
@Composable
private fun WordsButton(modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Aa", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { contentDescription = "Write a story" })
        Text("Create", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun Shutter(video: Boolean, recording: Boolean, onTap: () -> Unit, onHold: () -> Unit, onRelease: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val tap by androidx.compose.runtime.rememberUpdatedState(onTap)
    val hold by androidx.compose.runtime.rememberUpdatedState(onHold)
    val release by androidx.compose.runtime.rememberUpdatedState(onRelease)
    val inner by animateDpAsState(if (recording) 30.dp else 60.dp, Bounce.lively(), label = "shutter")
    val round by animateDpAsState(if (recording) 8.dp else 30.dp, label = "shutterRound")
    val color by animateColorAsState(if (video) Color(0xFFE5383B) else Color.White, tween(180), label = "shutterColor")
    Box(
        Modifier
            .size(78.dp)
            .pressScale(interaction, 0.88f)
            .border(4.dp, Color.White, CircleShape)
            .clip(CircleShape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val press = androidx.compose.foundation.interaction.PressInteraction.Press(down.position)
                    interaction.tryEmit(press)
                    var lifted = false
                    val quick = withTimeoutOrNull(350L) {
                        lifted = waitForUpOrCancellation() != null
                        true
                    }
                    if (quick == true) {
                        interaction.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Release(press))
                        if (lifted) tap()
                    } else {
                        hold()
                        waitForUpOrCancellation()
                        interaction.tryEmit(androidx.compose.foundation.interaction.PressInteraction.Release(press))
                        release()
                    }
                }
            }
            .semantics {
                contentDescription = if (recording) "Stop" else if (video) "Record" else "Take photo"
                onClick { tap(); true }
            },
        contentAlignment = Alignment.Center,
    ) { Box(Modifier.size(inner).clip(RoundedCornerShape(round)).background(color)) }
}

@Composable
private fun RoundButton(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick, interactionSource = interaction, shape = CircleShape, color = Color.Black.copy(alpha = 0.42f),
        modifier = modifier.pressScale(interaction, 0.88f).size(50.dp),
    ) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(23.dp)) }
    }
}
