@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.talkora.ui.chats

import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.isRelay
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

@Composable
fun SearchAndNewChatScreen(
    title: String,
    uiState: SearchUiState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onConversationClick: (ConversationId) -> Unit,
    onUserClick: (UserId) -> Unit,
    onDismissError: () -> Unit,
    /** Set on the New call screen: people are rung, not written to. */
    onCall: ((UserId, video: Boolean) -> Unit)? = null,
    /** Set on New chat: shows "New group" at the top. */
    onNewGroup: (() -> Unit)? = null,
    /** Set on Search: typing the user's secret vault code silently unlocks hidden locked chats. */
    onOpenVault: (() -> Unit)? = null,
    /** Set on Search: a message found in any chat opens that chat at it. */
    onMessageClick: ((ConversationId, com.talkora.core.contracts.MessageId) -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val cleanQuery = uiState.query.trim().removePrefix("@")
    androidx.compose.runtime.LaunchedEffect(uiState.query) {
        if (onOpenVault != null && com.talkora.ui.profile.PrivacyFlags.matchesVaultCode(context, uiState.query)) {
            onQueryChange("")
            onOpenVault()
        }
    }
    val searchMode = onOpenVault != null
    val chatsOpen by AppLockState.chatsOpen.collectAsStateWithLifecycle()
    var rawRecents by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(if (searchMode) RecentSearches.load(context) else emptyList()) }
    val recents = androidx.compose.runtime.remember(rawRecents, uiState.lockedChatIds, uiState.lockedUserIds, chatsOpen) {
        if (chatsOpen) rawRecents
        else rawRecents.filterNot { r ->
            (r.conversationId != null && r.conversationId in uiState.lockedChatIds) ||
                (r.userId != null && r.userId in uiState.lockedUserIds)
        }
    }
    fun keepRecent(item: RecentSearch) { if (searchMode) RecentSearches.add(context, item) }
    // Relay takes no calls and calls are one-to-one, so picking someone to call leaves Relay and groups out.
    val people = if (onCall == null) uiState.userResults else uiState.userResults.filterNot { it.id.isRelay }
    val messages = if (chatsOpen) uiState.messageResults else uiState.messageResults.filterNot { it.conversationId.value in uiState.lockedChatIds }
    val chats = if (onCall == null) uiState.matchingConversations else uiState.matchingConversations.filter { it.group == null && it.otherUser?.isRelay != true }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        if (searchMode) {
            // The kit's search bar: a glass back button beside the glass field.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SoftCircleIconButton(icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack)
                CompactSearchField(
                    value = uiState.query,
                    onValueChange = onQueryChange,
                    placeholder = "Search chats or @username",
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            // New chat / New call: the kit's sheet bar, a centred title with a glass back button.
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)
                    .height(44.dp),
            ) {
                SoftCircleIconButton(icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack, modifier = Modifier.align(Alignment.CenterStart))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            CompactSearchField(
                value = uiState.query,
                onValueChange = onQueryChange,
                placeholder = "Search chats or @username",
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            )
        }

        if (uiState.error != null) {
            TalkoraErrorBanner(
                message = uiState.error,
                onDismiss = onDismissError,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = 8.dp),
        ) {
            if (onNewGroup != null && uiState.query.isBlank()) {
                item(key = "new_group") { NewGroupRow(onNewGroup) }
            }
            if (searchMode && uiState.query.isBlank()) {
                if (recents.isEmpty()) {
                    item(key = "recent_empty") {
                        Text(
                            "No recent searches",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                } else {
                    item(key = "recent_header") {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            SectionLabel("Recent", Modifier.weight(1f), padded = false)
                            androidx.compose.material3.TextButton(onClick = { RecentSearches.clear(context); rawRecents = emptyList() }) {
                                Text("Clear", style = MaterialTheme.typography.bodyMedium, color = colors.accent)
                            }
                        }
                    }
                    // The kit's recent strip: round photos with a name under each; long-press one to forget it.
                    item(key = "recent_row") {
                        androidx.compose.foundation.lazy.LazyRow(
                            contentPadding = PaddingValues(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(bottom = 8.dp),
                        ) {
                            items(recents.size, key = { "r_${recents[it].key}" }) { i ->
                                val r = recents[i]
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier
                                        .width(68.dp)
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(14.dp))
                                        .combinedClickable(
                                            onClick = {
                                                keepRecent(r)
                                                r.conversationId?.let { onConversationClick(ConversationId(it)) } ?: r.userId?.let { onUserClick(UserId(it)) }
                                            },
                                            onLongClick = {
                                                RecentSearches.remove(context, r.key)
                                                rawRecents = rawRecents.filterNot { it.key == r.key }
                                            },
                                            onLongClickLabel = "Remove ${r.name}",
                                        )
                                        .padding(vertical = 4.dp),
                                ) {
                                    TalkoraAvatar(name = r.name, photo = r.photoPath?.let { com.talkora.core.contracts.MediaRef(it) }, size = 56.dp)
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        r.name.substringBefore(' '),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            // Section 1: People directory search
            if (cleanQuery.length >= 3) {
                item(key = "people_header") {
                    SectionLabel("People on Relay")
                }
                if (uiState.searchingUsers) {
                    item(key = "people_loading") {
                        com.talkora.ui.components.SearchResultsSkeleton(rows = 4)
                    }
                } else if (people.isEmpty()) {
                    item(key = "people_empty") {
                        Text(
                            text = "No users found starting with \"@$cleanQuery\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    items(people, key = { "u_${it.id.value}" }) { profile ->
                        UserSearchRow(
                            profile = profile,
                            opening = uiState.openingUserId == profile.id,
                            onClick = {
                                keepRecent(RecentSearch("u_${profile.id.value}", profile.displayName.ifBlank { profile.username }, "@${profile.username}", profile.photo?.path, null, profile.id.value))
                                onCall?.invoke(profile.id, false) ?: onUserClick(profile.id)
                            },
                            onCall = onCall?.let { call -> { video -> call(profile.id, video) } },
                        )
                    }
                }
            } else if (cleanQuery.isNotEmpty()) {
                item(key = "people_hint") {
                    Text(
                        text = "Type at least 3 characters to search people by username.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMuted,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }

            // Section 2: Matching existing conversations / contacts
            if (chats.isNotEmpty() && !(searchMode && uiState.query.isBlank())) {
                item(key = "chats_header") {
                    SectionLabel(if (uiState.query.isBlank()) "Contacts & recent chats" else "Conversations")
                }
                items(chats, key = { "c_${it.id.value}" }) { summary ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val person = summary.otherUser
                                keepRecent(RecentSearch("c_${summary.id.value}", summary.title, if (summary.group != null) "Group" else null, summary.photo?.path, summary.id.value, null))
                                if (onCall != null && person != null) onCall(person, false) else onConversationClick(summary.id)
                            }
                            .kitSeparator()
                            .padding(horizontal = 16.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TalkoraAvatar(name = summary.title, photo = summary.photo, size = 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = summary.title,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (summary.group == null) com.talkora.ui.relay.NameBadge(summary.otherUser, 15.dp, Modifier.padding(start = 4.dp))
                            }
                            summary.lastMessage?.takeIf { onCall == null }?.let { last ->
                                val preview = com.talkora.ui.components.formatLastMessagePreview(last.kind, last.text)
                                if (preview.isNotBlank()) {
                                    Text(
                                        text = preview,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        val person = summary.otherUser
                        if (onCall != null && person != null) CallButtons { video -> onCall(person, video) }
                    }
                }
            } else if (cleanQuery.length < 3 && uiState.query.isNotBlank() && (onMessageClick == null || (messages.isEmpty() && !uiState.searchingMessages))) {
                item(key = "empty_search") {
                    TalkoraEmptyState(
                        icon = TalkoraIcons.Search,
                        title = "No matching conversations",
                        subtitle = "Keep typing (3+ characters) to search all Relay usernames.",
                    )
                }
            }

            // Section 3: Messages in every chat on this phone
            if (onMessageClick != null && uiState.query.trim().length >= 2) {
                item(key = "messages_header") { SectionLabel("Messages") }
                if (messages.isEmpty()) {
                    item(key = "messages_empty") {
                        Text(
                            text = if (uiState.searchingMessages) "Searching your chats\u2026" else "No messages with \"${uiState.query.trim()}\".",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        )
                    }
                } else {
                    items(messages, key = { "m_${it.message.id.value}" }) { found ->
                        com.talkora.ui.conversation.MessageSearchRow(
                            item = found,
                            words = uiState.query,
                            photo = uiState.chatPhotos[found.conversationId.value],
                            onClick = { onMessageClick(found.conversationId, found.message.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CallButtons(onCall: (video: Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SoftCircleIconButton(icon = TalkoraIcons.Phone, contentDescription = "Voice call", onClick = { onCall(false) }, size = 44.dp)
        SoftCircleIconButton(icon = TalkoraIcons.Video, contentDescription = "Video call", onClick = { onCall(true) }, size = 44.dp)
    }
}

/** The kit's small grey section header over a plain list ("RECENT", "PEOPLE ON RELAY"). */
@Composable
private fun SectionLabel(text: String, modifier: Modifier = Modifier, padded: Boolean = true) {
    Text(
        text = text.uppercase(),
        style = MaterialTheme.typography.labelMedium.copy(letterSpacing = 0.3.sp),
        color = TalkoraTheme.colors.textSecondary,
        modifier = modifier.then(if (padded) Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp) else Modifier),
    )
}

/** A hairline under a 44-avatar list row, from where the words start, as in the kit's lists. */
@Composable
private fun Modifier.kitSeparator(): Modifier {
    val line = TalkoraTheme.colors.surfaceBorder
    return drawBehind {
        val x = 72.dp.toPx()
        drawLine(line, androidx.compose.ui.geometry.Offset(x, size.height - 0.5f), androidx.compose.ui.geometry.Offset(size.width, size.height - 0.5f), 0.5.dp.toPx())
    }
}

@Composable
private fun UserSearchRow(
    profile: Profile,
    opening: Boolean,
    onClick: () -> Unit,
    onCall: ((video: Boolean) -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = !opening, onClick = onClick)
            .kitSeparator()
            .padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TalkoraAvatar(name = profile.displayName, photo = profile.photo, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = profile.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                com.talkora.ui.relay.NameBadge(profile.id, 15.dp, Modifier.padding(start = 4.dp))
            }
            Text(
                text = "@${profile.username}" + if (profile.bio.isNotBlank()) " · ${profile.bio}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        onCall?.let { CallButtons(it) }
        if (opening) {
            CircularProgressIndicator(
                color = colors.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}
