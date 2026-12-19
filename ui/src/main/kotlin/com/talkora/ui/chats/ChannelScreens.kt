package com.talkora.ui.chats

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelDeletion
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationSummary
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import javax.inject.Inject

private fun followersText(n: Int) = if (n == 1) "1 follower" else "$n followers"

/** A channel's own page: who follows it, what it is about, follow or unfollow. */
@HiltViewModel
class ChannelInfoViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    var info by mutableStateOf<ChannelInfo?>(null)
        private set
    /** The page's photo and cover, when the server has them. */
    var page by mutableStateOf<com.talkora.core.contracts.ChannelPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    private var id: ConversationId? = null

    fun load(channel: ConversationId) {
        id = channel
        viewModelScope.launch {
            when (val r = channels.page(channel)) {
                is AppResult.Success -> { page = r.value; info = r.value?.info }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
    }

    private fun run(after: () -> Unit = {}, block: suspend (ConversationId) -> AppResult<Unit>) {
        val channel = id ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = block(channel)) {
                is AppResult.Success -> { after(); load(channel) }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun follow() = run { channels.follow(it) }

    /** Pays [price] and follows. If the price changed meanwhile, nothing is taken and the page shows the new one. */
    fun join(price: Int, onDone: () -> Unit) {
        val channel = id ?: return
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            when (val r = channels.join(channel, price)) {
                is AppResult.Success -> { load(channel); onDone() }
                is AppResult.Failure -> {
                    error = r.error.toUserMessage()
                    if (r.error.isPriceChange()) load(channel)
                }
            }
            busy = false
        }
    }

    fun unfollow(onDone: () -> Unit) = run(after = onDone) { channels.unfollow(it) }
    fun setAbout(about: String) = run { channels.setAbout(it, about.trim().ifBlank { null }) }
}

@Composable
fun ChannelInfoScreen(
    vm: ChannelInfoViewModel,
    summary: ConversationSummary?,
    onBack: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenTheme: () -> Unit,
    onUnfollowed: () -> Unit,
    balance: Long? = null,
    onBuyStars: () -> Unit = {},
    onPaid: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val info = vm.info
    val admin = info?.admin == true || summary?.channel?.admin == true
    val held = vm.page?.held == true
    val muted = summary?.mutedUntil?.isAfter(Instant.now()) == true
    var editingAbout by remember { mutableStateOf<String?>(null) }
    var confirmUnfollow by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf(false) }

    com.talkora.ui.components.GroupedPage {
        LazyColumn(
            Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            item { SubScreenTopBar("Channel", onBack) }
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    val title = info?.title ?: summary?.title.orEmpty()
                    val cover = vm.page?.cover
                    if (cover != null) {
                        CoverBand(cover, Modifier.fillMaxWidth().height(120.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(18.dp)))
                        Spacer(Modifier.height(10.dp))
                    }
                    TalkoraAvatar(name = title, photo = vm.page?.photo ?: summary?.photo, size = 88.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, textAlign = TextAlign.Center)
                    if (info != null) {
                        Text(followersText(info.followers), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    if (held) Text(
                        if (admin) "Waiting for Relay to delete this channel" else "This channel was deleted",
                        style = MaterialTheme.typography.bodyMedium, color = colors.destructive,
                    )
                    info?.about?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, textAlign = TextAlign.Center)
                    }
                }
            }
            vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
            item {
                SettingsSectionCard {
                    if (admin && !held) {
                        SettingsRow(TalkoraIcons.Edit, "Change description", onClick = { editingAbout = info?.about.orEmpty() }, showDivider = true)
                    }
                    SettingsRow(
                        if (muted) TalkoraIcons.BellOff else TalkoraIcons.Bell,
                        if (muted) "Unmute" else "Mute",
                        onClick = onToggleMute, showChevron = false, showDivider = true,
                    )
                    SettingsRow(TalkoraIcons.Palette, "Chat theme", onClick = onOpenTheme, showDivider = true)
                    SettingsRow(
                        TalkoraIcons.Info, "Not end-to-end encrypted",
                        subtitle = if (admin) "Posts reach every follower. Followers see your posts and can react, but can't reply."
                        else "Only the channel's admins post. Other followers can't see that you follow.",
                        onClick = null, showChevron = false,
                    )
                }
            }
            if (!held || info?.following != false) item {
                SettingsSectionCard {
                    if (info != null && !info.following) {
                        SettingsRow(
                            TalkoraIcons.PersonAdd, if (info.price > 0) "Join for ${info.price} ★" else "Follow",
                            onClick = { if (info.price > 0) { vm.error = null; joining = true } else vm.follow() }, showChevron = false,
                        )
                    } else {
                        SettingsRow(TalkoraIcons.SignOut, "Unfollow", onClick = { confirmUnfollow = true }, destructive = true, showChevron = false)
                    }
                }
            }
        }
    }

    editingAbout?.let { text ->
        AlertDialog(
            onDismissRequest = { editingAbout = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Description", color = colors.textPrimary) },
            text = {
                SoftPillTextField(
                    value = text, onValueChange = { editingAbout = it.take(ChannelRepository.ABOUT_MAX) },
                    placeholder = "What the channel is about", singleLine = false,
                )
            },
            confirmButton = { TextButton(onClick = { vm.setAbout(text); editingAbout = null }) { Text("Save", color = colors.accent) } },
            dismissButton = { TextButton(onClick = { editingAbout = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    if (joining && info != null && !info.following) {
        JoinWithStarsDialog(
            title = info.title, price = info.price, balance = balance, busy = vm.busy, error = vm.error,
            onPay = { vm.join(info.price) { joining = false; onPaid() } },
            onBuyStars = { joining = false; onBuyStars() },
            onDismiss = { joining = false; vm.error = null },
        )
    }
    if (confirmUnfollow) {
        AlertDialog(
            onDismissRequest = { confirmUnfollow = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Unfollow ${info?.title ?: summary?.title.orEmpty()}?", color = colors.textPrimary) },
            text = {
                Text(
                    when {
                        held -> "It leaves your chats. You can't follow it again while it's deleted."
                        (vm.page?.joinStars ?: 0) > 0 -> "Its posts leave your chats. If you paid to join, the Stars aren't given back, but coming back is free."
                        else -> "Its posts leave your chats. You can follow it again from Channels."
                    },
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmUnfollow = false; vm.unfollow(onUnfollowed) }) { Text("Unfollow", color = colors.destructive) }
            },
            dismissButton = { TextButton(onClick = { confirmUnfollow = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

/** Find channels to follow, and apply for one of my own. */
@HiltViewModel
class ChannelsViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    var words by mutableStateOf("")
        private set
    var results by mutableStateOf<List<ChannelInfo>>(emptyList())
        private set
    var searching by mutableStateOf(false)
        private set
    var request by mutableStateOf<ChannelRequest?>(null)
        private set
    var loadedRequest by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    /** A paid channel I tapped: asks before any Stars are taken. */
    var joining by mutableStateOf<ChannelInfo?>(null)
    private var searchJob: Job? = null

    fun refresh() {
        viewModelScope.launch {
            when (val r = channels.myRequest()) {
                is AppResult.Success -> { request = r.value; loadedRequest = true }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
    }

    fun search(text: String) {
        words = text
        searchJob?.cancel()
        if (text.trim().length < 2) { results = emptyList(); searching = false; return }
        searchJob = viewModelScope.launch {
            delay(300)
            searching = true
            when (val r = channels.search(text.trim())) {
                is AppResult.Success -> results = r.value
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            searching = false
        }
    }

    /** Pays the price shown. If it changed meanwhile, nothing is taken and the new one is shown. */
    fun confirmJoin(onOpen: (ConversationId) -> Unit) {
        val channel = joining ?: return
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            when (val r = channels.join(channel.id, channel.price)) {
                is AppResult.Success -> {
                    joining = null
                    followed(channel.id)
                    onOpen(channel.id)
                }
                is AppResult.Failure -> {
                    error = r.error.toUserMessage()
                    if (r.error.isPriceChange()) (channels.page(channel.id) as? AppResult.Success)?.value?.info?.let { now ->
                        joining = now
                        results = results.map { if (it.id == now.id) it.copy(price = now.price) else it }
                    }
                }
            }
            busy = false
        }
    }

    private fun followed(id: ConversationId) {
        results = results.map { if (it.id == id) it.copy(following = true, followers = it.followers + 1, price = 0) else it }
    }

    fun follow(channel: ChannelInfo, onOpen: (ConversationId) -> Unit) {
        if (busy) return
        if (channel.price > 0) {
            error = null
            joining = channel
            return
        }
        busy = true
        viewModelScope.launch {
            when (val r = channels.follow(channel.id)) {
                is AppResult.Success -> {
                    followed(channel.id)
                    onOpen(channel.id)
                }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }
}

@Composable
fun ChannelsScreen(
    vm: ChannelsViewModel,
    onBack: () -> Unit,
    onOpenChannel: (ConversationId) -> Unit,
    onApply: () -> Unit,
    balance: Long? = null,
    onBuyStars: () -> Unit = {},
    onPaid: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    LaunchedEffect(Unit) { vm.refresh() }

    vm.joining?.let { c ->
        JoinWithStarsDialog(
            title = c.title, price = c.price, balance = balance, busy = vm.busy, about = c.about, error = vm.error,
            onPay = { vm.confirmJoin { onPaid(); onOpenChannel(it) } },
            onBuyStars = { vm.joining = null; onBuyStars() },
            onDismiss = { vm.joining = null; vm.error = null },
        )
    }

    com.talkora.ui.components.GroupedPage {
        LazyColumn(
            Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item { SubScreenTopBar("Channels", onBack) }
            vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
            item {
                SoftPillTextField(
                    value = vm.words, onValueChange = vm::search,
                    placeholder = "Search channels", leadingIcon = TalkoraIcons.Search,
                )
            }
            if (vm.words.trim().length >= 2) {
                if (vm.results.isEmpty()) {
                    item {
                        Text(
                            if (vm.searching) "Searching..." else "No channels found",
                            color = colors.textSecondary, modifier = Modifier.padding(start = 4.dp),
                        )
                    }
                }
                items(vm.results, key = { it.id.value }) { c ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        TalkoraAvatar(name = c.title, photo = null, size = 44.dp)
                        Column(Modifier.weight(1f)) {
                            Text(c.title, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(followersText(c.followers), c.about?.takeIf { it.isNotBlank() }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (c.following) {
                            TextButton(onClick = { onOpenChannel(c.id) }) { Text("Open", color = colors.accent) }
                        } else {
                            TextButton(enabled = !vm.busy, onClick = { vm.follow(c, onOpenChannel) }) { Text(if (c.price > 0) "Join for ${c.price} ★" else "Follow", color = colors.accent) }
                        }
                    }
                }
            }
            item {
                val r = vm.request
                when {
                    !vm.loadedRequest -> Unit
                    r?.status == ChannelRequestStatus.PENDING -> SettingsSectionCard(title = "Your channel") {
                        SettingsRow(
                            TalkoraIcons.Clock, "\"${r.name}\" is waiting for review",
                            subtitle = "Relay will message you when it's decided.", onClick = null, showChevron = false,
                        )
                    }
                    r?.status == ChannelRequestStatus.APPROVED && r.channel != null -> SettingsSectionCard(title = "Your channel") {
                        SettingsRow(TalkoraIcons.ChatBubble, r.name, subtitle = "Open your channel", onClick = { r.channel?.let(onOpenChannel) })
                    }
                    r?.status == ChannelRequestStatus.NEEDS_MORE -> SettingsSectionCard(title = "Your channel") {
                        SettingsRow(
                            TalkoraIcons.Info, "Relay asked for more about \"${r.name}\"",
                            subtitle = r.reason ?: "Open it to see what's needed.", onClick = onApply,
                        )
                    }
                    else -> SettingsSectionCard(
                        title = "Start a channel",
                        footer = "Relay reviews each channel and asks for your ID. Once it's approved, your friends follow it and anyone can find it.",
                    ) {
                        if (r?.status == ChannelRequestStatus.REJECTED) {
                            Text(
                                "\"${r.name}\" wasn't approved" + (r.reason?.let { ": $it" } ?: "."),
                                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                            )
                        }
                        SettingsRow(TalkoraIcons.ChatBubble, if (r?.status == ChannelRequestStatus.REJECTED) "Apply again" else "Apply for a channel", onClick = onApply)
                    }
                }
            }
        }
    }
}

/** For Relay admins: channel applications to approve or turn down. */
@HiltViewModel
class ChannelReviewViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    var list by mutableStateOf<List<ChannelApplication>?>(null)
        private set
    /** Channels whose owners asked to delete them. */
    var deletions by mutableStateOf<List<ChannelDeletion>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun refresh() {
        viewModelScope.launch {
            when (val r = channels.applications()) {
                is AppResult.Success -> list = r.value
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
        viewModelScope.launch {
            when (val r = channels.deletions()) {
                is AppResult.Success -> deletions = r.value
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
    }

    fun decideDeletion(request: ChannelDeletion, approve: Boolean, reason: String?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = channels.decideDeletion(request.id, approve, reason?.trim()?.ifBlank { null })) {
                is AppResult.Success -> deletions = deletions.filterNot { it.id == request.id }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun askForMore(application: ChannelApplication, reason: String) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = channels.askForMore(application.id, reason)) {
                is AppResult.Success -> list = list?.filterNot { it.id == application.id }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun decide(application: ChannelApplication, approve: Boolean, reason: String?) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = channels.decide(application.id, approve, reason?.trim()?.ifBlank { null })) {
                is AppResult.Success -> list = list?.filterNot { it.id == application.id }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }
}

/** The Channels section of the Relay admin area. */
@Composable
fun ChannelReviewTab(vm: ChannelReviewViewModel) {
    val colors = TalkoraTheme.colors
    LaunchedEffect(Unit) { vm.refresh() }
    var rejecting by remember { mutableStateOf<ChannelApplication?>(null) }
    var asking by remember { mutableStateOf<ChannelApplication?>(null) }
    var viewing by remember { mutableStateOf<com.talkora.core.contracts.MediaRef?>(null) }
    /** The deletion being decided, and whether it is being approved. */
    var deciding by remember { mutableStateOf<Pair<ChannelDeletion, Boolean>?>(null) }
    var reason by remember { mutableStateOf("") }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
        val list = vm.list
        items(vm.deletions, key = { "delete-${it.id}" }) { d ->
            SettingsSectionCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Delete \"${d.title}\"?", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                    val who = d.owner?.let { it.displayName.ifBlank { it.username } } ?: "an account that is gone"
                    val handle = d.owner?.username?.takeIf { it.isNotEmpty() }?.let { " (@$it)" }.orEmpty()
                    Text(
                        "From $who$handle. ${followersText(d.followers)}, ${if (d.posts == 1) "1 post" else "${d.posts} posts"}.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                    if (d.paid > 0) Text(
                        if (d.paid == 1) "1 person paid Stars to join and won't get them back." else "${d.paid} people paid Stars to join and won't get them back.",
                        style = MaterialTheme.typography.bodySmall, color = colors.destructive,
                    )
                    ReviewLine("Why", d.reason)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(enabled = !vm.busy, onClick = { reason = ""; deciding = d to true }) { Text("Delete for good", color = colors.destructive) }
                        TextButton(enabled = !vm.busy, onClick = { reason = ""; deciding = d to false }) { Text("Turn down", color = colors.textPrimary) }
                    }
                }
            }
        }
        when {
            list == null -> item { Text("Loading...", color = colors.textSecondary) }
            list.isEmpty() -> if (vm.deletions.isEmpty()) item { Text("No channel applications waiting.", color = colors.textSecondary, modifier = Modifier.padding(8.dp)) }
            else -> items(list, key = { it.id }) { a ->
                SettingsSectionCard {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(a.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        a.kind?.let { Text(it.label, style = MaterialTheme.typography.labelMedium, color = colors.accent) }
                        val who = a.applicant.displayName.ifBlank { a.applicant.username }
                        Text(
                            "From $who" + (if (a.applicant.username.isNotEmpty()) " (@${a.applicant.username})" else "") +
                                ". ${a.friends} friends would follow it." +
                                (a.joinedAt?.let { " On Relay since ${joinedText(it)}." } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                        )
                        ReviewLine("What they'll post", a.about)
                        ReviewLine("Why", a.why)
                        ReviewLine("Link", a.link)
                        ReviewLine(
                            "ID" + (a.idType?.let { " · ${it.label}" } ?: ""),
                            a.idName?.let { "$it (profile name: $who)" },
                        )
                        val photos = listOfNotNull(a.idFront, a.idBack)
                        if (photos.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            photos.forEach { ref ->
                                coil3.compose.AsyncImage(
                                    model = ref, contentDescription = "ID photo",
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.weight(1f).aspectRatio(1.6f)
                                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
                                        .background(colors.surfaceSubtle).clickable { viewing = ref },
                                )
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(enabled = !vm.busy, onClick = { vm.decide(a, true, null) }) { Text("Approve", color = colors.accent) }
                            TextButton(enabled = !vm.busy, onClick = { reason = ""; asking = a }) { Text("Ask for more", color = colors.textPrimary) }
                            TextButton(enabled = !vm.busy, onClick = { reason = ""; rejecting = a }) { Text("Turn down", color = colors.destructive) }
                        }
                    }
                }
            }
        }
    }

    deciding?.let { (d, approve) ->
        AlertDialog(
            onDismissRequest = { deciding = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (approve) "Delete \"${d.title}\" for good?" else "Keep \"${d.title}\"?", color = colors.textPrimary) },
            text = {
                if (approve) Text("The channel, its posts and its followers are deleted. This can't be undone.", color = colors.textSecondary)
                else SoftPillTextField(value = reason, onValueChange = { reason = it.take(300) }, placeholder = "Reason (the owner will see it)", singleLine = false)
            },
            confirmButton = {
                TextButton(onClick = { vm.decideDeletion(d, approve, if (approve) null else reason); deciding = null }) {
                    Text(if (approve) "Delete for good" else "Turn down", color = if (approve) colors.destructive else colors.accent)
                }
            },
            dismissButton = { TextButton(onClick = { deciding = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }

    rejecting?.let { a ->
        AlertDialog(
            onDismissRequest = { rejecting = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Turn down \"${a.name}\"?", color = colors.textPrimary) },
            text = {
                SoftPillTextField(value = reason, onValueChange = { reason = it.take(200) }, placeholder = "Reason (they'll see it)", singleLine = false)
            },
            confirmButton = { TextButton(onClick = { vm.decide(a, false, reason); rejecting = null }) { Text("Turn down", color = colors.destructive) } },
            dismissButton = { TextButton(onClick = { rejecting = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }

    asking?.let { a ->
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Ask for more about \"${a.name}\"", color = colors.textPrimary) },
            text = {
                SoftPillTextField(
                    value = reason, onValueChange = { reason = it.take(300) },
                    placeholder = "What's needed, like a clearer photo of the front", singleLine = false,
                )
            },
            confirmButton = {
                TextButton(enabled = reason.isNotBlank(), onClick = { vm.askForMore(a, reason); asking = null }) { Text("Send", color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }

    viewing?.let { ref ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { viewing = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black).clickable { viewing = null }, contentAlignment = Alignment.Center) {
                coil3.compose.AsyncImage(
                    model = ref, contentDescription = "ID photo", contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun ReviewLine(label: String, value: String?) {
    if (value.isNullOrBlank()) return
    val colors = TalkoraTheme.colors
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
    }
}

private fun joinedText(at: java.time.Instant): String =
    java.time.format.DateTimeFormatter.ofPattern("MMM yyyy").format(at.atZone(java.time.ZoneId.systemDefault()))
