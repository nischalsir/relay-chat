package com.talkora.ui.conversation

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatFileSize
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popIn
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.pressScale

private val quickReactions = listOf("❤️", "👍", "😂", "😮", "😢", "🔥")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MessageContextSheet(
    message: Message,
    onDismiss: () -> Unit,
    onReact: (String) -> Unit,
    onReply: () -> Unit,
    onKeepSticker: (() -> Unit)?,
    onCopy: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onForward: (() -> Unit)?,
    onSelect: () -> Unit,
    onDeleteForMe: () -> Unit,
    onDeleteForEveryone: (() -> Unit)?,
    onReport: (() -> Unit)?,
    starred: Boolean = false,
    onStar: (() -> Unit)? = null,
    pinned: Boolean = false,
    onPin: (() -> Unit)? = null,
    onInfo: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
    ) {
        Column(modifier = Modifier.padding(bottom = 24.dp)) {
            if (message.content !is MessageContent.Deleted) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    quickReactions.forEach { emoji ->
                        Surface(
                            onClick = {
                                onReact(emoji)
                                onDismiss()
                            },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            // One after another, like beads.
                            modifier = Modifier.size(44.dp).popIn(quickReactions.indexOf(emoji)),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(text = emoji, fontSize = 20.sp)
                            }
                        }
                    }
                }
                SettingsRow(
                    icon = TalkoraIcons.Reply,
                    title = "Reply",
                    showChevron = false,
                    onClick = { onReply(); onDismiss() },
                )
                if (onKeepSticker != null) {
                    SettingsRow(
                        icon = TalkoraIcons.Sticker,
                        title = "Add to my stickers",
                        showChevron = false,
                        onClick = { onKeepSticker(); onDismiss() },
                    )
                }
                if (onCopy != null) {
                    SettingsRow(
                        icon = TalkoraIcons.Copy,
                        title = "Copy text",
                        showChevron = false,
                        onClick = { onCopy(); onDismiss() },
                    )
                }
                if (onEdit != null) {
                    SettingsRow(
                        icon = TalkoraIcons.Edit,
                        title = "Edit message",
                        showChevron = false,
                        onClick = { onEdit(); onDismiss() },
                    )
                }
                if (onForward != null) SettingsRow(
                    icon = TalkoraIcons.Forward,
                    title = "Forward",
                    showChevron = false,
                    onClick = { onForward(); onDismiss() },
                )
                if (onStar != null) SettingsRow(
                    icon = TalkoraIcons.Star,
                    title = if (starred) "Unstar" else "Star",
                    showChevron = false,
                    onClick = { onStar(); onDismiss() },
                )
                if (onPin != null) SettingsRow(
                    icon = if (pinned) TalkoraIcons.PinFilled else TalkoraIcons.PinOutline,
                    title = if (pinned) "Unpin" else "Pin to top",
                    subtitle = if (pinned) null else "Both of you see it at the top",
                    showChevron = false,
                    onClick = { onPin(); onDismiss() },
                )
                if (onInfo != null) SettingsRow(
                    icon = TalkoraIcons.Info,
                    title = "Info",
                    subtitle = "When it was delivered and read",
                    showChevron = false,
                    onClick = { onInfo(); onDismiss() },
                )
                SettingsRow(
                    icon = TalkoraIcons.Check,
                    title = "Select messages",
                    showChevron = false,
                    onClick = { onSelect(); onDismiss() },
                )
            }
            SettingsRow(
                icon = TalkoraIcons.Trash,
                title = "Delete for me",
                destructive = true,
                showChevron = false,
                onClick = { onDeleteForMe(); onDismiss() },
            )
            if (onDeleteForEveryone != null) {
                SettingsRow(
                    icon = TalkoraIcons.Trash,
                    title = "Unsend",
                    subtitle = "Removes it for both of you",
                    destructive = true,
                    showChevron = false,
                    onClick = { onDeleteForEveryone(); onDismiss() },
                )
            }
            if (onReport != null) {
                SettingsRow(
                    icon = TalkoraIcons.Flag,
                    title = "Report message",
                    destructive = true,
                    showChevron = false,
                    onClick = { onReport(); onDismiss() },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardMessageSheet(
    conversations: List<ConversationSummary>,
    onDismiss: () -> Unit,
    onForward: (List<ConversationId>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var selected by remember { mutableStateOf(emptySet<ConversationId>()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "Forward to",
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(12.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp),
            ) {
                items(conversations, key = { it.id.value }) { chat ->
                    val checked = chat.id in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (checked) selected - chat.id else selected + chat.id
                            }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TalkoraAvatar(name = chat.title, photo = chat.photo, size = 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = chat.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                selected = if (it) selected + chat.id else selected - chat.id
                            },
                            colors = CheckboxDefaults.colors(checkedColor = colors.accent),
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            PrimaryPillButton(
                text = if (selected.isEmpty()) "Select chats" else "Forward (${selected.size})",
                enabled = selected.isNotEmpty(),
                onClick = { onForward(selected.toList()) },
            )
        }
    }
}

@Composable
fun ReportDialog(
    title: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var reason by remember { mutableStateOf("") }
    val presets = listOf("Spam or scam", "Harassment", "Inappropriate content")

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text(title, color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { preset ->
                    Surface(
                        onClick = { reason = preset },
                        shape = RoundedCornerShape(12.dp),
                        color = if (reason == preset) colors.accentSoft else colors.surfaceSubtle,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = preset,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (reason == preset) colors.accent else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        )
                    }
                }
                SoftPillTextField(
                    value = reason,
                    onValueChange = { reason = it.take(200) },
                    placeholder = "Additional details...",
                    singleLine = false,
                    maxLines = 3,
                    cornerRadius = 16.dp,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = reason.isNotBlank(),
                onClick = { onSubmit(reason); onDismiss() },
            ) {
                Text("Report", color = colors.destructive, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        },
    )
}

/**
 * Full-screen pre-send media preview allowing caption entry before dispatching via MessageRepository.sendMedia.
 */
@Composable
fun MediaPreSendPreviewDialog(
    drafts: List<PendingMediaDraft>,
    to: String,
    onRemove: (PendingMediaDraft) -> Unit,
    onDismiss: () -> Unit,
    onSend: (caption: String, hd: Boolean, once: Boolean) -> Unit,
    onEdited: (PendingMediaDraft, android.net.Uri) -> Unit = { _, _ -> },
) {
    var caption by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PendingMediaDraft?>(null) }
    var hd by rememberSaveable { mutableStateOf(false) }
    var once by rememberSaveable { mutableStateOf(false) }
    val pager = rememberPagerState { drafts.size }
    val scope = rememberCoroutineScope()
    val draft = drafts[pager.currentPage.coerceIn(drafts.indices)]

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B0D10))
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Close,
                    contentDescription = "Cancel",
                    containerColor = Color.White.copy(alpha = 0.14f),
                    iconTint = Color.White,
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = if (drafts.size > 1) "${pager.currentPage + 1} of ${drafts.size}" else if (draft.kind == MessageKind.FILE) "Document" else "",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    modifier = Modifier.weight(1f),
                )
                if (draft.kind == MessageKind.IMAGE) {
                    SoftCircleIconButton(
                        icon = TalkoraIcons.Edit,
                        contentDescription = "Edit photo",
                        containerColor = Color.White.copy(alpha = 0.14f),
                        iconTint = Color.White,
                        onClick = { editing = draft },
                    )
                    Spacer(Modifier.width(10.dp))
                }
                if (draft.kind != MessageKind.FILE) QualityToggle(hd) { hd = !hd }
            }

            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { drafts.getOrNull(it)?.uri ?: it }) { page ->
            val draft = drafts.getOrNull(page) ?: return@HorizontalPager
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (draft.kind == MessageKind.IMAGE) {
                    AsyncImage(
                        model = draft.uri,
                        contentDescription = draft.label,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(18.dp)),
                    )
                } else if (draft.kind == MessageKind.VIDEO) {
                    VideoPlayer(draft.uri, play = false)
                } else {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = Color.White.copy(alpha = 0.1f),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(32.dp),
                        ) {
                            Icon(
                                imageVector = if (draft.kind == MessageKind.VIDEO) {
                                    TalkoraIcons.PlayBox
                                } else {
                                    TalkoraIcons.Folder
                                },
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(48.dp),
                            )
                            Text(
                                text = draft.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = Color.White,
                                maxLines = 4,
                                overflow = TextOverflow.MiddleEllipsis,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
            }

            if (drafts.size > 1) {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    itemsIndexed(drafts, key = { _, d -> d.uri }) { index, item ->
                        val here = index == pager.currentPage
                        Box(
                            Modifier
                                .animateItem()
                                .size(58.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(if (here) 2.dp else 0.dp, if (here) Color.White else Color.Transparent, RoundedCornerShape(12.dp))
                                .clickable { if (here) onRemove(item) else scope.launch { pager.animateScrollToPage(index) } },
                            contentAlignment = Alignment.Center,
                        ) {
                            AsyncImage(item.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize().background(Color.White.copy(alpha = 0.1f)))
                            if (item.kind == MessageKind.VIDEO) Icon(TalkoraIcons.Play, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            if (here) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f)), contentAlignment = Alignment.Center) {
                                Icon(TalkoraIcons.Trash, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (draft.kind == MessageKind.IMAGE || draft.kind == MessageKind.VIDEO) {
                    SoftPillTextField(
                        value = caption,
                        onValueChange = { caption = it.take(1000) },
                        placeholder = if (once) "Opens once, then it's gone" else "Add a caption...",
                        modifier = Modifier.weight(1f),
                    )
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = { once = !once },
                        interactionSource = interaction,
                        shape = CircleShape,
                        color = if (once) Color.White else Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.pressScale(interaction, 0.88f).popOn(once, from = 0.82f, onFirst = false).size(50.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                TalkoraIcons.Once, contentDescription = if (once) "View once is on" else "View once",
                                tint = if (once) Color(0xFF14171C) else Color.White, modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        to, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.14f)).padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
                Surface(
                    onClick = { onSend(caption, hd, once) },
                    shape = CircleShape,
                    color = TalkoraTheme.colors.accent,
                    modifier = Modifier.popOn(drafts.size, from = 0.8f, onFirst = false).size(56.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = TalkoraIcons.Send,
                            contentDescription = "Send",
                            tint = TalkoraTheme.colors.onAccent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
    editing?.let { d ->
        com.talkora.ui.capture.PhotoEditor(
            source = d.uri,
            onDone = { uri -> editing = null; onEdited(d, uri) },
            onCancel = { editing = null },
        )
    }
}

/** Standard is quick and light; HD keeps more detail. */
@Composable
private fun QualityToggle(hd: Boolean, onToggle: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val fill by animateColorAsState(if (hd) Color.White else Color.White.copy(alpha = 0.14f), tween(180), label = "quality")
    Surface(
        onClick = onToggle,
        interactionSource = interaction,
        shape = CircleShape,
        color = fill,
        modifier = Modifier.pressScale(interaction, 0.9f).popOn(hd, from = 0.86f, onFirst = false),
    ) {
        Text(
            text = if (hd) "HD quality" else "Standard",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = if (hd) Color(0xFF14171C) else Color.White,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}

/**
 * Full-screen media viewer for received/sent images, videos, and files with pinch-to-zoom and Save to Device.
 */
@Composable
fun FullScreenMediaViewerDialog(
    message: Message,
    onDismiss: () -> Unit,
    onSaveToDevice: (MediaRef, String) -> Unit,
    onDownload: (MediaRef, (Uri?, String?) -> Unit) -> Unit,
) {
    val (attachment, caption, isVideo) = when (val c = message.content) {
        is MessageContent.Image -> Triple(c.media, c.caption, false)
        is MessageContent.Video -> Triple(c.media, c.caption, true)
        is MessageContent.File -> Triple(c.media, "", false)
        else -> return
    }
    var scale by remember(message.id) { mutableFloatStateOf(1f) }
    var offset by remember(message.id) { mutableStateOf(Offset.Zero) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val isFile = message.content is MessageContent.File
    val isImage = message.content is MessageContent.Image
    val expired = !canPassOn(attachment.transfer) && attachment.localPreview == null
    val context = LocalContext.current
    var video by remember(message.id) { mutableStateOf(attachment.localPreview.takeIf { isVideo }) }
    var opening by remember(message.id) { mutableStateOf(false) }
    var downloadError by remember(message.id) { mutableStateOf<String?>(null) }
    var videoAttempt by remember(message.id) { mutableIntStateOf(0) }
    var imageLoaded by remember(message.id) { mutableStateOf(false) }
    var noApp by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(message.id, attachment.ref, videoAttempt) {
        if (isVideo && video == null && !expired) {
            val ref = attachment.ref
            if (ref == null) {
                downloadError = "Video is not available."
            } else {
                downloadError = null
                onDownload(ref) { uri, err ->
                    if (uri != null) video = uri
                    else downloadError = err ?: "Could not load video."
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF090B0E))
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Close,
                    contentDescription = "Close viewer",
                    containerColor = Color.White.copy(alpha = 0.14f),
                    iconTint = Color.White,
                    onClick = onDismiss,
                )
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = attachment.fileName.ifBlank { "Media" },
                        style = MaterialTheme.typography.titleSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = formatFileSize(attachment.sizeBytes),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.7f),
                    )
                }
                // An expired file is not on this phone and cannot be fetched: nothing to save.
                attachment.ref?.takeIf { canPassOn(attachment.transfer) }?.let { ref ->
                    SoftCircleIconButton(
                        icon = TalkoraIcons.Download,
                        contentDescription = "Save to device",
                        containerColor = Color.White.copy(alpha = 0.14f),
                        iconTint = Color.White,
                        onClick = { onSaveToDevice(ref, attachment.fileName.ifBlank { "media" }) },
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(message.id, isImage) {
                        if (!isImage) return@pointerInput
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1.05f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                            },
                        )
                    }
                    .pointerInput(message.id, isImage) {
                        if (!isImage) return@pointerInput
                        detectTransformGestures { _, pan, zoom, _ ->
                            val nextScale = (scale * zoom).coerceIn(1f, 3.5f)
                            scale = nextScale
                            if (nextScale <= 1.01f) {
                                offset = Offset.Zero
                            } else {
                                val maxX = (boxSize.width * (nextScale - 1f)) / 2f
                                val maxY = (boxSize.height * (nextScale - 1f)) / 2f
                                offset = Offset(
                                    x = (offset.x + pan.x).coerceIn(-maxX, maxX),
                                    y = (offset.y + pan.y).coerceIn(-maxY, maxY),
                                )
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val playing = video
                if (playing != null) {
                    VideoPlayer(playing)
                } else if (!isImage || !imageLoaded) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(horizontal = 24.dp),
                    ) {
                        Icon(
                            imageVector = when {
                                isFile -> TalkoraIcons.Folder
                                isVideo -> TalkoraIcons.PlayBox
                                else -> TalkoraIcons.Image
                            },
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier.size(56.dp),
                        )
                        Text(
                            text = attachment.fileName.ifBlank { "Preview unavailable" },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.75f),
                            textAlign = TextAlign.Center,
                        )
                        when {
                            expired -> Text(
                                text = "This media has expired and is no longer available.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.7f),
                                textAlign = TextAlign.Center,
                            )
                            isVideo && downloadError != null -> {
                                Text(
                                    text = downloadError.orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFF8A8A),
                                    textAlign = TextAlign.Center,
                                )
                                TextButton(onClick = { videoAttempt++ }) {
                                    Text("Try again", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                            isVideo -> CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                        }
                        if (isFile && !expired) {
                            attachment.ref?.let { ref ->
                                if (downloadError != null) {
                                    Text(
                                        text = downloadError.orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFFF8A8A),
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                TextButton(
                                    enabled = !opening,
                                    onClick = {
                                        opening = true
                                        noApp = false
                                        downloadError = null
                                        onDownload(ref) { uri, err ->
                                            opening = false
                                            if (uri == null) {
                                                downloadError = err ?: "Could not download file."
                                                return@onDownload
                                            }
                                            val view = Intent(Intent.ACTION_VIEW)
                                                .setDataAndType(uri, attachment.mimeType.ifBlank { "*/*" })
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                            try {
                                                context.startActivity(view)
                                            } catch (_: ActivityNotFoundException) {
                                                noApp = true
                                            }
                                        }
                                    },
                                ) {
                                    Text(
                                        when {
                                            opening -> "Downloading..."
                                            downloadError != null -> "Try again"
                                            else -> "Open"
                                        },
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                                if (noApp) {
                                    Text(
                                        "No app on this phone opens this file. You can still save it.",
                                        color = Color.White.copy(alpha = 0.8f),
                                        style = MaterialTheme.typography.bodySmall,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                        }
                    }
                }
                val model: Any? = attachment.localPreview ?: attachment.ref ?: attachment.thumbnail
                if (model != null && isImage) {
                    AsyncImage(
                        model = model,
                        contentDescription = attachment.fileName,
                        contentScale = ContentScale.Fit,
                        onSuccess = { imageLoaded = true },
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = scale,
                                scaleY = scale,
                                translationX = offset.x,
                                translationY = offset.y,
                            ),
                    )
                }
            }

            if (caption.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 140.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = caption,
                        style = MaterialTheme.typography.bodyLarge,
                        color = Color.White,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            }
        }
    }
}
