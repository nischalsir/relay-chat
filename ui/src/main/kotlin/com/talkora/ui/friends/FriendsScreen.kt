package com.talkora.ui.friends

import com.talkora.core.contracts.isRelay
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

data class FriendsUiState(
    /** Null until first loaded. */
    val all: List<Friend>? = null,
    val query: String = "",
    val results: List<Profile> = emptyList(),
    val searching: Boolean = false,
    val busy: Set<UserId> = emptySet(),
    val error: String? = null,
    val notice: String? = null,
) {
    /** Relay first, then everyone by name. */
    val friends get() = all.orEmpty().filter { it.state == FriendState.FRIEND }
        .sortedWith(compareBy({ !it.user.isRelay }, { it.name.lowercase() }))
    val incoming get() = all.orEmpty().filter { it.state == FriendState.INCOMING }
    val outgoing get() = all.orEmpty().filter { it.state == FriendState.OUTGOING }
    fun stateOf(user: UserId) = all.orEmpty().firstOrNull { it.user == user }?.state
}

@OptIn(FlowPreview::class)
@HiltViewModel
class FriendsViewModel @Inject constructor(
    private val friends: FriendRepository,
    private val profiles: ProfileRepository,
    private val conversations: ConversationRepository,
) : ViewModel() {
    private val query = MutableStateFlow("")
    private val results = MutableStateFlow<List<Profile>>(emptyList())
    private val searching = MutableStateFlow(false)
    private val busy = MutableStateFlow(emptySet<UserId>())
    private val error = MutableStateFlow<String?>(null)
    private val notice = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            query.debounce(260).distinctUntilChanged().collect { raw ->
                val clean = raw.trim().removePrefix("@").lowercase()
                if (clean.length < 3) {
                    results.value = emptyList()
                    searching.value = false
                    return@collect
                }
                searching.value = true
                error.value = null
                when (val res = profiles.search(clean)) {
                    is AppResult.Success -> results.value = res.value
                    is AppResult.Failure -> { results.value = emptyList(); error.value = res.error.toUserMessage() }
                }
                searching.value = false
            }
        }
    }

    val uiState: StateFlow<FriendsUiState> = combine(
        combine(friends.observe(), query, results, searching) { a, q, r, s -> FriendsUiState(all = a, query = q, results = r, searching = s) },
        busy, error, notice,
    ) { base, b, e, n -> base.copy(busy = b, error = e, notice = n) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FriendsUiState())

    fun onQuery(value: String) {
        val next = value.take(30)
        query.value = next
        val clean = next.trim().removePrefix("@")
        if (clean.length >= 3) {
            searching.value = true
            error.value = null
        } else {
            searching.value = false
            results.value = emptyList()
        }
    }

    fun add(profile: Profile) = act(profile.id) {
        friends.add(profile.id).also { res ->
            if (res is AppResult.Success) notice.value = if (res.value) "You and ${profile.displayName.ifBlank { profile.username }} are friends now" else "Friend request sent"
        }
    }

    fun answer(user: UserId, accept: Boolean) = act(user) { friends.answer(user, accept) }
    fun cancel(user: UserId) = act(user) { friends.cancel(user) }
    fun remove(user: UserId) = act(user) { friends.remove(user) }

    /**
     * Their chat. A chat id the friends list knows is used only if that chat is on this phone; one deleted from the
     * list goes through openDirect, which brings it back.
     */
    fun open(user: UserId, known: ConversationId?, onOpened: (ConversationId) -> Unit) {
        act(user) {
            if (known != null && conversations.observe(known).first() != null) {
                onOpened(known)
                AppResult.Success(Unit)
            } else {
                conversations.openDirect(user).also { if (it is AppResult.Success) onOpened(it.value) }
            }
        }
    }

    fun refresh() {
        viewModelScope.launch { friends.refresh() }
    }

    fun dismiss() {
        error.value = null
        notice.value = null
    }

    private fun act(user: UserId, call: suspend () -> AppResult<*>) {
        if (user in busy.value) return
        busy.value += user
        viewModelScope.launch {
            val res = call()
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
            busy.value -= user
        }
    }
}

/** The Friends tab: requests to answer, requests sent, and friends; a tap on a friend opens the chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    state: FriendsUiState,
    online: Set<UserId>,
    onAddFriend: () -> Unit,
    onOpen: (Friend) -> Unit,
    onAnswer: (UserId, Boolean) -> Unit,
    onCancel: (UserId) -> Unit,
    onRemove: (UserId) -> Unit,
    onCall: (Friend, Boolean) -> Unit,
    onMyCode: () -> Unit,
    onDismissFeedback: () -> Unit = {},
    /** Friends' stories, drawn over the tabs. */
    stories: @Composable () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    var picked by remember { mutableStateOf<Friend?>(null) }
    var removing by remember { mutableStateOf<Friend?>(null) }
    var declining by remember { mutableStateOf<Set<UserId>>(emptySet()) }
    var showRequests by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(state.busy) {
        declining = declining.filterTo(mutableSetOf()) { it in state.busy }
    }
    androidx.compose.runtime.LaunchedEffect(state.notice) {
        state.notice?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            onDismissFeedback()
        }
    }

    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Friends", style = MaterialTheme.typography.headlineLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SoftCircleIconButton(icon = TalkoraIcons.Camera, contentDescription = "My code", onClick = onMyCode)
                SoftCircleIconButton(icon = TalkoraIcons.PersonAdd, contentDescription = "Add friend", onClick = onAddFriend)
            }
        }
        state.error?.let { err ->
            com.talkora.ui.components.TalkoraErrorBanner(
                message = err,
                onDismiss = onDismissFeedback,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        val all = state.all
        when {
            all == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
            }
            all.isEmpty() -> TalkoraEmptyState(
                icon = TalkoraIcons.Friends,
                title = "No friends yet",
                subtitle = "Add friends by their username or code. Once they say yes, you can chat and call.",
                actionLabel = "Add friend",
                onAction = onAddFriend,
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    bottom = 112.dp + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
            ) {
                item(key = "stories") { stories() }
                item(key = "tabs") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        com.talkora.ui.components.TalkoraFilterPill(
                            label = "Friends", selected = !showRequests, compact = true, onClick = { showRequests = false },
                        )
                        com.talkora.ui.components.TalkoraFilterPill(
                            label = "Requests", selected = showRequests, compact = true,
                            badgeCount = state.incoming.size, onClick = { showRequests = true },
                        )
                    }
                }
                if (showRequests) {
                    item(key = "h-in") { Header(if (state.incoming.isEmpty()) "Received" else "Received (${state.incoming.size})") }
                    if (state.incoming.isEmpty()) item(key = "in-none") { Note("No one is waiting for an answer.") }
                    items(state.incoming, key = { "in-" + it.user.value }) { f ->
                        val isBusy = f.user in state.busy
                        val isDeclining = isBusy && f.user in declining
                        val isAccepting = isBusy && !isDeclining
                        PersonRow(f.name, "@" + f.username, f.photo, false, user = f.user) {
                            SmallButton("Accept", primary = true, busy = isAccepting, enabled = !isBusy) {
                                declining = declining - f.user
                                onAnswer(f.user, true)
                            }
                            Spacer(Modifier.width(6.dp))
                            SmallButton("Decline", busy = isDeclining, enabled = !isBusy) {
                                declining = declining + f.user
                                onAnswer(f.user, false)
                            }
                        }
                    }
                    item(key = "h-out") { Header(if (state.outgoing.isEmpty()) "Sent" else "Sent (${state.outgoing.size})") }
                    if (state.outgoing.isEmpty()) item(key = "out-none") { Note("Requests you send show here until they answer.") }
                    items(state.outgoing, key = { "out-" + it.user.value }) { f ->
                        PersonRow(f.name, "Waiting for an answer", f.photo, false, user = f.user) {
                            SmallButton("Cancel", busy = f.user in state.busy) { onCancel(f.user) }
                        }
                    }
                } else {
                    // Official accounts (Relay) sit apart from people, as channels.
                    val channels = state.friends.filter { it.user.isRelay }
                    val people = state.friends.filterNot { it.user.isRelay }
                    if (channels.isNotEmpty()) {
                        item(key = "h-channels") { Header("Channels") }
                        items(channels, key = { "c-" + it.user.value }) { f ->
                            PersonRow(
                                f.name, "Official account", f.photo, false,
                                onClick = { onOpen(f) }, onLongClick = { picked = f }, user = f.user,
                            ) {
                                if (f.user in state.busy) CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                    item(key = "h-friends") { Header(if (people.isEmpty()) "Friends" else "Friends (${people.size})") }
                    if (people.isEmpty()) item(key = "none") { Note("Your friends show here once they accept.") }
                    items(people, key = { "f-" + it.user.value }) { f ->
                        PersonRow(
                            f.name, "@" + f.username, f.photo, f.user in online,
                            onClick = { onOpen(f) }, onLongClick = { picked = f }, user = f.user,
                        ) {
                            if (f.user in state.busy) CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }

    picked?.let { f ->
        ModalBottomSheet(
            onDismissRequest = { picked = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.surfaceElevated,
        ) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                SettingsRow(icon = TalkoraIcons.ChatBubble, title = "Message", showChevron = false, onClick = { picked = null; onOpen(f) })
                // Relay is the app's own account: it takes no calls and always stays.
                if (!f.user.isRelay) {
                    SettingsRow(icon = TalkoraIcons.Phone, title = "Voice call", showChevron = false, onClick = { picked = null; onCall(f, false) })
                    SettingsRow(icon = TalkoraIcons.Video, title = "Video call", showChevron = false, onClick = { picked = null; onCall(f, true) })
                    SettingsRow(icon = TalkoraIcons.Trash, title = "Remove friend", showChevron = false, onClick = { picked = null; removing = f })
                }
            }
        }
    }
    removing?.let { f ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Remove ${f.name}?", color = colors.textPrimary) },
            text = { Text("You can still read your chat, but neither of you can send messages or call until you are friends again.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { removing = null; onRemove(f.user) }) { Text("Remove", color = colors.destructive, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

/** Find people by username; each shows what can be done with them. */
@Composable
fun AddFriendScreen(
    state: FriendsUiState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onAdd: (Profile) -> Unit,
    onAccept: (UserId) -> Unit,
    onOpen: (Profile) -> Unit,
    onScan: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            SoftCircleIconButton(icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text("Add friend", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
            SoftCircleIconButton(icon = TalkoraIcons.Camera, contentDescription = "Scan a code", onClick = onScan)
        }
        SoftPillTextField(
            value = state.query, onValueChange = onQuery, placeholder = "Search by username",
            leadingIcon = TalkoraIcons.Search, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        )
        val clean = state.query.trim().removePrefix("@")
        when {
            state.error != null -> Text(state.error, color = colors.destructive, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
            clean.length < 3 -> Text(
                "Type at least 3 letters of their username.", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(20.dp),
            )
            state.searching && state.results.isEmpty() -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
            }
            state.results.isEmpty() -> Text("Nobody found with that username.", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(state.results, key = { it.id.value }) { p ->
                val busy = p.id in state.busy
                PersonRow(p.displayName.ifBlank { p.username }, "@" + p.username, p.photo, false, user = p.id) {
                    when (state.stateOf(p.id)) {
                        FriendState.FRIEND -> SmallButton("Message", primary = true, busy = busy) { onOpen(p) }
                        FriendState.INCOMING -> SmallButton("Accept", primary = true, busy = busy) { onAccept(p.id) }
                        FriendState.OUTGOING -> Text("Requested", color = colors.textSecondary, style = MaterialTheme.typography.labelLarge)
                        null -> SmallButton("Add", primary = true, busy = busy) { onAdd(p) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text, color = TalkoraTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
    )
}

@Composable
private fun Header(text: String) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = TalkoraTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonRow(
    name: String,
    line: String,
    photo: com.talkora.core.contracts.MediaRef?,
    online: Boolean,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    user: com.talkora.core.contracts.UserId? = null,
    actions: @Composable () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TalkoraAvatar(name = name, photo = photo, size = 48.dp, isOnline = online, ring = com.talkora.ui.relay.verifiedRing(user))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                com.talkora.ui.relay.NameBadge(
                    user = user,
                    size = 15.dp,
                    modifier = Modifier.padding(start = 5.dp),
                    name = name,
                    photo = photo,
                )
            }
            Text(line, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(verticalAlignment = Alignment.CenterVertically) { actions() }
    }
}

@Composable
private fun SmallButton(label: String, primary: Boolean = false, busy: Boolean, enabled: Boolean = !busy, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val active = enabled && !busy
    Surface(
        onClick = onClick,
        enabled = active,
        shape = CircleShape,
        color = when {
            primary && active -> colors.accent
            primary -> colors.accent.copy(alpha = 0.45f)
            active -> colors.surfaceSubtle
            else -> colors.surfaceSubtle.copy(alpha = 0.55f)
        },
    ) {
        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            if (busy) CircularProgressIndicator(color = if (primary) colors.onAccent else colors.textPrimary, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
            else Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (primary) colors.onAccent else colors.textPrimary.copy(alpha = if (active) 1f else 0.5f),
                maxLines = 1,
            )
        }
    }
}
