package com.talkora.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.UnreadCountBadge
import com.talkora.ui.components.formatLastMessagePreview
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RequestsViewModel @Inject constructor(private val conversations: ConversationRepository) : ViewModel() {
    val requests: StateFlow<List<ConversationSummary>> =
        conversations.observeRequests().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    private val busyIds = mutableSetOf<ConversationId>()

    fun accept(id: ConversationId, then: () -> Unit) = run(id, { conversations.accept(id) }, then)

    fun decline(id: ConversationId) = run(id, { conversations.decline(id) }, {})

    fun dismissError() {
        _error.value = null
    }

    private fun run(id: ConversationId, block: suspend () -> AppResult<Unit>, then: () -> Unit) {
        if (!busyIds.add(id)) return
        viewModelScope.launch {
            try {
                when (val result = block()) {
                    is AppResult.Success -> then()
                    is AppResult.Failure -> _error.value = result.error.toUserMessage()
                }
            } finally {
                busyIds.remove(id)
            }
        }
    }
}

/** Above the chats, only while somebody is waiting. */
@Composable
fun RequestsBanner(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceSubtle,
        modifier = modifier.fillMaxWidth().pressScale(interaction, 0.97f),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.PersonCircle, contentDescription = null, tint = colors.accent, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Message requests", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(
                    if (count == 1) "1 new person wants to talk" else "$count new people want to talk",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                )
            }
            UnreadCountBadge(count)
        }
    }
}

@Composable
fun RequestsScreen(
    requests: List<ConversationSummary>,
    error: String?,
    onBack: () -> Unit,
    onOpen: (ConversationId) -> Unit,
    onAccept: (ConversationId) -> Unit,
    onDecline: (ConversationId) -> Unit,
    onDismissError: () -> Unit,
    /** People asking to be friends: the only way someone new can reach you. */
    friendRequests: List<com.talkora.core.contracts.Friend> = emptyList(),
    busyFriends: Set<com.talkora.core.contracts.UserId> = emptySet(),
    onAnswerFriend: (com.talkora.core.contracts.UserId, Boolean) -> Unit = { _, _ -> },
    loading: Boolean = false,
) {
    val colors = TalkoraTheme.colors
    // Deleting a request can't be undone, so it asks first.
    var confirmDelete by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    confirmDelete?.let { id ->
        val who = requests.firstOrNull { it.id.value == id }?.title
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete this request?", color = colors.textPrimary) },
            text = { Text((who?.let { "$it's messages" } ?: "The messages") + " leave your requests.", color = colors.textSecondary) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDelete = null; onDecline(ConversationId(id)) }) {
                    Text("Delete", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = colors.textPrimary) }
            },
        )
    }
    Column(
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding(),
    ) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) { SubScreenTopBar(title = "Requests", onBack = onBack) }
        error?.let { TalkoraErrorBanner(message = it, onDismiss = onDismissError, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (loading && requests.isEmpty() && friendRequests.isEmpty()) {
            com.talkora.ui.components.FriendsListSkeleton(requestsStyle = true, rows = 5)
        } else if (requests.isEmpty() && friendRequests.isEmpty()) {
            TalkoraEmptyState(
                icon = TalkoraIcons.PersonCircle,
                title = "No requests",
                subtitle = "When someone new asks to be your friend or writes to you, you decide here.",
            )
            return@Column
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
            if (friendRequests.isNotEmpty()) {
                item(key = "h-friends") { RequestsHeader("Friend requests (${friendRequests.size})") }
                items(friendRequests, key = { "f-" + it.user.value }) { f ->
                    val busy = f.user in busyFriends
                    Column(
                        Modifier
                            .animateItem(placementSpec = Bounce.soft())
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TalkoraAvatar(name = f.name, photo = f.photo, size = 52.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    f.name, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = colors.textPrimary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "@" + f.username + " wants to be friends", style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ChoiceButton(if (busy) "…" else "Decline", colors.surfaceSubtle, colors.textPrimary, Modifier.weight(1f)) {
                                if (!busy) onAnswerFriend(f.user, false)
                            }
                            ChoiceButton(if (busy) "…" else "Accept", colors.accent, colors.onAccent, Modifier.weight(1f)) {
                                if (!busy) onAnswerFriend(f.user, true)
                            }
                        }
                    }
                }
            }
            if (requests.isNotEmpty()) {
                item(key = "h-messages") {
                    Column {
                        RequestsHeader("Message requests (${requests.size})")
                        Text(
                            "They can't call you, or see that you're online or have read this, until you accept.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            items(requests, key = { it.id.value }) { request ->
                Column(
                    Modifier
                        .animateItem(placementSpec = Bounce.soft())
                        .fillMaxWidth()
                        .clickable { onOpen(request.id) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TalkoraAvatar(name = request.title, photo = request.photo, size = 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                request.title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = colors.textPrimary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            request.lastMessage?.let {
                                Text(
                                    formatLastMessagePreview(it.kind, it.text), style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ChoiceButton("Delete", colors.surfaceSubtle, colors.textPrimary, Modifier.weight(1f)) { confirmDelete = request.id.value }
                        ChoiceButton("Accept", colors.accent, colors.onAccent, Modifier.weight(1f)) { onAccept(request.id) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChoiceButton(text: String, container: Color, content: Color, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = CircleShape,
        color = container,
        modifier = modifier.pressScale(interaction, 0.92f),
    ) {
        Text(
            text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = content,
            textAlign = TextAlign.Center, maxLines = 1, modifier = Modifier.padding(vertical = 13.dp, horizontal = 10.dp),
        )
    }
}

@Composable
private fun RequestsHeader(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = TalkoraTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp),
    )
}
