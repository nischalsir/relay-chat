package com.talkora.ui.components

import com.talkora.ui.LocalFeatures
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.MessageStatus
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale

/**
 * 42dp soft circular icon button matching the Chats & Conversation header buttons in the mockup.
 */
@Composable
fun SoftCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp,
    iconSize: Dp = 20.dp,
    containerColor: Color = TalkoraTheme.colors.surfaceSubtle,
    iconTint: Color = TalkoraTheme.colors.textPrimary,
    enabled: Boolean = true,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        shape = CircleShape,
        color = containerColor,
        modifier = modifier
            .pressScale(interactionSource, pressedScale = 0.92f)
            .size(size),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) iconTint else iconTint.copy(alpha = 0.4f),
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

/**
 * Rounded full-pill category chip matching All / Favorites / etc. in the mockup.
 */
@Composable
fun TalkoraFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badgeCount: Int = 0,
) {
    val colors = TalkoraTheme.colors
    val bg by animateColorAsState(
        targetValue = if (selected) colors.accentSoft else colors.surfaceSubtle,
        animationSpec = tween(180),
        label = "pillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.textSecondary,
        animationSpec = tween(180),
        label = "pillFg",
    )

    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = CircleShape,
        color = bg,
        modifier = modifier
            .pressScale(interactionSource, pressedScale = 0.95f)
            .height(34.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 14.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
            )
            if (badgeCount > 0 && !selected) {
                Text(
                    text = formatUnreadCount(badgeCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.accent,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
    }
}

/**
 * Blue circular unread badge matching the mockup (e.g. "3", "1", "99+").
 */
@Composable
fun UnreadCountBadge(
    count: Int,
    modifier: Modifier = Modifier,
) {
    if (count <= 0) return
    val colors = TalkoraTheme.colors
    val label = formatUnreadCount(count)
    Box(
        modifier = modifier
            .popOn(count)
            .defaultMinSize(minWidth = 21.dp, minHeight = 21.dp)
            .clip(CircleShape)
            .background(colors.accent)
            .padding(horizontal = if (label.length > 1) 6.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = colors.onAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
    }
}

/**
 * Delivery/read status indicator matching the clean double-check aesthetic in the mockup.
 */
@Composable
fun DeliveryTicks(
    status: MessageStatus?,
    onBlueBubble: Boolean,
    modifier: Modifier = Modifier,
) {
    if (status == null) return
    val colors = TalkoraTheme.colors
    val (icon, tint, desc) = when (status) {
        MessageStatus.SENDING -> Triple(
            TalkoraIcons.Clock,
            if (onBlueBubble) colors.bubbleOutgoingMeta else colors.textMuted,
            "Sending",
        )
        MessageStatus.FAILED -> Triple(
            TalkoraIcons.AlertCircle,
            if (onBlueBubble) Color(0xFFFFD6D6) else colors.destructive,
            "Failed to send",
        )
        MessageStatus.SENT -> Triple(
            TalkoraIcons.Check,
            if (onBlueBubble) colors.bubbleOutgoingMeta else colors.textMuted,
            "Sent",
        )
        MessageStatus.DELIVERED -> Triple(
            TalkoraIcons.DoubleCheck,
            if (onBlueBubble) colors.bubbleOutgoingMeta else colors.textMuted,
            "Delivered",
        )
        MessageStatus.READ -> Triple(
            TalkoraIcons.DoubleCheck,
            Color(0xFF34A8E8),
            "Read",
        )
    }

    Icon(
        imageVector = icon,
        contentDescription = desc,
        tint = tint,
        modifier = modifier.size(14.dp),
    )
}

enum class MainNavTab(val label: String) {
    CHATS("Chats"),
    CALLS("Calls"),
    PROFILE("Profile"),
}

/**
 * Signature floating pill navigation bar paired with the detached circular "+" FAB,
 * sitting over a soft translucent gradient fade exactly like the left mockup screen.
 * (Updates tab is hidden per API_CONTRACTS.md Section 9.)
 */
@Composable
fun TalkoraFloatingBottomBar(
    selectedTab: MainNavTab,
    totalUnread: Int,
    onSelectTab: (MainNavTab) -> Unit,
    onComposeClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Somebody called and was not answered since the Calls tab was last opened. */
    missedCalls: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    val calls = LocalFeatures.current.calls
    val tabs = remember(calls) { MainNavTab.entries.filter { it != MainNavTab.CALLS || calls } }
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (selectedTab != MainNavTab.PROFILE) {
            val fabInteraction = remember { MutableInteractionSource() }
            Surface(
                onClick = onComposeClick,
                interactionSource = fabInteraction,
                shape = RoundedCornerShape(18.dp),
                color = colors.accent,
                shadowElevation = 6.dp,
                modifier = Modifier.padding(end = 18.dp, bottom = 16.dp).pressScale(fabInteraction, pressedScale = 0.94f).size(58.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (selectedTab == MainNavTab.CALLS) TalkoraIcons.Phone else TalkoraIcons.Plus,
                        contentDescription = if (selectedTab == MainNavTab.CALLS) "New call" else "New chat",
                        tint = colors.onAccent,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        Surface(color = colors.background, modifier = Modifier.fillMaxWidth()) {
            Column {
                androidx.compose.material3.HorizontalDivider(color = colors.divider)
                Row(
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(top = 10.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    tabs.forEach { tab ->
                        val active = tab == selectedTab
                        val icon = when (tab) {
                            MainNavTab.CHATS -> if (active) TalkoraIcons.ChatBubbleActive else TalkoraIcons.ChatBubble
                            MainNavTab.CALLS -> TalkoraIcons.Phone
                            MainNavTab.PROFILE -> TalkoraIcons.PersonCircle
                        }
                        val pill by animateColorAsState(if (active) colors.accentSoft else Color.Transparent, tween(180), label = "tabPill")
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Tab) { onSelectTab(tab) }
                                .semantics { contentDescription = tab.label },
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(contentAlignment = Alignment.TopEnd) {
                                Box(
                                    Modifier.clip(CircleShape).background(pill).padding(horizontal = 20.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(icon, contentDescription = null, tint = if (active) colors.textPrimary else colors.textSecondary, modifier = Modifier.size(22.dp))
                                }
                                if (tab == MainNavTab.CHATS && totalUnread > 0) {
                                    Box(
                                        Modifier.padding(end = 8.dp).defaultMinSize(minWidth = 18.dp).height(18.dp).clip(CircleShape).background(colors.accent)
                                            .padding(horizontal = 5.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(formatUnreadCount(totalUnread), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = colors.onAccent)
                                    }
                                } else if (tab == MainNavTab.CALLS && missedCalls) {
                                    Box(Modifier.padding(end = 12.dp, top = 2.dp).size(9.dp).clip(CircleShape).background(colors.destructive))
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                color = if (active) colors.textPrimary else colors.textSecondary,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Floating elevated attachment pill matching Files / Images / Audio / Video above the chat composer.
 */
@Composable
fun FloatingAttachmentChip(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = CircleShape,
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, colors.surfaceBorder),
        shadowElevation = 2.dp,
        modifier = modifier
            .pressScale(interactionSource, pressedScale = 0.94f)
            .height(36.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.textPrimary,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.textPrimary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}
