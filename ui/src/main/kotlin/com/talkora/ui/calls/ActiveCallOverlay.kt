package com.talkora.ui.calls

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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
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
) {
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

    val statusText = when (call.phase) {
        CallPhase.INCOMING_RINGING -> if (call.video) "Incoming video call..." else "Incoming audio call..."
        CallPhase.OUTGOING_RINGING -> "Calling..."
        CallPhase.CONNECTING -> "Connecting..."
        CallPhase.ACTIVE -> formatDurationSeconds(elapsedSeconds)
        CallPhase.RECONNECTING -> "Reconnecting..."
        CallPhase.ENDED -> call.outcome?.let { "Call ${it.label(call.outgoing).lowercase()}" } ?: "Call ended"
    }

    // In the small floating window: only the other person.
    val floating by com.talkora.core.contracts.AppWindow.pip.collectAsState()
    if (floating) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (call.video && call.remoteVideoOn) {
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx -> videoSurfaces.createRemoteView(ctx) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(call.peer.displayName, color = Color.White, style = MaterialTheme.typography.titleMedium)
            }
        }
        return
    }

    if (minimized && call.phase != CallPhase.INCOMING_RINGING && call.phase != CallPhase.ENDED) {
        MinimizedCallBanner(
            peerName = call.peer.displayName,
            statusText = statusText,
            onExpand = onToggleMinimize,
            onEnd = onEnd,
        )
        return
    }

    // An audio call comes down from the top while the phone is in use; a video call takes the screen.
    val locked = LocalContext.current.isLocked()
    val neverOpened = !call.outgoing && !call.video && call.connectedAt == null
    if (!locked && neverOpened && (call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.ENDED)) {
        IncomingCallBanner(call = call, statusText = statusText, onAccept = onAccept, onDecline = onDecline)
        return
    }

    // Back leaves the call running instead of closing the app.
    BackHandler(enabled = call.phase != CallPhase.ENDED) {
        if (call.phase != CallPhase.INCOMING_RINGING) onToggleMinimize()
    }

    val showVideoLayout = call.video &&
        (call.phase == CallPhase.ACTIVE || call.phase == CallPhase.RECONNECTING || call.phase == CallPhase.CONNECTING)

    LightStatusIcons()

    Box(
        modifier = Modifier
            .fillMaxSize()
            // Touches must not reach what is behind the call.
            .clickable(interactionSource = null, indication = null, onClick = {})
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF0E1624), Color(0xFF0A0D12)),
                ),
            ),
    ) {
        // Remote video surface layer
        if (showVideoLayout && call.remoteVideoOn) {
            AndroidView(
                factory = { ctx -> videoSurfaces.createRemoteView(ctx) },
                onRelease = { view -> videoSurfaces.release(view) },
                modifier = Modifier.fillMaxSize(),
            )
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

            if (showVideoLayout && call.remoteVideoOn) {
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
        if (!showVideoLayout || !call.remoteVideoOn) {
            val pulse = rememberInfiniteTransition(label = "ringPulse")
            val ringScale by pulse.animateFloat(
                initialValue = 1f,
                targetValue = 1.16f,
                animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
                label = "ringScale",
            )
            val isRinging = call.phase == CallPhase.INCOMING_RINGING || call.phase == CallPhase.OUTGOING_RINGING

            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isRinging) {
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
            }
        }

        // Draggable local video Picture-in-Picture preview with spring snap on release
        if (call.video && call.cameraOn && call.phase != CallPhase.ENDED) {
            val offsetX = remember { Animatable(0f) }
            val offsetY = remember { Animatable(0f) }
            val scope = rememberCoroutineScope()

            Surface(
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.5.dp, Color.White.copy(alpha = 0.3f)),
                shadowElevation = 8.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = 74.dp, end = 16.dp)
                    .offset { IntOffset(offsetX.value.roundToInt(), offsetY.value.roundToInt()) }
                    .size(width = 108.dp, height = 152.dp)
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragEnd = {
                                scope.launch {
                                    val snapX = if (offsetX.value < -260f) -540f else 0f
                                    val snapY = offsetY.value.coerceIn(0f, 700f)
                                    launch { offsetX.animateTo(snapX, TalkoraMotion.standardSpring()) }
                                    launch { offsetY.animateTo(snapY, TalkoraMotion.standardSpring()) }
                                }
                            },
                        ) { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo((offsetX.value + dragAmount.x).coerceIn(-620f, 32f))
                                offsetY.snapTo((offsetY.value + dragAmount.y).coerceIn(-24f, 760f))
                            }
                        }
                    },
            ) {
                AndroidView(
                    factory = { ctx -> videoSurfaces.createLocalView(ctx) },
                    onRelease = { view -> videoSurfaces.release(view) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Bottom Controls Dock
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 28.dp),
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

/** The call screen is dark. */
@Composable
private fun LightStatusIcons() {
    val view = LocalView.current
    DisposableEffect(view) {
        val window = (view.context as? Activity)?.window
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = bars?.isAppearanceLightStatusBars
        bars?.isAppearanceLightStatusBars = false
        onDispose { if (bars != null && before != null) bars.isAppearanceLightStatusBars = before }
    }
}

@Composable
private fun IncomingCallBanner(call: CallState, statusText: String, onAccept: () -> Unit, onDecline: () -> Unit) {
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
            modifier = Modifier.fillMaxWidth(),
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

@Composable
private fun MinimizedCallBanner(
    peerName: String,
    statusText: String,
    onExpand: () -> Unit,
    onEnd: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Surface(
            shape = CircleShape,
            color = colors.online,
            shadowElevation = 6.dp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = TalkoraIcons.Phone,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "$peerName · $statusText",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "End",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(colors.destructive)
                        .clickable(onClick = onEnd)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}
