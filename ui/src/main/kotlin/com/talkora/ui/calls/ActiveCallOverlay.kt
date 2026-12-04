package com.talkora.ui.calls

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.runtime.collectAsState
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.CallVideoSurfaces
import com.talkora.ui.components.SoftCircleIconButton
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

/**
 * Full-screen Audio & Video call overlay driven live by CallManager.current.
 * Supports Incoming Ringing, Outgoing Ringing, Connecting/Reconnecting, Active Audio,
 * Active Video (RemoteVideo + draggable LocalVideo PiP), and Ended states.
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
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (call.video && call.remoteVideoOn) {
                AndroidView(
                    factory = { ctx -> videoSurfaces.createRemoteView(ctx) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(call.peer.displayName, color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
            if (call.video && call.cameraOn) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .fillMaxWidth(0.34f)
                        .aspectRatio(3f / 4f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.Black),
                ) {
                    AndroidView(
                        factory = { ctx -> videoSurfaces.createLocalView(ctx, small = true) },
                        onRelease = { view -> videoSurfaces.release(view) },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        return
    }

    // Shown as a bar across the top of the app instead (CallTopBar).
    if (minimized && call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) return

    // An audio call comes down from the top while the phone is in use; a video call takes the screen. Tapping it opens it.
    val locked = LocalContext.current.isLocked()
    var opened by remember(call.id) { mutableStateOf(false) }
    val neverOpened = !call.outgoing && !call.video && call.connectedAt == null && !opened
    if (!locked && neverOpened && (call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.ENDED)) {
        IncomingCallBanner(call = call, statusText = statusText, onAccept = onAccept, onDecline = onDecline, onOpen = { opened = true })
        return
    }

    // Back leaves the call running instead of closing the app.
    BackHandler(enabled = call.phase != CallPhase.ENDED) {
        if (call.phase != CallPhase.INCOMING_RINGING) onToggleMinimize()
    }

    val showVideoLayout = call.video &&
        (call.phase == CallPhase.ACTIVE || call.phase == CallPhase.RECONNECTING || call.phase == CallPhase.CONNECTING)
    // Tapping the small picture swaps it with the big one.
    var swapped by remember(call.id) { mutableStateOf(false) }
    val bothPictures = showVideoLayout && call.remoteVideoOn && call.cameraOn
    LaunchedEffect(bothPictures) { if (!bothPictures) swapped = false }
    val bigIsMine = bothPictures && swapped || (showVideoLayout && call.cameraOn && !call.remoteVideoOn && call.phase == CallPhase.ACTIVE)

    LightStatusIcons()

    var containerSize by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { containerSize = it }
            // Touches must not reach what is behind the call.
            .clickable(interactionSource = null, indication = null, onClick = {})
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0E1624), Color(0xFF0A0D12)),
                ),
            ),
    ) {
        // The big picture: the other person, or oneself after a swap.
        if (showVideoLayout && (call.remoteVideoOn || bigIsMine)) {
            androidx.compose.runtime.key(bigIsMine) {
                AndroidView(
                    factory = { ctx -> if (bigIsMine) videoSurfaces.createLocalView(ctx) else videoSurfaces.createRemoteView(ctx) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Subtle top & bottom scrims for crisp readability
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                        ),
                    ),
            )
        }

        // Top bar (minimize + compact peer info in active video mode)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 18.dp, vertical = 14.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Back,
                    contentDescription = "Minimize call",
                    containerColor = Color.White.copy(alpha = 0.14f),
                    iconTint = Color.White,
                    onClick = onToggleMinimize,
                )
            } else {
                Spacer(Modifier.size(42.dp))
            }

            if (showVideoLayout && (call.remoteVideoOn || bigIsMine)) {
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = call.peer.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (call.phase == CallPhase.RECONNECTING) {
                            TalkoraTheme.colors.warning
                        } else {
                            Color.White.copy(alpha = 0.8f)
                        },
                    )
                    if (call.phase == CallPhase.ACTIVE && call.quality != com.talkora.core.contracts.CallQuality.UNKNOWN) {
                        CallQualityBadge(call.quality, call.screenSharing)
                    } else if (call.screenSharing) {
                        Text("Sharing screen", style = MaterialTheme.typography.labelSmall, color = TalkoraTheme.colors.accent)
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
            }

            if (call.video && call.cameraOn && call.phase != CallPhase.INCOMING_RINGING) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.CameraSwitch,
                    contentDescription = "Switch camera",
                    containerColor = Color.White.copy(alpha = 0.14f),
                    iconTint = Color.White,
                    onClick = onSwitchCamera,
                )
            } else {
                Spacer(Modifier.size(42.dp))
            }
        }

        // Center avatar & status (for audio calls, ringing, or when remote video is off)
        if (!showVideoLayout || !(call.remoteVideoOn || bigIsMine)) {
            val isRinging = call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.OUTGOING_RINGING

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRinging) {
                        val pulse = rememberInfiniteTransition(label = "ringPulse")
                        val ringScale by pulse.animateFloat(
                            initialValue = 1f,
                            targetValue = 1.16f,
                            animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                            label = "ringScale",
                        )
                        Box(
                            modifier = Modifier
                                .size((124 * ringScale).dp)
                                .clip(CircleShape)
                                .background(TalkoraTheme.colors.accent.copy(alpha = 0.22f)),
                        )
                    }
                    TalkoraAvatar(
                        name = call.peer.displayName,
                        photo = call.peer.photo,
                        size = 112.dp,
                    )
                }
                Spacer(Modifier.height(22.dp))
                Text(
                    text = call.peer.displayName,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodyLarge,
                    color = when (call.phase) {
                        CallPhase.RECONNECTING -> TalkoraTheme.colors.warning
                        CallPhase.ACTIVE -> TalkoraTheme.colors.online
                        else -> Color.White.copy(alpha = 0.78f)
                    },
                )
                if (call.phase == CallPhase.ACTIVE && call.quality != com.talkora.core.contracts.CallQuality.UNKNOWN) {
                    Spacer(Modifier.height(6.dp))
                    CallQualityBadge(call.quality, call.screenSharing)
                }
            }
        }

        // Floating in-call reaction burst (both local & peer reactions over WebRTC DataChannel).
        val reaction = call.lastReaction
        if (reaction != null && call.phase == CallPhase.ACTIVE) {
            var visibleReaction by remember(reaction.id) { mutableStateOf(true) }
            val burst = remember(reaction.id) { Animatable(0f) }
            LaunchedEffect(reaction.id) {
                burst.animateTo(1f, tween(1_100))
                visibleReaction = false
            }
            if (visibleReaction) {
                val p = burst.value
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 170.dp)
                        .offset { IntOffset(0, (-p * 220f).roundToInt()) },
                ) {
                    Text(
                        text = reaction.emoji,
                        style = MaterialTheme.typography.displayMedium,
                        color = Color.White.copy(alpha = (1f - p).coerceIn(0f, 1f)),
                    )
                }
            }
        }

        // Draggable local video Picture-in-Picture preview with spring snap on release
        val smallIsMine = !bigIsMine && call.cameraOn
        val smallIsTheirs = bigIsMine && call.remoteVideoOn
        if (call.video && (smallIsMine || smallIsTheirs) && call.phase != CallPhase.ENDED) {
            val offsetX = remember { Animatable(0f) }
            val offsetY = remember { Animatable(0f) }
            val scope = rememberCoroutineScope()
            val density = androidx.compose.ui.platform.LocalDensity.current
            val pipW = with(density) { 108.dp.toPx() }
            val pipH = with(density) { 152.dp.toPx() }
            val margin = with(density) { 16.dp.toPx() }
            val topReserve = with(density) { 74.dp.toPx() }
            val bottomReserve = with(density) { 160.dp.toPx() }
            val minX = -(containerSize.width - pipW - margin * 2f).coerceAtLeast(0f)
            val maxY = (containerSize.height - pipH - topReserve - bottomReserve).coerceAtLeast(0f)
            LaunchedEffect(minX, maxY) {
                offsetX.snapTo(offsetX.value.coerceIn(minX, 0f))
                offsetY.snapTo(offsetY.value.coerceIn(0f, maxY))
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color.Black,
                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.3f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 74.dp, end = 16.dp)
                    .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                    .size(width = 108.dp, height = 152.dp)
                    .pointerInput(minX, maxY) {
                        detectDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    val snapX = if (offsetX.value < minX / 2f) minX else 0f
                                    val snapY = offsetY.value.coerceIn(0f, maxY)
                                    launch { offsetX.animateTo(snapX, TalkoraMotion.standardSpring()) }
                                    launch { offsetY.animateTo(snapY, TalkoraMotion.standardSpring()) }
                                }
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo((offsetX.value + dragAmount.x).coerceIn(minX, 0f))
                                offsetY.snapTo((offsetY.value + dragAmount.y).coerceIn(0f, maxY))
                            }
                        }
                    },
            ) {
                Box(Modifier.fillMaxSize()) {
                    androidx.compose.runtime.key(smallIsMine) {
                        AndroidView(
                            factory = { ctx ->
                                if (smallIsMine) videoSurfaces.createLocalView(ctx, small = true) else videoSurfaces.createRemoteView(ctx, small = true)
                            },
                            onRelease = { view -> videoSurfaces.release(view) },
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)),
                        )
                    }
                    // Above the video surface, which would otherwise take the tap.
                    if (bothPictures) {
                        Box(
                            Modifier.fillMaxSize()
                                .semantics { contentDescription = "Swap pictures" }
                                .clickable(interactionSource = null, indication = null) { swapped = !swapped },
                        )
                    }
                }
            }
        }

        // Bottom Controls Dock
        val screenShareContext = LocalContext.current
        val screenShareLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            contract = androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
        ) { res ->
            val data = res.data
            if (res.resultCode == Activity.RESULT_OK && data != null) {
                onStartScreenShare(data)
            }
        }
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (call.phase == CallPhase.ACTIVE) {
                androidx.compose.foundation.layout.FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.42f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            listOf("👍", "❤️", "😂", "🔥", "👏").forEach { emoji ->
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .clickable { onSendReaction(emoji) },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(emoji, style = MaterialTheme.typography.titleMedium)
                                }
                            }
                        }
                    }
                    if (call.video) {
                        Surface(
                            onClick = {
                                if (call.screenSharing) {
                                    onStopScreenShare()
                                } else {
                                    val mgr = screenShareContext.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as? android.media.projection.MediaProjectionManager
                                    mgr?.let { runCatching { screenShareLauncher.launch(it.createScreenCaptureIntent()) } }
                                }
                            },
                            shape = CircleShape,
                            color = if (call.screenSharing) TalkoraTheme.colors.accent else Color.Black.copy(alpha = 0.42f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                        ) {
                            Text(
                                text = if (call.screenSharing) "Stop share" else "Share screen",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
            when (call.phase) {
                CallPhase.INCOMING_RINGING -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CallRoundAction(
                            icon = TalkoraIcons.PhoneHangup,
                            label = "Decline",
                            containerColor = TalkoraTheme.colors.destructive,
                            iconTint = Color.White,
                            size = 66.dp,
                            onClick = onDecline,
                        )
                        CallRoundAction(
                            icon = if (call.video) TalkoraIcons.Video else TalkoraIcons.Phone,
                            label = "Accept",
                            containerColor = TalkoraTheme.colors.online,
                            iconTint = Color.White,
                            size = 66.dp,
                            onClick = onAccept,
                        )
                    }
                }

                CallPhase.ENDED -> {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White.copy(alpha = 0.8f),
                    )
                }

                else -> {
                    Surface(
                        shape = RoundedCornerShape(36.dp),
                        color = Color.White.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CallRoundAction(
                                icon = if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic,
                                label = if (call.micMuted) "Unmute" else "Mute",
                                containerColor = if (call.micMuted) Color.White else Color.White.copy(alpha = 0.16f),
                                iconTint = if (call.micMuted) Color(0xFF111318) else Color.White,
                                onClick = onToggleMic,
                            )
                            if (!call.video && call.canAddVideo && call.phase == CallPhase.ACTIVE) {
                                CallRoundAction(
                                    icon = TalkoraIcons.Video,
                                    label = "Video",
                                    containerColor = Color.White.copy(alpha = 0.16f),
                                    iconTint = Color.White,
                                    onClick = onTurnIntoVideo,
                                )
                            }
                            if (call.video) {
                                CallRoundAction(
                                    icon = if (call.cameraOn) TalkoraIcons.Video else TalkoraIcons.VideoOff,
                                    label = if (call.cameraOn) "Camera" else "Cam off",
                                    containerColor = if (!call.cameraOn) Color.White else Color.White.copy(alpha = 0.16f),
                                    iconTint = if (!call.cameraOn) Color(0xFF111318) else Color.White,
                                    onClick = onToggleCamera,
                                )
                            }
                            CallRoundAction(
                                icon = TalkoraIcons.Speaker,
                                label = when (call.audioRoute) {
                                    AudioRoute.SPEAKER -> "Speaker"
                                    AudioRoute.BLUETOOTH -> "Bluetooth"
                                    AudioRoute.WIRED -> "Headset"
                                    AudioRoute.EARPIECE -> "Earpiece"
                                },
                                containerColor = if (call.audioRoute == AudioRoute.SPEAKER) {
                                    Color.White
                                } else {
                                    Color.White.copy(alpha = 0.16f)
                                },
                                iconTint = if (call.audioRoute == AudioRoute.SPEAKER) {
                                    Color(0xFF111318)
                                } else {
                                    Color.White
                                },
                                onClick = onCycleAudioRoute,
                            )
                            CallRoundAction(
                                icon = TalkoraIcons.PhoneHangup,
                                label = "End",
                                containerColor = TalkoraTheme.colors.destructive,
                                iconTint = Color.White,
                                onClick = onEnd,
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

@Composable
private fun CallQualityBadge(quality: com.talkora.core.contracts.CallQuality, screenSharing: Boolean) {
    val (label, tint, activeBars) = when (quality) {
        com.talkora.core.contracts.CallQuality.GOOD -> Triple("Good", Color(0xFF22C55E), 3)
        com.talkora.core.contracts.CallQuality.FAIR -> Triple("Fair", Color(0xFFF59E0B), 2)
        com.talkora.core.contracts.CallQuality.POOR -> Triple("Weak", Color(0xFFEF4444), 1)
        com.talkora.core.contracts.CallQuality.UNKNOWN -> return
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(6.dp, 9.dp, 12.dp).forEachIndexed { idx, h ->
                Box(
                    Modifier
                        .width(3.dp)
                        .height(h)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(if (idx < activeBars) tint else Color.White.copy(alpha = 0.28f)),
                )
            }
        }
        Text(
            text = if (screenSharing) "$label · Sharing screen" else label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CallRoundAction(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    iconTint: Color,
    onClick: () -> Unit,
    size: androidx.compose.ui.unit.Dp = 54.dp,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Surface(
            onClick = onClick,
            interactionSource = interactionSource,
            shape = CircleShape,
            color = containerColor,
            modifier = Modifier
                .pressScale(interactionSource, pressedScale = 0.90f)
                .size(size),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.85f),
            maxLines = 1,
        )
    }
}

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

@Composable
private fun IncomingCallBanner(call: CallState, statusText: String, onAccept: () -> Unit, onDecline: () -> Unit, onOpen: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = Color(0xFF141B27),
            shadowElevation = 12.dp,
            onClick = onOpen,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Open call" },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TalkoraAvatar(name = call.peer.displayName, photo = call.peer.photo, size = 46.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = call.peer.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.78f),
                        maxLines = 1,
                    )
                }
                if (call.phase == CallPhase.INCOMING_RINGING) {
                    Spacer(Modifier.width(10.dp))
                    SoftCircleIconButton(
                        icon = TalkoraIcons.PhoneHangup,
                        contentDescription = "Decline",
                        containerColor = TalkoraTheme.colors.destructive,
                        iconTint = Color.White,
                        onClick = onDecline,
                    )
                    Spacer(Modifier.width(12.dp))
                    SoftCircleIconButton(
                        icon = TalkoraIcons.Phone,
                        contentDescription = "Accept",
                        containerColor = TalkoraTheme.colors.online,
                        iconTint = Color.White,
                        onClick = onAccept,
                    )
                }
            }
        }
    }
}

/** The call going on now, for screens that mention it (the chat list). */
val LocalActiveCall = androidx.compose.runtime.compositionLocalOf<CallState?> { null }

/** "Calling...", the time so far, and so on; it ticks while the call is on. */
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
        CallPhase.INCOMING_RINGING -> if (call.video) "Incoming video call..." else "Incoming audio call..."
        CallPhase.OUTGOING_RINGING -> "Ringing"
        CallPhase.CONNECTING -> "Connecting..."
        CallPhase.ACTIVE -> formatDurationSeconds(elapsedSeconds)
        CallPhase.RECONNECTING -> "Reconnecting..."
        CallPhase.ENDED -> call.outcome?.let { "Call ${it.label(call.outgoing).lowercase()}" } ?: "Call ended"
    }
}

/**
 * While a call goes on behind the app: a bar across the top, above everything, that pushes the screen down.
 * Mute on the left, who and how long in the middle (a tap opens the call), and the red button to end it.
 */
@Composable
fun CallTopBar(call: CallState, onOpen: () -> Unit, onToggleMic: () -> Unit, onEnd: () -> Unit) {
    LightStatusIcons()
    val colors = TalkoraTheme.colors
    val status = rememberCallStatus(call)
    val green = Color(0xFF3FC66C)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF151A21))
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            onClick = onToggleMic, shape = CircleShape,
            color = if (call.micMuted) Color.White else Color.White.copy(alpha = 0.12f),
            modifier = Modifier.size(44.dp).semantics { contentDescription = if (call.micMuted) "Unmute" else "Mute" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic, contentDescription = null,
                    tint = if (call.micMuted) Color(0xFF111318) else Color.White, modifier = Modifier.size(20.dp),
                )
            }
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 10.dp)
                .semantics(mergeDescendants = true) { contentDescription = "Open call with ${call.peer.displayName}, $status" },
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(if (call.video) TalkoraIcons.Video else TalkoraIcons.Phone, contentDescription = null, tint = green, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = "${call.peer.displayName} - $status",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (call.phase == CallPhase.RECONNECTING) colors.warning else green,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Surface(
            onClick = onEnd, shape = CircleShape, color = colors.destructive,
            modifier = Modifier.size(44.dp).semantics { contentDescription = "End call" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.PhoneHangup, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
    }
}
