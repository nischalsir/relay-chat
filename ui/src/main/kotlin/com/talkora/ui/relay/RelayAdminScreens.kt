package com.talkora.ui.relay

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import com.talkora.ui.icons.TalkoraIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AdminAnnouncement
import com.talkora.core.contracts.AdminHistoryEntry
import com.talkora.core.contracts.AdminMember
import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.AdminOverview
import com.talkora.core.contracts.AdminRequest
import com.talkora.core.contracts.AdminThread
import com.talkora.core.contracts.AdminThreadMessage
import com.talkora.core.contracts.AdminTicket
import com.talkora.core.contracts.AnnouncementDraft
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Audience
import com.talkora.core.contracts.Faq
import com.talkora.core.contracts.FaqEntry
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.OfficialKind
import com.talkora.core.contracts.RelayAdmin
import com.talkora.core.contracts.RelaySettings
import com.talkora.core.contracts.RelayUpload
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.inject.Inject

enum class AdminTab(val label: String) {
    OVERVIEW("Overview"), STARS("Stars"), VERIFICATION("Verification"), INBOX("Inbox"), TICKETS("Tickets"), CHANNELS("Channels"),
    ANNOUNCEMENTS("Announcements"), FESTIVALS("Festivals"), PACKS("Packs"), FAQ("FAQ"), SETTINGS("Settings"), ADMINS("Team"),
}

data class AdminUiState(
    val busy: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val overview: AdminOverview? = null,
    val requestFilter: String = "pending",
    val requests: List<AdminRequest>? = null,
    val history: List<AdminHistoryEntry>? = null,
    val inboxFilter: String = "waiting",
    val threads: List<AdminThread>? = null,
    val thread: List<AdminThreadMessage>? = null,
    val ticketFilter: String = "open",
    val tickets: List<AdminTicket>? = null,
    val announcements: List<AdminAnnouncement>? = null,
    val faq: Faq? = null,
    val settings: RelaySettings? = null,
    val ai: com.talkora.core.contracts.AiSettings? = null,
    val ads: com.talkora.core.contracts.AdSettings? = null,
    val admins: List<AdminMember>? = null,
    /** What failed to load (a tab's name, "history" or "thread"), so it offers to try again instead of spinning. */
    val failed: Set<String> = emptySet(),
)

/** The Relay team's screens. Every call is checked on the server; this only shows what it answers. */
@HiltViewModel
class RelayAdminViewModel @Inject constructor(
    private val admin: RelayAdmin,
    private val media: MediaRepository,
    private val auth: com.talkora.core.contracts.AuthRepository,
    private val badges: com.talkora.core.contracts.Badges,
    private val adsRepo: com.talkora.core.contracts.AdsRepository,
) : ViewModel() {
    private val me: UserId? get() = (auth.session.value as? com.talkora.core.contracts.SessionState.Ready)?.userId

    private val _state = MutableStateFlow(AdminUiState())
    val state: StateFlow<AdminUiState> = _state.asStateFlow()
    private val loadJobs = mutableMapOf<String, Job>()

    private fun <T> load(key: String, call: suspend () -> AppResult<T>, put: (AdminUiState, T) -> AdminUiState) {
        loadJobs[key]?.cancel()
        loadJobs[key] = viewModelScope.launch {
            _state.update { it.copy(failed = it.failed - key) }
            when (val r = call()) {
                is AppResult.Success -> _state.update { put(it, r.value) }
                is AppResult.Failure -> _state.update { it.copy(error = r.error.relayMessage(), failed = it.failed + key) }
            }
        }
    }

    /** Runs an action, then reloads what it changed. */
    private fun act(notice: String?, then: () -> Unit = {}, done: () -> Unit = {}, call: suspend () -> AppResult<*>) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val r = call()
            _state.update {
                if (r is AppResult.Failure) it.copy(busy = false, error = r.error.relayMessage()) else it.copy(busy = false, notice = notice)
            }
            if (r is AppResult.Success) { then(); done() }
        }
    }

    fun refresh(tab: AdminTab) {
        when (tab) {
            AdminTab.OVERVIEW -> load(AdminTab.OVERVIEW.name, { admin.overview() }) { s, v -> s.copy(overview = v) }
            AdminTab.VERIFICATION -> load(AdminTab.VERIFICATION.name, { admin.requests(_state.value.requestFilter.takeIf { it != "all" }) }) { s, v -> s.copy(requests = v) }
            AdminTab.INBOX -> load(AdminTab.INBOX.name, { admin.inbox(_state.value.inboxFilter) }) { s, v -> s.copy(threads = v) }
            AdminTab.TICKETS -> load(AdminTab.TICKETS.name, { admin.tickets(_state.value.ticketFilter.takeIf { it != "all" }) }) { s, v -> s.copy(tickets = v) }
            AdminTab.ANNOUNCEMENTS -> load(AdminTab.ANNOUNCEMENTS.name, { admin.announcements() }) { s, v -> s.copy(announcements = v) }
            AdminTab.FAQ -> load(AdminTab.FAQ.name, { admin.faq() }) { s, v -> s.copy(faq = v) }
            AdminTab.SETTINGS -> {
                load(AdminTab.SETTINGS.name, { admin.settings() }) { s, v -> s.copy(settings = v) }
                // Optional: an older server has no AI or Ads settings, which just hides the section's status.
                viewModelScope.launch { (admin.aiSettings() as? AppResult.Success)?.value?.let { v -> _state.update { it.copy(ai = v) } } }
                viewModelScope.launch { (adsRepo.refresh() as? AppResult.Success)?.value?.let { v -> _state.update { it.copy(ads = v.settings) } } }
            }
            AdminTab.ADMINS -> load(AdminTab.ADMINS.name, { admin.admins() }) { s, v -> s.copy(admins = v) }
            // Stars, festivals, packs and channels load through their own view models.
            AdminTab.STARS, AdminTab.FESTIVALS, AdminTab.PACKS, AdminTab.CHANNELS -> Unit
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    fun filterRequests(f: String) { _state.update { it.copy(requestFilter = f, requests = null) }; refresh(AdminTab.VERIFICATION) }
    fun filterInbox(f: String) { _state.update { it.copy(inboxFilter = f, threads = null) }; refresh(AdminTab.INBOX) }
    fun filterTickets(f: String) { _state.update { it.copy(ticketFilter = f, tickets = null) }; refresh(AdminTab.TICKETS) }

    fun loadHistory(user: UserId) { _state.update { it.copy(history = null) }; load("history", { admin.history(user) }) { s, v -> s.copy(history = v) } }
    fun decide(request: String, user: UserId, decision: String, reason: String?, done: () -> Unit) =
        act(when (decision) { "approve" -> "Approved. They're verified now."; "reject" -> "Rejected."; else -> "Asked for more." }, { refresh(AdminTab.VERIFICATION) }, done) {
            admin.decide(request, decision, reason).also { res ->
                if (res is AppResult.Success && decision == "approve") badges.refresh(listOf(user))
            }
        }
    fun note(request: String, user: UserId, text: String, done: () -> Unit = {}) =
        act("Note saved.", { loadHistory(user) }, done) { admin.note(request, user, text) }
    fun setVerified(user: UserId, verified: Boolean, reason: String?, done: () -> Unit = {}) =
        act(if (verified) "Badge given." else "Badge removed.", { refresh(AdminTab.VERIFICATION) }, done) { admin.setVerified(user, verified, reason) }

    fun openThread(user: UserId) { _state.update { it.copy(thread = null) }; load("thread", { admin.thread(user) }) { s, v -> s.copy(thread = v) } }
    fun reply(user: UserId, text: String, sent: () -> Unit) = act(null, { openThread(user); refresh(AdminTab.INBOX) }, sent) { admin.reply(user, text) }
    fun threadState(user: UserId, manual: Boolean? = null, resolve: Boolean = false, mine: Boolean = false) =
        act(if (resolve) "Marked as answered." else null, { refresh(AdminTab.INBOX) }) { admin.threadState(user, manual, resolve, if (mine) me else null) }
    fun ticketStatus(id: String, status: String) = act(null, { refresh(AdminTab.TICKETS) }) { admin.ticketStatus(id, status) }

    fun saveAnnouncement(
        id: String?,
        draft: AnnouncementDraft,
        send: Boolean,
        at: Instant?,
        onSavedId: (String) -> Unit = {},
        done: () -> Unit,
    ) = act(if (!send) "Draft saved." else if (at == null) "Sent." else "Scheduled.", { refresh(AdminTab.ANNOUNCEMENTS) }, done) {
        when (val saved = admin.saveAnnouncement(id, draft)) {
            is AppResult.Failure -> saved
            is AppResult.Success -> {
                onSavedId(saved.value)
                if (send) admin.sendAnnouncement(saved.value, at) else saved
            }
        }
    }
    fun removeAnnouncement(id: String, delete: Boolean) =
        act(if (delete) "Deleted from everyone's chat." else "Archived.", { refresh(AdminTab.ANNOUNCEMENTS) }) { admin.removeAnnouncement(id, delete) }

    fun saveFaq(entry: FaqEntry, done: () -> Unit) = act("Saved.", { refresh(AdminTab.FAQ) }, done) { admin.saveFaq(entry) }
    fun deleteFaq(id: String) = act("Deleted.", { refresh(AdminTab.FAQ) }) { admin.deleteFaq(id) }
    fun saveCategory(id: String?, name: String, position: Int) = act("Saved.", { refresh(AdminTab.FAQ) }) { admin.saveCategory(id, name, position) }
    fun deleteCategory(id: String) = act("Deleted.", { refresh(AdminTab.FAQ) }) { admin.deleteCategory(id) }

    /** Owners only: paste the AI provider key (kept encrypted on the server); model and URL are optional. */
    fun saveAi(key: String?, model: String?, baseUrl: String?, done: () -> Unit = {}) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = admin.saveAiSettings(key?.let(::cleanAiKey), model, baseUrl)) {
                is AppResult.Success -> { _state.update { it.copy(busy = false, ai = r.value, notice = "AI settings saved.") }; done() }
                is AppResult.Failure -> _state.update {
                    it.copy(busy = false, error = if (r.error is AppError.PermissionDenied) "Only the owner can change the AI key." else r.error.relayMessage())
                }
            }
        }
    }

    fun saveAdSettings(settings: com.talkora.core.contracts.AdSettings) {
        act("Ad settings saved.", {
            viewModelScope.launch {
                (adsRepo.refresh() as? AppResult.Success)?.value?.let { v -> _state.update { it.copy(ads = v.settings) } }
            }
        }) {
            adsRepo.adminSaveSettings(settings).also { r ->
                if (r is AppResult.Success) _state.update { it.copy(ads = r.value.settings) }
            }
        }
    }

    fun saveSettings(s: RelaySettings) {
        settingsProblems(s).firstOrNull()?.let { problem -> _state.update { it.copy(error = problem) }; return }
        act("Settings saved.", { refresh(AdminTab.SETTINGS) }) {
            when (val r = admin.saveSettings(s)) {
                // The server answers invalid_settings, which reads as a permission problem; it's the form.
                is AppResult.Failure -> if (r.error is AppError.PermissionDenied) AppResult.Failure(AppError.InvalidInput("settings")) else r
                is AppResult.Success -> admin.saveRelayProfile(s.relayBio, null)
            }
        }
    }
    fun upload(kind: RelayUpload, file: Uri, done: (String) -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = admin.upload(kind, file)) {
                is AppResult.Success -> {
                    if (kind == RelayUpload.AVATAR) {
                        val set = admin.saveRelayProfile(null, r.value)
                        _state.update { if (set is AppResult.Failure) it.copy(busy = false, error = set.error.relayMessage()) else it.copy(busy = false, notice = "Relay's photo changed.") }
                    } else {
                        _state.update { it.copy(busy = false) }
                    }
                    done(r.value)
                }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = r.error.relayMessage(kind)) }
            }
        }
    }
    /** [sections]: what a new admin can use; null or all of them means everything. Owners always have everything. */
    fun setAdmin(username: String, role: String?, sections: Set<AdminSection>? = null, done: () -> Unit = {}) =
        act(if (role == null) "Removed." else "Saved.", { refresh(AdminTab.ADMINS) }, done) {
            val r = admin.setAdmin(username, role)
            if (r is AppResult.Success && role == "admin" && sections != null && sections != AdminSection.entries.toSet()) {
                admin.setSections(username, sections)
            } else r
        }

    fun setSections(username: String, sections: Set<AdminSection>, done: () -> Unit = {}) =
        act("Saved.", { refresh(AdminTab.ADMINS) }, done) {
            admin.setSections(username, sections.takeUnless { it == AdminSection.entries.toSet() })
        }

    fun open(ref: MediaRef, onUri: (Uri) -> Unit) = viewModelScope.launch {
        when (val r = media.download(ref)) {
            is AppResult.Success -> onUri(r.value)
            is AppResult.Failure -> _state.update { it.copy(error = r.error.relayMessage()) }
        }
    }
}

private val whenFormat = DateTimeFormatter.ofPattern("d MMM, HH:mm")
private fun Instant?.short(): String = this?.let { whenFormat.format(it.atZone(ZoneId.systemDefault())) } ?: "—"
private fun ticketKind(k: String) = when (k) {
    "help" -> "Help"; "report" -> "Report"; "bug" -> "Bug"; "feedback" -> "Feedback"
    else -> k.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun statusLabel(s: String) = when (s) {
    "awaiting_payment" -> "Waiting for payment"
    "pending" -> "Receipt to check"
    "needs_more" -> "Asked for more"
    "approved" -> "Approved"
    "rejected" -> "Rejected"
    "cancelled" -> "Cancelled"
    else -> s.replace('_', ' ').replaceFirstChar { it.uppercase() }
}

@OptIn(ExperimentalMaterial3Api::class)
/** One section's screen, shared by admin mode's tabs. [go] jumps to another section (from Home's tiles). */
@Composable
internal fun AdminTabContent(tab: AdminTab, state: AdminUiState, vm: RelayAdminViewModel, go: (AdminTab) -> Unit) {
    when (tab) {
        AdminTab.OVERVIEW -> OverviewTab(state, vm, go)
        AdminTab.STARS -> com.talkora.ui.wallet.StarsAdminTab(androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel())
        AdminTab.VERIFICATION -> VerificationTab(state, vm)
        AdminTab.INBOX -> InboxTab(state, vm)
        AdminTab.TICKETS -> TicketsTab(state, vm)
        AdminTab.CHANNELS -> com.talkora.ui.chats.ChannelReviewTab(androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel())
        AdminTab.ANNOUNCEMENTS -> AnnouncementsTab(state, vm)
        AdminTab.FAQ -> FaqTab(state, vm)
        AdminTab.FESTIVALS -> com.talkora.ui.packs.FestivalsAdminTab(androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel())
        AdminTab.PACKS -> com.talkora.ui.packs.PacksAdminTab(androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel())
        AdminTab.SETTINGS -> SettingsTab(state, vm)
        AdminTab.ADMINS -> AdminsTab(state, vm)
    }
}

@Composable
internal fun AdminErrorBanner(error: String?, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    if (error == null) return
    val colors = TalkoraTheme.colors
    Surface(
        color = colors.destructive.copy(alpha = 0.1f),
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.fillMaxWidth().clickable(onClick = onDismiss),
    ) {
        Text(error, color = colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun Loading() = com.talkora.ui.components.TalkoraLoadingListSkeleton(
    rows = 5,
    modifier = Modifier.padding(vertical = 8.dp),
)

/** Still loading, or, once it has failed, a way to try again. */
@Composable
private fun Waiting(failed: Boolean, onRetry: () -> Unit) {
    if (!failed) return Loading()
    Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("This didn't load.", color = TalkoraTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onRetry, modifier = Modifier.padding(top = 10.dp)) { Text("Try again") }
    }
}

@Composable
private fun Empty(text: String) = Text(text, color = TalkoraTheme.colors.textSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(24.dp))

@Composable
private fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        color = colors.surfaceElevated, shape = RoundedCornerShape(18.dp),
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) { Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) { content() } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Filters(options: List<Pair<String, String>>, current: String, onPick: (String) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (key, label) ->
            FilterChip(
                selected = key == current, onClick = { onPick(key) }, label = { Text(label) }, shape = CircleShape,
                colors = androidx.compose.material3.FilterChipDefaults.filterChipColors(
                    selectedContainerColor = TalkoraTheme.colors.accentSoft, selectedLabelColor = TalkoraTheme.colors.accent,
                ),
            )
        }
    }
}

// Overview -------------------------------------------------------------------------------------------------------------

@Composable
private fun OverviewTab(state: AdminUiState, vm: RelayAdminViewModel, go: (AdminTab) -> Unit) {
    val colors = TalkoraTheme.colors
    val o = state.overview ?: return Waiting(AdminTab.OVERVIEW.name in state.failed) { vm.refresh(AdminTab.OVERVIEW) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        val space = adminSpace(o.sections, o.owner)
        if (space.tiles.isNotEmpty()) {
            val todo = space.tiles.sumOf { requestCount(o, it) ?: 0 }
            AdminSectionTitle(if (todo == 0) "All caught up" else "Needs you")
            // Three to a row, all the same height however their words wrap.
            space.tiles.chunked(3).forEachIndexed { i, row ->
                if (i > 0) Spacer(Modifier.height(8.dp))
                Row(Modifier.padding(horizontal = 16.dp).height(androidx.compose.foundation.layout.IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { section ->
                        val (label, tone) = when (section) {
                            AdminSection.VERIFICATION -> "Receipts to check" to Tone.WARN
                            AdminSection.INBOX -> "Waiting for a person" to Tone.ACCENT
                            AdminSection.TICKETS -> "Open tickets" to Tone.BAD
                            AdminSection.STARS -> "Star requests" to Tone.WARN
                            else -> "Channel requests" to Tone.ACCENT
                        }
                        StatTile(label, requestCount(o, section) ?: 0, tone, Modifier.weight(1f).fillMaxHeight()) { go(AdminTab.valueOf(section.name)) }
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        AdminSectionTitle("People")
        AdminGroup {
            Row(Modifier.padding(vertical = 14.dp)) {
                listOf("On Relay" to o.users, "Verified" to o.verified, "Not paid" to o.awaitingPayment, "Rejected" to o.rejected).mapNotNull { (l, n) -> n?.let { l to it } }.forEach { (label, n) ->
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(n.toString(), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1)
                    }
                }
            }
        }
        if (AdminSection.ANNOUNCEMENTS in o.sections) AdminSectionTitle("Recent announcements") {
            TextButton(onClick = { go(AdminTab.ANNOUNCEMENTS) }) { Text("See all", color = colors.accent) }
        }
        if (AdminSection.ANNOUNCEMENTS !in o.sections) Unit else if (o.announcements.isEmpty()) AdminEmpty("None yet.") else AdminGroup {
            o.announcements.take(5).forEachIndexed { i, a ->
                AdminRow(
                    a.title, "${a.detail.replaceFirstChar { it.uppercase() }} · ${a.at.short()}",
                    leading = { IconTile(TalkoraIcons.Bell, Tone.ACCENT) },
                    divider = i < minOf(5, o.announcements.size) - 1, subtitleLines = 1,
                    onClick = { go(AdminTab.ANNOUNCEMENTS) },
                )
            }
        }
        AdminSectionTitle("Recent activity")
        if (o.activity.isEmpty()) AdminEmpty("Nothing yet.") else AdminGroup {
            o.activity.forEachIndexed { i, a ->
                AdminRow(
                    a.title.replace('_', ' ').replaceFirstChar { it.uppercase() }, "${a.detail} · ${a.at.short()}",
                    divider = i < o.activity.lastIndex, subtitleLines = 1,
                )
            }
        }
    }
}

// Verification -----------------------------------------------------------------------------------------------------------

@Composable
private fun VerificationTab(state: AdminUiState, vm: RelayAdminViewModel) {
    var open by remember { mutableStateOf<AdminRequest?>(null) }
    Column {
        Filters(
            listOf("pending" to "To check", "needs_more" to "Asked for more", "awaiting_payment" to "Not paid", "approved" to "Approved", "rejected" to "Rejected", "all" to "All"),
            state.requestFilter, vm::filterRequests,
        )
        val list = state.requests ?: return@Column Waiting(AdminTab.VERIFICATION.name in state.failed) { vm.refresh(AdminTab.VERIFICATION) }
        if (list.isEmpty()) AdminEmpty("No requests here.")
        else LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
            item(key = "group") {
                AdminGroup {
                    list.forEachIndexed { i, r -> RequestRow(r, divider = i < list.lastIndex) { open = r; vm.loadHistory(r.person.id) } }
                }
            }
        }
    }
    open?.let { r -> RequestSheet(state.requests?.firstOrNull { it.id == r.id } ?: r, state, vm) { open = null } }
}

@Composable
private fun RequestRow(r: AdminRequest, divider: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    AdminRow(
        title = r.person.name,
        subtitle = "@${r.person.username} · ${(r.submitted ?: r.created).short()}",
        leading = { TalkoraAvatar(name = r.person.name, photo = r.person.photo, size = 40.dp) },
        trailing = {
            StatusPill(
                statusLabel(r.status),
                when (r.status) { "pending" -> Tone.WARN; "approved" -> Tone.GOOD; "rejected" -> Tone.BAD; "needs_more" -> Tone.ACCENT; else -> Tone.MUTED },
            )
        },
        divider = divider, subtitleLines = 1, onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun RequestSheet(r: AdminRequest, state: AdminUiState, vm: RelayAdminViewModel, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var deciding by remember { mutableStateOf<String?>(null) }
    // Each dialog starts empty: a reason written for a rejection mustn't turn up when asking for more.
    var reason by remember(deciding) { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    fun openReceipt(ref: MediaRef, mime: String) {
        vm.open(ref) { uri ->
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure {
                android.widget.Toast.makeText(context, "No app found to open this receipt.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            AdminErrorBanner(state.error, vm::dismiss, Modifier.padding(bottom = 10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TalkoraAvatar(name = r.person.name, photo = r.person.photo, size = 52.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(r.person.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                        if (r.person.verified) VerifiedMark(16.dp, Modifier.padding(start = 6.dp))
                    }
                    Text("@${r.person.username} · joined ${r.joined.short()}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("${statusLabel(r.status)} · fee ${r.currency.orEmpty()} ${r.fee?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "—"}", color = colors.textPrimary)
            Text("Asked ${r.created.short()} · receipt ${r.submitted.short()}" + (r.decided?.let { " · decided ${it.short()}" } ?: ""), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            r.reason?.let { Text("Reason: $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
            if (r.receipts.isEmpty()) Text("No receipt yet.", color = colors.textSecondary, modifier = Modifier.padding(top = 10.dp))
            r.receipts.forEach { rc ->
                Spacer(Modifier.height(12.dp))
                Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp)) {
                        val pdf = rc.file.path.endsWith(".pdf")
                        if (pdf) {
                            OutlinedButton(onClick = { openReceipt(rc.file, "application/pdf") }) { Text("Open PDF receipt") }
                        } else {
                            AsyncImage(
                                model = rc.file,
                                contentDescription = "Receipt",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(12.dp))
                                    .clickable { openReceipt(rc.file, "image/*") },
                            )
                        }
                        Text("Transaction: ${rc.transactionId ?: "not given"} · amount: ${rc.amount ?: "not given"}", style = MaterialTheme.typography.labelSmall, color = colors.textPrimary, modifier = Modifier.padding(top = 6.dp))
                        rc.note?.let { Text("Their note: $it", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary) }
                        Text("Sent ${rc.at.short()}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                }
            }
            Surface(
                color = colors.warning.copy(alpha = 0.14f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
            ) {
                Text(
                    "Check the receipt by hand against your statement before approving. A screenshot alone can be faked.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
            if (r.status == "pending") {
                Spacer(Modifier.height(10.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { deciding = "approve" }, enabled = !state.busy) { Text("Approve") }
                    OutlinedButton(onClick = { deciding = "more" }, enabled = !state.busy) { Text("Ask for more") }
                    OutlinedButton(onClick = { deciding = "reject" }, enabled = !state.busy) { Text("Reject", color = colors.destructive) }
                }
            }
            if (r.status == "approved" || r.person.verified) {
                TextButton(onClick = { deciding = "remove" }, enabled = !state.busy) { Text("Remove badge", color = colors.destructive) }
            }
            Spacer(Modifier.height(14.dp))
            Text("Private notes (only the team sees these)", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(note, { note = it.take(1000) }, modifier = Modifier.weight(1f), placeholder = { Text("Add a note") }, enabled = !state.busy)
                TextButton(onClick = { vm.note(r.id, r.person.id, note) { note = "" } }, enabled = note.isNotBlank() && !state.busy) { Text("Save") }
            }
            Spacer(Modifier.height(10.dp))
            Text("History", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            val history = state.history
            if (history == null) Waiting("history" in state.failed) { vm.loadHistory(r.person.id) } else if (history.isEmpty()) Text("Nothing yet.", color = colors.textSecondary)
            history?.forEach { h ->
                Text("${h.at.short()} · ${h.action.replace('_', ' ')}" + (h.by?.let { " by @$it" } ?: "") + (h.detail?.let { ": $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
    }
    }
    deciding?.let { d ->
        AlertDialog(
            onDismissRequest = { if (!state.busy) deciding = null },
            containerColor = colors.surfaceElevated,
            title = { Text(when (d) { "approve" -> "Approve and give the badge?"; "reject" -> "Reject this request?"; "more" -> "Ask for more?"; else -> "Remove the badge?" }) },
            text = {
                Column {
                    if (d == "approve") Text("${r.person.name} gets the verified badge and a message in their Relay chat.")
                    else OutlinedTextField(reason, { reason = it.take(500) }, label = { Text(if (d == "more") "What do you need from them?" else "Reason they'll see") }, enabled = !state.busy)
                    AdminErrorBanner(state.error, vm::dismiss, Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(enabled = !state.busy && (d == "approve" || reason.isNotBlank()), onClick = {
                    if (d == "remove") vm.setVerified(r.person.id, false, reason) { deciding = null; onClose() }
                    else vm.decide(r.id, r.person.id, d, reason.ifBlank { null }) { deciding = null; reason = "" }
                }) { Text("Confirm") }
            },
            dismissButton = { TextButton(enabled = !state.busy, onClick = { deciding = null }) { Text("Cancel") } },
        )
    }
}


// Inbox -------------------------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InboxTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    var open by remember { mutableStateOf<AdminThread?>(null) }
    Column {
        Filters(listOf("waiting" to "Waiting", "mine" to "Mine", "manual" to "Taken over", "all" to "All"), state.inboxFilter, vm::filterInbox)
        val list = state.threads ?: return@Column Waiting(AdminTab.INBOX.name in state.failed) { vm.refresh(AdminTab.INBOX) }
        if (list.isEmpty()) AdminEmpty("Nobody is waiting.")
        else LazyColumn(contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp)) {
            item(key = "group") { AdminGroup { list.forEachIndexed { i, t ->
                Column(Modifier.clickable { open = t; vm.openThread(t.person.id) }) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        TalkoraAvatar(name = t.person.name, photo = t.person.photo, size = 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(t.person.name, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                if (t.person.verified) {
                                    Surface(shape = RoundedCornerShape(50), color = androidx.compose.ui.graphics.Color(0xFF0095F6).copy(alpha = 0.14f)) {
                                        Text(
                                            text = "Priority",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = androidx.compose.ui.graphics.Color(0xFF0095F6),
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                                if (t.waiting) Text("  •", color = colors.accent, fontWeight = FontWeight.Bold)
                            }
                            Text(t.last.orEmpty(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(t.at.short(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            if (t.manual) Text("Taken over", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                        }
                    }
                    if (i < list.lastIndex) androidx.compose.material3.HorizontalDivider(color = colors.divider.copy(alpha = 0.6f), thickness = 0.5.dp, modifier = Modifier.padding(start = 68.dp))
                }
            } } }
        }
    }
    open?.let { t ->
        var reply by remember(t.person.id) { mutableStateOf("") }
        val current = state.threads?.firstOrNull { it.person.id == t.person.id } ?: t
        ModalBottomSheet(onDismissRequest = { open = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding().imePadding()) {
                AdminErrorBanner(state.error, vm::dismiss, Modifier.padding(bottom = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(current.person.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text("Take over", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                    Spacer(Modifier.width(8.dp))
                    com.talkora.ui.components.IosSwitch(checked = current.manual, enabled = !state.busy, onCheckedChange = { vm.threadState(current.person.id, manual = it, mine = it) })
                }
                Text(
                    if (current.manual) "Automatic replies are off for this person until you hand back." else "Relay answers this person automatically; your replies are labelled as the Relay team.",
                    style = MaterialTheme.typography.labelSmall, color = colors.textSecondary,
                )
                val messages = state.thread
                LazyColumn(Modifier.weight(1f, fill = false).heightIn(max = 420.dp), reverseLayout = true) {
                    if (messages == null) item { Waiting("thread" in state.failed) { vm.openThread(current.person.id) } }
                    items(messages.orEmpty(), key = { it.id }) { m ->
                        val mine = m.fromRelay
                        Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start) {
                            Surface(color = if (mine) colors.accentSoft else colors.surfaceSubtle, shape = RoundedCornerShape(14.dp), modifier = Modifier.widthMax()) {
                                Column(Modifier.padding(10.dp)) {
                                    if (mine) Text(when (m.kind) { OfficialKind.AI -> "Relay AI"; OfficialKind.ADMIN -> "Relay team"; OfficialKind.ANNOUNCEMENT -> "Announcement"; OfficialKind.VERIFICATION -> "Verification"; OfficialKind.SYSTEM -> "Relay"; else -> "Automatic" }, style = MaterialTheme.typography.labelSmall, color = colors.accent)
                                    Text(if (m.deleted) "Message unsent" else m.text.orEmpty(), color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                                    Text(m.at.short(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(reply, { reply = it.take(4000) }, placeholder = { Text("Reply as the Relay team") }, modifier = Modifier.weight(1f), maxLines = 4, enabled = !state.busy)
                    TextButton(onClick = { vm.reply(current.person.id, reply) { reply = "" } }, enabled = reply.isNotBlank() && !state.busy) { Text("Send") }
                }
                if (current.waiting) TextButton(onClick = { vm.threadState(current.person.id, resolve = true) }, enabled = !state.busy) { Text("Mark as answered") }
            }
        }
    }
    }
}

private fun Modifier.widthMax() = this.then(Modifier.fillMaxWidth(0.85f))

// Tickets ------------------------------------------------------------------------------------------------------------------

@Composable
private fun TicketsTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    Column {
        Filters(listOf("open" to "Open", "answered" to "Answered", "closed" to "Closed", "all" to "All"), state.ticketFilter, vm::filterTickets)
        val list = state.tickets ?: return@Column Waiting(AdminTab.TICKETS.name in state.failed) { vm.refresh(AdminTab.TICKETS) }
        if (list.isEmpty()) Empty("No tickets here.")
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.id }) { t ->
                Card {
                    Text("#${t.number} · ${ticketKind(t.kind)} · @${t.person.username}", style = MaterialTheme.typography.labelMedium, color = colors.accent)
                    Text(t.body, color = colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                    Text("${statusLabel(t.status)} · ${t.created.short()}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    Row {
                        listOf("open" to "Reopen", "answered" to "Answered", "closed" to "Close").filter { it.first != t.status }.forEach { (s, label) ->
                            TextButton(onClick = { vm.ticketStatus(t.id, s) }, enabled = !state.busy) { Text(label) }
                        }
                    }
                }
            }
        }
    }
}

// Announcements -------------------------------------------------------------------------------------------------------------

private val categories = listOf("general" to "General", "release" to "App update", "feature" to "New feature", "maintenance" to "Maintenance", "security" to "Security", "policy" to "Policy", "holiday" to "Festival", "greeting" to "Greeting")

@Composable
private fun AnnouncementsTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    var editing by remember { mutableStateOf<AdminAnnouncement?>(null) }
    var creating by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Pair<AdminAnnouncement, Boolean>?>(null) }
    Column {
        AdminSectionTitle("Sent to everyone's Relay chat") {
            Button(
                onClick = { creating = true }, shape = CircleShape,
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            ) { Icon(TalkoraIcons.Plus, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("New") }
        }
        val list = state.announcements ?: return@Column Waiting(AdminTab.ANNOUNCEMENTS.name in state.failed) { vm.refresh(AdminTab.ANNOUNCEMENTS) }
        if (list.isEmpty()) AdminEmpty("No announcements yet.")
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.id }) { a ->
                Card(onClick = { if (a.status != "deleted") editing = a }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(a.draft.title.ifBlank { a.draft.body }, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        StatusPill(
                            statusLabel(a.status),
                            when (a.status) { "sent" -> Tone.GOOD; "scheduled", "sending" -> Tone.ACCENT; "draft" -> Tone.WARN; "deleted" -> Tone.BAD; else -> Tone.MUTED },
                        )
                    }
                    Text(a.draft.body, color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
                        Text(
                            listOfNotNull(
                                if (a.status == "scheduled") "for ${a.sendAt.short()}" else a.sentAt?.let { "sent ${it.short()}" },
                                "${a.delivered} delivered",
                                if (a.source == "github") "from GitHub" else null,
                                if (a.draft.pinned) "pinned" else null,
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall, color = colors.textMuted, modifier = Modifier.weight(1f),
                        )
                        if (a.status == "sent" || a.status == "scheduled") {
                            TextButton(onClick = { removing = a to false }, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Archive", color = colors.textSecondary) }
                            TextButton(onClick = { removing = a to true }, enabled = !state.busy, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Delete", color = colors.destructive) }
                        }
                    }
                }
            }
        }
    }
    if (creating || editing != null) AnnouncementEditor(editing, state.busy, state.error, vm) { creating = false; editing = null }
    removing?.let { (a, delete) ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (delete) "Delete from everyone's chat?" else "Archive it?") },
            text = { Text(if (delete) "It disappears from every Relay chat it reached." else "It stays in chats but is no longer pinned, and a scheduled one won't go out.") },
            confirmButton = { TextButton(onClick = { vm.removeAnnouncement(a.id, delete); removing = null }) { Text(if (delete) "Delete" else "Archive") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AnnouncementEditor(existing: AdminAnnouncement?, busy: Boolean, error: String?, vm: RelayAdminViewModel, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    val initial = existing?.draft ?: AnnouncementDraft()
    val key = existing?.id ?: "new"
    var draftId by rememberSaveable(key) { mutableStateOf(existing?.id) }
    var title by rememberSaveable(key) { mutableStateOf(initial.title) }
    var body by rememberSaveable(key) { mutableStateOf(initial.body) }
    var category by rememberSaveable(key) { mutableStateOf(initial.category) }
    var link by rememberSaveable(key) { mutableStateOf(initial.link) }
    var image by rememberSaveable(key) { mutableStateOf(initial.image) }
    var video by rememberSaveable(key) { mutableStateOf(initial.video) }
    var audienceName by rememberSaveable(key) { mutableStateOf(initial.audience.name) }
    var pinned by rememberSaveable(key) { mutableStateOf(initial.pinned) }
    // A scheduled announcement opens with its time, so saving it doesn't send it at once.
    var atMillis by rememberSaveable(key) { mutableStateOf(existing?.takeIf { it.status == "scheduled" }?.sendAt?.toEpochMilli()) }
    var picking by remember { mutableStateOf(false) }
    var confirmSend by remember { mutableStateOf(false) }
    val audience = Audience.entries.firstOrNull { it.name == audienceName } ?: Audience.ALL
    val at = atMillis?.let(Instant::ofEpochMilli)
    val d = AnnouncementDraft(title, body, category, link, image, video, audience, pinned)
    val sent = existing?.status == "sent"
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.upload(RelayUpload.ANNOUNCEMENT, it) { path -> image = path } } }
    val pickVideo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.upload(RelayUpload.ANNOUNCEMENT, it) { path -> video = path } } }
    ModalBottomSheet(onDismissRequest = { if (!busy) onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
            AdminErrorBanner(error, vm::dismiss, Modifier.padding(bottom = 8.dp))
            Text(if (existing == null) "New announcement" else if (sent) "Edit sent announcement" else "Edit announcement", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
            if (sent) Text("Changes show in every chat it reached.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Title") }, enabled = !busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it.take(4000) }, label = { Text("Message") }, minLines = 4, enabled = !busy, modifier = Modifier.fillMaxWidth())
            Text(
                "Write {name} and each person sees their own first name there.",
                style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.padding(top = 4.dp),
            )
            val badLink = link.isNotBlank() && !link.startsWith("https://")
            OutlinedTextField(
                link, { link = it.trim().take(500) },
                label = { Text("Link (https://, optional)") },
                isError = badLink,
                supportingText = if (badLink) ({ Text("Link must start with https://", color = colors.destructive) }) else null,
                singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
            )
            Text("Category", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { categories.forEach { (k, l) -> FilterChip(selected = category == k, onClick = { category = k }, label = { Text(l) }) } }
            if (!sent) {
                Text("Who gets it", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(Audience.ALL to "Everyone", Audience.VERIFIED to "Verified", Audience.UNVERIFIED to "Not verified").forEach { (k, l) ->
                        FilterChip(selected = audience == k, onClick = { audienceName = k.name }, label = { Text(l) })
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text("Pin at the top of the Relay chat", color = colors.textPrimary, modifier = Modifier.weight(1f))
                com.talkora.ui.components.IosSwitch(pinned, { pinned = it }, enabled = !busy)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton(onClick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy) { Text(if (image == null) "Add picture" else "Change picture") }
                OutlinedButton(onClick = { pickVideo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) }, enabled = !busy) { Text(if (video == null) "Add video" else "Change video") }
                if (busy) CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(18.dp))
            }
            image?.let { AsyncImage(model = MediaRef("relay-files/$it"), contentDescription = "Announcement picture", modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp).padding(top = 8.dp)); TextButton(onClick = { image = null }, enabled = !busy) { Text("Remove picture") } }
            video?.let { Text("Video attached (MP4)", color = colors.textSecondary, modifier = Modifier.padding(top = 6.dp)); TextButton(onClick = { video = null }, enabled = !busy) { Text("Remove video") } }
            if (!sent) Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                Text(
                    at?.let { "Goes out ${whenFormat.format(it.atZone(ZoneId.systemDefault()))}" } ?: "Goes out when you send it",
                    color = colors.textPrimary, modifier = Modifier.weight(1f),
                )
                if (at != null) TextButton(onClick = { atMillis = null }, enabled = !busy) { Text("Now instead") }
                TextButton(onClick = { picking = true }, enabled = !busy) { Text(if (at == null) "Send later" else "Change") }
            }
            // A time that has passed while the editor was open would go out at once: ask again.
            val late = at?.let { !it.isAfter(Instant.now()) } == true
            if (late) Text("That time has passed. Pick another.", color = colors.destructive, style = MaterialTheme.typography.labelSmall)
            val ready = title.isNotBlank() && body.isNotBlank() && !badLink && !busy
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 14.dp)) {
                if (sent) Button(onClick = { vm.saveAnnouncement(draftId, d, send = false, at = null, onSavedId = { draftId = it }, done = onClose) }, enabled = ready) { Text("Save changes") }
                else {
                    OutlinedButton(onClick = { vm.saveAnnouncement(draftId, d, send = false, at = null, onSavedId = { draftId = it }, done = onClose) }, enabled = ready) { Text("Save draft") }
                    Button(
                        onClick = {
                            if (at != null) vm.saveAnnouncement(draftId, d, send = true, at = at, onSavedId = { draftId = it }, done = onClose)
                            else confirmSend = true
                        },
                        enabled = ready && !late,
                    ) {
                        Text(if (at != null) "Schedule" else "Send now")
                    }
                }
            }
        }
    }
    }
    if (confirmSend) {
        val target = when (audience) {
            Audience.ALL -> "everyone on Relay"
            Audience.VERIFIED -> "all verified users"
            Audience.UNVERIFIED -> "all unverified users"
        }
        AlertDialog(
            onDismissRequest = { if (!busy) confirmSend = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Send this announcement now?") },
            text = { Text("\"$title\" will be sent to $target right away.") },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    confirmSend = false
                    vm.saveAnnouncement(draftId, d, send = true, at = null, onSavedId = { draftId = it }, done = onClose)
                }) { Text("Send now") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { confirmSend = false }) { Text("Cancel") } },
        )
    }
    if (picking) com.talkora.ui.conversation.ScheduleDialog(onDismiss = { picking = false }, onSchedule = { atMillis = it.toEpochMilli(); picking = false })
}

// FAQ ------------------------------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FaqTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    var editing by remember { mutableStateOf<FaqEntry?>(null) }
    var category by remember { mutableStateOf<Pair<String?, String>?>(null) }
    var deletingCategory by remember { mutableStateOf<Pair<String, String>?>(null) }
    var deletingEntry by remember { mutableStateOf<FaqEntry?>(null) }
    val faq = state.faq ?: return Waiting(AdminTab.FAQ.name in state.failed) { vm.refresh(AdminTab.FAQ) }
    LazyColumn(contentPadding = PaddingValues(bottom = 24.dp)) {
        item {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { editing = FaqEntry(null, faq.categories.firstOrNull()?.id, "", "", emptyList(), true, 0) }) { Text("New answer") }
                OutlinedButton(onClick = { category = null to "" }) { Text("New category") }
            }
        }
        if (faq.categories.isEmpty() && faq.entries.isEmpty()) {
            item(key = "faq-empty") { Empty("No FAQ categories or answers yet.") }
        }
        val groups = faq.categories.sortedBy { it.position }.map { it.id to it.name } + listOf<Pair<String?, String>>(null to "No category")
        groups.forEach { (id, name) ->
            val entries = faq.entries.filter { it.category == id }.sortedBy { it.position }
            if (id == null && entries.isEmpty()) return@forEach
            item(key = "c-$id") {
                Row(Modifier.padding(start = 20.dp, top = 12.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    if (id != null) {
                        TextButton(onClick = { category = id to name }) { Text("Rename") }
                        TextButton(onClick = { deletingCategory = id to name }) { Text("Delete", color = colors.destructive) }
                    }
                }
            }
            items(entries, key = { it.id ?: "new-${it.question}-${it.position}" }) { e ->
                Card(onClick = { editing = e }) {
                    Text(e.question, color = colors.textPrimary, fontWeight = FontWeight.Medium)
                    Text(e.answer, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text((if (e.published) "Shown" else "Hidden") + " · used ${e.hits} times", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
            }
        }
    }
    editing?.let { start ->
        var e by remember(start) { mutableStateOf(start) }
        var words by remember(start) { mutableStateOf(start.keywords.joinToString(", ")) }
        ModalBottomSheet(onDismissRequest = { if (!state.busy) editing = null }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding()) {
                AdminErrorBanner(state.error, vm::dismiss, Modifier.padding(bottom = 8.dp))
                OutlinedTextField(e.question, { e = e.copy(question = it.take(300)) }, label = { Text("Question") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(e.answer, { e = e.copy(answer = it.take(4000)) }, label = { Text("Answer") }, minLines = 4, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(words, { words = it.take(500) }, label = { Text("Keywords, separated by commas") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
                Text("Category", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = e.category == null, onClick = { e = e.copy(category = null) }, label = { Text("No category") })
                    faq.categories.forEach { c -> FilterChip(selected = e.category == c.id, onClick = { e = e.copy(category = c.id) }, label = { Text(c.name) }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Shown to people", color = colors.textPrimary, modifier = Modifier.weight(1f))
                    com.talkora.ui.components.IosSwitch(e.published, { e = e.copy(published = it) }, enabled = !state.busy)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                    Button(
                        onClick = { vm.saveFaq(e.copy(keywords = words.split(',').map { it.trim() }.filter { it.isNotEmpty() })) { editing = null } },
                        enabled = e.question.isNotBlank() && e.answer.isNotBlank() && !state.busy,
                    ) { Text("Save") }
                    if (e.id != null) OutlinedButton(onClick = { deletingEntry = e }, enabled = !state.busy) { Text("Delete", color = colors.destructive) }
                }
            }
        }
    }
    }
    deletingCategory?.let { (id, name) ->
        AlertDialog(
            onDismissRequest = { deletingCategory = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete \"$name\"?") },
            text = { Text("Its answers stay, under No category.") },
            confirmButton = { TextButton(onClick = { vm.deleteCategory(id); deletingCategory = null }) { Text("Delete", color = colors.destructive) } },
            dismissButton = { TextButton(onClick = { deletingCategory = null }) { Text("Cancel") } },
        )
    }
    deletingEntry?.let { e ->
        AlertDialog(
            onDismissRequest = { deletingEntry = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete this answer?") },
            text = { Text("\"${e.question}\" stops being offered to people. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = { e.id?.let(vm::deleteFaq); deletingEntry = null; editing = null }) { Text("Delete", color = colors.destructive) }
            },
            dismissButton = { TextButton(onClick = { deletingEntry = null }) { Text("Cancel") } },
        )
    }
    category?.let { (id, start) ->
        var name by remember(id) { mutableStateOf(start) }
        AlertDialog(
            onDismissRequest = { category = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (id == null) "New category" else "Rename category") },
            text = { OutlinedTextField(name, { name = it.take(60) }, singleLine = true, enabled = !state.busy) },
            confirmButton = {
                TextButton(enabled = name.isNotBlank() && !state.busy, onClick = {
                    vm.saveCategory(id, name, faq.categories.firstOrNull { it.id == id }?.position ?: (faq.categories.maxOfOrNull { it.position } ?: 0) + 1)
                    category = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { category = null }) { Text("Cancel") } },
        )
    }
}

// Settings -------------------------------------------------------------------------------------------------------------------

private val featureNames = mapOf(
    "auto_replies" to "Automatic replies", "faq" to "Answer from the FAQ", "verification" to "Verification open",
    "tickets" to "Reports and feedback", "welcome" to "Welcome new people", "github" to "Announce GitHub releases",
)
private val textNames = mapOf(
    "verify_intro" to "Verification: how it works", "received" to "Receipt received ({wait} = waiting time)", "still_waiting" to "Still waiting",
    "approved" to "Approved", "rejected" to "Rejected ({reason})", "more_info" to "Asked for more ({reason})", "not_open" to "Verification closed",
    "unknown" to "No answer found", "human" to "Talk to a person", "menu" to "Help menu",
)

/** What the server would refuse in these settings, in words: the same limits as relay_admin_save_settings. */
internal fun settingsProblems(s: RelaySettings): List<String> = buildList {
    s.fee?.let { if (it <= 0 || it >= 1_000_000) add("The fee must be more than 0 and less than 1,000,000.") }
    if (!Regex("[A-Z]{3}").matches(s.currency.trim().uppercase())) add("The currency is three letters, like NPR.")
    if (s.method.trim().length !in 1..40) add("Write the payment method, up to 40 characters.")
    if (s.note.trim().length > 500) add("The payment note can be up to 500 characters.")
    val requirements = s.requirements.map { it.trim() }.filter { it.isNotEmpty() }
    if (requirements.size > 10) add("Up to 10 requirements, one per line.")
    if (requirements.any { it.length > 200 }) add("Each requirement can be up to 200 characters.")
    if (s.waitMinutes !in 5..10080) add("The waiting time is between 5 and 10080 minutes (a week).")
    if (!Regex("[A-Za-z0-9_.-]{1,100}/[A-Za-z0-9_.-]{1,100}").matches(s.githubRepo.trim())) add("The GitHub repository looks like owner/name.")
    RelaySettings.TEXTS.forEach { k -> if ((s.texts[k]?.trim()?.length ?: 0) > 1000) add("\"${textNames[k] ?: k}\" can be up to 1000 characters.") }
}

@Composable
private fun SettingsTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    val loaded = state.settings ?: return Waiting(AdminTab.SETTINGS.name in state.failed) { vm.refresh(AdminTab.SETTINGS) }
    var s by remember(loaded) { mutableStateOf(loaded) }
    var fee by remember(loaded) { mutableStateOf(loaded.fee?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() }.orEmpty()) }
    var wait by remember(loaded) { mutableStateOf(loaded.waitMinutes.toString()) }
    var reqs by remember(loaded) { mutableStateOf(loaded.requirements.joinToString("\n")) }
    val pickQr = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.upload(RelayUpload.QR, it) { path -> s = s.copy(qr = path) } } }
    val pickAvatar = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> uri?.let { vm.upload(RelayUpload.AVATAR, it) {} } }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        AiSection(state, vm)
        Spacer(Modifier.height(18.dp))
        AdsSection(state, vm)
        Spacer(Modifier.height(18.dp))
        Text("Verification payment", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text("Verification opens only once the fee and the QR code are set and it's switched on below.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(fee, { fee = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, label = { Text("Fee") }, singleLine = true, enabled = !state.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
            OutlinedTextField(s.currency, { s = s.copy(currency = it.uppercase().take(3)) }, label = { Text("Currency") }, singleLine = true, enabled = !state.busy, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(s.method, { s = s.copy(method = it.take(40)) }, label = { Text("Payment method") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(s.note, { s = s.copy(note = it.take(500)) }, label = { Text("Payment note shown to people") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            if (s.qr != null) AsyncImage(model = MediaRef("relay-files/${s.qr}"), contentDescription = "Payment QR code", modifier = Modifier.size(96.dp))
            Spacer(Modifier.width(8.dp))
            Column {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickQr.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !state.busy) {
                        Text(if (s.qr == null) "Upload QR code" else "Change QR code")
                    }
                    if (state.busy) CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(18.dp))
                }
                if (s.qr != null) {
                    TextButton(onClick = { s = s.copy(qr = null) }, enabled = !state.busy) { Text("Remove QR code", color = colors.destructive) }
                }
            }
        }
        if (s.qr != loaded.qr) {
            Text("Tap Save settings below to apply the QR code change.", style = MaterialTheme.typography.labelSmall, color = colors.accent, modifier = Modifier.padding(top = 4.dp))
        }
        OutlinedTextField(reqs, { reqs = it.take(2000) }, label = { Text("Requirements, one per line") }, minLines = 2, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(wait, { wait = it.filter(Char::isDigit).take(5) }, label = { Text("Usual waiting time (minutes)") }, singleLine = true, enabled = !state.busy, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Allow sending another receipt", color = colors.textPrimary, modifier = Modifier.weight(1f))
            com.talkora.ui.components.IosSwitch(s.allowResubmit, { s = s.copy(allowResubmit = it) }, enabled = !state.busy)
        }
        Spacer(Modifier.height(14.dp))
        Text("Features", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        RelaySettings.FEATURES.forEach { key ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(featureNames[key] ?: key, color = colors.textPrimary, modifier = Modifier.weight(1f))
                com.talkora.ui.components.IosSwitch(s.features[key] ?: false, { s = s.copy(features = s.features + (key to it)) }, enabled = !state.busy)
            }
        }
        OutlinedTextField(s.githubRepo, { s = s.copy(githubRepo = it.trim().take(100)) }, label = { Text("GitHub repository (owner/name)") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(14.dp))
        Text("Relay's words", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        Text("Leave one empty to use the built-in words (up to 1000 characters each).", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        RelaySettings.TEXTS.forEach { key ->
            OutlinedTextField(s.texts[key].orEmpty(), { s = s.copy(texts = s.texts + (key to it.take(1000))) }, label = { Text(textNames[key] ?: key) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(14.dp))
        Text("Relay's profile", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
        OutlinedTextField(s.relayBio, { s = s.copy(relayBio = it.take(160)) }, label = { Text("Bio") }, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = { pickAvatar.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !state.busy) { Text("Change Relay's photo") }
            Text("Saves right away", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
        Spacer(Modifier.height(16.dp))
        val parsedWait = wait.toIntOrNull()
        val toSave = s.copy(fee = fee.toDoubleOrNull(), waitMinutes = parsedWait ?: s.waitMinutes, requirements = reqs.lines().map { it.trim() }.filter { it.isNotEmpty() })
        val problems = buildList {
            if (fee.isNotBlank() && fee.toDoubleOrNull() == null) add("Write the fee as a number, like 100.")
            if (parsedWait == null) add("Write the waiting time in minutes (5 to 10080).")
            addAll(settingsProblems(toSave))
        }
        problems.forEach { Text("• $it", color = colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 2.dp)) }
        Button(
            onClick = { vm.saveSettings(toSave) },
            enabled = !state.busy && problems.isEmpty(), modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        ) { Text("Save settings") }
        Spacer(Modifier.height(24.dp))
    }
}

/**
 * Pulls the key out of whatever was pasted: "Bearer nvapi-…", an Authorization line, a code sample, quotes,
 * or a key that wrapped onto two lines.
 */
internal fun cleanAiKey(raw: String): String {
    // A key that wrapped onto a new line is joined back up before looking for it.
    val joined = raw.replace(Regex("""(?<=[A-Za-z0-9_-])\r?\n[ \t]*(?=[A-Za-z0-9_-])"""), "")
    Regex("""(nvapi-|sk-ant-|sk-|gsk_|AIza)[A-Za-z0-9_.-]{8,}""").find(joined)?.let { return it.value }
    return joined
        .replace(Regex("""(?i)authorization\s*:"""), " ")
        .replace(Regex("""(?i)\bbearer\b"""), " ")
        .replace(Regex("""[\s"'`]"""), "")
        .take(400)
}

/** Relay AI: paste the provider key here. It is stored encrypted on the server and never shown again. */
@Composable
private fun AiSection(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    val ai = state.ai
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var key by remember { mutableStateOf("") }
    var model by remember(ai?.model) { mutableStateOf(ai?.model.orEmpty()) }
    var url by remember(ai?.baseUrl) { mutableStateOf(ai?.baseUrl.orEmpty()) }
    var showKey by remember { mutableStateOf(false) }
    Text("Relay AI", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
    Text(
        when {
            ai == null -> "Loading AI status…"
            ai.keySet -> "Key saved (ends ${ai.keyHint ?: "…"}). Relay AI is answering with ${ai.model}."
            else -> "No key yet. Paste your AI provider key to switch Relay AI on."
        },
        style = MaterialTheme.typography.labelSmall,
        color = if (ai?.keySet == true) colors.accent else colors.textSecondary,
    )
    OutlinedTextField(
        value = key,
        onValueChange = { key = cleanAiKey(it) },
        label = { Text(if (ai?.keySet == true) "New API key (leave empty to keep)" else "API key") },
        singleLine = true,
        enabled = !state.busy,
        visualTransformation = if (showKey) androidx.compose.ui.text.input.VisualTransformation.None else androidx.compose.ui.text.input.PasswordVisualTransformation(),
        trailingIcon = {
            Row {
                TextButton(onClick = { clipboard.getText()?.text?.let { key = cleanAiKey(it) } }, enabled = !state.busy) { Text("Paste") }
                TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show") }
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(model, { model = it.trim().take(120) }, label = { Text("Model") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(url, { url = it.trim().take(200) }, label = { Text("API address (OpenAI-compatible)") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth())
    val urlOk = url.isBlank() || url.startsWith("https://")
    if (!urlOk) Text("The address must start with https://", color = colors.destructive, style = MaterialTheme.typography.bodySmall)
    Button(
        onClick = { vm.saveAi(key, model, url) { key = ""; showKey = false } },
        enabled = !state.busy && urlOk && (key.isNotBlank() || model != ai?.model.orEmpty() || url != ai?.baseUrl.orEmpty()),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) { Text("Save AI settings") }
}

/** Ads & monetization controls: master kill switch, placements, rewarded Verified counts and Relay AI free daily limit. */
@Composable
private fun AdsSection(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    val loaded = state.ads ?: return
    var cfg by remember(loaded) { mutableStateOf(loaded) }
    var adsPerReward by remember(loaded) { mutableStateOf(loaded.adsPerReward.toString()) }
    var verifiedDays by remember(loaded) { mutableStateOf(loaded.verifiedDaysPerReward.toString()) }
    var dailyVerifiedCap by remember(loaded) { mutableStateOf(loaded.dailyVerifiedAdCap.toString()) }
    var aiFreeLimit by remember(loaded) { mutableStateOf(loaded.aiDailyFreeLimit.toString()) }
    var aiBonusPerAd by remember(loaded) { mutableStateOf(loaded.aiBonusPerAd.toString()) }
    var dailyAiCap by remember(loaded) { mutableStateOf(loaded.dailyAiAdCap.toString()) }
    var storyInterval by remember(loaded) { mutableStateOf(loaded.storyAdInterval.toString()) }
    var channelInterval by remember(loaded) { mutableStateOf(loaded.channelAdInterval.toString()) }

    Text("Ads & Monetization", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
    Text(
        "Control AdMob placements, rewarded Verified counts, and daily Relay AI limits.",
        style = MaterialTheme.typography.labelSmall,
        color = colors.textSecondary,
    )
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Enable ads app-wide", color = colors.textPrimary, modifier = Modifier.weight(1f))
        com.talkora.ui.components.IosSwitch(cfg.adsEnabled, { cfg = cfg.copy(adsEnabled = it) }, enabled = !state.busy)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Rewarded ads for Relay Verified", color = colors.textPrimary, modifier = Modifier.weight(1f))
        com.talkora.ui.components.IosSwitch(cfg.rewardedVerifiedEnabled, { cfg = cfg.copy(rewardedVerifiedEnabled = it) }, enabled = !state.busy)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Rewarded ads for extra Relay AI", color = colors.textPrimary, modifier = Modifier.weight(1f))
        com.talkora.ui.components.IosSwitch(cfg.rewardedAiEnabled, { cfg = cfg.copy(rewardedAiEnabled = it) }, enabled = !state.busy)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Native ads between Stories", color = colors.textPrimary, modifier = Modifier.weight(1f))
        com.talkora.ui.components.IosSwitch(cfg.nativeStoriesEnabled, { cfg = cfg.copy(nativeStoriesEnabled = it) }, enabled = !state.busy)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Native ads inside Channels", color = colors.textPrimary, modifier = Modifier.weight(1f))
        com.talkora.ui.components.IosSwitch(cfg.nativeChannelsEnabled, { cfg = cfg.copy(nativeChannelsEnabled = it) }, enabled = !state.busy)
    }
    Spacer(Modifier.height(6.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            adsPerReward, { adsPerReward = it.filter(Char::isDigit).take(2) },
            label = { Text("Ads per reward (1-50)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            verifiedDays, { verifiedDays = it.filter(Char::isDigit).take(2) },
            label = { Text("Verified days (1-90)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            dailyVerifiedCap, { dailyVerifiedCap = it.filter(Char::isDigit).take(2) },
            label = { Text("Verified ads/day (1-50)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            aiFreeLimit, { aiFreeLimit = it.filter(Char::isDigit).take(3) },
            label = { Text("Free AI/day (0=unlim)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            aiBonusPerAd, { aiBonusPerAd = it.filter(Char::isDigit).take(2) },
            label = { Text("+AI per ad (1-50)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            dailyAiCap, { dailyAiCap = it.filter(Char::isDigit).take(2) },
            label = { Text("AI ads/day (1-20)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            storyInterval, { storyInterval = it.filter(Char::isDigit).take(2) },
            label = { Text("Every N stories (1-15)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
        OutlinedTextField(
            channelInterval, { channelInterval = it.filter(Char::isDigit).take(2) },
            label = { Text("Every N posts (2-25)") }, singleLine = true, enabled = !state.busy,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
        )
    }
    val pAdsPerReward = adsPerReward.toIntOrNull()?.takeIf { it in 1..50 }
    val pVerifiedDays = verifiedDays.toIntOrNull()?.takeIf { it in 1..90 }
    val pDailyVerifiedCap = dailyVerifiedCap.toIntOrNull()?.takeIf { it in 1..50 }
    val pAiFree = aiFreeLimit.toIntOrNull()?.takeIf { it in 0..500 }
    val pAiBonus = aiBonusPerAd.toIntOrNull()?.takeIf { it in 1..50 }
    val pDailyAiCap = dailyAiCap.toIntOrNull()?.takeIf { it in 1..20 }
    val pStoryInt = storyInterval.toIntOrNull()?.takeIf { it in 1..15 }
    val pChannelInt = channelInterval.toIntOrNull()?.takeIf { it in 2..25 }
    val valid = pAdsPerReward != null && pVerifiedDays != null && pDailyVerifiedCap != null &&
        pAiFree != null && pAiBonus != null && pDailyAiCap != null && pStoryInt != null && pChannelInt != null
    if (!valid) {
        Text("Check that all ad numbers are inside their allowed ranges.", color = colors.destructive, style = MaterialTheme.typography.bodySmall)
    }
    Button(
        onClick = {
            if (pAdsPerReward != null && pVerifiedDays != null && pDailyVerifiedCap != null &&
                pAiFree != null && pAiBonus != null && pDailyAiCap != null && pStoryInt != null && pChannelInt != null
            ) {
                vm.saveAdSettings(
                    cfg.copy(
                        adsPerReward = pAdsPerReward,
                        verifiedDaysPerReward = pVerifiedDays,
                        dailyVerifiedAdCap = pDailyVerifiedCap,
                        aiDailyFreeLimit = pAiFree,
                        aiBonusPerAd = pAiBonus,
                        dailyAiAdCap = pDailyAiCap,
                        storyAdInterval = pStoryInt,
                        channelAdInterval = pChannelInt,
                    ),
                )
            }
        },
        enabled = !state.busy && valid,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    ) { Text("Save ad settings") }
}

// Admins ----------------------------------------------------------------------------------------------------------------------

@Composable
private fun AdminsTab(state: AdminUiState, vm: RelayAdminViewModel) {
    val colors = TalkoraTheme.colors
    var username by remember { mutableStateOf("") }
    var owner by remember { mutableStateOf(false) }
    var changingRole by remember { mutableStateOf<AdminMember?>(null) }
    var removing by remember { mutableStateOf<AdminMember?>(null) }
    var editing by remember { mutableStateOf<AdminMember?>(null) }
    var picked by remember { mutableStateOf(AdminSection.entries.toSet()) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp).imePadding()) {
        val list = state.admins ?: return@Column Waiting(AdminTab.ADMINS.name in state.failed) { vm.refresh(AdminTab.ADMINS) }
        list.forEach { a ->
            Card {
                Text(a.name.ifBlank { a.username }, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("@${a.username} · ${if (a.owner) "owner" else "admin"}", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                Text(sectionsLine(a), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                Row {
                    if (!a.owner) TextButton(onClick = { editing = a }, enabled = !state.busy) { Text("Permissions") }
                    TextButton(onClick = { changingRole = a }, enabled = !state.busy) { Text(if (a.owner) "Make admin" else "Make owner") }
                    TextButton(onClick = { removing = a }, enabled = !state.busy) { Text("Remove", color = colors.destructive) }
                }
            }
        }
        Text("Add someone to the Relay team", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.padding(start = 20.dp, top = 16.dp))
        Text("They see every verification receipt and every message sent to Relay.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.padding(horizontal = 20.dp))
        OutlinedTextField(username, { username = it.take(30) }, label = { Text("Username") }, singleLine = true, enabled = !state.busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp)) {
            Text("Owner (can manage the team)", color = colors.textPrimary, modifier = Modifier.weight(1f))
            com.talkora.ui.components.IosSwitch(owner, { owner = it }, enabled = !state.busy)
        }
        if (!owner) {
            Text("They can use", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, modifier = Modifier.padding(start = 20.dp, top = 8.dp))
            SectionChecks(picked, enabled = !state.busy) { picked = it }
        }
        Button(
            onClick = { vm.setAdmin(username, if (owner) "owner" else "admin", picked) { username = ""; picked = AdminSection.entries.toSet() } },
            enabled = username.isNotBlank() && !state.busy,
            modifier = Modifier.padding(16.dp),
        ) { Text("Add") }
        Spacer(Modifier.height(16.dp))
    }
    changingRole?.let { a ->
        val nextRole = if (a.owner) "admin" else "owner"
        AlertDialog(
            onDismissRequest = { changingRole = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (a.owner) "Change @${a.username} to admin?" else "Make @${a.username} an owner?") },
            text = {
                Text(
                    if (a.owner) "They will no longer be able to add, change, or remove other admins."
                    else "Owners have full control over the Relay team, including adding or removing admins.",
                )
            },
            confirmButton = {
                TextButton(enabled = !state.busy, onClick = {
                    changingRole = null
                    vm.setAdmin(a.username, nextRole)
                }) { Text(if (a.owner) "Make admin" else "Make owner") }
            },
            dismissButton = { TextButton(onClick = { changingRole = null }) { Text("Cancel") } },
        )
    }
    editing?.let { a ->
        var chosen by remember(a) { mutableStateOf(a.sections ?: AdminSection.entries.toSet()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("What can @${a.username} use?") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { SectionChecks(chosen, enabled = !state.busy) { chosen = it } } },
            confirmButton = {
                TextButton(enabled = !state.busy, onClick = { vm.setSections(a.username, chosen) { editing = null } }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Remove @${a.username} from the Relay team?") },
            text = { Text("They can no longer see receipts or the inbox, or use any admin tool. You can add them again later.") },
            confirmButton = { TextButton(onClick = { vm.setAdmin(a.username, null); removing = null }) { Text("Remove", color = colors.destructive) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
}

/** "Everything", or the sections an admin has. */
internal fun sectionsLine(a: AdminMember): String = when {
    a.owner || a.sections == null -> "Can use everything"
    a.sections!!.isEmpty() -> "Can use: Home only"
    else -> "Can use: " + AdminSection.entries.filter { it in a.sections!! }.joinToString(", ") { it.label }
}

@Composable
private fun SectionChecks(chosen: Set<AdminSection>, enabled: Boolean, onChange: (Set<AdminSection>) -> Unit) {
    val colors = TalkoraTheme.colors
    Column(Modifier.padding(horizontal = 8.dp)) {
        AdminSection.entries.forEach { section ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(if (section in chosen) chosen - section else chosen + section) },
            ) {
                androidx.compose.material3.Checkbox(
                    checked = section in chosen, enabled = enabled,
                    onCheckedChange = { onChange(if (it) chosen + section else chosen - section) },
                )
                Text(section.label, color = colors.textPrimary)
            }
        }
    }
}
