package com.talkora.ui.chats

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
    onChannelsClick: () -> Unit = {},
    onSavedClick: () -> Unit = {},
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
    /** Removes every message for this person but keeps the chat: the Relay chat always stays. */
    onClearChat: (ConversationSummary) -> Unit = {},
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
    /** On a tablet, the chat open beside the list: its row is tinted so it's easy to find. */
    selectedId: ConversationId? = null,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var menuExpanded by remember(userScope) { mutableStateOf(false) }
    var actionTarget by remember(userScope) { mutableStateOf<ConversationSummary?>(null) }
    var confirmDelete by remember(userScope) { mutableStateOf<ConversationSummary?>(null) }
    var confirmClearRelay by remember(userScope) { mutableStateOf<ConversationSummary?>(null) }
    var folders by remember(userScope) { mutableStateOf(ChatFoldersStore.load(context, userScope)) }
    var activeFolderId by remember(userScope) { mutableStateOf<String?>(null) }
    var editingFolder by remember(userScope) { mutableStateOf<ChatFolder?>(null) }
    var creatingFolder by remember(userScope) { mutableStateOf(false) }
    var hideLocked by remember(userScope) { mutableStateOf(com.talkora.ui.profile.PrivacyFlags.isLockedHidden(context)) }
    var favorites by remember(userScope) { mutableStateOf(ChatFavoritesStore.load(context, userScope)) }
    // Chats I marked as unread; they count as unread here until opened.
    val markedUnread by remember(userScope) { ChatUnreadMarks.observe(context, userScope) }.collectAsState()
    val markedOnly = remember(markedUnread, uiState.allActiveConversations) {
        uiState.allActiveConversations.count { it.unreadCount == 0 && it.id.value in markedUnread }
    }
    LifecycleResumeEffect(userScope) {
        hideLocked = com.talkora.ui.profile.PrivacyFlags.isLockedHidden(context)
        favorites = ChatFavoritesStore.load(context, userScope)
        onPauseOrDispose { }
    }
    LaunchedEffect(userScope, uiState.allActiveConversations.isNotEmpty()) {
        if (uiState.allActiveConversations.isNotEmpty()) {
            val pinnedIds = uiState.allActiveConversations.filter { it.pinned }.map { it.id.value }.toSet()
            ChatFavoritesStore.seedOnce(context, userScope, pinnedIds)?.let { favorites = it }
        }
    }
    val activeFolder = folders.firstOrNull { it.id == activeFolderId }
    val visibleConversations = remember(uiState.conversations, uiState.allActiveConversations, activeFolder, favorites, uiState.filter, markedUnread) {
        if (activeFolder != null) uiState.allActiveConversations.filter { it.id.value in activeFolder.chatIds }
        else if (uiState.filter == ChatFilter.FAVORITES) uiState.allActiveConversations.filter { it.id.value in favorites }
        else if (uiState.filter == ChatFilter.UNREAD) uiState.allActiveConversations.filter { it.unreadCount > 0 || it.id.value in markedUnread }
        else uiState.conversations
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        // Header, as the kit's chat list: a glass camera button, the title in the middle, and a glass pair on the right
        // (new message, more). Search lives in the round button beside the tab bar.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)
                .height(44.dp),
        ) {
            if (LocalFeatures.current.media) {
                com.talkora.ui.components.SoftCircleIconButton(
                    icon = TalkoraIcons.Camera,
                    contentDescription = "Take a photo to send",
                    onClick = onCamera,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
            }
            Text(
                text = "Chats",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.align(Alignment.Center),
            )
            Box(Modifier.align(Alignment.CenterEnd)) {
                com.talkora.ui.components.GlassButtonGroup {
                    com.talkora.ui.components.GlassGroupIcon(TalkoraIcons.Compose, "New chat", onNewChatClick)
                    com.talkora.ui.components.GlassGroupIcon(TalkoraIcons.MoreHorizontal, "More options") { menuExpanded = true }
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = colors.surfaceElevated,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    @Composable
                    fun item(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) = DropdownMenuItem(
                        text = { Text(label, color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge) },
                        trailingIcon = { Icon(icon, null, tint = colors.textPrimary, modifier = Modifier.size(20.dp)) },
                        onClick = {
                            menuExpanded = false
                            onClick()
                        },
                    )
                    item("New group", TalkoraIcons.Friends, onNewGroupClick)
                    item("Channels", TalkoraIcons.ChatBubble, onChannelsClick)
                    item("Saved messages", TalkoraIcons.Bookmark, onSavedClick)
                    item(if (requestCount > 0) "Message requests ($requestCount)" else "Message requests", TalkoraIcons.PersonAdd, onRequests)
                    item("Archived chats", TalkoraIcons.Archive) { activeFolderId = null; onSelectFilter(ChatFilter.ARCHIVED) }
                    item("Settings", TalkoraIcons.Settings, onSettingsClick)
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

            // Stories and folder tabs stay pinned while the chat list scrolls underneath.
            stickyHeader(key = "notes_and_messages") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.background),
                ) {
                    if (mediaEnabled) {
                        stories()
                    }
                    val tabs = remember(folders, uiState.unreadChatsCount, markedOnly, markedUnread, uiState.allActiveConversations) {
                        ChatFilter.entries.map {
                            com.talkora.ui.components.FolderTab(it.name, it.label, if (it == ChatFilter.UNREAD) uiState.unreadChatsCount + markedOnly else 0)
                        } + folders.map { folder ->
                            com.talkora.ui.components.FolderTab(
                                "folder_${folder.id}",
                                folder.name,
                                uiState.allActiveConversations.count { it.id.value in folder.chatIds && (it.unreadCount > 0 || it.id.value in markedUnread) },
                            )
                        }
                    }
                    com.talkora.ui.components.GlassFolderTabs(
                        tabs = tabs,
                        selectedKey = activeFolder?.let { "folder_${it.id}" } ?: uiState.filter.name,
                        onSelect = { tab ->
                            if (tab.key.startsWith("folder_")) {
                                activeFolderId = tab.key.removePrefix("folder_")
                            } else {
                                activeFolderId = null
                                onSelectFilter(ChatFilter.valueOf(tab.key))
                            }
                        },
                        onLongPress = { tab ->
                            if (tab.key.startsWith("folder_")) editingFolder = folders.firstOrNull { "folder_${it.id}" == tab.key }
                        },
                        trailing = if (folders.size < 6) ({
                            Box(
                                modifier = Modifier
                                    .size(35.dp)
                                    .clip(CircleShape)
                                    .clickable(onClickLabel = "New folder") { creatingFolder = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(TalkoraIcons.Plus, contentDescription = "New folder", tint = colors.accent, modifier = Modifier.size(18.dp))
                            }
                        }) else null,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
                    )
                }
            }
            if (requestCount > 0) {
                item(key = "requests") { RequestsRow(requestCount, onRequests) }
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
                            "Long-press any chat and tap Add to Favorites to keep it here.",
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
                            onClick = {
                                ChatUnreadMarks.clear(context, userScope, summary.id.value)
                                onConversationClick(summary.id)
                            },
                            onLongClick = { actionTarget = summary },
                            markedUnread = summary.id.value in markedUnread,
                            draft = drafts[summary.id],
                            modifier = Modifier.animateItem(placementSpec = Bounce.soft()),
                            story = summary.otherUser?.takeIf { summary.group == null }?.let { storyRings[it] },
                            onOpenStory = { summary.otherUser?.let(onOpenStory) },
                            selected = summary.id == selectedId,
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
            containerColor = colors.groupedBackground,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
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
                    title = if (target.pinned) "Unpin chat" else "Pin chat",
                    showChevron = false,
                    onClick = {
                        if (!target.pinned && pinnedCount >= pinLimit) {
                            actionTarget = null
                            if (!verifiedCtx.isVerified) {
                                verifiedCtx.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.PIN_MORE_CHATS)
                            } else {
                                android.widget.Toast.makeText(
                                    context,
                                    "You can pin up to $pinLimit chats.",
                                    android.widget.Toast.LENGTH_SHORT,
                                ).show()
                            }
                        } else {
                            onTogglePin(target)
                            actionTarget = null
                        }
                    },
                )
                // Only on this phone: nobody is told, and read receipts stay as they are.
                val marked = target.id.value in markedUnread
                if (marked || target.unreadCount == 0) SettingsRow(
                    icon = TalkoraIcons.ChatBubble,
                    title = if (marked) "Mark as read" else "Mark as unread",
                    showChevron = false,
                    onClick = {
                        if (marked) ChatUnreadMarks.clear(context, userScope, target.id.value)
                        else ChatUnreadMarks.mark(context, userScope, target.id.value)
                        actionTarget = null
                    },
                )
                val isFavorite = target.id.value in favorites
                SettingsRow(
                    icon = if (isFavorite) TalkoraIcons.HeartFilled else TalkoraIcons.Heart,
                    title = if (isFavorite) "Remove from Favorites" else "Add to Favorites",
                    showChevron = false,
                    onClick = {
                        favorites = ChatFavoritesStore.toggle(context, userScope, target.id.value)
                        actionTarget = null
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
                // Relay is part of the app, so it can't be blocked or unfriended. Its chat can be cleared or deleted
                // like any other, and a new message from Relay brings it back.
                if (target.otherUser?.isRelay == true) SettingsRow(
                    icon = TalkoraIcons.Trash,
                    title = "Clear messages",
                    showChevron = false,
                    destructive = true,
                    onClick = {
                        confirmClearRelay = target
                        actionTarget = null
                    },
                )
                SettingsRow(
                    icon = TalkoraIcons.Trash,
                    title = "Delete chat",
                    showChevron = false,
                    destructive = true,
                    onClick = {
                        confirmDelete = target
                        actionTarget = null
                    },
                )
            }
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
                    if (target.otherUser?.isRelay == true) {
                        "Its messages and the chat leave your list, on all your phones. A new message from Relay brings the chat back."
                    } else if (target.group != null) {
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

    confirmClearRelay?.let { target ->
        AlertDialog(
            onDismissRequest = { confirmClearRelay = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Clear messages from Relay?", color = colors.textPrimary) },
            text = { Text("Every message in this chat is removed for you, on all your phones. The Relay chat itself stays.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { confirmClearRelay = null; onClearChat(target) }) {
                    Text("Clear messages", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmClearRelay = null }) { Text("Cancel", color = colors.textSecondary) } },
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
    /** I marked it to come back to: bold with a dot, though every message is read. */
    markedUnread: Boolean = false,
    /** The chat open beside the list on a tablet. */
    selected: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    val hasUnread = summary.unreadCount > 0 || markedUnread
    val isMuted = summary.mutedUntil?.isAfter(Instant.now()) == true
    val last = summary.lastMessage

    // The kit's chat row: 60 avatar, text from 84, a hairline under the text, pinned chats on a grey band.
    val separator = colors.surfaceBorder
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) colors.accentSoft else if (summary.pinned) colors.groupedBackground.copy(alpha = if (colors.isDark) 0.6f else 1f) else Color.Transparent)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .drawBehind {
                val x = 84.dp.toPx()
                drawLine(separator, androidx.compose.ui.geometry.Offset(x, size.height - 0.5f), androidx.compose.ui.geometry.Offset(size.width, size.height - 0.5f), 0.5.dp.toPx())
            }
            .heightIn(min = 78.dp)
            .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (story != null) {
            // A story ring like the strip above; tap the photo to watch it. The ring is its own round layer behind
            // the photo, so the online dot on the photo's corner isn't cut off by the round crop.
            Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .matchParentSize()
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .border(
                            2.dp,
                            if (story) Brush.linearGradient(listOf(colors.accent, Color(0xFF8B5CF6)))
                            else androidx.compose.ui.graphics.SolidColor(colors.textMuted.copy(alpha = 0.5f)),
                            androidx.compose.foundation.shape.CircleShape,
                        )
                        .clickable(onClickLabel = "View story", onClick = onOpenStory),
                )
                TalkoraAvatar(
                    name = summary.title,
                    photo = summary.photo,
                    size = 53.dp,
                    isOnline = isOnline,
                    ring = com.talkora.ui.relay.verifiedRing(summary.otherUser),
                )
            }
        } else {
            TalkoraAvatar(
                name = summary.title,
                photo = summary.photo,
                size = 60.dp,
                isOnline = isOnline,
                ring = if (summary.group == null) com.talkora.ui.relay.verifiedRing(summary.otherUser) else Modifier,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = summary.title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (hasUnread) FontWeight.SemiBold else FontWeight.Medium,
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
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Normal,
                        color = if (hasUnread) colors.accent else colors.textSecondary,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.height(2.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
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
                        }.replace(Regex("\\s*\n+\\s*"), " ")
                    } else {
                        "Say hello"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier.padding(top = 3.dp),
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
                            tint = colors.textMuted,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    if (summary.unreadCount > 0) {
                        UnreadCountBadge(count = summary.unreadCount)
                    } else if (markedUnread) {
                        Box(
                            Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(colors.accent)
                                .semantics { contentDescription = "Marked as unread" },
                        )
                    }
                }
            }
        }
    }
}

/** "Message requests" at the top of the list, drawn like the kit's Archived Chats row. */
@Composable
private fun RequestsRow(count: Int, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val separator = colors.surfaceBorder
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .drawBehind {
                val x = 84.dp.toPx()
                drawLine(separator, androidx.compose.ui.geometry.Offset(x, size.height - 0.5f), androidx.compose.ui.geometry.Offset(size.width, size.height - 0.5f), 0.5.dp.toPx())
            }
            .heightIn(min = 72.dp)
            .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
            .semantics(mergeDescendants = true) { contentDescription = "Message requests, $count waiting" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(60.dp).clip(CircleShape).background(colors.textMuted.copy(alpha = 0.55f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(TalkoraIcons.PersonAdd, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Message requests", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            Text(
                if (count == 1) "1 person wants to chat" else "$count people want to chat",
                style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1,
            )
        }
        UnreadCountBadge(count = count)
    }
}
