package com.talkora.ui.chats

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.talkora.ui.components.formatDurationMs
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.talkora.ui.components.DeviceChecks
import com.talkora.ui.theme.Bounce
import com.talkora.ui.LocalFeatures
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.isRelay
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DeliveryTicks
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.TalkoraFilterPill
import com.talkora.ui.components.TalkoraLoadingListSkeleton
import com.talkora.ui.components.UnreadCountBadge
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.formatLastMessagePreview
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant

/**
 * Main Chats list screen faithful to the left screen of d7ee638f3450a9afe694e41c333ec3cc.webp:
 * bold "Chats" title, 3 circular soft header buttons, horizontal pill filters, clean whitespace-only
 * rows with pinned/unread/delivery badges, and generous bottom clearance for the floating nav pill.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ChatsScreen(
    uiState: ChatsUiState,
    onSelectFilter: (ChatFilter) -> Unit,
    onConversationClick: (ConversationId) -> Unit,
    onSearchClick: () -> Unit,
    onNewChatClick: () -> Unit,
    onNewGroupClick: () -> Unit = {},
    onCamera: () -> Unit,
    requestCount: Int,
    onRequests: () -> Unit,
    onLockedChats: () -> Unit = {},
    onFixDelivery: () -> Unit,
    onSettingsClick: () -> Unit,
    onOpenUserProfile: (ConversationId, UserId) -> Unit,
    onTogglePin: (ConversationSummary) -> Unit,
    onToggleMute: (ConversationSummary) -> Unit,
    onToggleArchive: (ConversationSummary) -> Unit,
    onDismissError: () -> Unit,
    onDeleteChat: (ConversationSummary) -> Unit = {},
    drafts: Map<ConversationId, com.talkora.core.contracts.Draft> = emptyMap(),
    update: com.talkora.core.contracts.AppUpdate? = null,
    onUpdate: (com.talkora.core.contracts.AppUpdate) -> Unit = {},
    updateProgress: com.talkora.core.contracts.UpdateProgress = com.talkora.core.contracts.UpdateProgress.Idle,
    onUpdateLater: () -> Unit = {},
    /** Another card under the update card, such as the offer to restore a backup. */
    extraCard: @Composable () -> Unit = {},
    /** Story circles, over all chats. */
    stories: @Composable () -> Unit = {},
    /** Friends with a live story; true when I haven't seen all of it. */
    storyRings: Map<UserId, Boolean> = emptyMap(),
    onOpenStory: (UserId) -> Unit = {},
    /** Current signed-in user id to scope custom chat folders per account. */
    userScope: String = "",
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var menuExpanded by remember(userScope) { mutableStateOf(false) }
    var actionTarget by remember(userScope) { mutableStateOf<ConversationSummary?>(null) }
    var confirmDelete by remember(userScope) { mutableStateOf<ConversationSummary?>(null) }
    var folders by remember(userScope) { mutableStateOf(ChatFoldersStore.load(context, userScope)) }
    var activeFolderId by remember(userScope) { mutableStateOf<String?>(null) }
    var editingFolder by remember(userScope) { mutableStateOf<ChatFolder?>(null) }
    var creatingFolder by remember(userScope) { mutableStateOf(false) }
    var hideLocked by remember(userScope) { mutableStateOf(com.talkora.ui.profile.PrivacyFlags.isLockedHidden(context)) }
    LifecycleResumeEffect(userScope) {
        hideLocked = com.talkora.ui.profile.PrivacyFlags.isLockedHidden(context)
        onPauseOrDispose { }
    }
    val activeFolder = folders.firstOrNull { it.id == activeFolderId }
    val visibleConversations = remember(uiState.conversations, uiState.allActiveConversations, activeFolder) {
        if (activeFolder != null) uiState.allActiveConversations.filter { it.id.value in activeFolder.chatIds }
        else uiState.conversations
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        // Header: the app name on the left, camera and menu on the right (search sits below the stories).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 6.dp, top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Relay",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (LocalFeatures.current.media) androidx.compose.material3.IconButton(onClick = onCamera) {
                    Icon(TalkoraIcons.Camera, contentDescription = "Take a photo to send", tint = colors.textPrimary, modifier = Modifier.size(24.dp))
                }
                Box {
                    androidx.compose.material3.IconButton(onClick = { menuExpanded = true }) {
                        Icon(TalkoraIcons.MoreVertical, contentDescription = "More options", tint = colors.textPrimary, modifier = Modifier.size(24.dp))
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = colors.surfaceElevated,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        DropdownMenuItem(
                            text = { Text("New chat", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(TalkoraIcons.Plus, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onNewChatClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("New group", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(TalkoraIcons.Friends, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onNewGroupClick()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Archived chats", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(TalkoraIcons.Archive, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onSelectFilter(ChatFilter.ARCHIVED)
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("Settings", color = colors.textPrimary) },
                            leadingIcon = {
                                Icon(TalkoraIcons.Shield, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                            },
                            onClick = {
                                menuExpanded = false
                                onSettingsClick()
                            },
                        )
                    }
                }
            }
        }

        val mediaEnabled = LocalFeatures.current.media
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f),
            contentPadding = PaddingValues(top = 0.dp, bottom = 132.dp),
        ) {
            if (uiState.error != null) {
                item(key = "error") {
                    TalkoraErrorBanner(
                        message = uiState.error,
                        onDismiss = onDismissError,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }
            }

            item(key = "search") {
                // Scrolls off screen first, leaving Notes + Messages pinned below the top bar.
                Surface(
                    onClick = onSearchClick,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
                        .height(46.dp)
                        .semantics { contentDescription = "Search chats or @username" },
                ) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Search", style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary, maxLines = 1)
                    }
                }
            }
            // Notes + Messages header + filters stay pinned while the chat list scrolls underneath.
            stickyHeader(key = "notes_and_messages") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background),
                ) {
                    if (mediaEnabled) {
                        stories()
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Messages",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.TextButton(
                            onClick = onRequests,
                            modifier = Modifier.semantics(mergeDescendants = true) {
                                contentDescription = if (requestCount > 0) "Requests, $requestCount waiting" else "Requests"
                            },
                        ) {
                            Text("Requests", color = colors.textSecondary, style = MaterialTheme.typography.labelLarge)
                            if (requestCount > 0) {
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    requestCount.toString(),
                                    color = colors.accent,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            }
                        }
                    }
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 0.dp, bottom = 8.dp),
                    ) {
                        items(ChatFilter.entries, key = { it.name }) { filter ->
                            TalkoraFilterPill(
                                compact = true,
                                label = filter.label,
                                selected = activeFolder == null && uiState.filter == filter,
                                badgeCount = if (filter == ChatFilter.UNREAD) uiState.unreadChatsCount else 0,
                                onClick = {
                                    activeFolderId = null
                                    onSelectFilter(filter)
                                },
                            )
                        }
                        items(folders, key = { "folder_${it.id}" }) { folder ->
                            val selected = activeFolder?.id == folder.id
                            val unreadInFolder = uiState.allActiveConversations.count { it.id.value in folder.chatIds && it.unreadCount > 0 }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (selected) colors.accent else colors.surfaceSubtle,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .combinedClickable(
                                        onClick = { activeFolderId = folder.id },
                                        onLongClick = { editingFolder = folder },
                                    ),
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                ) {
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) colors.onAccent else colors.textPrimary,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                    if (unreadInFolder > 0) {
                                        Text(
                                            text = unreadInFolder.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) colors.onAccent.copy(alpha = 0.85f) else colors.accent,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            }
                        }
                        if (folders.size < 6) {
                            item(key = "add_folder") {
                                Surface(
                                    onClick = { creatingFolder = true },
                                    shape = RoundedCornerShape(50),
                                    color = colors.surfaceSubtle,
                                ) {
                                    Text(
                                        text = "+ Folder",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = colors.accent,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            item(key = "update") {
                UpdateCard(update, onUpdate, onUpdateLater, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), updateProgress)
            }
            item(key = "extra") { extraCard() }
            item(key = "delivery") { DeliveryHelp(onFixDelivery) }
            item(key = "locked") {
                AnimatedVisibility(uiState.lockedCount > 0 && uiState.filter == ChatFilter.ALL && activeFolder == null && !hideLocked, enter = expandVertically(Bounce.soft()) + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    LockedBanner(uiState.lockedCount, onLockedChats, Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
            }

            when {
                uiState.loading -> item(key = "skeleton") { TalkoraLoadingListSkeleton(rows = 7, includeNotes = true) }
                visibleConversations.isEmpty() -> item(key = "empty") {
                    val (title, subtitle, actionLabel) = if (activeFolder != null) {
                        Triple(
                            "No chats in ${activeFolder.name}",
                            "Edit this folder to add conversations, or long-press the folder pill anytime.",
                            "Edit folder",
                        )
                    } else when (uiState.filter) {
                        ChatFilter.ALL -> Triple(
                            "No conversations yet",
                            "Chat with your friends. Add someone from the Friends tab, and once they accept you can talk.",
                            "Find friends",
                        )
                        ChatFilter.FAVORITES -> Triple(
                            "No favorite chats",
                            "Long-press any conversation and pin it to keep it in Favorites.",
                            null,
                        )
                        ChatFilter.UNREAD -> Triple(
                            "All caught up",
                            "You have no unread messages right now.",
                            null,
                        )
                        ChatFilter.ARCHIVED -> Triple(
                            "No archived chats",
                            "Archived conversations will appear here.",
                            null,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                    ) {
                        TalkoraEmptyState(
                            icon = TalkoraIcons.ChatBubble,
                            title = title,
                            subtitle = subtitle,
                            actionLabel = actionLabel,
                            onAction = when {
                                activeFolder != null -> ({ editingFolder = activeFolder })
                                actionLabel != null -> onNewChatClick
                                else -> null
                            },
                        )
                    }
                }
                else -> {
                    items(
                        items = visibleConversations,
                        key = { it.id.value },
                    ) { summary ->
                        ChatRow(
                            summary = summary,
                            isOnline = summary.otherUser != null && summary.otherUser in uiState.onlineUsers,
                            onClick = { onConversationClick(summary.id) },
                            onLongClick = { actionTarget = summary },
                            draft = drafts[summary.id],
                            modifier = Modifier.animateItem(placementSpec = Bounce.soft()),
                            story = summary.otherUser?.takeIf { summary.group == null }?.let { storyRings[it] },
                            onOpenStory = { summary.otherUser?.let(onOpenStory) },
                        )
                    }
                }
            }
        }
    }

    if (creatingFolder || editingFolder != null) {
        val target = editingFolder
        FolderEditorSheet(
            editing = target,
            conversations = uiState.allActiveConversations,
            onSave = { name, chatIds ->
                folders = ChatFoldersStore.upsert(context, userScope, target?.id, name, chatIds)
                creatingFolder = false
                editingFolder = null
            },
            onDelete = target?.let { f ->
                {
                    folders = ChatFoldersStore.delete(context, userScope, f.id)
                    if (activeFolderId == f.id) activeFolderId = null
                    editingFolder = null
                }
            },
            onDismiss = {
                creatingFolder = false
                editingFolder = null
            },
        )
    }

    actionTarget?.let { target ->
        val isMuted = target.mutedUntil?.isAfter(Instant.now()) == true
        ModalBottomSheet(
            onDismissRequest = { actionTarget = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceElevated,
        ) {
            Column(modifier = Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
                val verifiedCtx = com.talkora.ui.relay.LocalVerified.current
                val pinnedCount = remember(uiState.allActiveConversations) { uiState.allActiveConversations.count { it.pinned } }
                val pinLimit = if (verifiedCtx.isVerified) 10 else 3
                SettingsRow(
                    icon = if (target.pinned) TalkoraIcons.PinOutline else TalkoraIcons.PinFilled,
                    title = if (target.pinned) "Unpin from Favorites" else "Pin to Favorites",
                    showChevron = false,
                    onClick = {
                        if (!target.pinned && pinnedCount >= pinLimit) {
                            actionTarget = null
                            if (!verifiedCtx.isVerified) {
                                verifiedCtx.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.PIN_MORE_CHATS)
                            }
                        } else {
                            onTogglePin(target)
                            actionTarget = null
                        }
                    },
                )
                SettingsRow(
                    icon = if (isMuted) TalkoraIcons.Bell else TalkoraIcons.BellOff,
                    title = if (isMuted) "Unmute notifications" else "Mute notifications",
                    showChevron = false,
                    onClick = {
                        onToggleMute(target)
                        actionTarget = null
                    },
                )
                SettingsRow(
                    icon = TalkoraIcons.Archive,
                    title = if (target.archived) "Unarchive conversation" else "Archive conversation",
                    showChevron = false,
                    onClick = {
                        onToggleArchive(target)
                        actionTarget = null
                    },
                )
                target.otherUser?.let { peerId ->
                    SettingsRow(
                        icon = TalkoraIcons.PersonCircle,
                        title = "View contact details",
                        showChevron = false,
                        onClick = {
                            onOpenUserProfile(target.id, peerId)
                            actionTarget = null
                        },
                    )
                }
                // Relay is part of the app: its chat always stays, so it can't be deleted.
                if (target.otherUser?.isRelay != true) SettingsRow(
                    icon = TalkoraIcons.Trash,
                    title = "Delete chat",
                    showChevron = false,
                    onClick = {
                        confirmDelete = target
                        actionTarget = null
                    },
                )
            }
        }
    }

    confirmDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete this chat?", color = colors.textPrimary) },
            text = {
                Text(
                    if (target.group != null) {
                        "Its messages and the chat leave your list, on all your phones. Other members keep their copy. A new message brings the chat back."
                    } else {
                        "Its messages and the chat leave your list, on all your phones. ${target.title} keeps their copy and stays in your contacts. A new message brings the chat back."
                    },
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDelete = null; onDeleteChat(target) }) {
                    Text("Delete chat", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

/** Shown only while this phone is known to hold messages back, and only until it is put away. */
@Composable
private fun DeliveryHelp(onFix: () -> Unit) {
    val context = LocalContext.current
    val colors = TalkoraTheme.colors
    val store = remember { context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        show = !store.getBoolean("delivery", false) && DeviceChecks.needsHelp(context)
        onPauseOrDispose { }
    }
    AnimatedVisibility(show, exit = shrinkVertically() + fadeOut()) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colors.accentSoft,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(onClick = onFix)) {
                    Text("Messages may arrive late or not at all", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        "Your phone stops Relay when it is closed. Tap to fix it.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                }
                IconButton(onClick = { store.edit().putBoolean("delivery", true).apply(); show = false }) {
                    Icon(TalkoraIcons.Close, contentDescription = "Dismiss", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRow(
    summary: ConversationSummary,
    isOnline: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    draft: com.talkora.core.contracts.Draft? = null,
    /** Null: no story. True: a story I haven't seen. */
    story: Boolean? = null,
    onOpenStory: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val hasUnread = summary.unreadCount > 0
    val isMuted = summary.mutedUntil?.isAfter(Instant.now()) == true
    val last = summary.lastMessage

    Row(
        modifier = modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (story != null) {
            // A story ring like the strip above; tap the photo to watch it.
            Box(
                Modifier
                    .size(60.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .border(
                        2.dp,
                        if (story) Brush.linearGradient(listOf(colors.accent, Color(0xFF8B5CF6)))
                        else androidx.compose.ui.graphics.SolidColor(colors.textMuted.copy(alpha = 0.5f)),
                        androidx.compose.foundation.shape.CircleShape,
                    )
                    .clickable(onClickLabel = "View story", onClick = onOpenStory),
                contentAlignment = Alignment.Center,
            ) {
                TalkoraAvatar(
                    name = summary.title,
                    photo = summary.photo,
                    size = 52.dp,
                    isOnline = isOnline,
                    ring = com.talkora.ui.relay.verifiedRing(summary.otherUser),
                )
            }
        } else {
            TalkoraAvatar(
                name = summary.title,
                photo = summary.photo,
                size = 54.dp,
                isOnline = isOnline,
                ring = if (summary.group == null) com.talkora.ui.relay.verifiedRing(summary.otherUser) else Modifier,
            )
        }
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (hasUnread) FontWeight.Bold else FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (summary.group == null) com.talkora.ui.relay.NameBadge(
                        user = summary.otherUser,
                        size = 15.dp,
                        modifier = Modifier.padding(start = 4.dp),
                        name = summary.title,
                        photo = summary.photo,
                    )
                }
                if (last != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = last.sentAt.formatChatListTime(),
                        fontSize = 12.sp,
                        fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (hasUnread) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val call = com.talkora.ui.calls.LocalActiveCall.current
                    ?.takeIf { it.peer.id == summary.otherUser && it.phase != com.talkora.core.contracts.CallPhase.ENDED }
                if (call == null && draft == null && last != null && last.fromMe) {
                    DeliveryTicks(
                        status = last.status,
                        onBlueBubble = false,
                        modifier = Modifier.padding(end = 5.dp),
                    )
                }
                // A call with them going on now is shown instead of the last message.
                if (call != null) {
                    val green = colors.online
                    Icon(
                        if (call.video) TalkoraIcons.Video else TalkoraIcons.Phone, contentDescription = null, tint = green,
                        modifier = Modifier.padding(end = 5.dp).size(15.dp),
                    )
                    Text(
                        text = (if (call.video) "Video call" else "Voice call"),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = green, maxLines = 1,
                    )
                    Text(
                        text = " · " + com.talkora.ui.calls.rememberCallStatus(call),
                        style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else if (draft != null) {
                    // Something left unsent here, as WhatsApp shows it.
                    Text(
                        "Draft: ", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold,
                        color = colors.online, maxLines = 1,
                    )
                    if (draft.text.isBlank() && draft.voice != null) {
                        Icon(TalkoraIcons.Mic, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.padding(end = 3.dp).size(15.dp))
                    }
                    Text(
                        text = draft.text.ifBlank { draft.voice?.let { "Voice message " + formatDurationMs(it.durationMs) }.orEmpty() }.replace('\n', ' '),
                        style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else Text(
                    text = if (last != null) {
                        formatLastMessagePreview(last.kind, last.text).let { text ->
                            last.senderName?.let { "${it.substringBefore(' ')}: $text" } ?: text
                        }
                    } else {
                        "Say hello"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (hasUnread) FontWeight.Medium else FontWeight.Normal,
                    color = if (hasUnread) colors.textPrimary else colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (isMuted) {
                        Icon(
                            imageVector = TalkoraIcons.BellOff,
                            contentDescription = "Muted",
                            tint = colors.textMuted,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    if (summary.pinned) {
                        Icon(
                            imageVector = TalkoraIcons.PinFilled,
                            contentDescription = "Pinned",
                            tint = colors.accent,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    if (hasUnread) {
                        UnreadCountBadge(count = summary.unreadCount)
                    }
                }
            }
        }
    }
}
