package com.talkora.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.GroupMember
import com.talkora.core.contracts.GroupRepository
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Picking friends for a new group, or for adding to one. */
@HiltViewModel
class NewGroupViewModel @Inject constructor(
    friends: FriendRepository,
    private val groups: GroupRepository,
) : ViewModel() {
    val friends: StateFlow<List<Friend>?> = friends.observe()
        .map { list -> list?.filter { it.state == FriendState.FRIEND && it.user.value != com.talkora.core.contracts.RELAY_USER_ID }?.sortedBy { it.displayName.lowercase() } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var picked by mutableStateOf(emptySet<UserId>())
        private set
    var name by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    /** People who joined meanwhile can't be picked twice (or count twice against the limit). */
    fun forget(already: Set<UserId>) {
        if (picked.any { it in already }) picked = picked - already
    }

    fun toggle(user: UserId, existingCount: Int = 1) {
        val limit = (GroupRepository.MAX - existingCount).coerceAtLeast(0)
        if (user in picked) {
            picked -= user
            error = null
        } else if (picked.size < limit) {
            picked += user
            error = null
        } else {
            error = "Groups can have up to ${GroupRepository.MAX} people."
        }
    }

    fun create(onDone: (ConversationId) -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = groups.create(name, picked.toList())) {
                is AppResult.Success -> onDone(r.value)
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun add(group: ConversationId, onDone: () -> Unit) {
        if (busy || picked.isEmpty()) return
        busy = true
        viewModelScope.launch {
            when (val r = groups.add(group, picked.toList())) {
                is AppResult.Success -> onDone()
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }
}

/**
 * New group: tick friends, name it, create. With [adding] set, it adds the ticked friends to that group instead,
 * leaving out [already] (people in it now).
 */
@Composable
fun NewGroupScreen(
    vm: NewGroupViewModel,
    onBack: () -> Unit,
    onCreated: (ConversationId) -> Unit,
    adding: ConversationId? = null,
    already: Set<UserId> = emptySet(),
    /** What joining [adding] costs: above 0, whoever hasn't paid gets an invite. */
    price: Int = 0,
) {
    val colors = TalkoraTheme.colors
    val all by vm.friends.collectAsStateWithLifecycle()
    val friends = all?.filterNot { it.user in already }
    LaunchedEffect(already) { vm.forget(already) }
    Column(
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding().imePadding(),
    ) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            SubScreenTopBar(if (adding != null) "Add people" else "New group", onBack)
        }
        if (adding != null && price > 0) {
            Text(
                "They get an invite and are in once they pay ${starsText(price)}. Whoever paid before is added right away.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 20.dp),
            )
        }
        if (adding == null) {
            SoftPillTextField(
                value = vm.name,
                onValueChange = { vm.name = it.take(GroupRepository.NAME_MAX) },
                placeholder = "Group name",
                leadingIcon = TalkoraIcons.Friends,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            Spacer(Modifier.height(8.dp))
        }
        vm.error?.let {
            TalkoraErrorBanner(it, onDismiss = { vm.error = null }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        }
        Text(
            text = if (vm.picked.isEmpty()) "Pick friends" else "${vm.picked.size} picked",
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 8.dp)) {
            when {
                friends == null -> item {
                    Text("Loading friends...", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
                }
                friends.isEmpty() -> item {
                    Text(
                        if (adding != null) "All your friends are already in this group." else "Add friends first: only friends can be in a group.",
                        color = colors.textSecondary, modifier = Modifier.padding(20.dp),
                    )
                }
                else -> items(friends, key = { it.user.value }) { f ->
                    val existingCount = if (adding != null) already.size else 1
                    Row(
                        Modifier.fillMaxWidth().clickable { vm.toggle(f.user, existingCount) }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TalkoraAvatar(name = f.displayName, photo = f.photo, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(f.displayName, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("@${f.username}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1)
                        }
                        Checkbox(
                            checked = f.user in vm.picked,
                            onCheckedChange = { vm.toggle(f.user, existingCount) },
                            colors = CheckboxDefaults.colors(checkedColor = colors.accent),
                        )
                    }
                }
            }
        }
        PrimaryPillButton(
            text = if (adding == null) "Create group" else if (price > 0) "Send invites" else "Add",
            onClick = { if (adding != null) vm.add(adding, onBack) else vm.create(onCreated) },
            enabled = vm.picked.isNotEmpty() && (adding != null || vm.name.isNotBlank()),
            loading = vm.busy,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
    }
}

/** A group's members and settings. */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class GroupInfoViewModel @Inject constructor(
    private val conversations: ConversationRepository,
    auth: AuthRepository,
    private val groups: GroupRepository,
) : ViewModel() {
    private val id = MutableStateFlow<ConversationId?>(null)
    val summary: StateFlow<ConversationSummary?> = id.filterNotNull().flatMapLatest { conversations.observe(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val me: StateFlow<UserId?> = auth.session.map { (it as? SessionState.Ready)?.userId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var members by mutableStateOf<List<GroupMember>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    /** What joining costs and who is invited; null while loading or on a server without prices. */
    var join by mutableStateOf<com.talkora.core.contracts.JoinSettings?>(null)
        private set
    private var lastLoadedKey: Pair<ConversationId, List<UserId>>? = null

    fun load(group: ConversationId) {
        if (id.value != group) {
            id.value = group
            lastLoadedKey = null
            viewModelScope.launch { reload() }
        }
    }

    private suspend fun reload() {
        val group = id.value ?: return
        if (summary.value?.group?.left == true) return
        (groups.joinSettings(group) as? AppResult.Success)?.let { join = it.value }
        val key = group to summary.value?.group?.members.orEmpty()
        if (lastLoadedKey == key && members != null) return
        lastLoadedKey = key
        when (val r = groups.members(group)) {
            is AppResult.Success -> members = r.value
            is AppResult.Failure -> {
                lastLoadedKey = null
                error = r.error.toUserMessage()
            }
        }
    }

    private fun run(after: () -> Unit = {}, reloadAfter: Boolean = true, block: suspend (ConversationId) -> AppResult<Unit>) {
        val group = id.value ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = block(group)) {
                is AppResult.Success -> { if (reloadAfter) reload(); after() }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun rename(name: String) = run { groups.rename(it, name) }
    fun remove(user: UserId) = run { lastLoadedKey = null; groups.remove(it, user) }
    fun setAdmin(user: UserId, admin: Boolean) = run { lastLoadedKey = null; groups.setAdmin(it, user, admin) }
    fun setJoinStars(stars: Int) = run { groups.setJoinStars(it, stars) }
    fun takeBackInvite(user: UserId) = run { groups.removeInvite(it, user) }
    fun leave(onDone: () -> Unit) = run(after = onDone, reloadAfter = false) { groups.leave(it) }
    fun refresh() = viewModelScope.launch { reload() }

    /** Opens my own chat with a member. */
    fun message(user: UserId, onOpen: (ConversationId) -> Unit) {
        viewModelScope.launch {
            when (val r = conversations.openDirect(user)) {
                is AppResult.Success -> onOpen(r.value)
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
    }
}

@Composable
fun GroupInfoScreen(
    vm: GroupInfoViewModel,
    onBack: () -> Unit,
    onAddPeople: (Set<UserId>) -> Unit,
    onOpenChat: (ConversationId) -> Unit,
    onLeft: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val summary by vm.summary.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val group = summary?.group
    val admin = group?.admin == true && !group.left
    var renaming by remember { mutableStateOf<String?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var pricing by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<UserId?>(null) }
    LaunchedEffect(group?.members) { vm.refresh() }

    com.talkora.ui.components.GroupedPage {
    LazyColumn(
        Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        item { SubScreenTopBar("Group info", onBack) }
        item {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                TalkoraAvatar(name = summary?.title.orEmpty(), photo = summary?.photo, size = 88.dp)
                Spacer(Modifier.height(10.dp))
                Text(
                    summary?.title.orEmpty(), style = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Text(
                    if (group?.left == true) "You're no longer in this group" else (group?.members?.size ?: 0).let { if (it == 1) "1 member" else "$it members" },
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                )
            }
        }
        vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
        if (group?.left != true) {
            item {
                SettingsSectionCard {
                    if (admin) {
                        SettingsRow(TalkoraIcons.Edit, "Change group name", onClick = { renaming = summary?.title.orEmpty() }, showDivider = true)
                        SettingsRow(
                            TalkoraIcons.PersonAdd, "Add people", subtitle = "Up to ${GroupRepository.MAX} in a group",
                            onClick = { onAddPeople(group.members.toSet()) }, showDivider = true,
                        )
                    }
                    vm.join?.let { j ->
                        if (j.owner || j.price > 0) SettingsRow(
                            TalkoraIcons.Star, "Stars to join", subtitle = if (j.price > 0) "${starsText(j.price)}, paid once to its owner" else "Free",
                            onClick = if (j.owner) ({ pricing = true }) else null, showChevron = j.owner, showDivider = true,
                        )
                    }
                    SettingsRow(TalkoraIcons.Lock, "Encrypted", subtitle = "Messages in this group are end-to-end encrypted.", onClick = null, showChevron = false)
                }
            }
            item {
                Text("Members", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary, modifier = Modifier.padding(start = 4.dp))
            }
            val list = vm.members
            if (list == null) {
                item { Text("Loading...", color = colors.textSecondary) }
            } else {
                items(list, key = { it.profile.id.value }) { m ->
                    val isMe = m.profile.id == me
                    Box {
                        Row(
                            Modifier.fillMaxWidth().clip(CircleShape)
                                .clickable(enabled = !isMe) { menuFor = m.profile.id }
                                .padding(horizontal = 4.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val shownName = m.profile.displayName.ifBlank { m.profile.username }
                            TalkoraAvatar(name = shownName, photo = m.profile.photo, size = 44.dp)
                            Column(Modifier.weight(1f)) {
                                Text(
                                    if (isMe) "You" else shownName, color = colors.textPrimary,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                if (m.profile.username.isNotEmpty()) {
                                    Text("@${m.profile.username}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 1)
                                }
                            }
                            if (m.admin) {
                                Text("Admin", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.accent)
                            }
                        }
                        DropdownMenu(expanded = menuFor == m.profile.id, onDismissRequest = { menuFor = null }, containerColor = colors.surfaceElevated) {
                            DropdownMenuItem(
                                text = { Text("Message ${m.profile.displayName.ifBlank { m.profile.username }.substringBefore(' ')}", color = colors.textPrimary) },
                                onClick = { menuFor = null; vm.message(m.profile.id, onOpenChat) },
                            )
                            if (admin) DropdownMenuItem(
                                text = { Text(if (m.admin) "Remove as admin" else "Make admin", color = colors.textPrimary) },
                                onClick = { menuFor = null; vm.setAdmin(m.profile.id, !m.admin) },
                            )
                            if (admin) DropdownMenuItem(
                                text = { Text("Remove from group", color = colors.destructive) },
                                onClick = { menuFor = null; vm.remove(m.profile.id) },
                            )
                        }
                    }
                }
            }
            val invited = vm.join?.invited.orEmpty()
            if (admin && invited.isNotEmpty()) {
                item {
                    Text("Invited, not joined yet", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary, modifier = Modifier.padding(start = 4.dp))
                }
                items(invited, key = { "invited-${it.id.value}" }) { p ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TalkoraAvatar(name = p.displayName, photo = p.photo, size = 44.dp)
                        Text(p.displayName, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        TextButton(enabled = !vm.busy, onClick = { vm.takeBackInvite(p.id) }) { Text("Take back", color = colors.destructive) }
                    }
                }
            }
            item {
                SettingsSectionCard {
                    SettingsRow(TalkoraIcons.SignOut, "Leave group", onClick = { confirmLeave = true }, destructive = true, showChevron = false)
                }
            }
        }
    }
    }

    renaming?.let { text ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Group name", color = colors.textPrimary) },
            text = {
                SoftPillTextField(value = text, onValueChange = { renaming = it.take(GroupRepository.NAME_MAX) }, placeholder = "Group name")
            },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = { vm.rename(text); renaming = null }) { Text("Save", color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    if (pricing) {
        JoinPriceDialog(
            current = vm.join?.price ?: 0, group = true,
            onSave = { pricing = false; vm.setJoinStars(it) }, onDismiss = { pricing = false },
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Leave this group?", color = colors.textPrimary) },
            text = {
                Text(
                    "You'll keep what was sent before, but won't get new messages. Only an admin can add you back." +
                        if ((vm.join?.price ?: 0) > 0) " If you paid to join, the Stars aren't given back." else "",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmLeave = false; vm.leave(onLeft) }) { Text("Leave", color = colors.destructive) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

/** The "New group" row at the top of New chat. */
@Composable
fun NewGroupRow(onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(colors.accent.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(TalkoraIcons.Friends, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
        }
        Text("New group", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
    }
}
