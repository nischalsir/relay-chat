package com.talkora.ui.conversation

import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import com.talkora.ui.components.statusBarScrim
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.SafetyState
import com.talkora.ui.LocalFeatures
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.formatLabel
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.ChatSoundRow
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.relay.NameBadge
import com.talkora.ui.theme.ChatBackdropView
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant

@Composable
fun ConversationDetailsScreen(
    uiState: ConversationUiState,
    onBack: () -> Unit,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleArchive: () -> Unit,
    onToggleBlock: () -> Unit,
    onReport: (String) -> Unit,
    onOpenMedia: (Message) -> Unit,
    onCloseMedia: () -> Unit,
    onSaveMedia: (MediaRef, String) -> Unit,
    onDownloadMedia: (MediaRef, (android.net.Uri?, String?) -> Unit) -> Unit,
    onDismissFeedback: () -> Unit,
    onSetNickname: (String?) -> Unit,
    onOpenTheme: () -> Unit,
    encryption: SafetyState? = null,
    onOpenEncryption: () -> Unit = {},
    /** Null hides the row (e.g. for Relay). */
    chatLocked: Boolean? = null,
    onToggleLock: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val peer = uiState.peerProfile
    val summary = uiState.summary
    if (!uiState.loaded && peer == null && summary == null) {
        com.talkora.ui.components.ProfileDetailsSkeleton(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .navigationBarsPadding(),
        )
        return
    }
    val name = summary?.title ?: peer?.displayName ?: "Contact"
    var naming by remember { mutableStateOf(false) }
    val photo = peer?.photo ?: summary?.photo
    val coverPhoto = peer?.coverPhoto
    val isMuted = summary?.mutedUntil?.isAfter(Instant.now()) == true
    var showReport by remember { mutableStateOf(false) }
    // Media, links and docs share one page; this is the tab it opens on, or null when closed.
    var sharedTab by remember { mutableStateOf<SharedTab?>(null) }
    val sharedLinks = remember(uiState.sharedLinks) { sharedLinksOf(uiState.sharedLinks) }
    val context = androidx.compose.ui.platform.LocalContext.current
    fun openLink(url: String) {
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))
            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(view) }
    }
    fun openFile(message: Message) {
        val document = (message.content as? MessageContent.File)?.media ?: return
        val ref = document.ref ?: return
        onDownloadMedia(ref) { uri, _ ->
            val target = uri ?: return@onDownloadMedia
            val view = android.content.Intent(android.content.Intent.ACTION_VIEW)
                .setDataAndType(target, document.mimeType.ifBlank { "*/*" })
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (_: android.content.ActivityNotFoundException) {
                onOpenMedia(message) // No app opens it, but it can still be saved.
            }
        }
    }
    val scroll = rememberScrollState()

    com.talkora.ui.components.GroupedPage {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.groupedBackground)
            .navigationBarsPadding()
            .statusBarScrim(scroll, colors.groupedBackground)
            .verticalScroll(scroll)
            .padding(bottom = 32.dp),
    ) {
        // Edge-to-edge Cover Photo + overlapping avatar header (matches new Settings design)
        Box(modifier = Modifier.fillMaxWidth()) {
            // Cover banner, fading into the page at the bottom
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(210.dp),
            ) {
                com.talkora.ui.profile.FadedCover(
                    cover = coverPhoto,
                    height = 210.dp,
                    contentDescription = "$name's cover photo",
                )
                // Top floating navigation bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.talkora.ui.components.SoftCircleIconButton(
                        icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack,
                        containerColor = Color.Black.copy(alpha = 0.3f), iconTint = Color.White,
                    )
                    Spacer(Modifier.weight(1f))
                    com.talkora.ui.components.SoftCircleIconButton(
                        icon = TalkoraIcons.Image, contentDescription = "Theme & wallpaper", onClick = onOpenTheme,
                        containerColor = Color.Black.copy(alpha = 0.3f), iconTint = Color.White,
                    )
                }
            }

            // Overlapping avatar centered over the lower edge of the cover
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 134.dp)
                    .size(102.dp)
                    .clip(CircleShape)
                    .background(colors.groupedBackground)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                TalkoraAvatar(
                    name = name,
                    photo = photo,
                    size = 94.dp,
                    // No dot: the round frame above cut it off, and "Active now" under the name already says it.
                    isOnline = false,
                    ring = com.talkora.ui.relay.verifiedRing(summary?.otherUser ?: peer?.id, 3.dp),
                )
            }
        }

        // Identity block
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Name and badge sit exactly in the middle; the nickname pen hangs off to the right.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Spacer(Modifier.weight(1f))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.widthIn(max = 250.dp),
                ) {
                    com.talkora.ui.profile.StyledName(
                        text = name,
                        style = peer?.nameStyle?.takeIf { summary?.nickname == null },
                        textStyle = MaterialTheme.typography.headlineSmall,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    NameBadge(
                        user = summary?.otherUser ?: peer?.id,
                        size = 20.dp,
                        modifier = Modifier.padding(start = 6.dp),
                        name = name,
                        username = peer?.username,
                        photo = photo,
                        clickable = true,
                    )
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    // Nickname: only you see it.
                    IconButton(onClick = { naming = true }, modifier = Modifier.size(36.dp)) {
                        Icon(TalkoraIcons.Edit, contentDescription = "Set nickname", tint = colors.textSecondary, modifier = Modifier.size(17.dp))
                    }
                }
            }
            if (summary?.nickname != null) {
                Text(
                    text = summary.realName,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (peer == null) {
                com.talkora.ui.components.InlineProfileIdentitySkeleton()
            } else {
                uiState.peerPresence.formatLabel()?.let { presenceText ->
                    Spacer(Modifier.height(6.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    ) {
                        if (uiState.peerPresence is Presence.Online) {
                            Box(Modifier.size(7.dp).clip(CircleShape).background(colors.online))
                        }
                        Text(
                            text = presenceText,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (uiState.peerPresence is Presence.Online) colors.online else colors.textSecondary,
                        )
                    }
                }
                // The song and social links as one row of pills, side by side.
                if (peer.song != null || peer.socialLinks.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    com.talkora.ui.profile.SocialLinksRow(
                        links = peer.socialLinks,
                        leading = peer.song?.let { song ->
                            { com.talkora.ui.profile.ProfileSongCard(song, name = peer.displayName, photo = photo) }
                        },
                    )
                }
                Spacer(Modifier.height(14.dp))
                com.talkora.ui.stories.HighlightsRow(user = peer.id, isMe = false)
            }
        }

        if (uiState.error != null) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.padding(horizontal = 20.dp)) {
                TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            }
        }
        if (uiState.snackbarMessage != null) {
            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.accentSoft,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = uiState.snackbarMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.accent,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismissFeedback) {
                        Text("OK", color = colors.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(Modifier.height(20.dp))

        // The kit's action tiles: white rounded tiles, the mark and the word in blue.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (LocalFeatures.current.calls && !uiState.isBlocked && summary?.let { it.accepted && it.otherAccepted } != false) {
                QuickDetailTile(
                    icon = TalkoraIcons.Phone,
                    label = "Audio",
                    onClick = onAudioCall,
                    modifier = Modifier.weight(1f),
                )
                QuickDetailTile(
                    icon = TalkoraIcons.Video,
                    label = "Video",
                    onClick = onVideoCall,
                    modifier = Modifier.weight(1f),
                )
            }
            QuickDetailTile(
                icon = if (isMuted) TalkoraIcons.Bell else TalkoraIcons.BellOff,
                label = if (isMuted) "Unmute" else "Mute",
                active = isMuted,
                onClick = onToggleMute,
                modifier = Modifier.weight(1f),
            )
            QuickDetailTile(
                icon = if (summary?.pinned == true) TalkoraIcons.PinFilled else TalkoraIcons.PinOutline,
                label = if (summary?.pinned == true) "Pinned" else "Pin",
                active = summary?.pinned == true,
                onClick = onTogglePin,
                modifier = Modifier.weight(1f),
            )
        }

        Column(
            Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // The kit's info card: a small grey label over each value.
            if (peer != null && (peer.username.isNotBlank() || peer.bio.isNotBlank())) {
                com.talkora.ui.components.SettingsSectionCard {
                    if (peer.username.isNotBlank()) {
                        InfoLine("username", "@${peer.username}", accent = true, showDivider = peer.bio.isNotBlank())
                    }
                    if (peer.bio.isNotBlank()) InfoLine("bio", peer.bio)
                }
            }

            // Media, links and docs: one section, one page with a tab for each.
            if (LocalFeatures.current.media) {
                val total = uiState.gallery.size + sharedLinks.size + uiState.sharedFiles.size
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        com.talkora.ui.components.SettingsHeading("Media, links and docs", Modifier.weight(1f))
                        if (total > 0) {
                            Text(
                                text = "See all $total",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.accent,
                                modifier = Modifier
                                    .padding(bottom = 7.dp, end = 8.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        sharedTab = when {
                                            uiState.gallery.isNotEmpty() -> SharedTab.MEDIA
                                            sharedLinks.isNotEmpty() -> SharedTab.LINKS
                                            else -> SharedTab.DOCS
                                        }
                                    }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Surface(
                        shape = com.talkora.ui.components.GroupedCardShape,
                        color = colors.groupedCard,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            if (uiState.gallery.isEmpty()) {
                                Text(
                                    text = "Photos and videos shared in this chat will appear here.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(16.dp),
                                )
                            } else {
                                Column(Modifier.padding(4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    uiState.gallery.take(6).chunked(3).forEach { rowItems ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            rowItems.forEach { msg ->
                                                GalleryTile(
                                                    message = msg,
                                                    onClick = { onOpenMedia(msg) },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            repeat(3 - rowItems.size) {
                                                Spacer(Modifier.weight(1f))
                                            }
                                        }
                                    }
                                }
                            }
                            SharedCountRow("Links", sharedLinks.size) { sharedTab = SharedTab.LINKS }
                            SharedCountRow("Docs", uiState.sharedFiles.size) { sharedTab = SharedTab.DOCS }
                        }
                    }
                }
            }

            com.talkora.ui.components.SettingsSectionCard {
                ChatSoundRow(uiState.conversationId)
                com.talkora.ui.components.SettingsRow(
                    icon = TalkoraIcons.Image,
                    title = "Theme & wallpaper",
                    onClick = onOpenTheme,
                    showDivider = chatLocked != null || encryption != null,
                )
                if (chatLocked != null) {
                    com.talkora.ui.components.SettingsToggleRow(
                        icon = TalkoraIcons.Lock,
                        title = "Lock chat",
                        subtitle = if (chatLocked) "Opens with your fingerprint" else null,
                        checked = chatLocked,
                        onCheckedChange = { onToggleLock() },
                        showDivider = encryption != null,
                    )
                }
                if (encryption != null) {
                    com.talkora.ui.components.SettingsRow(
                        icon = TalkoraIcons.Shield,
                        title = "Encryption",
                        value = when {
                            encryption.verified -> "Verified"
                            encryption.changed -> "Code changed"
                            else -> "On"
                        },
                        onClick = onOpenEncryption,
                    )
                }
            }

            com.talkora.ui.components.SettingsSectionCard {
                com.talkora.ui.components.SettingsRow(
                    icon = TalkoraIcons.Archive,
                    title = if (summary?.archived == true) "Unarchive chat" else "Archive chat",
                    onClick = onToggleArchive,
                    showChevron = false,
                    showDivider = true,
                )
                com.talkora.ui.components.SettingsRow(
                    icon = TalkoraIcons.Block,
                    title = if (uiState.isBlocked) "Unblock $name" else "Block $name",
                    destructive = !uiState.isBlocked,
                    onClick = onToggleBlock,
                    showChevron = false,
                    showDivider = true,
                )
                com.talkora.ui.components.SettingsRow(
                    icon = TalkoraIcons.Flag,
                    title = "Report $name",
                    destructive = true,
                    onClick = { showReport = true },
                    showChevron = false,
                )
            }
        }
    }
    }

    sharedTab?.let { tab ->
        SharedContentPage(
            initial = tab,
            mediaCount = uiState.gallery.size,
            linkCount = sharedLinks.size,
            docCount = uiState.sharedFiles.size,
            onBack = { sharedTab = null },
            media = {
                if (uiState.gallery.isEmpty()) {
                    SharedEmpty("Photos and videos shared in this chat will appear here.")
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(uiState.gallery.size, key = { uiState.gallery[it].id.value }) { index ->
                            val msg = uiState.gallery[index]
                            GalleryTile(message = msg, onClick = { onOpenMedia(msg) })
                        }
                    }
                }
            },
            links = {
                if (sharedLinks.isEmpty()) {
                    SharedEmpty("Links shared in this chat will appear here.")
                } else {
                    SharedListCard {
                        items(sharedLinks.size, key = { "${sharedLinks[it].message.id.value}|${sharedLinks[it].url}" }) { i ->
                            val link = sharedLinks[i]
                            SharedLinkRow(link, onClick = { openLink(link.url) }, showDivider = i < sharedLinks.size - 1)
                        }
                    }
                }
            },
            docs = {
                val files = uiState.sharedFiles
                if (files.isEmpty()) {
                    SharedEmpty("Documents shared in this chat will appear here.")
                } else {
                    SharedListCard {
                        items(files.size, key = { files[it].id.value }) { i ->
                            SharedFileRow(files[i], onClick = { openFile(files[i]) }, showDivider = i < files.size - 1)
                        }
                    }
                }
            },
        )
    }

    if (uiState.viewingMessage != null) {
        FullScreenMediaViewerDialog(
            message = uiState.viewingMessage,
            onDismiss = onCloseMedia,
            onSaveToDevice = onSaveMedia,
            onDownload = onDownloadMedia,
            feedback = uiState.snackbarMessage ?: uiState.error,
            onDismissFeedback = onDismissFeedback,
        )
    }

    if (naming) {
        var text by remember { mutableStateOf(summary?.nickname.orEmpty()) }
        AlertDialog(
            onDismissRequest = { naming = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Nickname", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        "Only you see it, in chats, calls and notifications. They are not told.",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    SoftPillTextField(value = text, onValueChange = { text = it.take(50) }, placeholder = summary?.realName ?: "Name")
                    if (summary?.nickname != null) {
                        Spacer(Modifier.height(6.dp))
                        TextButton(onClick = { naming = false; onSetNickname(null) }) {
                            Text("Use their real name", color = colors.destructive, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { naming = false; onSetNickname(text) }) {
                    Text("Save", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { naming = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    if (showReport) {
        ReportDialog(
            title = "Report $name",
            onDismiss = { showReport = false },
            onSubmit = onReport,
        )
    }
}

/** A row of the kit's info card: a small grey label, the value under it, a hairline below. */
@Composable
private fun InfoLine(label: String, value: String, accent: Boolean = false, showDivider: Boolean = false) {
    val colors = TalkoraTheme.colors
    val line = colors.surfaceBorder
    Column(
        Modifier
            .fillMaxWidth()
            .then(if (showDivider) Modifier.drawBehind {
                drawLine(line, androidx.compose.ui.geometry.Offset(16.dp.toPx(), size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), 0.5.dp.toPx())
            } else Modifier)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = if (accent) colors.accent else colors.textPrimary)
    }
}

@Composable
private fun QuickDetailTile(
    icon: ImageVector,
    label: String,
    active: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (active) colors.accentSoft else colors.groupedCard,
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = colors.accent,
                modifier = Modifier.size(22.dp),
            )
            Text(
                text = label.lowercase(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = colors.accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun FlatDetailRow(
    icon: ImageVector,
    title: String,
    subtitle: String?,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val tint = if (destructive) colors.destructive else colors.textSecondary
    val titleColor = if (destructive) colors.destructive else colors.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = titleColor,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun GalleryTile(
    message: Message,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val (attachment, isVideo) = when (val c = message.content) {
        is MessageContent.Image -> c.media to false
        is MessageContent.Video -> c.media to true
        else -> return
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceSubtle)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = if (isVideo) TalkoraIcons.PlayBox else TalkoraIcons.Image,
            contentDescription = attachment.fileName,
            tint = colors.textSecondary,
            modifier = Modifier.size(26.dp),
        )
        val model: Any? = attachment.localPreview ?: attachment.thumbnail ?: attachment.ref
        if (model != null) {
            AsyncImage(
                model = model,
                contentDescription = attachment.fileName,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (isVideo) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(22.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.55f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(TalkoraIcons.Play, null, tint = Color.White, modifier = Modifier.size(12.dp))
            }
        }
    }
}


/** One web address found in a chat message. */
private data class SharedLink(val url: String, val host: String, val title: String?, val message: Message)

private val SharedLinkPattern = Regex("""(?i)\b(?:https?://|www\.)[^\s<>"']+""")

/** Every distinct web address in [messages] (newest first), with the link preview's title when there is one. */
private fun sharedLinksOf(messages: List<Message>): List<SharedLink> = messages.flatMap { m ->
    val text = (m.content as? MessageContent.Text)?.text ?: return@flatMap emptyList()
    SharedLinkPattern.findAll(text)
        .map { it.value.trimEnd('.', ',', '!', '?', ')', ']', '}', ':', ';') }
        .filter { it.length > 7 }
        .distinct()
        .map { raw ->
            val url = if (raw.startsWith("www.", ignoreCase = true)) "https://$raw" else raw
            val host = runCatching { android.net.Uri.parse(url).host }.getOrNull().orEmpty().removePrefix("www.")
            val title = m.preview?.takeIf { it.url == url || it.url == raw }?.title?.takeIf { it.isNotBlank() }
            SharedLink(url, host.ifBlank { raw }, title, m)
        }
        .toList()
}.distinctBy { it.url }

private fun shortDate(at: Instant): String =
    java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")
        .format(at.atZone(java.time.ZoneId.systemDefault()))

private fun readableSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${(bytes / 1024.0).let { "%.0f".format(it) }} KB"
    bytes < 1024L * 1024 * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))} MB"
    else -> "${"%.1f".format(bytes / (1024.0 * 1024 * 1024))} GB"
}

private enum class SharedTab(val label: String) { MEDIA("Media"), LINKS("Links"), DOCS("Docs") }

/** A line under the media preview that opens the page on Links or Docs. */
@Composable
private fun SharedCountRow(title: String, count: Int, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Column {
        Box(Modifier.fillMaxWidth().padding(start = 14.dp).height(0.5.dp).background(colors.divider))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(if (count == 0) "None" else count.toString(), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            Spacer(Modifier.width(6.dp))
            Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SharedEmpty(text: String) {
    val colors = TalkoraTheme.colors
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    }
}

@Composable
private fun SharedListCard(content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = com.talkora.ui.components.GroupedCardShape,
        color = colors.groupedCard,
        modifier = Modifier.fillMaxWidth(),
    ) {
        androidx.compose.foundation.lazy.LazyColumn(content = content)
    }
}

/** Media, links and docs on one page: tap a tab or swipe between them. */
@Composable
private fun SharedContentPage(
    initial: SharedTab,
    mediaCount: Int,
    linkCount: Int,
    docCount: Int,
    onBack: () -> Unit,
    media: @Composable () -> Unit,
    links: @Composable () -> Unit,
    docs: @Composable () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val tabs = SharedTab.entries
    val pager = androidx.compose.foundation.pager.rememberPagerState(initialPage = initial.ordinal) { tabs.size }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Dialog(
        onDismissRequest = onBack,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
        ) {
            SubScreenTopBar(title = "Media, links and docs", onBack = onBack)
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceSubtle)
                    .padding(3.dp),
            ) {
                tabs.forEach { tab ->
                    val selected = pager.currentPage == tab.ordinal
                    val count = when (tab) {
                        SharedTab.MEDIA -> mediaCount
                        SharedTab.LINKS -> linkCount
                        SharedTab.DOCS -> docCount
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(11.dp))
                            .background(if (selected) colors.groupedCard else Color.Transparent)
                            .clickable { scope.launch { pager.animateScrollToPage(tab.ordinal) } }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (count > 0) "${tab.label} $count" else tab.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            androidx.compose.foundation.pager.HorizontalPager(
                state = pager,
                modifier = Modifier.fillMaxWidth().weight(1f),
                verticalAlignment = Alignment.Top,
            ) { page ->
                Box(Modifier.fillMaxSize()) {
                    when (tabs[page]) {
                        SharedTab.MEDIA -> media()
                        SharedTab.LINKS -> links()
                        SharedTab.DOCS -> docs()
                    }
                }
            }
        }
    }
}

@Composable
private fun SharedLinkRow(link: SharedLink, onClick: () -> Unit, showDivider: Boolean) {
    val colors = TalkoraTheme.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = link.host.firstOrNull()?.uppercaseChar()?.toString() ?: "#",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.accent,
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = link.title ?: link.host,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = link.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(link.message.senderName, shortDate(link.message.sentAt)).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
        if (showDivider) HorizontalDivider(Modifier.padding(start = 66.dp), color = colors.divider)
    }
}

@Composable
private fun SharedFileRow(message: Message, onClick: () -> Unit, showDivider: Boolean) {
    val colors = TalkoraTheme.colors
    val media = (message.content as? MessageContent.File)?.media ?: return
    val name = media.fileName.ifBlank { "Document" }
    val ext = name.substringAfterLast('.', "").take(4).uppercase()
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = media.ref != null, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                if (ext.isNotEmpty()) {
                    Text(ext, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = colors.accent)
                } else {
                    Icon(TalkoraIcons.Document, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = listOfNotNull(
                        readableSize(media.sizeBytes).takeIf { it.isNotEmpty() },
                        message.senderName,
                        shortDate(message.sentAt),
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                )
            }
        }
        if (showDivider) HorizontalDivider(Modifier.padding(start = 66.dp), color = colors.divider)
    }
}
