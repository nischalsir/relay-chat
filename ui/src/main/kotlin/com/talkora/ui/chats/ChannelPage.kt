package com.talkora.ui.chats

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelPage
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

/** A channel's page: what its header shows, and the edits its admins make. */
@HiltViewModel
class ChannelPageViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    var page by mutableStateOf<ChannelPage?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    private var id: ConversationId? = null

    fun load(channel: ConversationId) {
        id = channel
        viewModelScope.launch { reload(channel) }
    }

    private suspend fun reload(channel: ConversationId) {
        when (val r = channels.page(channel)) {
            is AppResult.Success -> page = r.value
            is AppResult.Failure -> error = r.error.toUserMessage()
        }
    }

    private fun run(after: () -> Unit = {}, block: suspend (ConversationId) -> AppResult<Unit>) {
        val channel = id ?: return
        if (busy) return
        busy = true
        viewModelScope.launch {
            when (val r = block(channel)) {
                is AppResult.Success -> { after(); reload(channel) }
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
            busy = false
        }
    }

    fun rename(title: String) = run { channels.rename(it, title) }
    fun setAbout(about: String) = run { channels.setAbout(it, about.trim().ifBlank { null }) }
    fun setPhoto(source: Uri?) = run { channels.setPhoto(it, source) }
    fun setCover(source: Uri?) = run { channels.setCover(it, source) }
    fun setCountdown(title: String, at: Instant) = run { channels.setCountdown(it, title, at) }
    fun removeCountdown() = run { channels.setCountdown(it, null, null) }
    fun requestDeletion(reason: String) = run { channels.requestDeletion(it, reason.trim().ifBlank { null }) }
    fun keepChannel() = run { channels.cancelDeletion(it) }
    fun setJoinStars(stars: Int) = run { channels.setJoinStars(it, stars) }
    fun announce(text: String, done: () -> Unit) = run(after = done) { channels.announce(it, text) }
}

private fun followers(n: Int) = if (n == 1) "1 follower" else "$n followers"

/** The countdown line; ticks every second while it is shown. */
@Composable
private fun CountdownLine(title: String, at: Instant, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(at) {
        while (true) {
            now = Instant.now()
            delay(1000)
        }
    }
    val text = countdownText(at, now) ?: return
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(colors.accentSoft).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TalkoraIcons.Clock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(" · $text", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = colors.accent, maxLines = 1)
    }
}

@Composable
private fun AnnouncementLine(text: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TalkoraIcons.PinFilled, contentDescription = "Announcement", tint = colors.accent, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text?.ifBlank { null } ?: "Tap to see it", style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Says that a channel waiting to be deleted is deleted, or on hold to its admins. */
@Composable
private fun HeldLine(admin: Boolean, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TalkoraIcons.Trash, contentDescription = null, tint = colors.destructive, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(
            if (admin) "Waiting for Relay to delete this channel" else "This channel was deleted",
            style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary,
        )
    }
}

/** A cover picture, or a soft accent band when there is none. */
@Composable
internal fun CoverBand(cover: MediaRef?, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    if (cover != null) {
        AsyncImage(model = cover, contentDescription = "Cover photo", contentScale = ContentScale.Crop,
            modifier = modifier.background(colors.accentSoft))
    } else {
        Box(modifier.background(colors.accentSoft))
    }
}

/**
 * The page header above a channel's posts: cover, photo, name, followers, the countdown and the announcement.
 * Collapsed it is one line with the countdown and the announcement; a tap opens it again.
 */
@Composable
fun ChannelHeader(
    page: ChannelPage,
    expanded: Boolean,
    onToggle: () -> Unit,
    onOpenPage: () -> Unit,
    onEdit: (() -> Unit)?,
    onOpenAnnouncement: (MessageId) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val countdown = page.countdown?.takeIf { !page.held && countdownText(it.at, Instant.now()) != null }
    val announcement = page.announcement
    Column(Modifier.fillMaxWidth().animateContentSize().padding(horizontal = 12.dp, vertical = 4.dp)) {
        if (page.held) HeldLine(page.info.admin, Modifier.fillMaxWidth().padding(bottom = 4.dp))
        if (!expanded) {
            if (countdown == null && announcement == null) {
                Text(
                    "${page.info.title} · ${followers(page.info.followers)}",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = 4.dp),
                )
            } else Column(Modifier.clickable(onClick = onToggle), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                countdown?.let { CountdownLine(it.title, it.at, Modifier.fillMaxWidth()) }
                announcement?.let { a -> AnnouncementLine(a.text, { onOpenAnnouncement(a.id) }, Modifier.fillMaxWidth()) }
            }
            return@Column
        }
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).border(0.5.dp, colors.surfaceBorder, RoundedCornerShape(20.dp))
                .background(colors.surfaceElevated),
        ) {
            Column {
                CoverBand(page.cover, Modifier.fillMaxWidth().height(96.dp).clickable(onClick = onToggle))
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), verticalAlignment = Alignment.Bottom) {
                    Box(Modifier.offset(y = (-24).dp).clip(CircleShape).border(3.dp, colors.surfaceElevated, CircleShape)) {
                        TalkoraAvatar(name = page.info.title, photo = page.photo, size = 64.dp)
                    }
                    Column(Modifier.weight(1f).padding(start = 10.dp, bottom = 8.dp).clickable(onClick = onOpenPage)) {
                        Text(page.info.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            followers(page.info.followers) + if (page.info.following && !page.info.admin) " · Following" else "",
                            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                        )
                    }
                    if (onEdit != null) TextButton(onClick = onEdit, modifier = Modifier.padding(bottom = 4.dp)) {
                        Icon(TalkoraIcons.Edit, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Edit page", color = colors.accent)
                    }
                }
                if (countdown != null || announcement != null) {
                    Column(
                        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).offset(y = (-12).dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        countdown?.let { CountdownLine(it.title, it.at, Modifier.fillMaxWidth()) }
                        announcement?.let { a -> AnnouncementLine(a.text, { onOpenAnnouncement(a.id) }, Modifier.fillMaxWidth()) }
                    }
                }
            }
        }
    }
}

private val whenFormat: DateTimeFormatter = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

/** Edit page: cover, photo, name, about, countdown and announcement. Admins only. */
@Composable
fun EditChannelPageScreen(vm: ChannelPageViewModel, onBack: () -> Unit) {
    val colors = TalkoraTheme.colors
    val page = vm.page
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setPhoto) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(vm::setCover) }
    val imageOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    var name by remember(page?.info?.title) { mutableStateOf(page?.info?.title.orEmpty()) }
    var about by remember(page?.info?.about) { mutableStateOf(page?.info?.about.orEmpty()) }
    var countdownTitle by remember { mutableStateOf("") }
    var pickingTime by remember { mutableStateOf(false) }
    var announcement by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    var pricing by remember { mutableStateOf(false) }
    var deleteReason by remember { mutableStateOf("") }

    com.talkora.ui.components.GroupedPage {
        LazyColumn(
            Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            item { SubScreenTopBar("Edit page", onBack) }
            vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
            if (page == null) return@LazyColumn
            item {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    CoverBand(page.cover, Modifier.fillMaxWidth().aspectRatio(3f).clip(RoundedCornerShape(18.dp)))
                    Box(Modifier.offset(y = (-32).dp).clip(CircleShape).border(3.dp, colors.groupedBackground, CircleShape)) {
                        TalkoraAvatar(name = page.info.title, photo = page.photo, size = 80.dp)
                    }
                }
            }
            if (page.held) {
                item {
                    SettingsSectionCard(
                        footer = "Followers see the channel as deleted and nobody can post. If Relay approves, the channel and its posts are deleted for good.",
                    ) {
                        SettingsRow(
                            TalkoraIcons.Clock, "Waiting to be deleted", onClick = null, showChevron = false, showDivider = page.owner,
                            subtitle = "Relay is checking the request. You'll get a message when it's decided.",
                        )
                        if (page.owner) SettingsRow(TalkoraIcons.Undo, "Keep channel", onClick = { vm.keepChannel() }, showChevron = false)
                    }
                }
                return@LazyColumn
            }
            item {
                SettingsSectionCard {
                    SettingsRow(TalkoraIcons.Camera, "Change photo", onClick = { if (!vm.busy) pickPhoto.launch(imageOnly) }, showDivider = true)
                    if (page.photo != null) SettingsRow(TalkoraIcons.Trash, "Remove photo", onClick = { vm.setPhoto(null) }, destructive = true, showChevron = false, showDivider = true)
                    SettingsRow(TalkoraIcons.Image, "Change cover", onClick = { if (!vm.busy) pickCover.launch(imageOnly) }, showDivider = page.cover != null)
                    if (page.cover != null) SettingsRow(TalkoraIcons.Trash, "Remove cover", onClick = { vm.setCover(null) }, destructive = true, showChevron = false)
                }
            }
            item {
                Section("Name") {
                    SoftPillTextField(value = name, onValueChange = { name = it.take(ChannelRepository.NAME_MAX) }, placeholder = "Channel name")
                    PrimaryPillButton("Save name", onClick = { vm.rename(name) }, enabled = !vm.busy && name.isNotBlank() && name.trim() != page.info.title)
                }
            }
            item {
                Section("About") {
                    SoftPillTextField(value = about, onValueChange = { about = it.take(ChannelRepository.ABOUT_MAX) },
                        placeholder = "What the channel is about", singleLine = false)
                    PrimaryPillButton("Save about", onClick = { vm.setAbout(about) }, enabled = !vm.busy && about.trim() != page.info.about.orEmpty())
                }
            }
            item {
                Section("Countdown") {
                    val current = page.countdown
                    if (current != null) {
                        CountdownLine(current.title, current.at, Modifier.fillMaxWidth())
                        Text("Ends " + whenFormat.format(current.at.atZone(ZoneId.systemDefault())),
                            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        TextButton(onClick = { vm.removeCountdown() }, enabled = !vm.busy) { Text("Remove countdown", color = colors.destructive) }
                    }
                    SoftPillTextField(value = countdownTitle, onValueChange = { countdownTitle = it.take(ChannelRepository.COUNTDOWN_TITLE_MAX) },
                        placeholder = "What it counts down to, like Book fair")
                    PrimaryPillButton(if (current == null) "Choose date and time" else "Replace with a new countdown",
                        onClick = { pickingTime = true }, enabled = !vm.busy && countdownTitle.isNotBlank())
                    Text("When it runs out, the channel posts that it is starting, so followers get a notification.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            item {
                Section("Announcement") {
                    page.announcement?.let { Text("Now: " + (it.text ?: "a pinned post"), style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    SoftPillTextField(value = announcement, onValueChange = { announcement = it.take(4000) },
                        placeholder = "Write an announcement", singleLine = false)
                    PrimaryPillButton("Post and pin", onClick = { vm.announce(announcement) { announcement = "" } },
                        enabled = !vm.busy && announcement.isNotBlank())
                    Text("It is posted to the channel and pinned at the top. You can also pin any post by holding it.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
            page.joinStars?.takeIf { page.owner }?.let { stars ->
                item {
                    SettingsSectionCard(footer = "New followers pay this once, into your wallet. People already following don't pay.") {
                        SettingsRow(TalkoraIcons.Star, "Stars to join", subtitle = starsText(stars), onClick = { if (!vm.busy) pricing = true })
                    }
                }
            }
            if (page.owner) item {
                SettingsSectionCard(footer = "A Relay admin has to approve it. Until then the channel shows as deleted to its followers.") {
                    SettingsRow(TalkoraIcons.Trash, "Delete channel", onClick = { if (!vm.busy) deleting = true }, destructive = true, showChevron = false)
                }
            }
        }
    }
    if (pricing) {
        JoinPriceDialog(
            current = page?.joinStars ?: 0, group = false,
            onSave = { pricing = false; vm.setJoinStars(it) }, onDismiss = { pricing = false },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete \"${page?.info?.title.orEmpty()}\"?", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Followers will see it as deleted right away, and nobody can post. Once a Relay admin approves, the channel and its posts are deleted for good.",
                        color = colors.textSecondary,
                    )
                    SoftPillTextField(value = deleteReason, onValueChange = { deleteReason = it.take(300) }, placeholder = "Why? (optional)", singleLine = false)
                }
            },
            confirmButton = {
                TextButton(onClick = { deleting = false; vm.requestDeletion(deleteReason); deleteReason = "" }) { Text("Delete", color = colors.destructive) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    if (pickingTime) {
        com.talkora.ui.conversation.ScheduleDialog(
            onDismiss = { pickingTime = false },
            busy = vm.busy,
            dateTitle = "Counts down to", timeTitle = "At", confirm = "Start countdown",
            onSchedule = { at -> pickingTime = false; vm.setCountdown(countdownTitle, at); countdownTitle = "" },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    val colors = TalkoraTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textSecondary, modifier = Modifier.padding(start = 4.dp))
        content()
    }
}
