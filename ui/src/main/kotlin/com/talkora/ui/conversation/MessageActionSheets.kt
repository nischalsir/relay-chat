package com.talkora.ui.conversation

import androidx.compose.ui.draw.drawBehind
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
import com.talkora.ui.components.formatMessageClock
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popIn
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.pressScale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ForwardMessageSheet(
    conversations: List<ConversationSummary>,
    onDismiss: () -> Unit,
    onForward: (List<ConversationId>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var selected by remember { mutableStateOf(emptySet<ConversationId>()) }
    val divider = colors.surfaceBorder

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            // The kit's sheet title: centred, 17 semibold.
            Text(
                text = "Forward to",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(14.dp))
            if (conversations.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxWidth().height(160.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "No other chats available to forward to.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .clip(com.talkora.ui.components.GroupedCardShape)
                        .background(colors.groupedCard),
                ) {
                    items(conversations, key = { it.id.value }) { chat ->
                        val checked = chat.id in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (checked) selected - chat.id else selected + chat.id
                                }
                                .then(if (chat != conversations.last()) Modifier.drawBehind {
                                    val x = 70.dp.toPx()
                                    drawLine(divider, androidx.compose.ui.geometry.Offset(x, size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), 0.5.dp.toPx())
                                } else Modifier)
                                .padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = chat.title, photo = chat.photo, size = 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = chat.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            com.talkora.ui.components.IosCheck(checked)
                        }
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
                Text("Report", color = if (reason.isNotBlank()) colors.destructive else colors.destructive.copy(alpha = 0.38f), fontWeight = FontWeight.SemiBold)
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
    val verified = com.talkora.ui.relay.LocalVerified.current
    var caption by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf<PendingMediaDraft?>(null) }
    var trimming by remember { mutableStateOf<PendingMediaDraft?>(null) }
    var hd by rememberSaveable { mutableStateOf(verified.isVerified && com.talkora.ui.relay.VerifiedPrefs.hdDefault.value) }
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
                if (draft.kind == MessageKind.VIDEO) {
                    SoftCircleIconButton(
                        icon = TalkoraIcons.Scissors,
                        contentDescription = "Trim video",
                        containerColor = Color.White.copy(alpha = 0.14f),
                        iconTint = Color.White,
                        onClick = { trimming = draft },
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
                    if (pager.settledPage == page) {
                        VideoPlayer(draft.uri, play = false)
                    } else {
                        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.PlayBox, contentDescription = null, tint = Color.White, modifier = Modifier.size(48.dp))
                        }
                    }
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
    trimming?.let { d ->
        com.talkora.ui.capture.VideoTrimmer(
            source = d.uri,
            onDone = { uri -> trimming = null; if (uri != d.uri) onEdited(d, uri) },
            onCancel = { trimming = null },
        )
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
    feedback: String? = null,
    onDismissFeedback: () -> Unit = {},
) {
    val (attachment, rawCaption, isVideo) = when (val c = message.content) {
        is MessageContent.Image -> Triple(c.media, c.caption, false)
        is MessageContent.Video -> Triple(c.media, c.caption, true)
        is MessageContent.File -> Triple(c.media, "", false)
        else -> return
    }
    val caption = StoryReplyCodec.displayBody(rawCaption)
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
    var imageFailed by remember(message.id) { mutableStateOf(false) }
    var imageAttempt by remember(message.id) { mutableIntStateOf(0) }
    var noApp by remember(message.id) { mutableStateOf(false) }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            kotlinx.coroutines.delay(2_600)
            onDismissFeedback()
        }
    }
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
        // The iOS viewer: the picture fills the black screen; glass bars float over soft dark fades, and one tap hides them.
        var chrome by remember(message.id) { mutableStateOf(true) }
        val shareRef = attachment.ref?.takeIf { canPassOn(attachment.transfer) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onSizeChanged { boxSize = it }
                    .pointerInput(message.id, isImage) {
                        if (!isImage) return@pointerInput
                        detectTapGestures(
                            onTap = { chrome = !chrome },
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
                            isImage && imageFailed -> {
                                Text(
                                    text = "Couldn't load photo.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFF8A8A),
                                    textAlign = TextAlign.Center,
                                )
                                TextButton(onClick = { imageFailed = false; imageAttempt++ }) {
                                    Text("Try again", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                            isImage && !imageLoaded -> CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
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
                val localPreview = attachment.localPreview
                val model by androidx.compose.runtime.produceState<Any?>(
                    initialValue = if (localPreview?.scheme == "file") null else (localPreview ?: attachment.ref ?: attachment.thumbnail),
                    key1 = localPreview,
                    key2 = attachment.ref,
                    key3 = attachment.thumbnail,
                ) {
                    value = if (localPreview != null && localPreview.scheme == "file") {
                        val exists = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            java.io.File(localPreview.path.orEmpty()).exists()
                        }
                        if (exists) localPreview else (attachment.ref ?: attachment.thumbnail)
                    } else {
                        localPreview ?: attachment.ref ?: attachment.thumbnail
                    }
                }
                if (model != null && isImage) {
                    androidx.compose.runtime.key(imageAttempt) {
                        AsyncImage(
                            model = model,
                            contentDescription = attachment.fileName,
                            contentScale = ContentScale.Fit,
                            onSuccess = {
                                imageLoaded = true
                                imageFailed = false
                            },
                            onError = {
                                imageLoaded = false
                                imageFailed = true
                            },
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
                feedback?.let { note ->
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.78f),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 16.dp),
                    ) {
                        Text(
                            text = note,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                    }
                }
            }

            // Top: close, and what this is, in a centred glass capsule.
            androidx.compose.animation.AnimatedVisibility(
                visible = chrome,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { -it / 3 },
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { -it / 3 },
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.6f), Color.Transparent)))
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 22.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SoftCircleIconButton(
                        icon = TalkoraIcons.Close,
                        contentDescription = "Close viewer",
                        containerColor = Color.Black.copy(alpha = 0.35f),
                        iconTint = Color.White,
                        onClick = onDismiss,
                    )
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                        Column(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.35f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .padding(horizontal = 16.dp, vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                text = when { isImage -> "Photo"; isVideo -> "Video"; else -> attachment.fileName.ifBlank { "File" } },
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${message.sentAt.formatMessageClock()} · ${formatFileSize(attachment.sizeBytes)}",
                                fontSize = 12.sp,
                                color = Color.White.copy(alpha = 0.7f),
                                maxLines = 1,
                            )
                        }
                    }
                    Spacer(Modifier.size(44.dp))
                }
            }

            // Bottom: the caption, then Share and Save in one glass bar.
            androidx.compose.animation.AnimatedVisibility(
                visible = chrome && (caption.isNotBlank() || shareRef != null) && !isVideo,
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it / 3 },
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                        .navigationBarsPadding()
                        .padding(top = 28.dp, bottom = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (caption.isNotBlank()) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.bodyLarge,
                            color = Color.White,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 140.dp)
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                    if (shareRef != null) {
                        Row(
                            Modifier
                                .padding(top = 6.dp)
                                .height(48.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.38f))
                                .border(0.5.dp, Color.White.copy(alpha = 0.2f), CircleShape)
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ViewerAction(TalkoraIcons.Share, "Share") {
                                onDownload(shareRef) { uri, err ->
                                    if (uri == null) { downloadError = err ?: "Could not prepare it."; return@onDownload }
                                    val send = Intent(Intent.ACTION_SEND)
                                        .setType(attachment.mimeType.ifBlank { "*/*" })
                                        .putExtra(Intent.EXTRA_STREAM, uri)
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    runCatching { context.startActivity(Intent.createChooser(send, null)) }
                                }
                            }
                            ViewerAction(TalkoraIcons.Download, "Save") { onSaveToDevice(shareRef, attachment.fileName.ifBlank { "media" }) }
                        }
                    }
                }
            }
            // A video keeps its own controls at the bottom; Save sits at the top right for it.
            if (isVideo && shareRef != null) androidx.compose.animation.AnimatedVisibility(
                visible = chrome,
                modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = 16.dp, top = 6.dp),
            ) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Download,
                    contentDescription = "Save to device",
                    containerColor = Color.Black.copy(alpha = 0.35f),
                    iconTint = Color.White,
                    onClick = { onSaveToDevice(shareRef, attachment.fileName.ifBlank { "media" }) },
                )
            }
        }
    }
}

/** One button on the viewer's glass bar: a white mark over a short word. */
@Composable
private fun ViewerAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = label, tint = Color.White, modifier = Modifier.size(20.dp))
        Text(label, fontSize = 10.5.sp, color = Color.White, fontWeight = FontWeight.Medium)
    }
}
