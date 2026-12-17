package com.talkora.ui.friends

import com.talkora.core.contracts.isRelay
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.talkora.core.contracts.MutualFriendPreview
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.formatRequestAge
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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

@HiltViewModel
class FriendsViewModel @Inject constructor(
    private val friends: FriendRepository,
    private val profiles: ProfileRepository,
    private val conversations: ConversationRepository,
    private val presence: PresenceRepository,
) : ViewModel() {
    /** Friends who are online, chat or no chat (the Chats tab only knows people it has a chat with). */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val online: StateFlow<Set<UserId>> = friends.observe()
        .map { all -> all.orEmpty().filter { it.state == FriendState.FRIEND && !it.user.isRelay }.map { it.user }.distinct().sortedBy { it.value } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) flowOf(emptySet())
            else combine(ids.map { id -> presence.observe(id).map { id to (it is com.talkora.core.contracts.Presence.Online) } }) { pairs ->
                pairs.filter { it.second }.map { it.first }.toSet()
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    private val query = MutableStateFlow("")
    private val results = MutableStateFlow<List<Profile>>(emptyList())
    private val searching = MutableStateFlow(false)
    private val busy = MutableStateFlow(emptySet<UserId>())
    private val error = MutableStateFlow<String?>(null)
    private val notice = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            query.collectLatest { raw ->
                val clean = raw.trim().removePrefix("@").lowercase()
                if (clean.length < 3) {
                    results.value = emptyList()
                    searching.value = false
                    return@collectLatest
                }
                delay(260)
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
    showRequests: Boolean? = null,
    onShowRequestsChange: ((Boolean) -> Unit)? = null,
    /** Friends' stories, drawn over the tabs. */
    stories: @Composable () -> Unit = {},
    /** People in the phone's contacts who use Relay; null hides that part. */
    contacts: com.talkora.ui.phone.ContactsState? = null,
    onFindContacts: () -> Unit = {},
    onAddContact: (com.talkora.core.contracts.ContactMatch) -> Unit = {},
    onOpenContact: (com.talkora.core.contracts.ContactMatch) -> Unit = {},
    /** Opens a text to someone in the contacts who isn't on Relay yet. */
    onInviteContact: ((com.talkora.core.contracts.PhoneContact) -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    var showAllInvites by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    var picked by remember { mutableStateOf<Friend?>(null) }
    var removing by remember { mutableStateOf<Friend?>(null) }
    var declining by remember { mutableStateOf<Set<UserId>>(emptySet()) }
    var localShowRequests by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(showRequests ?: false) }
    val activeShowRequests = showRequests ?: localShowRequests
    val setShowRequests: (Boolean) -> Unit = { next ->
        localShowRequests = next
        onShowRequestsChange?.invoke(next)
    }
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
        // The kit's Contacts bar: glass buttons either side, the title in the middle.
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp).height(44.dp),
        ) {
            SoftCircleIconButton(icon = TalkoraIcons.QrCode, contentDescription = "My code", onClick = onMyCode, modifier = Modifier.align(Alignment.CenterStart))
            Text(
                "Friends", style = MaterialTheme.typography.titleMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = colors.textPrimary, modifier = Modifier.align(Alignment.Center),
            )
            SoftCircleIconButton(icon = TalkoraIcons.PersonAdd, contentDescription = "Add friend", onClick = onAddFriend, modifier = Modifier.align(Alignment.CenterEnd))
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
            all == null -> com.talkora.ui.components.FriendsListSkeleton(
                requestsStyle = activeShowRequests,
                rows = 6,
                modifier = Modifier.fillMaxSize(),
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    bottom = 112.dp + androidx.compose.foundation.layout.WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
            ) {
                item(key = "stories") { stories() }
                if (all.isEmpty()) {
                    item(key = "empty-friends") {
                        TalkoraEmptyState(
                            icon = TalkoraIcons.Friends,
                            title = "No friends yet",
                            subtitle = "Add friends by their username or code. Once they say yes, you can chat and call.",
                            actionLabel = "Add friend",
                            onAction = onAddFriend,
                        )
                    }
                } else {
                    item(key = "tabs") {
                    com.talkora.ui.components.GlassFolderTabs(
                        tabs = listOf(
                            com.talkora.ui.components.FolderTab("friends", "Friends"),
                            com.talkora.ui.components.FolderTab("requests", "Requests", state.incoming.size),
                        ),
                        selectedKey = if (activeShowRequests) "requests" else "friends",
                        onSelect = { setShowRequests(it.key == "requests") },
                        equalWidth = true,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                    )
                }
                if (activeShowRequests) {
                    item(key = "h-in") { Header(if (state.incoming.isEmpty()) "Received" else "Received (${state.incoming.size})") }
                    if (state.incoming.isEmpty()) item(key = "in-none") { Note("No one is waiting for an answer.") }
                    items(state.incoming, key = { "in-" + it.user.value }) { f ->
                        val isBusy = f.user in state.busy
                        val isDeclining = isBusy && f.user in declining
                        val isAccepting = isBusy && !isDeclining
                        FriendRequestRow(
                            friend = f,
                            accepting = isAccepting,
                            declining = isDeclining,
                            enabled = !isBusy,
                            onAccept = {
                                declining = declining - f.user
                                onAnswer(f.user, true)
                            },
                            onDecline = {
                                declining = declining + f.user
                                onAnswer(f.user, false)
                            },
                        )
                    }
                    item(key = "h-out") { Header(if (state.outgoing.isEmpty()) "Sent" else "Sent (${state.outgoing.size})") }
                    if (state.outgoing.isEmpty()) item(key = "out-none") { Note("Requests you send show here until they answer.") }
                    items(state.outgoing, key = { "out-" + it.user.value }) { f ->
                        val age = f.since.formatRequestAge()
                        val subtitle = when {
                            f.mutualCount > 0 -> {
                                val label = if (f.mutualCount == 1) "1 mutual friend" else "${f.mutualCount} mutual friends"
                                if (age.isNotEmpty()) "$label · $age" else label
                            }
                            age.isNotEmpty() -> "Waiting · $age"
                            else -> "Waiting for an answer"
                        }
                        PersonRow(f.name, subtitle, f.photo, false, user = f.user) {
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
                if (contacts != null && (all.isEmpty() || !activeShowRequests)) {
                        item(key = "h-contacts") { Header("From your contacts") }
                        when {
                            contacts.loading -> item(key = "c-loading") {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text("Looking through your contacts…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                                }
                            }
                            !contacts.searched -> item(key = "c-find") {
                                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                        Text("See who's on Relay", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                        Text(
                                            contacts.error ?: "Numbers are scrambled on your phone before Relay checks them.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (contacts.error != null) colors.destructive else colors.textSecondary,
                                        )
                                    }
                                    SmallButton("Find", primary = true, busy = false, onClick = onFindContacts)
                                }
                            }
                            contacts.matches.isEmpty() -> item(key = "c-none") {
                                Note(contacts.error ?: if (contacts.others.isNotEmpty() && onInviteContact != null) "None of your contacts are on Relay yet. Invite them below." else "None of your contacts are on Relay yet.")
                            }
                            // Friends are listed just above; this section only offers the ones still to add.
                            contacts.matches.none { it.state != FriendState.FRIEND } -> item(key = "c-all-friends") {
                                Note(contacts.error ?: "Everyone from your contacts who is on Relay is already your friend.")
                            }
                            else -> {
                                items(contacts.matches.filter { it.state != FriendState.FRIEND }, key = { "ct-" + it.user.value }) { m ->
                                    val line = if (m.contactName.isNotBlank() && m.contactName != m.name) "${m.contactName} in your contacts" else "@" + m.username
                                    PersonRow(
                                        m.name, line, m.photo, false,
                                        onClick = if (m.state == FriendState.FRIEND) ({ onOpenContact(m) }) else null,
                                        user = m.user,
                                    ) {
                                        val busy = m.user in contacts.busy
                                        when (m.state) {
                                            FriendState.FRIEND -> SmallButton("Message", busy = busy) { onOpenContact(m) }
                                            FriendState.OUTGOING -> SmallButton("Requested", busy = false, enabled = false) {}
                                            FriendState.INCOMING -> SmallButton("Accept", primary = true, busy = busy) { onAddContact(m) }
                                            null -> SmallButton("Add", primary = true, busy = busy) { onAddContact(m) }
                                        }
                                    }
                                }
                                contacts.error?.let { err -> item(key = "c-error") { Note(err) } }
                            }
                        }
                        if (onInviteContact != null && contacts.others.isNotEmpty()) {
                            item(key = "h-invite") { Header("Invite to Relay") }
                            val shown = if (showAllInvites) contacts.others else contacts.others.take(INVITES_SHOWN)
                            items(shown, key = { "iv-" + it.e164 }) { c ->
                                PersonRow(c.name, com.talkora.core.contracts.Phones.pretty(c.e164), null, false) {
                                    SmallButton("Invite", busy = false) { onInviteContact(c) }
                                }
                            }
                            if (!showAllInvites && contacts.others.size > INVITES_SHOWN) item(key = "iv-more") {
                                TextButton(onClick = { showAllInvites = true }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                    Text("Show all ${contacts.others.size}", color = colors.accent)
                                }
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
            containerColor = colors.groupedBackground,
            shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
            Column(Modifier.navigationBarsPadding().padding(bottom = 24.dp)) {
                Text(f.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
                SettingsRow(icon = TalkoraIcons.ChatBubble, title = "Message", showChevron = false, onClick = { picked = null; onOpen(f) })
                // Relay is the app's own account: it takes no calls and always stays.
                if (!f.user.isRelay) {
                    if (com.talkora.ui.LocalFeatures.current.calls) {
                        SettingsRow(icon = TalkoraIcons.Phone, title = "Voice call", showChevron = false, onClick = { picked = null; onCall(f, false) })
                        SettingsRow(icon = TalkoraIcons.Video, title = "Video call", showChevron = false, onClick = { picked = null; onCall(f, true) })
                    }
                    SettingsRow(icon = TalkoraIcons.Trash, title = "Remove friend", showChevron = false, onClick = { picked = null; removing = f })
                }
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
        // Where every other page's header sits.
        androidx.compose.foundation.layout.Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
            com.talkora.ui.profile.SubScreenTopBar(title = "Add friend", onBack = onBack, trailing = {
                SoftCircleIconButton(icon = TalkoraIcons.Camera, contentDescription = "Scan a code", onClick = onScan)
            })
        }
        com.talkora.ui.chats.CompactSearchField(
            value = state.query, onValueChange = onQuery, placeholder = "Search by username", autoFocus = false,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        )
        val clean = state.query.trim().removePrefix("@")
        when {
            state.error != null -> Text(state.error, color = colors.destructive, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(20.dp))
            clean.length < 3 -> Text(
                "Type at least 3 letters of their username.", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(20.dp),
            )
            state.searching && state.results.isEmpty() -> com.talkora.ui.components.SearchResultsSkeleton(
                rows = 5,
                modifier = Modifier.padding(top = 8.dp),
            )
            state.results.isEmpty() -> Text("Nobody found with that username.", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(state.results, key = { it.id.value }) { p ->
                val busy = p.id in state.busy
                PersonRow(
                    name = p.displayName.ifBlank { p.username },
                    line = "@" + p.username,
                    photo = p.photo,
                    online = false,
                    onClick = { if (!busy) onOpen(p) },
                    user = p.id,
                ) {
                    when (state.stateOf(p.id)) {
                        FriendState.FRIEND -> SmallButton("Message", primary = true, busy = busy) { onOpen(p) }
                        FriendState.INCOMING -> SmallButton("Accept", primary = true, busy = busy) { onAccept(p.id) }
                        FriendState.OUTGOING -> {
                            SoftCircleIconButton(
                                icon = TalkoraIcons.ChatBubble,
                                contentDescription = "Send message request",
                                onClick = { if (!busy) onOpen(p) },
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Requested", color = colors.textSecondary, style = MaterialTheme.typography.labelLarge)
                        }
                        null -> {
                            SoftCircleIconButton(
                                icon = TalkoraIcons.ChatBubble,
                                contentDescription = "Send message request",
                                onClick = { if (!busy) onOpen(p) },
                                size = 36.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            SmallButton("Add", primary = true, busy = busy) { onAdd(p) }
                        }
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
private fun FriendRequestRow(
    friend: Friend,
    accepting: Boolean,
    declining: Boolean,
    enabled: Boolean,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val age = friend.since.formatRequestAge()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TalkoraAvatar(
            name = friend.name,
            photo = friend.photo,
            size = 80.dp,
            isOnline = false,
            ring = com.talkora.ui.relay.verifiedRing(friend.user),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = friend.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                com.talkora.ui.relay.NameBadge(
                    user = friend.user,
                    size = 16.dp,
                    modifier = Modifier.padding(start = 5.dp),
                    name = friend.name,
                    photo = friend.photo,
                )
            }
            Spacer(Modifier.height(4.dp))
            if (friend.mutualCount > 0) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (friend.mutualPreviews.isNotEmpty()) {
                        MutualAvatarsStack(friend.mutualPreviews)
                        Spacer(Modifier.width(6.dp))
                    }
                    val mutualLabel = if (friend.mutualCount == 1) "1 mutual friend" else "${friend.mutualCount} mutual friends"
                    val metaText = if (age.isNotEmpty()) "$mutualLabel · $age" else mutualLabel
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                val handle = if (friend.username.isNotBlank()) "@${friend.username}" else ""
                val metaText = listOf(handle, age).filter { it.isNotEmpty() }.joinToString(" · ")
                if (metaText.isNotEmpty()) {
                    Text(
                        text = metaText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RequestActionButton(
                    label = "Accept",
                    primary = true,
                    busy = accepting,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    onClick = onAccept,
                )
                RequestActionButton(
                    label = "Decline",
                    primary = false,
                    busy = declining,
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                    onClick = onDecline,
                )
            }
        }
    }
}

@Composable
private fun MutualAvatarsStack(previews: List<MutualFriendPreview>) {
    val colors = TalkoraTheme.colors
    val shown = previews.take(2)
    val avatarSize = 22.dp
    val step = 15.dp
    val totalWidth = if (shown.size <= 1) avatarSize else avatarSize + step * (shown.size - 1)
    Box(modifier = Modifier.width(totalWidth).height(avatarSize)) {
        shown.forEachIndexed { index, preview ->
            Box(
                modifier = Modifier
                    .padding(start = step * index)
                    .size(avatarSize)
                    .border(1.5.dp, colors.background, CircleShape)
                    .padding(1.5.dp),
            ) {
                TalkoraAvatar(
                    name = preview.name.ifBlank { "?" },
                    photo = preview.photo,
                    size = avatarSize - 3.dp,
                )
            }
        }
    }
}

@Composable
private fun RequestActionButton(
    label: String,
    primary: Boolean,
    busy: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val active = enabled && !busy
    Surface(
        onClick = onClick,
        enabled = active,
        shape = RoundedCornerShape(10.dp),
        color = when {
            primary && active -> colors.accent
            primary -> colors.accent.copy(alpha = 0.45f)
            active -> colors.surfaceSubtle
            else -> colors.surfaceSubtle.copy(alpha = 0.55f)
        },
        modifier = modifier.height(38.dp),
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
            if (busy) {
                CircularProgressIndicator(
                    color = if (primary) colors.onAccent else colors.textPrimary,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = if (primary) colors.onAccent else colors.textPrimary.copy(alpha = if (active) 1f else 0.5f),
                    maxLines = 1,
                )
            }
        }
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

/** Contacts to invite shown before "Show all". */
private const val INVITES_SHOWN = 30
