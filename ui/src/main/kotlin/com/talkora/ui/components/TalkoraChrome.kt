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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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
/**
 * For pages that run under the status bar (a cover photo at the top): once scrolled past [after], the page's
 * colour fades in behind the status bar, so text never slides under the clock. Put it before verticalScroll.
 */
@Composable
fun Modifier.statusBarScrim(scroll: androidx.compose.foundation.ScrollState, color: Color, after: Dp = 110.dp): Modifier {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val top = androidx.compose.foundation.layout.WindowInsets.statusBars.getTop(density)
    val start = with(density) { after.toPx() }
    val span = with(density) { 60.dp.toPx() }
    return this.then(
        Modifier.drawWithContent {
            drawContent()
            val shown = ((scroll.value - start) / span).coerceIn(0f, 1f)
            if (shown > 0f && top > 0) {
                drawRect(color.copy(alpha = color.alpha * shown), size = androidx.compose.ui.geometry.Size(size.width, top.toFloat()))
            }
        },
    )
}

@Composable
fun SoftCircleIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    iconSize: Dp = 21.dp,
    containerColor: Color = TalkoraTheme.colors.glass,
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
        border = BorderStroke(0.5.dp, TalkoraTheme.colors.glassBorder),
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
    /** A shorter pill, for a row of filters under a section title. */
    compact: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    val bg by animateColorAsState(
        targetValue = if (selected) colors.accent else colors.surfaceSubtle,
        animationSpec = tween(180),
        label = "pillBg",
    )
    val fg by animateColorAsState(
        targetValue = if (selected) colors.onAccent else colors.textPrimary,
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
            .heightIn(min = if (compact) 32.dp else 40.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = if (compact) 14.dp else 16.dp, vertical = if (compact) 6.dp else 8.dp),
        ) {
            Text(
                text = label,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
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
    val lightBubbleInk = colors.bubbleOutgoingText.luminance() > 0.5f
    val failedOnBubble = if (lightBubbleInk) Color(0xFFFFC1C1) else colors.destructive
    val readOnBubble = when {
        com.talkora.ui.theme.contrast(Color(0xFF34A8E8), colors.bubbleOutgoing) >= 3.0f -> Color(0xFF34A8E8)
        lightBubbleInk && com.talkora.ui.theme.contrast(Color(0xFFB3E8FF), colors.bubbleOutgoing) >= 3.0f -> Color(0xFFB3E8FF)
        lightBubbleInk -> colors.bubbleOutgoingText
        else -> Color(0xFF0369A1)
    }
    val readOffBubble = if (colors.isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val (icon, tint, desc) = when (status) {
        MessageStatus.SENDING -> Triple(
            TalkoraIcons.Clock,
            if (onBlueBubble) colors.bubbleOutgoingMeta else colors.textMuted,
            "Sending",
        )
        MessageStatus.FAILED -> Triple(
            TalkoraIcons.AlertCircle,
            if (onBlueBubble) failedOnBubble else colors.destructive,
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
            if (onBlueBubble) readOnBubble else readOffBubble,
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
    FRIENDS("Friends"),
    CALLS("Calls"),
    SETTINGS("Settings"),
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
    modifier: Modifier = Modifier,
    /** People waiting for an answer to their friend request. */
    friendRequests: Int = 0,
    /** Somebody called and was not answered since the Calls tab was last opened. */
    missedCalls: Boolean = false,
    /** The round search button beside the tabs, as in the kit. */
    onSearch: (() -> Unit)? = null,
    /** The page colour the bar fades into (grey under the grouped Settings tab). */
    page: Color = TalkoraTheme.colors.background,
) {
    val colors = TalkoraTheme.colors
    val calls = LocalFeatures.current.calls
    val tabs = remember(calls) { MainNavTab.entries.filter { it != MainNavTab.CALLS || calls } }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        page.copy(alpha = 0f),
                        page.copy(alpha = 0.86f),
                        page,
                    ),
                ),
            )
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = colors.glass,
                border = BorderStroke(0.5.dp, colors.glassBorder),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 62.dp)
                    .shadow(
                        elevation = if (colors.isDark) 8.dp else 10.dp,
                        shape = CircleShape,
                        ambientColor = Color.Black.copy(alpha = 0.08f),
                        spotColor = Color.Black.copy(alpha = 0.08f),
                    ),
            ) {
                // No intrinsic height here: BoxWithConstraints can't answer one, and asking crashes. The row sets the
                // height (taller with big text) and the highlight matches it.
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 3.dp),
                ) {
                    val tabCount = tabs.size
                    val tabWidth = maxWidth / tabCount
                    val selectedIndex = tabs.indexOf(selectedTab).coerceAtLeast(0)
                    val indicatorOffset by animateDpAsState(
                        targetValue = tabWidth * selectedIndex,
                        animationSpec = Bounce.soft(),
                        label = "navIndicator",
                    )

                    // Smoothly sliding pill highlight behind active tab
                    Box(Modifier.matchParentSize()) {
                        Box(
                            modifier = Modifier
                                .offset(x = indicatorOffset)
                                .width(tabWidth)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(colors.glassSelection),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        tabs.forEach { tab ->
                            val active = tab == selectedTab
                            val icon = when (tab) {
                                MainNavTab.CHATS -> if (active) TalkoraIcons.ChatBubbleActive else TalkoraIcons.ChatBubble
                                MainNavTab.FRIENDS -> TalkoraIcons.Friends
                                MainNavTab.CALLS -> TalkoraIcons.Phone
                                MainNavTab.SETTINGS -> TalkoraIcons.Settings
                            }
                            val tint by animateColorAsState(
                                targetValue = if (active) colors.accent else colors.textPrimary,
                                animationSpec = tween(160),
                                label = "tabTint",
                            )

                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                        role = Role.Tab,
                                    ) { onSelectTab(tab) }
                                    .padding(vertical = 4.dp)
                                    .semantics { contentDescription = tab.label },
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Box(contentAlignment = Alignment.TopEnd) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = tint,
                                        modifier = Modifier.size(24.dp).popOn(active, from = if (active) 0.7f else 0.92f, onFirst = false),
                                    )
                                    if (!active && (tab == MainNavTab.CHATS && totalUnread > 0 || tab == MainNavTab.CALLS && missedCalls || tab == MainNavTab.FRIENDS && friendRequests > 0)) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .popOn(tab)
                                                .clip(CircleShape)
                                                .background(if (tab == MainNavTab.CALLS || tab == MainNavTab.FRIENDS) colors.destructive else colors.accent),
                                        )
                                    }
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp, lineHeight = 12.sp),
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    color = tint,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
            if (onSearch != null) {
                // The kit's separate glass circle for search, beside the tabs.
                Surface(
                    onClick = onSearch,
                    shape = CircleShape,
                    color = colors.glass,
                    border = BorderStroke(0.5.dp, colors.glassBorder),
                    modifier = Modifier
                        .size(62.dp)
                        .shadow(
                            elevation = if (colors.isDark) 8.dp else 10.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = 0.08f),
                            spotColor = Color.Black.copy(alpha = 0.08f),
                        )
                        .semantics { contentDescription = "Search" },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

/**
 * The kit's glass group of header buttons: one 44-high capsule holding a few 36 icon buttons
 * (Chats' "new story / new chat" pair).
 */
@Composable
fun GlassButtonGroup(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = CircleShape,
        color = colors.glass,
        border = BorderStroke(0.5.dp, colors.glassBorder),
        modifier = modifier.height(44.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/** One icon inside a [GlassButtonGroup]. */
@Composable
fun GlassGroupIcon(icon: ImageVector, contentDescription: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TalkoraTheme.colors.textPrimary, modifier = Modifier.size(22.dp))
    }
}

/** A glass text button for a header ("Edit", "Done"), 44 high. */
@Composable
fun GlassTextButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, accent: Boolean = false) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (accent) colors.accent else colors.glass,
        border = if (accent) null else BorderStroke(0.5.dp, colors.glassBorder),
        modifier = modifier.height(44.dp),
    ) {
        Box(Modifier.padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (accent) colors.onAccent else colors.textPrimary,
                maxLines = 1,
            )
        }
    }
}

/** One segment of [GlassFolderTabs]. */
data class FolderTab(val key: String, val label: String, val count: Int = 0, val countMuted: Boolean = false)

/**
 * The kit's folder tabs: a 41-high glass capsule of 35-high segments that scrolls sideways; the chosen one sits on a
 * light pill. A count rides after each label in a small round badge (blue, or grey when muted).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GlassFolderTabs(
    tabs: List<FolderTab>,
    selectedKey: String?,
    onSelect: (FolderTab) -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((FolderTab) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    /** A segmented control: the segments share the width evenly (two or three short choices). */
    equalWidth: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    // Where each segment sits, measured from the capsule's left edge, so the light pill can glide between them.
    var origin by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val spots = remember { androidx.compose.runtime.mutableStateMapOf<String, Pair<Float, Float>>() }
    val pillX = remember { androidx.compose.animation.core.Animatable(0f) }
    val pillW = remember { androidx.compose.animation.core.Animatable(0f) }
    var shownKey by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val selectedVisible by remember(equalWidth, selectedKey, tabs) {
        androidx.compose.runtime.derivedStateOf {
            if (selectedKey == null) {
                false
            } else if (equalWidth) {
                tabs.any { it.key == selectedKey }
            } else {
                listState.layoutInfo.visibleItemsInfo.any { it.key == selectedKey }
            }
        }
    }
    val target = if (selectedVisible) selectedKey?.let { spots[it] } else null
    LaunchedEffect(selectedKey, target, selectedVisible) {
        if (!selectedVisible) {
            shownKey = null
            return@LaunchedEffect
        }
        val (x, w) = target ?: return@LaunchedEffect
        if (shownKey == null || shownKey == selectedKey || pillW.value == 0f) {
            // First show, or the row scrolled: follow at once.
            pillX.snapTo(x); pillW.snapTo(w)
        } else {
            val spec = androidx.compose.animation.core.spring<Float>(dampingRatio = 0.78f, stiffness = 520f)
            kotlinx.coroutines.coroutineScope {
                launch { pillX.animateTo(x, spec) }
                launch { pillW.animateTo(w, spec) }
            }
        }
        shownKey = selectedKey
    }

    @Composable
    fun segment(tab: FolderTab, segmentModifier: Modifier) {
        val selected = tab.key == selectedKey
        Row(
            modifier = segmentModifier
                .height(35.dp)
                .onGloballyPositioned { c ->
                    spots[tab.key] = (c.positionInWindow().x - origin) to c.size.width.toFloat()
                }
                .clip(CircleShape)
                .combinedClickable(
                    onClick = { onSelect(tab) },
                    onLongClick = onLongPress?.let { { it(tab) } },
                    role = Role.Tab,
                )
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        ) {
            Text(
                tab.label,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp, lineHeight = 18.sp),
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
            )
            if (tab.count > 0) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 18.dp)
                        .widthIn(min = 18.dp)
                        .clip(CircleShape)
                        .background(if (tab.countMuted) Color(0xFF787878).copy(alpha = 0.2f) else colors.accent)
                        .padding(horizontal = 5.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        formatUnreadCount(tab.count),
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (tab.countMuted) colors.textPrimary else colors.onAccent,
                    )
                }
            }
        }
    }
    Surface(
        shape = CircleShape,
        color = colors.glass,
        border = BorderStroke(0.5.dp, colors.glassBorder),
        modifier = modifier
            .fillMaxWidth()
            .height(41.dp)
            .onGloballyPositioned { origin = it.positionInWindow().x },
    ) {
        Box(contentAlignment = Alignment.CenterStart) {
            // The light pill under the chosen segment; it slides with a spring when the choice changes.
            if (target != null && pillW.value > 0f) {
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(pillX.value.toInt(), 0) }
                        .width(with(density) { pillW.value.toDp() })
                        .height(35.dp)
                        .clip(CircleShape)
                        .background(colors.glassSelection),
                )
            }
            if (equalWidth) {
                Row(Modifier.padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    tabs.forEach { segment(it, Modifier.weight(1f)) }
                    trailing?.invoke()
                }
            } else androidx.compose.foundation.lazy.LazyRow(
                state = listState,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(tabs.size, key = { tabs[it].key }) { i -> segment(tabs[i], Modifier) }
                if (trailing != null) item(key = "trailing") { trailing() }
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
            .heightIn(min = 40.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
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
