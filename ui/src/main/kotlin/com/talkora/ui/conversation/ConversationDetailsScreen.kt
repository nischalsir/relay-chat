package com.talkora.ui.conversation

import com.talkora.ui.LocalFeatures
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.Presence
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.formatLabel
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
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
    onSaveMedia: (com.talkora.core.contracts.MediaRef, String) -> Unit,
    onDownloadMedia: (com.talkora.core.contracts.MediaRef, (android.net.Uri?, String?) -> Unit) -> Unit,
    onDismissFeedback: () -> Unit,
    onSetNickname: (String?) -> Unit,
    onOpenTheme: () -> Unit,
    encryption: com.talkora.core.contracts.SafetyState? = null,
    onOpenEncryption: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val peer = uiState.peerProfile
    val summary = uiState.summary
    val name = summary?.title ?: peer?.displayName ?: "Contact"
    var naming by remember { mutableStateOf(false) }
    val photo = peer?.photo ?: summary?.photo
    val isMuted = summary?.mutedUntil?.isAfter(Instant.now()) == true
    var showReport by remember { mutableStateOf(false) }
    var showAllMedia by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Details", onBack = onBack)
        Spacer(Modifier.height(18.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(12.dp))
        }
        if (uiState.snackbarMessage != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.accentSoft,
                modifier = Modifier.fillMaxWidth(),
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
            Spacer(Modifier.height(12.dp))
        }

        val accentTint = remember(peer?.accentColor) {
            peer?.accentColor?.let { hex ->
                runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
            }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = accentTint?.copy(alpha = 0.14f) ?: Color.Transparent,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = if (accentTint != null) 18.dp else 0.dp, horizontal = if (accentTint != null) 14.dp else 0.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TalkoraAvatar(
                    name = name,
                    photo = photo,
                    size = 86.dp,
                    isOnline = uiState.peerPresence is Presence.Online,
                )
                Spacer(Modifier.height(12.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                    com.talkora.ui.relay.NameBadge(
                        user = summary?.otherUser ?: peer?.id,
                        size = 22.dp,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
                if (summary?.nickname != null) {
                    Text(
                        text = summary.realName,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                if (peer != null && peer.username.isNotBlank()) {
                    Text(
                        text = "@${peer.username}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.accent,
                        fontWeight = FontWeight.Medium,
                    )
                }
                uiState.peerPresence.formatLabel()?.let { presenceText ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = presenceText,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.peerPresence is Presence.Online) colors.online else colors.textSecondary,
                    )
                }
                if (peer != null && peer.bio.isNotBlank()) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = peer.bio,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        // Quick action pills row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (LocalFeatures.current.calls && !uiState.isBlocked && summary?.let { it.accepted && it.otherAccepted } != false) {
                QuickDetailAction(
                    icon = TalkoraIcons.Phone,
                    label = "Audio",
                    onClick = onAudioCall,
                )
                QuickDetailAction(
                    icon = TalkoraIcons.Video,
                    label = "Video",
                    onClick = onVideoCall,
                )
            }
            QuickDetailAction(
                icon = if (isMuted) TalkoraIcons.Bell else TalkoraIcons.BellOff,
                label = if (isMuted) "Unmute" else "Mute",
                onClick = onToggleMute,
            )
            QuickDetailAction(
                icon = if (summary?.pinned == true) TalkoraIcons.PinFilled else TalkoraIcons.PinOutline,
                label = if (summary?.pinned == true) "Pinned" else "Pin",
                onClick = onTogglePin,
            )
        }

        Spacer(Modifier.height(24.dp))

        // Shared media gallery (preview up to 6 items inline; full grid opens on "See all")
        if (LocalFeatures.current.media) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Shared media (${uiState.gallery.size})",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (uiState.gallery.size > 6) {
                    TextButton(onClick = { showAllMedia = true }) {
                        Text("See all", color = colors.accent, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            if (uiState.gallery.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = colors.surfaceSubtle,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Photos and videos shared in this chat will appear here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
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

            Spacer(Modifier.height(22.dp))
        }

        SettingsSectionCard(title = "Just for you") {
            SettingsRow(
                icon = TalkoraIcons.Edit,
                title = "Nickname",
                subtitle = summary?.nickname ?: "Call them what you like. They won't know.",
                onClick = { naming = true },
                showDivider = true,
            )
            com.talkora.ui.profile.ChatSoundRow(uiState.conversationId)
            SettingsRow(
                icon = TalkoraIcons.Image,
                title = "Theme & background",
                subtitle = "Only for this chat",
                onClick = onOpenTheme,
            )
        }
        Spacer(Modifier.height(18.dp))

        SettingsSectionCard(title = "Chat & safety") {
            if (encryption != null) {
                SettingsRow(
                    icon = TalkoraIcons.Lock,
                    title = "Encryption",
                    subtitle = when {
                        encryption.verified -> "Verified. Messages and calls are end-to-end encrypted."
                        encryption.changed -> "Security code changed. Tap to verify."
                        else -> "Messages and calls are end-to-end encrypted. Tap to verify."
                    },
                    onClick = onOpenEncryption,
                    showDivider = true,
                )
            }
            SettingsRow(
                icon = TalkoraIcons.Archive,
                title = if (summary?.archived == true) "Unarchive conversation" else "Archive conversation",
                showChevron = false,
                onClick = onToggleArchive,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Block,
                title = if (uiState.isBlocked) "Unblock $name" else "Block $name",
                destructive = !uiState.isBlocked,
                showChevron = false,
                onClick = onToggleBlock,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Flag,
                title = "Report $name",
                destructive = true,
                showChevron = false,
                onClick = { showReport = true },
            )
        }
    }

    if (showAllMedia) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showAllMedia = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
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
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(3),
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
private fun QuickDetailAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        SoftCircleIconButton(
            icon = icon,
            contentDescription = label,
            onClick = onClick,
            size = 48.dp,
            iconSize = 20.dp,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textSecondary,
        )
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
