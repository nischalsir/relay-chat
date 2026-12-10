package com.talkora.ui.conversation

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
    var showAllMedia by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .navigationBarsPadding()
            .statusBarScrim(scroll, colors.background)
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
                    Surface(
                        onClick = onBack,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.36f),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Back, contentDescription = "Back", tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        onClick = onOpenTheme,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.36f),
                        modifier = Modifier.size(40.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Image, contentDescription = "Theme & wallpaper", tint = Color.White, modifier = Modifier.size(19.dp))
                        }
                    }
                }
            }

            // Overlapping avatar centered over the lower edge of the cover
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 134.dp)
                    .size(102.dp)
                    .clip(CircleShape)
                    .background(colors.background)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                TalkoraAvatar(
                    name = name,
                    photo = photo,
                    size = 94.dp,
                    isOnline = uiState.peerPresence is Presence.Online,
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
                if (peer.username.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "@${peer.username}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                }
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
                if (peer.bio.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = peer.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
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

        // WhatsApp-style sleek rounded quick-action cards row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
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

        Spacer(Modifier.height(22.dp))
        HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))

        // Shared media gallery
        if (LocalFeatures.current.media) {
            Column(modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Media & docs",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f),
                    )
                    if (uiState.gallery.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { showAllMedia = true }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "${uiState.gallery.size}",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.textSecondary,
                            )
                            Spacer(Modifier.width(2.dp))
                            Icon(TalkoraIcons.ChevronRight, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                if (uiState.gallery.isEmpty()) {
                    Text(
                        text = "Photos and videos shared in this chat will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        uiState.gallery.take(6).chunked(3).forEach { rowItems ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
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
            }
            HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))
        }

        // Clean WhatsApp-style flat rows matching the redesigned Settings screen
        Box(modifier = Modifier.padding(horizontal = 4.dp)) {
            ChatSoundRow(uiState.conversationId)
        }
        FlatDetailRow(
            icon = TalkoraIcons.Image,
            title = "Chat theme & wallpaper",
            subtitle = "Customize colours and background for this chat",
            onClick = onOpenTheme,
        )
        if (chatLocked != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleLock)
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("Lock chat", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                    Text(
                        if (chatLocked) "Hidden in Locked chats, opens with your fingerprint" else "Hide this chat behind your fingerprint",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                androidx.compose.material3.Switch(
                    checked = chatLocked,
                    onCheckedChange = { onToggleLock() },
                    colors = androidx.compose.material3.SwitchDefaults.colors(
                        checkedThumbColor = colors.onAccent,
                        checkedTrackColor = colors.accent,
                    ),
                )
            }
        }
        if (encryption != null) {
            FlatDetailRow(
                icon = TalkoraIcons.Lock,
                title = "Encryption",
                subtitle = when {
                    encryption.verified -> "Verified · Messages and calls are end-to-end encrypted."
                    encryption.changed -> "Security code changed · Tap to verify."
                    else -> "Messages and calls are end-to-end encrypted. Tap to verify."
                },
                onClick = onOpenEncryption,
            )
        }

        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))
        Spacer(Modifier.height(6.dp))

        FlatDetailRow(
            icon = TalkoraIcons.Archive,
            title = if (summary?.archived == true) "Unarchive chat" else "Archive chat",
            subtitle = null,
            onClick = onToggleArchive,
        )
        FlatDetailRow(
            icon = TalkoraIcons.Block,
            title = if (uiState.isBlocked) "Unblock $name" else "Block $name",
            subtitle = null,
            destructive = !uiState.isBlocked,
            onClick = onToggleBlock,
        )
        FlatDetailRow(
            icon = TalkoraIcons.Flag,
            title = "Report $name",
            subtitle = null,
            destructive = true,
            onClick = { showReport = true },
        )
    }

    if (showAllMedia) {
        Dialog(
            onDismissRequest = { showAllMedia = false },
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
                SubScreenTopBar(title = "Shared media (${uiState.gallery.size})", onBack = { showAllMedia = false })
                Spacer(Modifier.height(14.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(uiState.gallery.size, key = { uiState.gallery[it].id.value }) { index ->
                        val msg = uiState.gallery[index]
                        GalleryTile(
                            message = msg,
                            onClick = { onOpenMedia(msg) },
                        )
                    }
                }
            }
        }
    }

    if (uiState.viewingMessage != null) {
        FullScreenMediaViewerDialog(
            message = uiState.viewingMessage,
            onDismiss = onCloseMedia,
            onSaveToDevice = onSaveMedia,
            onDownload = onDownloadMedia,
            feedback = uiState.snackbarMessage ?: uiState.error,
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
        color = if (active) colors.accentSoft else colors.surfaceElevated,
        border = BorderStroke(0.75.dp, if (active) colors.accent.copy(alpha = 0.45f) else colors.divider),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active) colors.accent else colors.textPrimary,
                modifier = Modifier.size(21.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = if (active) colors.accent else colors.textPrimary,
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
