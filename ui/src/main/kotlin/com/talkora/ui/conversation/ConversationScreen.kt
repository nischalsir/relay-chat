package com.talkora.ui.conversation

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.OpenableColumns
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.talkora.ui.LocalFeatures
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.RecorderState
import com.talkora.ui.components.FloatingAttachmentChip
import com.talkora.ui.components.PermissionRationaleDialog
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.formatDateDivider
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.components.formatLabel
import com.talkora.ui.components.localDate
import com.talkora.ui.components.previewSummary
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.core.contracts.AppWindow
import com.talkora.core.contracts.ChatLook
import com.talkora.core.contracts.MessageStatus
import com.talkora.ui.chats.ChoiceButton
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.ChatBackdropView
import com.talkora.ui.theme.ChatBackdrops
import com.talkora.ui.theme.SwipeToReply
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.bounceIn
import com.talkora.ui.theme.onBackdrop
import com.talkora.ui.theme.rememberReducedMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale

/**
 * One-to-one Conversation screen matching the right screen of d7ee638f3450a9afe694e41c333ec3cc.webp:
 * circular back, centered title + green active presence subtitle, audio/video/more circular buttons,
 * grouped bubbles with bottom-corner avatars, floating Files/Images/Audio/Video pills over a frosted fade,
 * soft pill "Type message..." input, and solid #0084FF circular send button.
 */
@Composable
fun ConversationScreen(
    uiState: ConversationUiState,
    onBack: () -> Unit,
    onOpenDetails: () -> Unit,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
    onLoadOlder: () -> Unit,
    onMarkRead: (MessageId) -> Unit,
    onStartReply: (Message) -> Unit,
    onStartEdit: (Message) -> Unit,
    onCancelReplyOrEdit: () -> Unit,
    onToggleSelect: (MessageId) -> Unit,
    onClearSelection: () -> Unit,
    onReact: (Message, String) -> Unit,
    onRetry: (MessageId) -> Unit,
    onCancelSend: (MessageId) -> Unit,
    onDeleteForMe: (Collection<MessageId>) -> Unit,
    onDeleteForEveryone: (MessageId) -> Unit,
    onOpenForward: (Message) -> Unit,
    onDismissForward: () -> Unit,
    onForwardTo: (List<com.talkora.core.contracts.ConversationId>) -> Unit,
    onCreateCaptureUri: (MessageKind) -> Uri,
    onStageMedia: (Uri, MessageKind, String) -> Unit,
    onDismissPendingMedia: () -> Unit,
    onSendPendingMedia: (String, Boolean) -> Unit,
    onOpenMediaViewer: (Message) -> Unit,
    onCloseMediaViewer: () -> Unit,
    onSaveMedia: (com.talkora.core.contracts.MediaRef, String) -> Unit,
    onDownloadMedia: (com.talkora.core.contracts.MediaRef, (android.net.Uri) -> Unit) -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    onPreviewRecorded: () -> Unit,
    onSendRecorded: () -> Unit,
    onToggleVoicePlay: (MessageId, com.talkora.core.contracts.MediaRef) -> Unit,
    onSeekVoice: (Long) -> Unit,
    onCycleSpeed: () -> Unit,
    onStartCall: (video: Boolean) -> Unit,
    onToggleMute: () -> Unit,
    onTogglePin: () -> Unit,
    onReport: (MessageId?, String) -> Unit,
    look: ChatLook?,
    onAcceptRequest: () -> Unit,
    onDeclineRequest: () -> Unit,
    onBlockRequest: () -> Unit,
    onOpenTheme: () -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val features = LocalFeatures.current
    val density = LocalDensity.current
    var composerHeight by remember { mutableStateOf(0) }

    var contextMenuMessage by remember { mutableStateOf<Message?>(null) }
    var reportMessageId by remember { mutableStateOf<MessageId?>(null) }
    var showReportDialog by remember { mutableStateOf(false) }
    var headerMenuExpanded by remember { mutableStateOf(false) }
    var touchedId by remember { mutableStateOf<MessageId?>(null) }
    var pendingCaptureUri by remember { mutableStateOf<Uri?>(null) }
    var permissionRationale by remember { mutableStateOf<PendingPermission?>(null) }

    val selectionMode = uiState.selectedMessageIds.isNotEmpty()
    val peerName = uiState.peerProfile?.displayName ?: uiState.summary?.title.orEmpty()
    val peerPhoto = uiState.peerProfile?.photo ?: uiState.summary?.photo
    val myName = uiState.myProfile?.displayName ?: "You"
    val myPhoto = uiState.myProfile?.photo

    // Activity result launchers for Android Photo Picker, Document Picker, and Camera Capture
    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onStageMedia(uri, MessageKind.IMAGE, "Selected photo") }

    val videoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onStageMedia(uri, MessageKind.VIDEO, "Selected video") }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onStageMedia(uri, MessageKind.FILE, documentName(context, uri)) }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val uri = pendingCaptureUri
        if (success && uri != null && uri != Uri.EMPTY) {
            onStageMedia(uri, MessageKind.IMAGE, "Captured photo")
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) onStartRecording()
    }

    val callPermissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { grants ->
        val wantVideo = (permissionRationale as? PendingPermission.Call)?.video == true
        permissionRationale = null
        if (grants[Manifest.permission.RECORD_AUDIO] == true &&
            (!wantVideo || grants[Manifest.permission.CAMERA] == true)
        ) {
            onStartCall(wantVideo)
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            val uri = onCreateCaptureUri(MessageKind.IMAGE)
            if (uri != Uri.EMPTY) {
                pendingCaptureUri = uri
                cameraLauncher.launch(uri)
            } else {
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
        }
    }

    // Mark the newest received message read. My own may still be waiting to be sent.
    val newestReceivedId = uiState.page.messages.firstOrNull { !it.fromMe }?.id
    // Only when really looked at: a floating window in the corner is not.
    val focused by AppWindow.focused.collectAsStateWithLifecycle()
    LaunchedEffect(newestReceivedId, focused) {
        if (newestReceivedId != null && focused) onMarkRead(newestReceivedId)
    }

    // Keep the newest message in view, unless the user is reading further up.
    val newest = uiState.page.messages.firstOrNull()
    var lastNewestId by remember { mutableStateOf<MessageId?>(null) }
    LaunchedEffect(newest?.id, uiState.typingUsers.isNotEmpty()) {
        val isNew = newest?.id != lastNewestId
        val mine = isNew && newest?.fromMe == true
        lastNewestId = newest?.id
        if (newest != null && (mine || listState.firstVisibleItemIndex <= 2)) listState.animateScrollToItem(0)
    }

    // Trigger pagination when scrolling near oldest loaded item (end of reversed LazyColumn)
    val shouldLoadMore by remember(uiState.page.messages.size, uiState.page.hasMore) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            uiState.page.hasMore && total > 0 && lastVisible >= total - 5
        }
    }
    LaunchedEffect(shouldLoadMore) {
        if (shouldLoadMore) onLoadOlder()
    }

    fun requestVoiceRecord() {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) onStartRecording()
        else permissionRationale = PendingPermission.Microphone
    }

    fun requestCall(video: Boolean) {
        val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        val camOk = !video || ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (micOk && camOk) {
            onStartCall(video)
        } else {
            permissionRationale = PendingPermission.Call(video)
        }
    }

    fun requestCameraOrPhoto() {
        val uri = onCreateCaptureUri(MessageKind.IMAGE)
        if (uri == Uri.EMPTY) {
            imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            return
        }
        val camOk = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (camOk) {
            pendingCaptureUri = uri
            cameraLauncher.launch(uri)
        } else {
            permissionRationale = PendingPermission.Camera
        }
    }

    fun openDocument(message: Message) {
        val document = (message.content as? MessageContent.File)?.media ?: return
        val ref = document.ref ?: return
        onDownloadMedia(ref) { uri ->
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, document.mimeType.ifBlank { "*/*" })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (_: ActivityNotFoundException) {
                onOpenMediaViewer(message) // No app opens it, but it can still be saved.
            }
        }
    }

    // Messages that were here when the chat opened do not bounce in.
    val seen = remember { mutableSetOf<MessageId>() }
    var settled by remember { mutableStateOf(false) }
    LaunchedEffect(uiState.loaded) {
        if (uiState.loaded) {
            delay(400)
            settled = true
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar (either Selection bar or signature Conversation header)
            if (selectionMode) {
                SelectionTopBar(
                    count = uiState.selectedMessageIds.size,
                    onClear = onClearSelection,
                    onCopy = {
                        val text = uiState.page.messages
                            .filter { it.id in uiState.selectedMessageIds }
                            .reversed()
                            .mapNotNull { (it.content as? MessageContent.Text)?.text }
                            .joinToString("\n")
                        if (text.isNotBlank()) copyToClipboard(context, text)
                        onClearSelection()
                    },
                    onForward = {
                        uiState.page.messages.firstOrNull { it.id in uiState.selectedMessageIds }
                            ?.let(onOpenForward)
                    },
                    onDelete = { onDeleteForMe(uiState.selectedMessageIds) },
                )
            } else {
                ConversationHeader(
                    title = peerName,
                    presence = uiState.peerPresence,
                    isTyping = uiState.typingUsers.isNotEmpty(),
                    onBack = onBack,
                    onTitleClick = onOpenDetails,
                    onAudioCall = { requestCall(video = false) },
                    onVideoCall = { requestCall(video = true) },
                    menuExpanded = headerMenuExpanded,
                    onMenuToggle = { headerMenuExpanded = it },
                    canCall = uiState.summary?.let { it.accepted && it.otherAccepted } != false,
                    onOpenTheme = onOpenTheme,
                    onOpenDetails = onOpenDetails,
                    onCameraCapture = { requestCameraOrPhoto() },
                    onTogglePin = onTogglePin,
                    onToggleMute = onToggleMute,
                    onReport = {
                        reportMessageId = null
                        showReportDialog = true
                    },
                )
            }

            if (uiState.error != null) {
                TalkoraErrorBanner(
                    message = uiState.error,
                    onDismiss = onDismissFeedback,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (uiState.snackbarMessage != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.accentSoft,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = uiState.snackbarMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = "Dismiss",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.accent,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clickable(onClick = onDismissFeedback),
                        )
                    }
                }
            }

            // Message list + floating attachment & composer area
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Crossfade(look?.background ?: ChatBackdrops.NONE, animationSpec = tween(320), label = "backdrop") {
                    ChatBackdropView(it, Modifier.fillMaxSize())
                }
                if (uiState.page.messages.isEmpty() && !uiState.page.loadingMore && uiState.loaded) {
                    TalkoraEmptyState(
                        icon = TalkoraIcons.ChatBubble,
                        title = "Start the conversation",
                        subtitle = "Say hello to $peerName.",
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        reverseLayout = true,
                        contentPadding = PaddingValues(
                            top = 12.dp,
                            bottom = with(density) { composerHeight.toDp() } + 4.dp,
                        ),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (uiState.typingUsers.isNotEmpty()) {
                            item(key = "typing_indicator") {
                                TypingIndicatorRow(peerName = peerName, peerPhoto = peerPhoto)
                            }
                        }

                        val msgs = uiState.page.messages
                        val newestMineId = msgs.firstOrNull { it.fromMe && it.content !is MessageContent.Deleted }?.id
                        itemsIndexed(
                            items = msgs,
                            key = { _, m -> m.id.value },
                        ) { index, message ->
                            // Because reverseLayout = true, index 0 is the NEWEST message (bottom),
                            // and index + 1 is OLDER (above).
                            val newer = msgs.getOrNull(index - 1)
                            val older = msgs.getOrNull(index + 1)
                            val showAvatar = newer == null || newer.senderId != message.senderId ||
                                newer.sentAt.localDate() != message.sentAt.localDate()
                            val showDateDivider = older == null ||
                                older.sentAt.localDate() != message.sentAt.localDate()

                            Column(
                                modifier = Modifier.animateItem(
                                    fadeInSpec = tween(TalkoraMotion.STANDARD_MS, easing = TalkoraMotion.EaseOut),
                                    placementSpec = Bounce.soft(),
                                    fadeOutSpec = tween(TalkoraMotion.FAST_MS),
                                ),
                            ) {
                                if (showDateDivider) {
                                    DateSeparator(message.sentAt.formatDateDivider())
                                }
                                val isNew = remember(message.id) { settled && index <= 2 && message.id !in seen }
                                SideEffect { seen += message.id }
                                SwipeToReply(
                                    enabled = !selectionMode && uiState.summary?.accepted != false && message.content !is MessageContent.Deleted &&
                                        message.status != MessageStatus.FAILED && message.status != MessageStatus.SENDING,
                                    onReply = { onStartReply(message) },
                                ) {
                                Box(Modifier.bounceIn(isNew, message.fromMe)) {
                                MessageItemRow(
                                    message = message,
                                    myUserId = uiState.myUserId,
                                    senderName = if (message.fromMe) myName else peerName,
                                    senderPhoto = if (message.fromMe) myPhoto else peerPhoto,
                                    showAvatar = showAvatar,
                                    showDetails = message.id == touchedId,
                                    showStatus = message.id == newestMineId,
                                    selected = message.id in uiState.selectedMessageIds,
                                    selectionMode = selectionMode,
                                    playbackState = uiState.playbackState,
                                    onClick = {
                                        if (selectionMode) onToggleSelect(message.id)
                                        else touchedId = if (touchedId == message.id) null else message.id
                                    },
                                    onLongClick = {
                                        if (selectionMode) onToggleSelect(message.id)
                                        else contextMenuMessage = message
                                    },
                                    onMediaClick = { if (message.content is MessageContent.File) openDocument(message) else onOpenMediaViewer(message) },
                                    onVoiceToggle = { ref -> onToggleVoicePlay(message.id, ref) },
                                    onVoiceSeek = onSeekVoice,
                                    onSpeedCycle = onCycleSpeed,
                                    onReactionClick = { emoji -> onReact(message, emoji) },
                                    onRetryClick = { onRetry(message.id) },
                                    onCancelSendClick = { onCancelSend(message.id) },
                                    onCallBackClick = { video -> requestCall(video) },
                                )
                                }
                                }
                            }
                        }

                        if (uiState.page.loadingMore) {
                            item(key = "loading_more") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    CircularProgressIndicator(
                                        color = colors.accent,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom frosted gradient + floating attachment pills + pill composer / voice recorder
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { composerHeight = it.height }
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    colors.background.copy(alpha = 0f),
                                    colors.background.copy(alpha = 0.92f),
                                    colors.background,
                                ),
                            ),
                        )
                        .padding(top = 14.dp, bottom = 10.dp),
                ) {
                    // Reply / Edit Banner
                    val activeReply = uiState.replyingTo
                    val activeEdit = uiState.editingMessage
                    AnimatedVisibility(
                        visible = activeReply != null || activeEdit != null,
                        enter = expandVertically(tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut)) +
                            fadeIn(tween(TalkoraMotion.FAST_MS)),
                        exit = shrinkVertically(tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut)) +
                            fadeOut(tween(TalkoraMotion.FAST_MS)),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = colors.surfaceSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .height(28.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent),
                                )
                                Spacer(Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (activeEdit != null) {
                                            "Editing message"
                                        } else {
                                            "Replying to ${if (activeReply?.fromMe == true) "yourself" else peerName}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.accent,
                                    )
                                    Text(
                                        text = (activeEdit ?: activeReply)?.content?.previewSummary().orEmpty(),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                IconButton(
                                    onClick = onCancelReplyOrEdit,
                                    modifier = Modifier.size(28.dp),
                                ) {
                                    Icon(
                                        TalkoraIcons.Close,
                                        contentDescription = "Cancel",
                                        tint = colors.textSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    val summary = uiState.summary
                    if (summary?.accepted == true && !summary.otherAccepted && uiState.page.messages.isNotEmpty()) {
                        Text(
                            text = "Waiting for $peerName to accept. Until then, only a few text messages.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
                        )
                    }
                    // Blocked notice OR normal attachment strip + composer
                    if (summary != null && !summary.accepted) {
                        RequestBar(peerName, onAcceptRequest, onDeclineRequest, onBlockRequest)
                    } else if (uiState.isBlocked) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = colors.surfaceSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "You blocked $peerName. Open contact details to unblock.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    } else {
                        val isRecorderIdle = uiState.recorderState is RecorderState.Idle ||
                            uiState.recorderState is RecorderState.Failed

                        // Signature floating Files / Images / Audio / Video quick pills from mockup
                        AnimatedVisibility(
                            visible = isRecorderIdle && uiState.showAttachmentBar && (features.media || features.voice) &&
                                uiState.summary?.otherAccepted != false,
                            enter = expandVertically(tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut)) +
                                fadeIn(tween(TalkoraMotion.FAST_MS)),
                            exit = shrinkVertically(tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut)) +
                                fadeOut(tween(TalkoraMotion.FAST_MS)),
                        ) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 10.dp),
                            ) {
                                if (features.media) item {
                                    FloatingAttachmentChip(
                                        icon = TalkoraIcons.Folder,
                                        label = "Files",
                                        onClick = { filePicker.launch(arrayOf("*/*")) },
                                    )
                                }
                                if (features.media) item {
                                    FloatingAttachmentChip(
                                        icon = TalkoraIcons.Image,
                                        label = "Images",
                                        onClick = {
                                            imagePicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                            )
                                        },
                                    )
                                }
                                if (features.voice) item {
                                    FloatingAttachmentChip(
                                        icon = TalkoraIcons.Waveform,
                                        label = "Audio",
                                        onClick = { requestVoiceRecord() },
                                    )
                                }
                                if (features.media) item {
                                    FloatingAttachmentChip(
                                        icon = TalkoraIcons.PlayBox,
                                        label = "Video",
                                        onClick = {
                                            videoPicker.launch(
                                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly),
                                            )
                                        },
                                    )
                                }
                            }
                        }

                        // Composer row: Text input OR Active Voice Recording OR Recorded Voice Preview
                        AnimatedContent(
                            targetState = uiState.recorderState,
                            contentKey = { state -> state::class.simpleName },
                            transitionSpec = {
                                (fadeIn(tween(180, easing = TalkoraMotion.EaseOut)) +
                                    slideInVertically(tween(180, easing = TalkoraMotion.EaseOut)) { it / 3 })
                                    .togetherWith(
                                        fadeOut(tween(140)) +
                                            slideOutVertically(tween(140)) { it / 3 },
                                    )
                            },
                            label = "composerMode",
                        ) { rec ->
                            when (rec) {
                                is RecorderState.Recording -> {
                                    ActiveVoiceRecorderBar(
                                        elapsedMs = rec.elapsedMs,
                                        amplitude = rec.amplitude,
                                        onCancel = onCancelRecording,
                                        onStop = onStopRecording,
                                    )
                                }
                                is RecorderState.Recorded -> {
                                    RecordedVoicePreviewBar(
                                        recording = rec.recording,
                                        playbackState = uiState.playbackState,
                                        onDiscard = onCancelRecording,
                                        onTogglePreview = onPreviewRecorded,
                                        onSend = onSendRecorded,
                                    )
                                }
                                else -> {
                                    TextComposerRow(
                                        draftText = uiState.draftText,
                                        onDraftChange = onDraftChange,
                                        onSend = onSend,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Context action sheet on message long-press
    contextMenuMessage?.let { msg ->
        val textContent = (msg.content as? MessageContent.Text)?.text
        MessageContextSheet(
            message = msg,
            onDismiss = { contextMenuMessage = null },
            onReact = { emoji -> onReact(msg, emoji) },
            onReply = { onStartReply(msg) },
            onCopy = if (textContent != null) {
                { copyToClipboard(context, textContent) }
            } else null,
            onEdit = if (msg.canEdit) {
                { onStartEdit(msg) }
            } else null,
            onForward = { onOpenForward(msg) },
            onSelect = { onToggleSelect(msg.id) },
            onDeleteForMe = { onDeleteForMe(listOf(msg.id)) },
            onDeleteForEveryone = if (msg.canDeleteForEveryone) {
                { onDeleteForEveryone(msg.id) }
            } else null,
            onReport = if (!msg.fromMe) {
                {
                    reportMessageId = msg.id
                    showReportDialog = true
                }
            } else null,
        )
    }

    if (uiState.forwardingMessage != null) {
        ForwardMessageSheet(
            conversations = uiState.allConversations,
            onDismiss = onDismissForward,
            onForward = onForwardTo,
        )
    }

    if (uiState.pendingMedia != null) {
        MediaPreSendPreviewDialog(
            draft = uiState.pendingMedia,
            onDismiss = onDismissPendingMedia,
            onSend = onSendPendingMedia,
        )
    }

    if (uiState.viewingMessage != null) {
        FullScreenMediaViewerDialog(
            message = uiState.viewingMessage,
            onDismiss = onCloseMediaViewer,
            onSaveToDevice = onSaveMedia,
            onDownload = onDownloadMedia,
        )
    }

    if (showReportDialog) {
        ReportDialog(
            title = if (reportMessageId != null) "Report message" else "Report $peerName",
            onDismiss = { showReportDialog = false },
            onSubmit = { reason -> onReport(reportMessageId, reason) },
        )
    }

    permissionRationale?.let { pending ->
        when (pending) {
            PendingPermission.Microphone -> PermissionRationaleDialog(
                icon = TalkoraIcons.Mic,
                title = "Microphone access",
                message = "Allow microphone access to record and send voice messages.",
                onConfirm = {
                    permissionRationale = null
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                },
                onDismiss = { permissionRationale = null },
            )
            PendingPermission.Camera -> PermissionRationaleDialog(
                icon = TalkoraIcons.Camera,
                title = "Camera access",
                message = "Allow camera access to capture and share photos in this chat.",
                onConfirm = {
                    permissionRationale = null
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                },
                onDismiss = { permissionRationale = null },
            )
            is PendingPermission.Call -> PermissionRationaleDialog(
                icon = if (pending.video) TalkoraIcons.Video else TalkoraIcons.Phone,
                title = if (pending.video) "Camera & microphone" else "Microphone access",
                message = if (pending.video) {
                    "Talkora needs camera and microphone permissions to place a video call."
                } else {
                    "Talkora needs microphone permission to place an audio call."
                },
                onConfirm = {
                    val perms = if (pending.video) {
                        arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                    } else {
                        arrayOf(Manifest.permission.RECORD_AUDIO)
                    }
                    callPermissionsLauncher.launch(perms)
                },
                onDismiss = { permissionRationale = null },
            )
        }
    }
}

private sealed interface PendingPermission {
    data object Microphone : PendingPermission
    data object Camera : PendingPermission
    data class Call(val video: Boolean) : PendingPermission
}

@Composable
private fun ConversationHeader(
    title: String,
    presence: Presence,
    isTyping: Boolean,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
    menuExpanded: Boolean,
    onMenuToggle: (Boolean) -> Unit,
    canCall: Boolean,
    onOpenTheme: () -> Unit,
    onOpenDetails: () -> Unit,
    onCameraCapture: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onReport: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val subtitle = when {
        isTyping -> "Typing..."
        else -> presence.formatLabel()
    }
    val isOnline = isTyping || presence is Presence.Online

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Back,
            contentDescription = "Back",
            onClick = onBack,
            size = 40.dp,
        )
        Spacer(Modifier.width(10.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onTitleClick)
                .padding(vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (isOnline) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (isTyping) colors.accent else colors.online),
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = when {
                            isTyping -> colors.accent
                            presence is Presence.Online -> colors.online
                            else -> colors.textSecondary
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (LocalFeatures.current.calls && canCall) {
                SoftCircleIconButton(
                    icon = TalkoraIcons.Phone,
                    contentDescription = "Audio call",
                    onClick = onAudioCall,
                    size = 40.dp,
                    iconSize = 18.dp,
                )
                SoftCircleIconButton(
                    icon = TalkoraIcons.Video,
                    contentDescription = "Video call",
                    onClick = onVideoCall,
                    size = 40.dp,
                    iconSize = 18.dp,
                )
            }
            Box {
                SoftCircleIconButton(
                    icon = TalkoraIcons.MoreHorizontal,
                    contentDescription = "Conversation options",
                    onClick = { onMenuToggle(true) },
                    size = 40.dp,
                    iconSize = 18.dp,
                )
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuToggle(false) },
                    containerColor = colors.surfaceElevated,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text(if (LocalFeatures.current.media) "Details & shared media" else "Details", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.PersonCircle, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onOpenDetails() },
                    )
                    DropdownMenuItem(
                        text = { Text("Theme & background", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Image, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onOpenTheme() },
                    )
                    if (LocalFeatures.current.media && canCall) DropdownMenuItem(
                        text = { Text("Take photo", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Camera, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onCameraCapture() },
                    )
                    DropdownMenuItem(
                        text = { Text("Pin / Unpin", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.PinOutline, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onTogglePin() },
                    )
                    DropdownMenuItem(
                        text = { Text("Mute / Unmute", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.BellOff, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onToggleMute() },
                    )
                    DropdownMenuItem(
                        text = { Text("Report user", color = colors.destructive) },
                        leadingIcon = { Icon(TalkoraIcons.Flag, null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onReport() },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionTopBar(
    count: Int,
    onClear: () -> Unit,
    onCopy: () -> Unit,
    onForward: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surfaceSubtle)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Close,
            contentDescription = "Cancel selection",
            containerColor = colors.background,
            onClick = onClear,
            size = 38.dp,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = "$count selected",
            style = MaterialTheme.typography.titleMedium,
            color = colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftCircleIconButton(
                icon = TalkoraIcons.Copy,
                contentDescription = "Copy",
                containerColor = colors.background,
                onClick = onCopy,
                size = 38.dp,
                iconSize = 18.dp,
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Forward,
                contentDescription = "Forward",
                containerColor = colors.background,
                onClick = onForward,
                size = 38.dp,
                iconSize = 18.dp,
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Trash,
                contentDescription = "Delete",
                containerColor = colors.destructiveSoft,
                iconTint = colors.destructive,
                onClick = onDelete,
                size = 38.dp,
                iconSize = 18.dp,
            )
        }
    }
}

@Composable
private fun DateSeparator(label: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = TalkoraTheme.colors.textMuted,
            modifier = Modifier.onBackdrop(),
        )
    }
}

private fun documentName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: "Document"

/** Instead of the composer, until a new person is answered. */
@Composable
private fun RequestBar(name: String, onAccept: () -> Unit, onDecline: () -> Unit, onBlock: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colors.surfaceElevated,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).bounceIn(animate = true, fromEnd = false),
    ) {
        Column(Modifier.padding(18.dp)) {
            Text("$name wants to talk to you", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "They don't know you have seen this. They can call and see when you're online only if you accept.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceButton("Block", colors.destructiveSoft, colors.destructive, Modifier.weight(1f), onBlock)
                ChoiceButton("Delete", colors.surfaceSubtle, colors.textPrimary, Modifier.weight(1f), onDecline)
                ChoiceButton("Accept", colors.accent, colors.onAccent, Modifier.weight(1.2f), onAccept)
            }
        }
    }
}

@Composable
private fun TextComposerRow(
    draftText: String,
    onDraftChange: (String) -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier.weight(1f),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
            ) {
                if (draftText.isEmpty()) {
                    Text(
                        text = "Type message...",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textMuted,
                    )
                }
                BasicTextField(
                    value = draftText,
                    onValueChange = { onDraftChange(it.take(4000)) },
                    maxLines = 5,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        val sendInteraction = remember { MutableInteractionSource() }
        val fly = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val reduced = rememberReducedMotion()
        val ready by animateFloatAsState(if (draftText.isNotBlank()) 1f else 0.9f, Bounce.lively(), label = "sendReady")
        val sendColor by animateColorAsState(
            targetValue = if (draftText.isNotBlank()) colors.accent else colors.accent.copy(alpha = 0.45f),
            animationSpec = tween(160),
            label = "sendColor",
        )
        Surface(
            onClick = {
                onSend()
                // The plane leaves and a new one comes in.
                if (!reduced) scope.launch {
                    fly.animateTo(1f, tween(130))
                    fly.snapTo(-1f)
                    fly.animateTo(0f, Bounce.lively())
                }
            },
            enabled = draftText.isNotBlank(),
            interactionSource = sendInteraction,
            shape = CircleShape,
            color = sendColor,
            modifier = Modifier
                .pressScale(sendInteraction, pressedScale = 0.86f)
                .graphicsLayer { scaleX = ready; scaleY = ready }
                .size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TalkoraIcons.Send,
                    contentDescription = "Send message",
                    tint = colors.onAccent,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer {
                            translationX = fly.value * 22.dp.toPx()
                            translationY = -fly.value * 14.dp.toPx()
                            alpha = 1f - kotlin.math.abs(fly.value)
                        },
                )
            }
        }
    }
}

@Composable
private fun ActiveVoiceRecorderBar(
    elapsedMs: Long,
    amplitude: Float,
    onCancel: () -> Unit,
    onStop: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val pulse = rememberInfiniteTransition(label = "recDot")
    val dotAlpha by pulse.animateFloat(
        initialValue = 0.3f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "recAlpha",
    )
    var history by remember { mutableStateOf(List(24) { 18 }) }
    LaunchedEffect(elapsedMs) {
        val level = (amplitude * 100f).toInt().coerceIn(14, 100)
        history = (history.drop(1) + level)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Trash,
            contentDescription = "Discard recording",
            containerColor = colors.destructiveSoft,
            iconTint = colors.destructive,
            onClick = onCancel,
            size = 46.dp,
        )
        Surface(
            shape = CircleShape,
            color = colors.surfaceSubtle,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(colors.destructive.copy(alpha = dotAlpha)),
                )
                Text(
                    text = formatDurationMs(elapsedMs),
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.textPrimary,
                )
                WaveformBars(
                    bars = history,
                    progress = 1f,
                    activeColor = colors.accent,
                    inactiveColor = colors.dashedBorder,
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp),
                )
            }
        }
        Surface(
            onClick = onStop,
            shape = CircleShape,
            color = colors.destructive,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TalkoraIcons.Stop,
                    contentDescription = "Stop recording",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun RecordedVoicePreviewBar(
    recording: com.talkora.core.contracts.VoiceRecording,
    playbackState: com.talkora.core.contracts.PlaybackState,
    onDiscard: () -> Unit,
    onTogglePreview: () -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val playing = playbackState.messageId == null && playbackState.playing
    val progress = if (playbackState.messageId == null && playbackState.durationMs > 0) {
        (playbackState.positionMs.toFloat() / playbackState.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Trash,
            contentDescription = "Discard voice note",
            containerColor = colors.destructiveSoft,
            iconTint = colors.destructive,
            onClick = onDiscard,
            size = 46.dp,
        )
        Surface(
            shape = CircleShape,
            color = colors.surfaceSubtle,
            modifier = Modifier
                .weight(1f)
                .height(48.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.padding(horizontal = 10.dp),
            ) {
                SoftCircleIconButton(
                    icon = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                    contentDescription = if (playing) "Pause preview" else "Play preview",
                    containerColor = colors.accent,
                    iconTint = Color.White,
                    onClick = onTogglePreview,
                    size = 34.dp,
                    iconSize = 16.dp,
                )
                WaveformBars(
                    bars = recording.waveform,
                    progress = progress,
                    activeColor = colors.accent,
                    inactiveColor = colors.dashedBorder,
                    modifier = Modifier
                        .weight(1f)
                        .height(24.dp),
                )
                Text(
                    text = formatDurationMs(recording.durationMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(end = 6.dp),
                )
            }
        }
        Surface(
            onClick = onSend,
            shape = CircleShape,
            color = colors.accent,
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TalkoraIcons.Send,
                    contentDescription = "Send voice message",
                    tint = Color.White,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Message", text))
}
