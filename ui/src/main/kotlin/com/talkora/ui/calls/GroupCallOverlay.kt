package com.talkora.ui.calls

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.GroupCallMember
import com.talkora.core.contracts.GroupCallPhase
import com.talkora.core.contracts.GroupCallState
import com.talkora.core.contracts.GroupCallVideo
import com.talkora.core.contracts.GroupMemberState
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import kotlinx.coroutines.delay

private val GPage = Color(0xFF0E0F12)
private val GTile = Color(0xFF232428)
private val GKey = Color(0xFF2C2D31)
private val GTalk = Color(0xFF3E8BFF)
private val GAnswer = Color(0xFF2FD07A)
private val GHangup = Color(0xFFF0443E)
private val GInk = Color(0xFF07090D)
private val GSoft = Color.White.copy(alpha = 0.72f)

/**
 * A group call: a tile for each person, showing their camera when it is on, and the keys. Minimized, it is the
 * bar from [GroupCallBar].
 */
@Composable
fun GroupCallOverlay(
    call: GroupCallState,
    myName: String,
    myPhoto: com.talkora.core.contracts.MediaRef?,
    video: GroupCallVideo,
    onMinimize: () -> Unit,
    onJoin: () -> Unit,
    onDecline: () -> Unit,
    onLeave: () -> Unit,
    onToggleMic: () -> Unit,
    onCycleAudioRoute: () -> Unit,
    onToggleNoise: () -> Unit,
    onToggleCamera: () -> Unit,
    onSwitchCamera: () -> Unit,
) {
    val ringing = call.phase == GroupCallPhase.RINGING
    LightStatusIcons()
    BackHandler(enabled = !ringing) { onMinimize() }
    // Touches stop here, so the chats underneath can't be pressed by mistake.
    Box(Modifier.fillMaxSize().background(GPage).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (!ringing && call.phase != GroupCallPhase.ENDED) {
                    IconButton(onClick = onMinimize) {
                        Icon(TalkoraIcons.Back, contentDescription = "Back to the chats", tint = Color.White)
                    }
                } else {
                    Spacer(Modifier.width(48.dp))
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        call.title.ifBlank { "Group call" }, color = Color.White, style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(groupStatus(call), color = GSoft, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                }
                Spacer(Modifier.width(48.dp))
            }
            val tiles = remember(call.members, ringing) {
                if (ringing) call.members.filter { it.state == GroupMemberState.CONNECTED || it.state == GroupMemberState.CONNECTING }
                else call.members.filter { it.state != GroupMemberState.DECLINED }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                // Everyone fits on the screen: one column for two people, two columns for more, and tiles share the height.
                val count = tiles.size + if (ringing) 0 else 1
                val columns = if (count <= 2 && maxWidth < 600.dp) 1 else if (count <= 4 || maxWidth < 600.dp) 2 else 3
                val rows = (count + columns - 1) / columns
                val tileHeight = ((maxHeight - 24.dp - 10.dp * (rows - 1)) / rows.coerceAtLeast(1)).coerceAtLeast(150.dp)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!ringing) {
                        item(key = "me") {
                            PersonTile(
                                name = "You", photoName = myName, photo = myPhoto, label = if (call.micMuted) "Muted" else null, live = true,
                                muted = call.micMuted, height = tileHeight,
                                picture = if (call.cameraOn) ({ ctx -> video.createLocalView(ctx) }) else null, video = video,
                            )
                        }
                    }
                    items(tiles, key = { it.profile.id.value }) { member -> MemberTile(member, tileHeight, video) }
                }
            }
            when {
                call.phase == GroupCallPhase.ENDED -> Text(
                    call.endedReason ?: "Call ended", color = GSoft, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                )
                ringing -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 20.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    RoundKey(TalkoraIcons.PhoneHangup, "Decline", GHangup, big = true, onClick = onDecline)
                    RoundKey(TalkoraIcons.Phone, "Join", GAnswer, big = true, onClick = onJoin)
                }
                else -> Row(
                    Modifier.fillMaxWidth().padding(vertical = 18.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    val (icon, label) = when (call.audioRoute) {
                        AudioRoute.SPEAKER -> TalkoraIcons.Speaker to "Speaker"
                        AudioRoute.BLUETOOTH -> TalkoraIcons.Bluetooth to "Bluetooth"
                        AudioRoute.WIRED -> TalkoraIcons.Headphones to "Headset"
                        AudioRoute.EARPIECE -> TalkoraIcons.Speaker to "Speaker"
                    }
                    ToggleKey(icon, label, on = call.audioRoute == AudioRoute.SPEAKER, onClick = onCycleAudioRoute)
                    ToggleKey(if (call.micMuted) TalkoraIcons.MicOff else TalkoraIcons.Mic, if (call.micMuted) "Unmute" else "Mute", on = call.micMuted, onClick = onToggleMic)
                    ToggleKey(
                        if (call.cameraOn) TalkoraIcons.Video else TalkoraIcons.VideoOff, if (call.cameraOn) "Camera on" else "Camera",
                        on = call.cameraOn, onClick = onToggleCamera,
                    )
                    if (call.cameraOn) ToggleKey(TalkoraIcons.CameraSwitch, "Flip", on = false, onClick = onSwitchCamera)
                    RoundKey(TalkoraIcons.PhoneHangup, "Leave", GHangup, big = false, onClick = onLeave)
                }
            }
        }
    }
}

/** The call in a thin bar across the top while the chats are open. */
@Composable
fun GroupCallBar(call: GroupCallState, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    Surface(color = GAnswer, modifier = modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Row(Modifier.statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Phone, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "${call.title.ifBlank { "Group call" }} · ${groupStatus(call)}", color = Color.White, style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text("Return", color = Color.White, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun groupStatus(call: GroupCallState): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(call.connectedAt) {
        while (call.connectedAt != null) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val inCall = call.inCall.size
    return when (call.phase) {
        GroupCallPhase.RINGING -> if (inCall == 0) "Group call" else "$inCall in the call"
        GroupCallPhase.JOINING -> "Joining"
        GroupCallPhase.ENDED -> "Call ended"
        GroupCallPhase.ACTIVE -> {
            val seconds = call.connectedAt?.let { ((now - it.toEpochMilli()) / 1000).coerceAtLeast(0) } ?: 0
            val clock = "%d:%02d".format(seconds / 60, seconds % 60)
            if (inCall == 0) "Waiting for others · $clock" else "${inCall + 1} people · $clock"
        }
    }
}

@Composable
private fun MemberTile(member: GroupCallMember, height: Dp, video: GroupCallVideo) {
    val label = when (member.state) {
        GroupMemberState.CONNECTED -> null
        GroupMemberState.CONNECTING -> "Connecting"
        GroupMemberState.RINGING -> "Ringing"
        GroupMemberState.LEFT -> "Left"
        GroupMemberState.DECLINED -> "Declined"
        GroupMemberState.MISSED -> "Didn't answer"
    }
    val faded = member.state != GroupMemberState.CONNECTED && member.state != GroupMemberState.CONNECTING
    PersonTile(
        name = member.profile.displayName, photoName = member.profile.displayName, photo = member.profile.photo, label = label,
        live = member.state == GroupMemberState.CONNECTED, muted = false, height = height,
        picture = if (member.cameraOn) ({ ctx -> video.createMemberView(ctx, member.profile.id) }) else null, video = video,
        modifier = Modifier.alpha(if (faded) 0.5f else 1f),
    )
}

@Composable
private fun PersonTile(
    name: String,
    photoName: String,
    photo: com.talkora.core.contracts.MediaRef?,
    label: String?,
    live: Boolean,
    muted: Boolean,
    height: Dp,
    /** Makes the view for their camera, when it is on. */
    picture: ((android.content.Context) -> android.view.View)?,
    video: GroupCallVideo,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(20.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(GTile)
            .border(if (live) 2.dp else 1.dp, if (live) GTalk else Color.White.copy(alpha = 0.08f), shape),
    ) {
        if (picture != null) {
            AndroidView(factory = picture, onRelease = video::release, modifier = Modifier.fillMaxSize())
            // The name over the picture, on a dark chip so it reads on any background.
            Row(
                Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (muted) {
                    Icon(TalkoraIcons.MicOff, contentDescription = "Muted", tint = Color.White, modifier = Modifier.size(12.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(name, color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Column(
                Modifier.align(Alignment.Center).padding(horizontal = 10.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box {
                    TalkoraAvatar(name = photoName, photo = photo, size = if (height < 180.dp) 56.dp else 72.dp)
                    if (muted) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(26.dp).clip(CircleShape).background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) { Icon(TalkoraIcons.MicOff, contentDescription = "Muted", tint = GInk, modifier = Modifier.size(14.dp)) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(name, color = Color.White, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(label ?: " ", color = GSoft, style = MaterialTheme.typography.labelSmall, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ToggleKey(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.width(68.dp)) {
        Surface(
            onClick = onClick, shape = CircleShape, color = if (on) Color.White else GKey,
            modifier = Modifier.size(56.dp).semantics { contentDescription = label },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = if (on) GInk else Color.White, modifier = Modifier.size(24.dp))
            }
        }
        Text(label, color = GSoft, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun RoundKey(icon: ImageVector, label: String, color: Color, big: Boolean, onClick: () -> Unit) {
    val size = if (big) 74.dp else 56.dp
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.width(if (big) 96.dp else 68.dp)) {
        Surface(onClick = onClick, shape = CircleShape, color = color, modifier = Modifier.size(size).semantics { contentDescription = label }) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(if (big) 30.dp else 25.dp))
            }
        }
        Text(label, color = if (big) Color.White else GSoft, style = if (big) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Medium)
    }
}
