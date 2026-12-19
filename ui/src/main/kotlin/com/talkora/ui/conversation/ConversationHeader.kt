package com.talkora.ui.conversation

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.UserId
import com.talkora.ui.LocalFeatures
import com.talkora.ui.chats.ChoiceButton
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatLabel
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.NameBadge
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.bounceIn

@Composable
internal fun ConversationHeader(
    title: String,
    presence: Presence,
    isTyping: Boolean,
    photo: MediaRef?,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    /** Set for a group: how many are in it. */
    members: Int? = null,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
    menuExpanded: Boolean,
    onMenuToggle: (Boolean) -> Unit,
    canCall: Boolean,
    /** A group: voice calls only. */
    voiceOnly: Boolean = false,
    canTakePhoto: Boolean,
    onOpenTheme: () -> Unit,
    onOpenDetails: () -> Unit,
    onCameraCapture: () -> Unit,
    onSearch: () -> Unit,
    onDisappearing: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
    chatLocked: Boolean,
    pinned: Boolean = false,
    muted: Boolean = false,
    onToggleLock: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onReport: () -> Unit,
    /** The chat with Relay: no calls, timer, reporting or deleting. */
    official: Boolean = false,
    peer: UserId? = null,
    /** Set for a channel: "Channel", shown in place of presence. */
    channelLabel: String? = null,
    /** Channel mode: a ⌄ after the title, and tapping the title opens the switcher. */
    onSwitch: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val subtitle = when {
        official -> "Official account"
        channelLabel != null -> channelLabel
        isTyping -> "Typing..."
        members != null -> if (members == 1) "1 member" else "$members members"
        else -> presence.formatLabel()
    }
    val isOnline = !official && (isTyping || presence is Presence.Online)

    // The kit's chat bar: a glass back button, the name and status in a centred glass capsule,
    // the calls and menu in one glass group, and the photo in a glass circle.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.talkora.ui.components.SoftCircleIconButton(icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack)
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
            Column(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.glass)
                    .border(0.5.dp, colors.glassBorder, CircleShape)
                    .clickable(onClick = onSwitch ?: onTitleClick)
                    .defaultMinSize(minHeight = 44.dp)
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, lineHeight = 18.sp),
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (members == null) NameBadge(
                        user = peer,
                        size = 14.dp,
                        modifier = Modifier.padding(start = 4.dp),
                        name = title,
                        photo = photo,
                    )
                    if (onSwitch != null) Icon(
                        TalkoraIcons.ChevronDown, contentDescription = "Switch",
                        tint = colors.textSecondary, modifier = Modifier.padding(start = 2.dp).size(16.dp),
                    )
                }
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp, lineHeight = 14.sp),
                        fontWeight = FontWeight.Medium,
                        color = if (isOnline) colors.accent else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        com.talkora.ui.components.GlassButtonGroup {
            if (LocalFeatures.current.calls && canCall) {
                if (!voiceOnly) com.talkora.ui.components.GlassGroupIcon(TalkoraIcons.Video, "Video call", onVideoCall)
                com.talkora.ui.components.GlassGroupIcon(TalkoraIcons.Phone, if (voiceOnly) "Group voice call" else "Voice call", onAudioCall)
            }
            Box {
                com.talkora.ui.components.GlassGroupIcon(TalkoraIcons.MoreHorizontal, "Conversation options") { onMenuToggle(true) }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuToggle(false) },
                    containerColor = colors.surfaceElevated,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text("Search", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Search, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onSearch() },
                    )
                    if (!official) DropdownMenuItem(
                        text = { Text("Disappearing messages", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Clock, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onDisappearing() },
                    )
                    if (!official) DropdownMenuItem(
                        text = { Text(if (chatLocked) "Unlock chat" else "Lock chat", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Lock, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onToggleLock() },
                    )
                    if (members != null) {
                        DropdownMenuItem(
                            text = { Text("Theme & background", color = colors.textPrimary) },
                            leadingIcon = { Icon(TalkoraIcons.Image, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                            onClick = { onMenuToggle(false); onOpenTheme() },
                        )
                        DropdownMenuItem(
                            text = { Text(if (muted) "Unmute notifications" else "Mute notifications", color = colors.textPrimary) },
                            leadingIcon = { Icon(if (muted) TalkoraIcons.Bell else TalkoraIcons.BellOff, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                            onClick = { onMenuToggle(false); onToggleMute() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text("Clear chat", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Refresh, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onClear() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete chat", color = colors.destructive) },
                        leadingIcon = { Icon(TalkoraIcons.Trash, null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onDelete() },
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        // The photo in a glass circle.
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(colors.glass)
                .border(0.5.dp, colors.glassBorder, CircleShape)
                .clickable(onClick = onTitleClick),
            contentAlignment = Alignment.Center,
        ) {
            // No green dot here: "Active now" under the name already says it.
            TalkoraAvatar(name = title, photo = photo, size = 38.dp)
        }
    }
}

@Composable
internal fun HeaderIcon(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    iconSize: Dp = 25.dp,
) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TalkoraTheme.colors.textPrimary, modifier = Modifier.size(iconSize))
    }
}

@Composable
internal fun DateSeparator(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp, bottom = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        // A small rounded card in the middle, like the bubbles around it.
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = TalkoraTheme.colors.textPrimary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier
                .widthIn(min = 100.dp)
                .shadow(0.66.dp, RoundedCornerShape(8.dp))
                .clip(RoundedCornerShape(8.dp))
                .background(TalkoraTheme.colors.surfaceElevated)
                .padding(horizontal = 14.dp, vertical = 4.dp),
        )
    }
}

/** Only friends can write; this says where the two stand and offers the next step. */
@Composable
internal fun NotFriendsBar(name: String, state: FriendState?, onAdd: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colors.surfaceElevated,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    FriendState.OUTGOING -> "Friend request sent. You can write once $name accepts."
                    FriendState.INCOMING -> "$name wants to be your friend."
                    else -> "You and $name are not friends. Add them to chat and call."
                },
                style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f),
            )
            if (state != FriendState.OUTGOING) {
                Spacer(Modifier.width(10.dp))
                ChoiceButton(
                    if (state == FriendState.INCOMING) "Accept" else "Add friend",
                    colors.accent, colors.onAccent, Modifier, onAdd,
                )
            }
        }
    }
}

/** Instead of the composer, until a new person is answered. */
@Composable
internal fun RequestBar(name: String, onAccept: () -> Unit, onDecline: () -> Unit, onBlock: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colors.surfaceElevated,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).bounceIn(animate = true, fromEnd = false),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("$name wants to talk to you", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "They don't know you have seen this. They can call and see when you're online only if you accept.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceButton("Block", colors.destructiveSoft, colors.destructive, Modifier.weight(1f), onBlock)
                ChoiceButton("Delete", colors.surfaceSubtle, colors.textPrimary, Modifier.weight(1f), onDecline)
                ChoiceButton("Accept", colors.accent, colors.onAccent, Modifier.weight(1.2f), onAccept)
            }
        }
    }
}
