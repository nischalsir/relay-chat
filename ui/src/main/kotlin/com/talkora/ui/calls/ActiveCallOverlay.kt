package com.talkora.ui.calls

import android.app.Activity
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.CallQuality
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.CallVideoSurfaces
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatDurationSeconds
import com.talkora.ui.components.label
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import kotlin.math.roundToInt

// The call screen's own colours: it is always dark, whatever the app's theme.
private val Ink = Color(0xFF07090D)
private val Glass = Color.White.copy(alpha = 0.10f)
private val GlassEdge = Color.White.copy(alpha = 0.12f)
private val Answer = Color(0xFF2FD07A)
private val Hangup = Color(0xFFF0443E)
private val Amber = Color(0xFFFFB547)
private val Soft = Color.White.copy(alpha = 0.72f)

/**
 * The call, full screen. Each call takes its colour from the other person's photo, blurred behind everything, so no two
 * calls look alike. A voice call is the person, their name and a deck of controls; a video call is their picture
 * edge to edge with controls that step aside after a few seconds (a tap brings them back) and one's own picture in a
 * corner that can be dragged to any other. Sharing the screen says so plainly, with a way to stop right there.
 */
@Composable
fun ActiveCallOverlay(
    call: CallState,
    videoSurfaces: CallVideoSurfaces,
    minimized: Boolean,
    onToggleMinimize: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onEnd: () -> Unit,
    onToggleMic: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
    onCycleAudioRoute: () -> Unit,
    onTurnIntoVideo: () -> Unit = {},
    onSendReaction: (String) -> Unit = {},
    onStartScreenShare: (android.content.Intent) -> Unit = {},
    onStopScreenShare: () -> Unit = {},
) {
    val statusText = rememberCallStatus(call)

    // In the small floating window: the other person, with oneself in a corner.
    val floating by com.talkora.core.contracts.AppWindow.pip.collectAsState()
    if (floating) {
        FloatingWindow(call, videoSurfaces)
        return
    }

    // Shown as a bar across the top of the app instead (CallTopBar).
    if (minimized && call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) return

    // An audio call comes down from the top while the phone is in use; a video call takes the screen. Tapping it opens it.
    val locked = LocalContext.current.isLocked()
    var opened by remember(call.id) { mutableStateOf(false) }
    val neverOpened = !call.outgoing && !call.video && call.connectedAt == null && !opened
    if (!locked && neverOpened && (call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.ENDED)) {
        IncomingCallBanner(call = call, onAccept = onAccept, onDecline = onDecline, onOpen = { opened = true })
        return
    }

    // Back leaves the call running instead of closing the app.
    BackHandler(enabled = call.phase != CallPhase.ENDED) {
        if (call.phase != CallPhase.INCOMING_RINGING) onToggleMinimize()
    }
    LightStatusIcons()

    val live = call.phase == CallPhase.ACTIVE || call.phase == CallPhase.RECONNECTING || call.phase == CallPhase.CONNECTING
    val videoLayout = call.video && live

    // Tapping the small picture swaps it with the big one. While the screen is shared, one's own picture is that
    // screen, so it stays out of the way.
    var swapped by remember(call.id) { mutableStateOf(false) }
    val bothPictures = videoLayout && call.remoteVideoOn && call.cameraOn && !call.screenSharing
    LaunchedEffect(bothPictures) { if (!bothPictures) swapped = false }
    val bigIsMine = !call.screenSharing &&
        (bothPictures && swapped || (videoLayout && call.cameraOn && !call.remoteVideoOn && call.phase == CallPhase.ACTIVE))
    val bigPicture = videoLayout && (call.remoteVideoOn || bigIsMine)

    // Over a picture the controls step aside after a while; a tap anywhere brings them back.
    var chromeShown by remember(call.id) { mutableStateOf(true) }
    var touchedAt by remember(call.id) { mutableLongStateOf(0L) }
    var reactionsOpen by remember(call.id) { mutableStateOf(false) }
    LaunchedEffect(bigPicture, chromeShown, touchedAt, reactionsOpen, call.phase) {
        if (!bigPicture) {
            chromeShown = true
        } else if (chromeShown && !reactionsOpen && call.phase == CallPhase.ACTIVE) {
            delay(CHROME_MS)
            chromeShown = false
        }
    }
    val touch = { touchedAt = System.currentTimeMillis(); chromeShown = true }

    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            .background(Ink)
            // Touches must not reach what is behind the call; over a picture, a tap shows or hides the controls.
            .clickable(interactionSource = null, indication = null) {
                if (bigPicture) {
                    if (chromeShown) chromeShown = false else touch()
                    reactionsOpen = false
                }
            },
    ) {
        if (bigPicture) {
            androidx.compose.runtime.key(bigIsMine) {
                AndroidView(
                    factory = { ctx -> if (bigIsMine) videoSurfaces.createLocalView(ctx) else videoSurfaces.createRemoteView(ctx) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            val scrims by animateFloatAsState(if (chromeShown) 1f else 0f, tween(TalkoraMotion.STANDARD_MS), label = "scrims")
            Box(
                Modifier.fillMaxWidth().height(170.dp).align(Alignment.TopCenter).alpha(scrims)
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent))),
            )
            Box(
                Modifier.fillMaxWidth().height(240.dp).align(Alignment.BottomCenter).alpha(scrims)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)))),
            )
        } else {
            PersonBackdrop(call)
            PersonStage(call, statusText, Modifier.align(Alignment.Center))
        }

        // Top: leave (the call keeps going), the encryption note or who and how long, and the camera flip.
        AnimatedVisibility(
            visible = chromeShown,
            enter = fadeIn(tween(TalkoraMotion.STANDARD_MS)) + slideInVertically { -it / 3 },
            exit = fadeOut(tween(TalkoraMotion.STANDARD_MS)) + slideOutVertically { -it / 3 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            TopRow(
                call = call,
                statusText = statusText,
                overPicture = bigPicture,
                onMinimize = onToggleMinimize,
                onSwitchCamera = { touch(); onSwitchCamera() },
            )
        }

        if (call.phase == CallPhase.RECONNECTING) {
            ReconnectingChip(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 70.dp))
        }

        // Sharing one's screen: said plainly, with a way to stop.
        if (call.screenSharing && live) {
            SharingCard(
                onStop = onStopScreenShare,
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = if (chromeShown) 76.dp else 18.dp, start = 20.dp, end = 20.dp),
            )
        }

        ReactionBurst(call, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 190.dp))

        // One's own picture (or theirs, after a swap) in a corner.
        val smallIsMine = !bigIsMine && call.cameraOn && !call.screenSharing
        val smallIsTheirs = bigIsMine && call.remoteVideoOn
        if (videoLayout && (smallIsMine || smallIsTheirs)) {
            CornerPicture(
                containerSize = containerSize,
                mine = smallIsMine,
                micMuted = call.micMuted && smallIsMine,
                canSwap = bothPictures,
                onSwap = { swapped = !swapped; touch() },
                videoSurfaces = videoSurfaces,
                chromeShown = chromeShown,
            )
        }

        // Bottom: what one can do.
        val context = LocalContext.current
        val screenShareLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
        ) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) onStartScreenShare(data)
        }
        val shareScreen = {
            touch()
            if (call.screenSharing) {
                onStopScreenShare()
            } else {
                val manager = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as? android.media.projection.MediaProjectionManager
                manager?.let { runCatching { screenShareLauncher.launch(it.createScreenCaptureIntent()) } }
            }
            Unit
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when {
                call.phase == CallPhase.INCOMING_RINGING -> AnswerRow(call, onAccept = onAccept, onDecline = onDecline)
                call.phase == CallPhase.ENDED -> Spacer(Modifier.height(1.dp))
                videoLayout -> AnimatedVisibility(
                    visible = chromeShown,
                    enter = fadeIn(tween(TalkoraMotion.STANDARD_MS)) + slideInVertically { it / 3 },
                    exit = fadeOut(tween(TalkoraMotion.STANDARD_MS)) + slideOutVertically { it / 3 },
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AnimatedVisibility(
                            visible = reactionsOpen && call.phase == CallPhase.ACTIVE,
                            enter = fadeIn(tween(TalkoraMotion.FAST_MS)) + scaleIn(initialScale = 0.85f),
                            exit = fadeOut(tween(TalkoraMotion.FAST_MS)) + scaleOut(targetScale = 0.85f),
                        ) {
                            ReactionTray(onPick = { emoji -> onSendReaction(emoji); reactionsOpen = false; touch() })
                        }
                        Spacer(Modifier.height(12.dp))
                        VideoBar(
                            call = call,
                            reactionsOpen = reactionsOpen,
                            onToggleCamera = { touch(); onToggleCamera() },
                            onToggleMic = { touch(); onToggleMic() },
                            onShareScreen = shareScreen,
                            onReactions = { touch(); reactionsOpen = !reactionsOpen },
                            onEnd = onEnd,
                        )
                    }
                }
                else -> VoiceDeck(
                    call = call,
                    onCycleAudioRoute = onCycleAudioRoute,
                    onToggleMic = onToggleMic,
                    onTurnIntoVideo = onTurnIntoVideo,
                    onToggleCamera = onToggleCamera,
                    onShareScreen = shareScreen,
                    onEnd = onEnd,
                )
            }
        }
    }
}

private const val CHROME_MS = 4_500L

// Backdrop and the person ------------------------------------------------------------------------------------------

/** The other person's photo, blurred to colour, under a dark veil; or their own colour when there is no photo. */
@Composable
private fun BoxScope.PersonBackdrop(call: CallState) {
    val hue = remember(call.peer.displayName) { ((call.peer.displayName.hashCode() and 0x7fffffff) % 360).toFloat() }
    val tint = remember(hue) { Color.hsv(hue, 0.55f, 0.42f) }
    val drift = rememberInfiniteTransition(label = "drift")
    val t by drift.animateFloat(0f, 1f, infiniteRepeatable(tween(14_000, easing = LinearEasing), RepeatMode.Reverse), label = "t")
    // Colour first, so there is never a flash of black while the photo loads.
    Box(
        Modifier.matchParentSize().drawBehind {
            drawRect(Ink)
            drawCircle(
                Brush.radialGradient(listOf(tint.copy(alpha = 0.85f), Color.Transparent), center = Offset(size.width * (0.2f + 0.6f * t), size.height * 0.28f), radius = size.width * 1.1f),
                radius = size.width * 1.1f, center = Offset(size.width * (0.2f + 0.6f * t), size.height * 0.28f),
            )
            drawCircle(
                Brush.radialGradient(listOf(tint.copy(alpha = 0.45f), Color.Transparent), center = Offset(size.width * (0.9f - 0.5f * t), size.height * 0.85f), radius = size.width),
                radius = size.width, center = Offset(size.width * (0.9f - 0.5f * t), size.height * 0.85f),
            )
        },
    )
    val photo = call.peer.photo
    if (photo != null) {
        val blurs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        AsyncImage(
            model = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.matchParentSize().scale(1.25f)
                .then(if (blurs) Modifier.blur(70.dp) else Modifier)
                .alpha(if (blurs) 0.62f else 0.22f),
        )
    }
    Box(
        Modifier.matchParentSize().background(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.30f),
                0.45f to Color.Black.copy(alpha = 0.18f),
                1f to Color.Black.copy(alpha = 0.86f),
            ),
        ),
    )
}

/** The big picture of the person, their name, and how the call is going. */
@Composable
private fun PersonStage(call: CallState, statusText: String, modifier: Modifier = Modifier) {
    val ringing = call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.OUTGOING_RINGING || call.phase == CallPhase.CONNECTING
    Column(modifier.padding(horizontal = 28.dp).padding(bottom = 120.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(260.dp)) {
            if (ringing) RingWaves(Modifier.matchParentSize()) else if (call.phase == CallPhase.ACTIVE && !call.micMuted) Breath(Modifier.matchParentSize())
            Box(
                Modifier.size(156.dp).border(BorderStroke(1.5.dp, Color.White.copy(alpha = 0.22f)), CircleShape).padding(5.dp),
            ) {
                TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 146.dp)
            }
            if (call.micMuted && call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) {
                Box(
                    Modifier.align(Alignment.Center).offset(x = 54.dp, y = 54.dp).size(38.dp).clip(CircleShape)
                        .background(Color.White).border(3.dp, Ink.copy(alpha = 0.6f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TalkoraIcons.MicOff, contentDescription = "Your microphone is off", tint = Ink, modifier = Modifier.size(18.dp))
                }
            }
        }
        Text(
            text = call.peer.displayName,
            color = Color.White,
            fontSize = 34.sp,
            lineHeight = 38.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.6).sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        StatusLine(call, statusText)
        if (call.video && call.phase == CallPhase.ACTIVE && !call.remoteVideoOn) {
            Spacer(Modifier.height(8.dp))
            Text("Their camera is off", style = MaterialTheme.typography.bodyMedium, color = Soft)
        }
    }
}

/** Ringing: waves leave the picture, one after another. */
@Composable
private fun RingWaves(modifier: Modifier) {
    val waves = rememberInfiniteTransition(label = "waves")
    val p by waves.animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = LinearEasing)), label = "p")
    Box(
        modifier.drawBehind {
            val inner = 78.dp.toPx()
            val outer = size.minDimension / 2f
            for (i in 0 until 3) {
                val f = (p + i / 3f) % 1f
                val r = inner + (outer - inner) * f
                drawCircle(Color.White.copy(alpha = 0.32f * (1f - f)), radius = r, style = Stroke(width = 1.5.dp.toPx()))
            }
        },
    )
}

/** Talking: a slow glow round the picture. */
@Composable
private fun Breath(modifier: Modifier) {
    val breath = rememberInfiniteTransition(label = "breath")
    val p by breath.animateFloat(0f, 1f, infiniteRepeatable(tween(2_600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "p")
    Box(
        modifier.drawBehind {
            val r = 82.dp.toPx() + 14.dp.toPx() * p
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), radius = r * 1.25f), radius = r * 1.25f)
        },
    )
}

@Composable
private fun StatusLine(call: CallState, statusText: String) {
    val tnum = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum", letterSpacing = 0.4.sp)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (call.phase == CallPhase.OUTGOING_RINGING || call.phase == CallPhase.CONNECTING) {
            Text(statusText.trimEnd('.', '…'), style = tnum, color = Soft)
            Dots()
        } else {
            Text(
                statusText,
                style = tnum,
                color = when (call.phase) {
                    CallPhase.RECONNECTING -> Amber
                    else -> Soft
                },
            )
            if (call.phase == CallPhase.ACTIVE) QualityBars(call.quality)
        }
    }
}

@Composable
private fun Dots() {
    val dots = rememberInfiniteTransition(label = "dots")
    val p by dots.animateFloat(0f, 3f, infiniteRepeatable(tween(1_200, easing = LinearEasing)), label = "p")
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) {
        repeat(3) { i ->
            val lit = p.toInt() == i
            Box(Modifier.size(5.dp).clip(CircleShape).background(Color.White.copy(alpha = if (lit) 0.9f else 0.3f)))
        }
    }
}

@Composable
private fun QualityBars(quality: CallQuality) {
    val (bars, tint) = when (quality) {
        CallQuality.GOOD -> 3 to Answer
        CallQuality.FAIR -> 2 to Amber
        CallQuality.POOR -> 1 to Hangup
        CallQuality.UNKNOWN -> return
    }
    val said = when (quality) { CallQuality.GOOD -> "Good connection"; CallQuality.FAIR -> "Fair connection"; else -> "Weak connection" }
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier.semantics { contentDescription = said },
    ) {
        listOf(6.dp, 9.dp, 12.dp).forEachIndexed { i, h ->
            Box(Modifier.width(3.dp).height(h).clip(RoundedCornerShape(1.5.dp)).background(if (i < bars) tint else Color.White.copy(alpha = 0.25f)))
        }
    }
}

// Top --------------------------------------------------------------------------------------------------------------

@Composable
private fun TopRow(call: CallState, statusText: String, overPicture: Boolean, onMinimize: () -> Unit, onSwitchCamera: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) {
            GlassCircle(TalkoraIcons.ChevronDown, "Minimize call", onMinimize)
        } else {
            Spacer(Modifier.size(44.dp))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (overPicture) {
                // Over their picture the name moves up here.
                Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.32f), border = BorderStroke(1.dp, GlassEdge)) {
                    Row(
                        Modifier.padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 26.dp)
                        Text(
                            call.peer.displayName, color = Color.White, style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 150.dp),
                        )
                        Text(
                            statusText, color = if (call.phase == CallPhase.RECONNECTING) Amber else Soft,
                            style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"), maxLines = 1,
                        )
                        if (call.phase == CallPhase.ACTIVE) QualityBars(call.quality)
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.semantics(mergeDescendants = true) {},
                ) {
                    Icon(TalkoraIcons.Lock, contentDescription = null, tint = Soft, modifier = Modifier.size(13.dp))
                    Text(
                        if (call.video) "Relay video · end-to-end encrypted" else "Relay call · end-to-end encrypted",
                        color = Soft, style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
        if (call.video && call.cameraOn && !call.screenSharing && call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) {
            GlassCircle(TalkoraIcons.CameraSwitch, "Switch camera", onSwitchCamera)
        } else {
            Spacer(Modifier.size(44.dp))
        }
    }
}

@Composable
private fun ReconnectingChip(modifier: Modifier) {
    val pulse = rememberInfiniteTransition(label = "reconnect")
    val a by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "a")
    Surface(modifier = modifier, shape = CircleShape, color = Color.Black.copy(alpha = 0.5f), border = BorderStroke(1.dp, Amber.copy(alpha = 0.4f))) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(Amber))
            Text("Reconnecting · hold on", color = Amber, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun SharingCard(onStop: () -> Unit, modifier: Modifier) {
    val pulse = rememberInfiniteTransition(label = "sharing")
    val a by pulse.animateFloat(0.4f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Surface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), color = Color(0xE6101319), border = BorderStroke(1.dp, GlassEdge)) {
        Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Hangup.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.ScreenShare, contentDescription = null, tint = Hangup, modifier = Modifier.size(20.dp))
                Box(Modifier.align(Alignment.TopEnd).padding(5.dp).size(7.dp).alpha(a).clip(CircleShape).background(Hangup))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("You're sharing your screen", color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("They see everything on it, notifications too", color = Soft, style = MaterialTheme.typography.bodySmall)
            }
            Surface(onClick = onStop, shape = CircleShape, color = Hangup) {
                Text(
                    "Stop", color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                )
            }
        }
    }
}

// Bottom: voice ----------------------------------------------------------------------------------------------------

/** A voice call's controls: a row of square keys on frosted glass, and a wide red bar to hang up. */
@Composable
private fun VoiceDeck(
    call: CallState,
    onCycleAudioRoute: () -> Unit,
    onToggleMic: () -> Unit,
    onTurnIntoVideo: () -> Unit,
    onToggleCamera: () -> Unit,
    onShareScreen: () -> Unit,
    onEnd: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(34.dp),
        color = Color.Black.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, GlassEdge),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                val (routeIcon, routeLabel) = routeLook(call.audioRoute)
                DeckKey(routeIcon, routeLabel, on = call.audioRoute == AudioRoute.SPEAKER, onClick = onCycleAudioRoute)
                DeckKey(
                    if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic,
                    if (call.micMuted) "Unmute" else "Mute",
                    on = call.micMuted,
                    onClick = onToggleMic,
                )
                if (call.video) {
                    DeckKey(if (call.cameraOn) TalkoraIcons.Video else TalkoraIcons.VideoOff, "Camera", on = !call.cameraOn, onClick = onToggleCamera)
                } else {
                    DeckKey(
                        TalkoraIcons.Video, "Video",
                        on = false,
                        enabled = call.canAddVideo && call.phase == CallPhase.ACTIVE,
                        onClick = onTurnIntoVideo,
                    )
                }
                if (call.video) {
                    DeckKey(
                        if (call.screenSharing) TalkoraIcons.ScreenShareOff else TalkoraIcons.ScreenShare,
                        if (call.screenSharing) "Stop share" else "Share",
                        on = call.screenSharing,
                        enabled = call.phase == CallPhase.ACTIVE,
                        onClick = onShareScreen,
                    )
                }
            }
            EndBar(onEnd)
        }
    }
}

private fun routeLook(route: AudioRoute): Pair<ImageVector, String> = when (route) {
    AudioRoute.SPEAKER -> TalkoraIcons.Speaker to "Speaker"
    AudioRoute.BLUETOOTH -> TalkoraIcons.Bluetooth to "Bluetooth"
    AudioRoute.WIRED -> TalkoraIcons.Headphones to "Headset"
    AudioRoute.EARPIECE -> TalkoraIcons.Ear to "Phone"
}

@Composable
private fun DeckKey(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val press = remember { MutableInteractionSource() }
    val fill by animateFloatAsState(if (on) 1f else 0f, tween(TalkoraMotion.FAST_MS), label = "fill")
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp), modifier = Modifier.alpha(if (enabled) 1f else 0.38f)) {
        Surface(
            onClick = onClick,
            enabled = enabled,
            interactionSource = press,
            shape = RoundedCornerShape(22.dp),
            color = androidx.compose.ui.graphics.lerp(Glass, Color.White, fill),
            border = BorderStroke(1.dp, GlassEdge),
            modifier = Modifier.pressScale(press, pressedScale = 0.92f).size(64.dp).semantics { contentDescription = label },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = androidx.compose.ui.graphics.lerp(Color.White, Ink, fill), modifier = Modifier.size(25.dp))
            }
        }
        Text(label, color = Soft, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

@Composable
private fun EndBar(onEnd: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onEnd,
        interactionSource = press,
        shape = RoundedCornerShape(24.dp),
        color = Hangup,
        modifier = Modifier.pressScale(press, pressedScale = 0.97f).fillMaxWidth().height(60.dp).semantics { contentDescription = "End call" },
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.PhoneHangup, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(10.dp))
            Text("End", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
    }
}

// Bottom: ringing --------------------------------------------------------------------------------------------------

/** Decline and answer, far apart so neither is pressed by mistake; answer glows. */
@Composable
private fun AnswerRow(call: CallState, onAccept: () -> Unit, onDecline: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 26.dp, vertical = 18.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        BigRound(TalkoraIcons.PhoneHangup, "Decline", Hangup, glow = false, onClick = onDecline)
        BigRound(if (call.video) TalkoraIcons.Video else TalkoraIcons.Phone, "Answer", Answer, glow = true, onClick = onAccept)
    }
}

@Composable
private fun BigRound(icon: ImageVector, label: String, color: Color, glow: Boolean, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    val halo = rememberInfiniteTransition(label = "halo")
    val p by halo.animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearEasing)), label = "p")
    val wiggle by halo.animateFloat(-1f, 1f, infiniteRepeatable(tween(140), RepeatMode.Reverse), label = "w")
    val ringPhase = (p * 1_600 % 1_600) / 1_600f
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(104.dp)) {
            if (glow) {
                Box(
                    Modifier.matchParentSize().drawBehind {
                        val r = 39.dp.toPx() + (size.minDimension / 2f - 39.dp.toPx()) * ringPhase
                        drawCircle(color.copy(alpha = 0.45f * (1f - ringPhase)), radius = r)
                    },
                )
            }
            Surface(
                onClick = onClick,
                interactionSource = press,
                shape = CircleShape,
                color = color,
                modifier = Modifier.pressScale(press, pressedScale = 0.9f).size(78.dp).semantics { contentDescription = label },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    // The answer phone shakes a little, the way a ringing phone does.
                    val shake = if (glow && p < 0.35f) wiggle * 12f else 0f
                    Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp).graphicsLayer { rotationZ = shake })
                }
            }
        }
        Text(label, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
    }
}

// Bottom: video ----------------------------------------------------------------------------------------------------

/** A video call's controls: one floating bar of round keys over the picture. */
@Composable
private fun VideoBar(
    call: CallState,
    reactionsOpen: Boolean,
    onToggleCamera: () -> Unit,
    onToggleMic: () -> Unit,
    onShareScreen: () -> Unit,
    onReactions: () -> Unit,
    onEnd: () -> Unit,
) {
    Surface(shape = CircleShape, color = Color(0xB3111419), border = BorderStroke(1.dp, GlassEdge)) {
        Row(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BarKey(if (call.cameraOn) TalkoraIcons.Video else TalkoraIcons.VideoOff, if (call.cameraOn) "Turn camera off" else "Turn camera on", on = !call.cameraOn, onClick = onToggleCamera)
            BarKey(if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic, if (call.micMuted) "Unmute" else "Mute", on = call.micMuted, onClick = onToggleMic)
            BarKey(
                if (call.screenSharing) TalkoraIcons.ScreenShareOff else TalkoraIcons.ScreenShare,
                if (call.screenSharing) "Stop sharing screen" else "Share screen",
                on = call.screenSharing,
                enabled = call.phase == CallPhase.ACTIVE,
                onClick = onShareScreen,
            )
            BarKey(TalkoraIcons.Smile, "Reactions", on = reactionsOpen, enabled = call.phase == CallPhase.ACTIVE, onClick = onReactions)
            val press = remember { MutableInteractionSource() }
            Surface(
                onClick = onEnd,
                interactionSource = press,
                shape = CircleShape,
                color = Hangup,
                modifier = Modifier.pressScale(press, pressedScale = 0.9f).width(72.dp).height(54.dp).semantics { contentDescription = "End call" },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.PhoneHangup, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun BarKey(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit, enabled: Boolean = true) {
    val press = remember { MutableInteractionSource() }
    val fill by animateFloatAsState(if (on) 1f else 0f, tween(TalkoraMotion.FAST_MS), label = "fill")
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = press,
        shape = CircleShape,
        color = androidx.compose.ui.graphics.lerp(Color.White.copy(alpha = 0.12f), Color.White, fill),
        modifier = Modifier.pressScale(press, pressedScale = 0.9f).size(54.dp).alpha(if (enabled) 1f else 0.38f).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = androidx.compose.ui.graphics.lerp(Color.White, Ink, fill), modifier = Modifier.size(23.dp))
        }
    }
}

@Composable
private fun ReactionTray(onPick: (String) -> Unit) {
    Surface(shape = CircleShape, color = Color(0xD9111419), border = BorderStroke(1.dp, GlassEdge)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf("👍", "❤️", "😂", "😮", "🔥", "👏").forEach { emoji ->
                val press = remember { MutableInteractionSource() }
                Box(
                    Modifier.pressScale(press, pressedScale = 0.8f).size(46.dp).clip(CircleShape)
                        .clickable(interactionSource = press, indication = null) { onPick(emoji) }
                        .semantics { contentDescription = "Send $emoji" },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(emoji, fontSize = 26.sp)
                }
            }
        }
    }
}

/** A reaction, from either side, floats up and fades. */
@Composable
private fun ReactionBurst(call: CallState, modifier: Modifier) {
    val reaction = call.lastReaction ?: return
    if (call.phase != CallPhase.ACTIVE) return
    var shown by remember(reaction.id) { mutableStateOf(true) }
    val burst = remember(reaction.id) { Animatable(0f) }
    LaunchedEffect(reaction.id) {
        burst.animateTo(1f, tween(1_400, easing = FastOutSlowInEasing))
        shown = false
    }
    if (!shown) return
    val p = burst.value
    Text(
        text = reaction.emoji,
        fontSize = 64.sp,
        modifier = modifier
            .offset { IntOffset((kotlin.math.sin(p * 6f) * 24f).roundToInt(), (-p * 320f).roundToInt()) }
            .graphicsLayer {
                val grow = if (p < 0.2f) 0.6f + p * 2f else 1f
                scaleX = grow
                scaleY = grow
                alpha = (1f - p).coerceIn(0f, 1f)
            },
    )
}

// One's own picture ------------------------------------------------------------------------------------------------

/** The small picture: dragged anywhere, it settles in the nearest corner. */
@Composable
private fun BoxScope.CornerPicture(
    containerSize: IntSize,
    mine: Boolean,
    micMuted: Boolean,
    canSwap: Boolean,
    onSwap: () -> Unit,
    videoSurfaces: CallVideoSurfaces,
    chromeShown: Boolean,
) {
    val density = LocalDensity.current
    val w = 112.dp
    val h = 160.dp
    val margin = with(density) { 14.dp.toPx() }
    val top = with(density) { (if (chromeShown) 70.dp else 16.dp).toPx() }
    val bottom = with(density) { (if (chromeShown) 118.dp else 24.dp).toPx() }
    val wPx = with(density) { w.toPx() }
    val hPx = with(density) { h.toPx() }
    // Corners as offsets from the top-left of the screen (status bar included).
    val statusTop = with(density) { WindowInsets.statusBars.getTop(this).toFloat() }
    val navBottom = with(density) { WindowInsets.navigationBars.getBottom(this).toFloat() }
    val left = margin
    val right = (containerSize.width - wPx - margin).coerceAtLeast(margin)
    val upper = statusTop + top
    val lower = (containerSize.height - navBottom - hPx - bottom).coerceAtLeast(upper)
    var corner by remember { mutableIntStateOf(1) } // 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right
    val x = remember { Animatable(0f) }
    val y = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var placed by remember { mutableStateOf(false) }
    fun targetX() = if (corner % 2 == 0) left else right
    fun targetY() = if (corner < 2) upper else lower
    LaunchedEffect(containerSize, upper, lower) {
        if (containerSize == IntSize.Zero) return@LaunchedEffect
        if (!placed) {
            x.snapTo(targetX()); y.snapTo(targetY()); placed = true
        } else {
            launch { x.animateTo(targetX(), TalkoraMotion.standardSpring()) }
            launch { y.animateTo(targetY(), TalkoraMotion.standardSpring()) }
        }
    }
    if (!placed) return
    Box(
        Modifier
            .offset { IntOffset(x.value.roundToInt(), y.value.roundToInt()) }
            .size(w, h)
            .graphicsLayer { shadowElevation = 18f; shape = RoundedCornerShape(20.dp); clip = true }
            .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)), RoundedCornerShape(20.dp))
            .background(Color.Black)
            .pointerInput(containerSize, upper, lower) {
                detectDragGestures(
                    onDragEnd = {
                        val cx = x.value + wPx / 2f
                        val cy = y.value + hPx / 2f
                        corner = (if (cx < containerSize.width / 2f) 0 else 1) + (if (cy < containerSize.height / 2f) 0 else 2)
                        scope.launch { x.animateTo(targetX(), TalkoraMotion.standardSpring()) }
                        scope.launch { y.animateTo(targetY(), TalkoraMotion.standardSpring()) }
                    },
                ) { change, drag ->
                    change.consume()
                    scope.launch {
                        x.snapTo((x.value + drag.x).coerceIn(0f, containerSize.width - wPx))
                        y.snapTo((y.value + drag.y).coerceIn(0f, containerSize.height - hPx))
                    }
                }
            },
    ) {
        androidx.compose.runtime.key(mine) {
            AndroidView(
                factory = { ctx -> if (mine) videoSurfaces.createLocalView(ctx, small = true) else videoSurfaces.createRemoteView(ctx, small = true) },
                onRelease = { view -> videoSurfaces.release(view) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (micMuted) {
            Box(
                Modifier.align(Alignment.BottomStart).padding(8.dp).size(26.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(TalkoraIcons.MicOff, contentDescription = "Your microphone is off", tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }
        // Above the video surface, which would otherwise take the tap.
        if (canSwap) {
            Box(
                Modifier.fillMaxSize()
                    .semantics { contentDescription = "Swap pictures" }
                    .clickable(interactionSource = null, indication = null, onClick = onSwap),
            )
        }
    }
}

@Composable
private fun FloatingWindow(call: CallState, videoSurfaces: CallVideoSurfaces) {
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        if (call.video && call.remoteVideoOn) {
            AndroidView(
                factory = { ctx -> videoSurfaces.createRemoteView(ctx) },
                onRelease = { view -> videoSurfaces.release(view) },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PersonBackdrop(call)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 56.dp)
                Spacer(Modifier.height(6.dp))
                Text(call.peer.displayName, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
            }
        }
        if (call.video && call.cameraOn && !call.screenSharing) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(6.dp).fillMaxWidth(0.34f).aspectRatio(3f / 4f)
                    .clip(RoundedCornerShape(10.dp)).background(Color.Black),
            ) {
                AndroidView(
                    factory = { ctx -> videoSurfaces.createLocalView(ctx, small = true) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@Composable
private fun GlassCircle(icon: ImageVector, label: String, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = press,
        shape = CircleShape,
        color = Color.Black.copy(alpha = 0.28f),
        border = BorderStroke(1.dp, GlassEdge),
        modifier = Modifier.pressScale(press, pressedScale = 0.9f).size(44.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

// Shared with the rest of the app ----------------------------------------------------------------------------------

/** The call screen is dark. Uses a ref-count and restores against the active theme so minimizing never corrupts light mode. */
private var lightStatusHolders = 0

@Composable
internal fun LightStatusIcons() {
    val view = LocalView.current
    val lightBackground = TalkoraTheme.colors.background.luminance() > 0.5f
    val latestLightBg by androidx.compose.runtime.rememberUpdatedState(lightBackground)
    DisposableEffect(view) {
        val window = generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }
            .filterIsInstance<Activity>()
            .firstOrNull()?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        lightStatusHolders++
        bars?.isAppearanceLightStatusBars = false
        onDispose {
            lightStatusHolders = (lightStatusHolders - 1).coerceAtLeast(0)
            if (lightStatusHolders == 0) {
                bars?.isAppearanceLightStatusBars = latestLightBg
            }
        }
    }
}

/** An audio call arriving while the phone is in use: a card from the top, answerable right there. */
@Composable
private fun IncomingCallBanner(call: CallState, onAccept: () -> Unit, onDecline: () -> Unit, onOpen: () -> Unit) {
    val pulse = rememberInfiniteTransition(label = "banner")
    val p by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = LinearEasing)), label = "p")
    Box(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color(0xF20D1016),
            border = BorderStroke(1.dp, GlassEdge),
            shadowElevation = 16.dp,
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Open call" },
        ) {
            Row(Modifier.padding(start = 12.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(56.dp)) {
                    if (call.phase == CallPhase.INCOMING_RINGING) {
                        Box(
                            Modifier.matchParentSize().drawBehind {
                                drawCircle(Answer.copy(alpha = 0.5f * (1f - p)), radius = 23.dp.toPx() + 5.dp.toPx() * p, style = Stroke(2.dp.toPx()))
                            },
                        )
                    }
                    TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 46.dp)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        call.peer.displayName, color = Color.White, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (call.phase == CallPhase.INCOMING_RINGING) "Relay call" else rememberCallStatus(call),
                        color = Soft, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                    )
                }
                if (call.phase == CallPhase.INCOMING_RINGING) {
                    BannerKey(TalkoraIcons.PhoneHangup, "Decline", Hangup, onDecline)
                    Spacer(Modifier.width(10.dp))
                    BannerKey(TalkoraIcons.Phone, "Answer", Answer, onAccept)
                }
            }
        }
    }
}

@Composable
private fun BannerKey(icon: ImageVector, label: String, color: Color, onClick: () -> Unit) {
    val press = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick, interactionSource = press, shape = CircleShape, color = color,
        modifier = Modifier.pressScale(press, pressedScale = 0.9f).size(48.dp).semantics { contentDescription = label },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        }
    }
}

/** The call going on now, for screens that mention it (the chat list). */
val LocalActiveCall = androidx.compose.runtime.compositionLocalOf<CallState?> { null }

/** "Ringing", the time so far, and so on; it ticks while the call is on. */
@Composable
internal fun rememberCallStatus(call: CallState): String {
    var elapsedSeconds by remember(call.id, call.connectedAt) {
        mutableIntStateOf(
            call.connectedAt?.let { Duration.between(it, Instant.now()).seconds.toInt().coerceAtLeast(0) } ?: 0,
        )
    }
    LaunchedEffect(call.id, call.connectedAt, call.phase) {
        val start = call.connectedAt ?: return@LaunchedEffect
        while (call.phase == CallPhase.ACTIVE || call.phase == CallPhase.RECONNECTING) {
            elapsedSeconds = Duration.between(start, Instant.now()).seconds.toInt().coerceAtLeast(0)
            delay(1_000)
        }
    }
    return when (call.phase) {
        CallPhase.INCOMING_RINGING -> if (call.video) "Incoming video call" else "Incoming call"
        CallPhase.OUTGOING_RINGING -> "Ringing"
        CallPhase.CONNECTING -> "Connecting"
        CallPhase.ACTIVE -> formatDurationSeconds(elapsedSeconds)
        CallPhase.RECONNECTING -> "Reconnecting"
        CallPhase.ENDED -> call.outcome?.let { "Call ${it.label(call.outgoing).lowercase()}" } ?: "Call ended"
    }
}

/**
 * While a call goes on behind the app: a slim bar across the top, above everything, that pushes the screen down.
 * A live dot, who and how long (a tap opens the call), then mute and end.
 */
@Composable
fun CallTopBar(call: CallState, onOpen: () -> Unit, onToggleMic: () -> Unit, onEnd: () -> Unit) {
    LightStatusIcons()
    val status = rememberCallStatus(call)
    val reconnecting = call.phase == CallPhase.RECONNECTING
    val tone = if (reconnecting) Amber else Answer
    val pulse = rememberInfiniteTransition(label = "live")
    val a by pulse.animateFloat(0.35f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "a")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.horizontalGradient(listOf(Color(0xFF0B1A12), Color(0xFF0C1016))))
            .statusBarsPadding()
            .padding(start = 14.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpen)
                .padding(vertical = 8.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Open call with ${call.peer.displayName}, $status" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(tone))
            Spacer(Modifier.width(10.dp))
            TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 24.dp)
            Spacer(Modifier.width(8.dp))
            Text(
                call.peer.displayName, color = Color.White, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
            )
            Text(
                "  $status", color = tone, style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"), maxLines = 1,
            )
        }
        Surface(
            onClick = onToggleMic, shape = CircleShape,
            color = if (call.micMuted) Color.White else Color.White.copy(alpha = 0.10f),
            modifier = Modifier.size(38.dp).semantics { contentDescription = if (call.micMuted) "Unmute" else "Mute" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic, contentDescription = null,
                    tint = if (call.micMuted) Ink else Color.White, modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onEnd, shape = CircleShape, color = Hangup,
            modifier = Modifier.width(52.dp).height(38.dp).semantics { contentDescription = "End call" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.PhoneHangup, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}
