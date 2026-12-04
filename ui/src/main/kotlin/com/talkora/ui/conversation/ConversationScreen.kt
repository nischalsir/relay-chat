package com.talkora.ui.conversation

import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.foundation.combinedClickable
import com.talkora.ui.components.TalkoraAvatar
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.talkora.core.contracts.AppLockState
import com.talkora.ui.components.LockedCover
import com.talkora.ui.components.unlockWithPhone
import androidx.compose.runtime.rememberUpdatedState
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
import android.app.Activity
import android.provider.ContactsContract
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.talkora.core.contracts.Attachment
import com.talkora.ui.theme.popOn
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
import com.talkora.core.contracts.TransferState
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
import com.talkora.core.contracts.isRelay
import com.talkora.ui.capture.AttachSheet
import com.talkora.ui.capture.CameraScreen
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

/** Grouped optional hooks for [ConversationScreen] to stay well below Compose's 64-parameter default bitmask limit. */
class ConversationExtras(
    val friendKnown: Boolean = false,
    val friendState: com.talkora.core.contracts.FriendState? = null,
    val onAddFriend: () -> Unit = {},
    val onPauseRecording: () -> Unit = {},
    val onResumeRecording: () -> Unit = {},
    val onSendVoiceNow: (Boolean) -> Unit = {},
    val onSetDisappearing: (Int?) -> Unit = {},
    val onLocate: () -> Unit = {},
    val onCancelLocate: () -> Unit = {},
    val onSendPlace: () -> Unit = {},
    val onCancelPlace: () -> Unit = {},
    val onSendPoll: (String, List<String>) -> Unit = { _, _ -> },
    val onDismissLinkPreview: () -> Unit = {},
    val onClearChat: (Boolean) -> Unit = {},
    val textScale: Float = 1f,
    val codeChanged: Boolean = false,
    val onVerifyCode: () -> Unit = {},
    val onCodeSeen: () -> Unit = {},
    val relay: com.talkora.ui.relay.RelayChatHooks? = null,
)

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
    onStageAll: (List<PendingMediaDraft>) -> Unit,
    onUnstage: (PendingMediaDraft) -> Unit,
    onDismissPendingMedia: () -> Unit,
    onSendPendingMedia: (String, Boolean, Boolean) -> Unit,
    onSendSticker: (Uri) -> Unit,
    onSendGif: (com.talkora.core.contracts.Gif) -> Unit = {},
    onReplaceDraft: (PendingMediaDraft, Uri) -> Unit = { _, _ -> },
    onSendContact: (String, String) -> Unit,
    onOpenOnce: (Message) -> Unit,
    onCloseOnce: () -> Unit,
    onOpenMediaViewer: (Message) -> Unit,
    onCloseMediaViewer: () -> Unit,
    onSaveMedia: (com.talkora.core.contracts.MediaRef, String) -> Unit,
    onDownloadMedia: (com.talkora.core.contracts.MediaRef, (android.net.Uri?, String?) -> Unit) -> Unit,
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
    onReport: (MessageId?, String, com.talkora.core.contracts.UserId?) -> Unit,
    look: ChatLook?,
    onAcceptRequest: () -> Unit,
    onDeclineRequest: () -> Unit,
    onBlockRequest: () -> Unit,
    onOpenTheme: () -> Unit,
    onDismissFeedback: () -> Unit,
    extras: ConversationExtras = ConversationExtras(),
) {
    val friendKnown = extras.friendKnown
    val friendState = extras.friendState
    val onAddFriend = extras.onAddFriend
    val onPauseRecording = extras.onPauseRecording
    val onResumeRecording = extras.onResumeRecording
    val onSendVoiceNow = extras.onSendVoiceNow
    val onSetDisappearing = extras.onSetDisappearing
    val onLocate = extras.onLocate
    val onCancelLocate = extras.onCancelLocate
    val onSendPlace = extras.onSendPlace
    val onCancelPlace = extras.onCancelPlace
    val onSendPoll = extras.onSendPoll
    val onDismissLinkPreview = extras.onDismissLinkPreview
    val onClearChat = extras.onClearChat
    val textScale = extras.textScale
    val codeChanged = extras.codeChanged
    val onVerifyCode = extras.onVerifyCode
    val onCodeSeen = extras.onCodeSeen
    val relay = extras.relay

    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val listState = rememberLazyListState()
    val features = LocalFeatures.current
    val density = LocalDensity.current
    var composerHeight by remember { mutableStateOf(0) }

    var contextMenuMessage by remember { mutableStateOf<Message?>(null) }
    var snapped by remember { mutableStateOf<android.net.Uri?>(null) }
    // Long-press: the message is picked, and quick reactions float above it.
    var reactingTo by remember { mutableStateOf<MessageId?>(null) }
    var reactAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var moreReactions by remember { mutableStateOf<Message?>(null) }
    var reactionsOf by remember { mutableStateOf<Message?>(null) }
    LaunchedEffect(uiState.selectedMessageIds) {
        if (uiState.selectedMessageIds.size != 1 || reactingTo !in uiState.selectedMessageIds) {
            reactingTo = null
            reactAnchor = null
        }
    }
    LaunchedEffect(reactingTo) {
        if (reactingTo == null) reactAnchor = null
    }
    var reportMessageId by remember { mutableStateOf<MessageId?>(null) }
    var reportUserId by remember { mutableStateOf<com.talkora.core.contracts.UserId?>(null) }
    var showReportDialog by remember { mutableStateOf(false) }
    var headerMenuExpanded by remember { mutableStateOf(false) }
    var touchedId by remember { mutableStateOf<MessageId?>(null) }
    var permissionRationale by remember { mutableStateOf<PendingPermission?>(null) }

    val selectionMode = uiState.selectedMessageIds.isNotEmpty()
    val group = uiState.summary?.group
    val canCompose = !uiState.isBlocked && group?.left != true && (group != null || !friendKnown || friendState == com.talkora.core.contracts.FriendState.FRIEND)
    val peerName = uiState.summary?.title?.ifBlank { null } ?: uiState.peerProfile?.displayName.orEmpty()
    val peerPhoto = uiState.peerProfile?.photo ?: uiState.summary?.photo
    val myName = uiState.myProfile?.displayName ?: "You"
    val myPhoto = uiState.myProfile?.photo

    // Activity result launchers for Android Photo Picker, Document Picker, and Camera Capture
    var panel by remember { mutableStateOf(ComposerPanel.NONE) }
    BackHandler(enabled = panel != ComposerPanel.NONE) { panel = ComposerPanel.NONE }
    val stickersVm: StickersViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val tools: ChatToolsViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val search by tools.search.collectAsStateWithLifecycle()
    BackHandler(enabled = selectionMode) { onClearSelection() }
    BackHandler(enabled = search.open) { tools.closeSearch() }
    val chatLocked by tools.locked.collectAsStateWithLifecycle()
    val chatsOpen by AppLockState.chatsOpen.collectAsStateWithLifecycle()
    val toolNote by tools.note.collectAsStateWithLifecycle()
    val scheduledItems by tools.scheduled.collectAsStateWithLifecycle()
    LaunchedEffect(toolNote) {
        toolNote?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            tools.noteShown()
        }
    }
    if (chatLocked && !chatsOpen) {
        LockedCover("This chat is locked", "Unlock to read it.", onUnlocked = { AppLockState.chatsOpen.value = true })
        return
    }
    // Going to a message: older pages are fetched until it is there.
    var jumpTo by remember { mutableStateOf<MessageId?>(null) }
    var flashId by remember { mutableStateOf<MessageId?>(null) }
    val latest by rememberUpdatedState(uiState)
    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        delay(120)
        repeat(60) {
            val state = latest
            val at = state.page.messages.indexOfFirst { it.id == target }
            if (at >= 0) {
                listState.animateScrollToItem(at + if (state.typingUsers.isNotEmpty()) 1 else 0)
                flashId = target
                jumpTo = null
                return@LaunchedEffect
            }
            if (!state.page.hasMore) {
                android.widget.Toast.makeText(context, "That message is no longer in this chat.", android.widget.Toast.LENGTH_SHORT).show()
                jumpTo = null
                return@LaunchedEffect
            }
            if (!state.page.loadingMore) onLoadOlder()
            delay(250)
        }
        jumpTo = null
    }
    LaunchedEffect(flashId) {
        if (flashId != null) {
            delay(1800)
            flashId = null
        }
    }
    val myStickers by stickersVm.mine.collectAsStateWithLifecycle()

    val galleryPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            val video = context.contentResolver.getType(uri)?.startsWith("video/") == true
            if (video) onStageMedia(uri, MessageKind.VIDEO, "Selected video") else snapped = uri
        }
    }

    var camera by remember { mutableStateOf<Boolean?>(null) } // true: starts with video
    var showCreatePoll by remember { mutableStateOf(false) }

    // One number the person picks; needs no access to the rest of the contacts.
    val contactPicker = rememberLauncherForActivityResult(PickPhoneNumber) { uri ->
        if (uri != null) {
            val fields = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
            runCatching {
                context.contentResolver.query(uri, fields, null, null, null)?.use {
                    if (it.moveToFirst()) onSendContact(it.getString(0).orEmpty(), it.getString(1).orEmpty())
                }
            }
        }
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onStageMedia(uri, MessageKind.FILE, documentName(context, uri)) }

    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        if (grants.values.any { it }) onLocate()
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


    fun openDocument(message: Message) {
        val document = (message.content as? MessageContent.File)?.media ?: return
        val ref = document.ref ?: return
        onDownloadMedia(ref) { uri, _ ->
            val target = uri ?: return@onDownloadMedia
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(target, document.mimeType.ifBlank { "*/*" })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (_: ActivityNotFoundException) {
                onOpenMediaViewer(message) // No app opens it, but it can still be saved.
            }
        }
    }

    var askOnce by remember { mutableStateOf<Message?>(null) }
    // A file this phone never got, which the server no longer has.
    var expiredOf by remember { mutableStateOf<Message?>(null) }
    // Several picked messages: for me only, or (when all are mine) for everyone.
    var askDelete by remember { mutableStateOf<Set<MessageId>?>(null) }
    // The explanation is shown the first time only; after that a tap opens it.
    val hints = remember { context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE) }
    var showRelayIntro by remember(relay != null, uiState.summary?.id) {
        mutableStateOf(relay != null && !hints.getBoolean("relayIntroSeen", false))
    }
    if (showRelayIntro) {
        com.talkora.ui.relay.RelayIntroDialog(
            onDismiss = {
                hints.edit().putBoolean("relayIntroSeen", true).apply()
                showRelayIntro = false
            },
        )
    }
    var voiceOnce by remember { mutableStateOf(false) }
    var showDisappear by remember { mutableStateOf(false) }
    var showSchedule by remember { mutableStateOf(false) }
    var showScheduled by remember { mutableStateOf(false) }
    var shownInfo by remember { mutableStateOf<com.talkora.core.contracts.MessageInfo?>(null) }
    var confirmClear by remember { mutableStateOf<Boolean?>(null) }

    // 1-tap message translation & on-device voice-note transcription state (local to this open chat).
    val smartScope = rememberCoroutineScope()
    val translations = remember { androidx.compose.runtime.mutableStateMapOf<MessageId, TranslationResult>() }
    val translating = remember { androidx.compose.runtime.mutableStateMapOf<MessageId, Boolean>() }
    val transcripts = remember { androidx.compose.runtime.mutableStateMapOf<MessageId, String>() }
    val transcribing = remember { androidx.compose.runtime.mutableStateMapOf<MessageId, Boolean>() }

    fun translatableText(m: Message): String? = when (val c = m.content) {
        is MessageContent.Text -> if (RelayPoll.parse(c.text) != null) null else (StoryReplyCodec.parse(c.text)?.replyText ?: c.text).trim().takeIf { it.isNotEmpty() }
        is MessageContent.Image -> (StoryReplyCodec.parse(c.caption)?.replyText ?: c.caption).trim().takeIf { it.isNotEmpty() }
        is MessageContent.Video -> c.caption.trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    fun translateMessage(m: Message, targetLang: String? = null) {
        val text = translatableText(m) ?: return
        val lang = targetLang ?: MessageTranslator.defaultTargetFor(text)
        translating[m.id] = true
        smartScope.launch {
            val res = MessageTranslator.translate(text, lang)
            translating.remove(m.id)
            if (res != null) {
                translations[m.id] = res
            } else {
                android.widget.Toast.makeText(context, "Couldn't translate right now.", android.widget.Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun transcribeVoice(m: Message) {
        val ref = (m.content as? MessageContent.Voice)?.media?.ref ?: return
        if (transcribing[m.id] == true) return
        transcribing[m.id] = true
        onDownloadMedia(ref) { uri, err ->
            if (uri == null) {
                transcribing.remove(m.id)
                android.widget.Toast.makeText(context, err ?: "Couldn't load voice note.", android.widget.Toast.LENGTH_SHORT).show()
                return@onDownloadMedia
            }
            smartScope.launch {
                val res = VoiceTranscriber.transcribe(context, uri)
                transcribing.remove(m.id)
                res.onSuccess { transcripts[m.id] = it }
                    .onFailure {
                        android.widget.Toast.makeText(context, it.message ?: "Couldn't transcribe voice note.", android.widget.Toast.LENGTH_SHORT).show()
                    }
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
                val picked = uiState.page.messages.filter { it.id in uiState.selectedMessageIds }
                val one = picked.singleOrNull()
                val usable = { m: Message -> m.content !is MessageContent.Deleted && m.status != MessageStatus.SENDING && m.status != MessageStatus.FAILED }
                // Relay's own messages can be replied to, but not starred, forwarded or pinned: they only make sense in this chat.
                val passable = { m: Message -> usable(m) && m.content !is MessageContent.Official }
                val copyText = picked.reversed().mapNotNull { it.content.copyableText() }.joinToString("\n")
                MessageActionBar(
                    count = uiState.selectedMessageIds.size,
                    onClose = onClearSelection,
                    onReply = one?.takeIf { canCompose && usable(it) && uiState.summary?.accepted != false }?.let { m -> { onClearSelection(); onStartReply(m) } },
                    onTranslate = one?.takeIf { usable(it) && translatableText(it) != null }?.let { m -> { translateMessage(m); onClearSelection() } },
                    onEdit = one?.takeIf { canCompose && it.canEdit }?.let { m -> { onClearSelection(); onStartEdit(m) } },
                    onStar = one?.takeIf(passable)?.let { m -> { tools.star(m); onClearSelection() } },
                    starred = one?.starred == true,
                    onDelete = { askDelete = uiState.selectedMessageIds },
                    onForward = one?.takeIf { passable(it) && it.content.attachment()?.once != true && canPassOn(it.content.attachment()?.transfer) }
                        ?.let { m -> { onOpenForward(m) } },
                    menu = buildList {
                        if (one != null) {
                            if (usable(one) && translatableText(one) != null) {
                                add(MenuAction("Translate") { translateMessage(one); onClearSelection() })
                            }
                            if (one.fromMe && one.status != null && usable(one)) add(MenuAction("Info") { tools.info(one) { shownInfo = it }; onClearSelection() })
                            if (relay == null && usable(one) && uiState.summary?.let { it.accepted && it.otherAccepted } != false) {
                                val pinnedNow = uiState.summary?.pinnedMessage == one.id
                                add(MenuAction(if (pinnedNow) "Unpin" else "Pin") { tools.pin(if (pinnedNow) null else one.id); onClearSelection() })
                            }
                            one.content.attachment()?.takeIf { it.sticker }?.ref?.let { ref ->
                                add(MenuAction("Add to my stickers") {
                                    stickersVm.keep(ref) { ok ->
                                        android.widget.Toast.makeText(context, if (ok) "Added to your stickers" else "Could not add it", android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    onClearSelection()
                                })
                            }
                        }
                        if (copyText.isNotBlank()) add(MenuAction("Copy") { copyToClipboard(context, copyText); onClearSelection() })
                        if (one != null && !one.fromMe && relay == null) add(MenuAction("Report", danger = true) { reportMessageId = one.id; reportUserId = one.senderId; showReportDialog = true; onClearSelection() })
                    },
                )
            } else if (search.open) {
                ChatSearchBar(search, tools::find, tools::closeSearch)
            } else {
                ConversationHeader(
                    title = peerName,
                    photo = peerPhoto,
                    presence = uiState.peerPresence,
                    isTyping = uiState.typingUsers.isNotEmpty(),
                    members = group?.members?.size,
                    onBack = onBack,
                    onTitleClick = onOpenDetails,
                    onAudioCall = { requestCall(video = false) },
                    onVideoCall = { requestCall(video = true) },
                    menuExpanded = headerMenuExpanded,
                    onMenuToggle = { headerMenuExpanded = it },
                    canCall = relay == null && group == null && canCompose && uiState.summary?.let { it.accepted && it.otherAccepted } != false,
                    canTakePhoto = canCompose && uiState.summary?.let { it.accepted && it.otherAccepted } != false,
                    official = relay != null,
                    peer = uiState.summary?.otherUser,
                    onOpenTheme = onOpenTheme,
                    onOpenDetails = onOpenDetails,
                    onCameraCapture = { camera = false },
                    onSearch = tools::openSearch,
                    onDisappearing = { showDisappear = true },
                    onClear = { confirmClear = false },
                    onDelete = { confirmClear = true },
                    chatLocked = chatLocked,
                    onToggleLock = {
                        unlockWithPhone(context, if (chatLocked) "Unlock this chat" else "Lock this chat") { why ->
                            if (why == null) {
                                tools.setLocked(!chatLocked)
                                AppLockState.chatsOpen.value = true
                                android.widget.Toast.makeText(
                                    context, if (chatLocked) "Chat unlocked" else "Chat locked. Find it under Locked chats.", android.widget.Toast.LENGTH_LONG,
                                ).show()
                            } else if (why.isNotBlank()) {
                                android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    onTogglePin = onTogglePin,
                    onToggleMute = onToggleMute,
                    onReport = {
                        reportMessageId = null
                        reportUserId = null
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

            if (relay != null && !search.open && !selectionMode) {
                relay.info?.pinned?.let { id ->
                    val preview = uiState.page.messages.firstOrNull { it.id == id }?.content?.previewSummary() ?: "Tap to see it"
                    com.talkora.ui.relay.RelayPinnedBar(preview) { jumpTo = id }
                }
            }
            if (codeChanged && !search.open && !selectionMode) {
                CodeChangedBar(peerName.ifBlank { "Their" }, onVerify = onVerifyCode, onOk = onCodeSeen)
            }
            if (!search.open && !selectionMode) {
                val pinned = uiState.summary?.pinnedMessage
                PinnedBar(
                    text = pinned?.let { id -> uiState.page.messages.firstOrNull { it.id == id }?.content?.previewSummary() ?: "Tap to see it" },
                    onOpen = { jumpTo = pinned },
                    onUnpin = { tools.pin(null) },
                )
            }
            // Message list + floating attachment & composer area
            if (search.open) {
                ChatSearchResults(
                    search, myName, peerName,
                    onPick = { found ->
                        tools.closeSearch()
                        jumpTo = found.id
                    },
                    modifier = Modifier.weight(1f),
                )
            } else Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                Crossfade(look?.background ?: ChatBackdrops.DEFAULT, animationSpec = tween(320), label = "backdrop") {
                    ChatBackdropView(it, Modifier.fillMaxSize())
                }
                if (uiState.page.messages.isEmpty() && !uiState.page.loadingMore && uiState.loaded) {
                    TalkoraEmptyState(
                        icon = TalkoraIcons.ChatBubble,
                        title = "Start the conversation",
                        subtitle = "Say hello to $peerName.",
                    )
                } else androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * textScale),
                ) {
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
                                    placementSpec = tween(200, easing = TalkoraMotion.EaseOut),
                                    fadeOutSpec = tween(TalkoraMotion.FAST_MS),
                                ),
                            ) {
                                if (showDateDivider) {
                                    DateSeparator(message.sentAt.formatDateDivider())
                                }
                                val isNew = remember(message.id) { settled && index <= 2 && message.id !in seen }
                                SideEffect { seen += message.id }
                                SwipeToReply(
                                    enabled = canCompose && !selectionMode && uiState.summary?.accepted != false && message.content !is MessageContent.Deleted &&
                                        message.status != MessageStatus.FAILED && message.status != MessageStatus.SENDING,
                                    onReply = { onStartReply(message) },
                                ) {
                                val flash by animateColorAsState(
                                    if (message.id == flashId) colors.accent.copy(alpha = 0.16f) else Color.Transparent, tween(400), label = "flash",
                                )
                                Box(
                                    Modifier.background(flash).bounceIn(isNew, message.fromMe)
                                        .onGloballyPositioned { if (message.id == reactingTo) reactAnchor = it.boundsInWindow() },
                                ) {
                                MessageItemRow(
                                    message = message,
                                    onceVoiceId = uiState.onceVoiceId,
                                    myUserId = uiState.myUserId,
                                    senderName = if (message.fromMe) myName else message.senderName ?: peerName,
                                    senderPhoto = if (message.fromMe) myPhoto else if (group != null) null else peerPhoto,
                                    showAvatar = showAvatar,
                                    groupSender = message.senderName?.takeIf {
                                        group != null && (older == null || older.senderId != message.senderId || older.content is MessageContent.System ||
                                            older.sentAt.localDate() != message.sentAt.localDate())
                                    },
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
                                        else {
                                            onToggleSelect(message.id)
                                            if (message.content !is MessageContent.Deleted && message.status != MessageStatus.SENDING) reactingTo = message.id
                                        }
                                    },
                                    onDoubleClick = if (!selectionMode && canCompose && message.content !is MessageContent.Deleted && message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED) {
                                        { onReact(message, "❤️") }
                                    } else null,
                                    onMediaClick = {
                                        val attached = message.content.attachment()
                                        when {
                                            message.content is MessageContent.Location -> (message.content as MessageContent.Location).place.let { p ->
                                                val label = android.net.Uri.encode(p.address ?: "Shared location")
                                                runCatching {
                                                    context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("geo:${p.latitude},${p.longitude}?q=${p.latitude},${p.longitude}($label)")))
                                                }.onFailure {
                                                    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://www.google.com/maps/search/?api=1&query=${p.latitude},${p.longitude}"))) }
                                                }
                                            }
                                            attached?.transfer == TransferState.Expired -> expiredOf = message
                                            message.content is MessageContent.File -> openDocument(message)
                                            message.content is MessageContent.Gif -> touchedId = if (touchedId == message.id) null else message.id
                                            attached?.once == true -> if (hints.getBoolean("onceExplained", false)) onOpenOnce(message) else askOnce = message
                                            attached?.sticker == true -> touchedId = if (touchedId == message.id) null else message.id
                                            // Not on this phone yet: the first tap downloads it, the next one opens it.
                                            (message.content is MessageContent.Image || message.content is MessageContent.Video) &&
                                                mediaTap(attached?.transfer) == MediaTap.Download -> attached?.ref?.let { ref -> onDownloadMedia(ref) { _, _ -> } }
                                            mediaTap(attached?.transfer) == MediaTap.Wait -> Unit
                                            else -> onOpenMediaViewer(message)
                                        }
                                    },
                                    onVoiceToggle = { ref ->
                                        if (message.content.attachment()?.transfer == TransferState.Expired) expiredOf = message
                                        else onToggleVoicePlay(message.id, ref)
                                    },
                                    onVoiceSeek = onSeekVoice,
                                    onSpeedCycle = onCycleSpeed,
                                    // Who reacted; one's own can be removed there.
                                    onReactionClick = { _ -> reactionsOf = message },
                                    onPollVote = { optionKey ->
                                        if (canCompose && message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED) {
                                            onReact(message, optionKey)
                                        }
                                    },
                                    onRetryClick = { onRetry(message.id) },
                                    onCancelSendClick = { onCancelSend(message.id) },
                                    onCallBackClick = { video -> if (canCompose && relay == null && group == null) requestCall(video) },
                                    relay = relay,
                                    latest = index == 0,
                                    smart = run {
                                        val tr = translations[message.id]
                                        val trBusy = translating[message.id] == true
                                        val tc = transcripts[message.id]
                                        val tcBusy = transcribing[message.id] == true
                                        val isVoice = message.content is MessageContent.Voice && (message.content as MessageContent.Voice).media.ref != null
                                        if (tr != null || trBusy || tc != null || tcBusy || isVoice) {
                                            MessageSmartState(
                                                translation = tr,
                                                translating = trBusy,
                                                onChangeTranslationLang = { lang -> translateMessage(message, lang) },
                                                onDismissTranslation = { translations.remove(message.id) },
                                                transcript = tc,
                                                transcribing = tcBusy,
                                                onTranscribeVoice = if (isVoice) { { transcribeVoice(message) } } else null,
                                                onDismissTranscript = { transcripts.remove(message.id) },
                                            )
                                        } else null
                                    },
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
                                            "Replying to ${if (activeReply?.fromMe == true) "yourself" else activeReply?.senderName?.ifBlank { null } ?: peerName}"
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
                    val canAttach = features.media && uiState.summary?.otherAccepted != false && uiState.editingMessage == null
                    // Blocked notice OR normal attachment strip + composer
                    if (group?.left == true) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = colors.surfaceSubtle,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = "You're no longer in this group. You can still read what was sent before.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    } else if (summary != null && !summary.accepted) {
                        RequestBar(peerName, onAcceptRequest, onDeclineRequest, onBlockRequest)
                    } else if (!uiState.isBlocked && friendKnown && friendState != com.talkora.core.contracts.FriendState.FRIEND) {
                        NotFriendsBar(peerName, friendState, onAddFriend)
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

                        val openReceiptReq = relay?.info?.request?.takeIf {
                            it.status in setOf("awaiting_payment", "needs_more")
                        }
                        if (openReceiptReq != null) {
                            Surface(
                                onClick = { relay.onAction(com.talkora.ui.relay.RelayAction.UploadReceipt(openReceiptReq.id)) },
                                shape = RoundedCornerShape(16.dp),
                                color = colors.accentSoft,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(TalkoraIcons.Image, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                                    Text(
                                        text = "Upload payment screenshot / receipt",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.accent,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                        if (scheduledItems.isNotEmpty()) {
                            Surface(
                                onClick = { showScheduled = true },
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceElevated.copy(alpha = 0.95f),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            ) {
                                Row(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(TalkoraIcons.Clock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        if (scheduledItems.size == 1) "1 scheduled message" else "${scheduledItems.size} scheduled messages",
                                        style = MaterialTheme.typography.labelMedium, color = colors.textPrimary,
                                    )
                                }
                            }
                        }
                        uiState.linkPreview?.let { LinkPreviewDraft(it, onDismissLinkPreview) }
                        val mentionQuery = remember(uiState.draftText, uiState.groupMembers) {
                            if (uiState.groupMembers.isNotEmpty()) activeMentionQuery(uiState.draftText) else null
                        }
                        if (mentionQuery != null) {
                            MentionPickerBar(
                                members = uiState.groupMembers,
                                query = mentionQuery,
                                onPick = { picked -> onDraftChange(insertMention(uiState.draftText, picked.username)) },
                            )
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
                                    VoiceRecorderPanel(
                                        state = rec,
                                        once = voiceOnce,
                                        onOnce = { voiceOnce = !voiceOnce },
                                        onCancel = { voiceOnce = false; onCancelRecording() },
                                        onPauseResume = if (rec.paused) onResumeRecording else onPauseRecording,
                                        onSend = { onSendVoiceNow(voiceOnce); voiceOnce = false },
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
                                        panel = panel,
                                        canAttach = canAttach,
                                        onPanel = { panel = it },
                                        onCamera = { camera = false },
                                        onMic = if (relay == null && features.voice && canAttach) ({ requestVoiceRecord() }) else null,
                                        onSchedule = if (relay == null && canAttach && uiState.editingMessage == null) ({ showSchedule = true }) else null,
                                    )
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = panel == ComposerPanel.STICKERS && canAttach,
                            enter = expandVertically(Bounce.soft()) + fadeIn(tween(140)),
                            exit = shrinkVertically(tween(160, easing = TalkoraMotion.EaseOut)) + fadeOut(tween(110)),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(26.dp),
                                color = colors.surfaceSubtle,
                                modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 8.dp),
                            ) {
                                StickerPanel(
                                    mine = myStickers,
                                    onSticker = onSendSticker,
                                    onEmoji = { stickersVm.emoji(it, onSendSticker) },
                                    onCreate = { stickersVm.add(it) { android.widget.Toast.makeText(context, "That picture could not be used.", android.widget.Toast.LENGTH_SHORT).show() } },
                                    onRemove = stickersVm::remove,
                                    onGif = onSendGif,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Quick reactions above the one picked message.
    val reacting = reactingTo?.let { id -> uiState.page.messages.firstOrNull { it.id == id } }
    val anchor = reactAnchor
    if (reacting != null && anchor != null) {
        val myReactions = uiState.myUserId?.let { me -> reacting.reactions.filterValues { me in it }.keys }.orEmpty()
        ReactionStrip(
            anchor = anchor, alignEnd = reacting.fromMe, mine = myReactions,
            onPick = { emoji -> onReact(reacting, emoji); onClearSelection() },
            onMore = { moreReactions = reacting; reactingTo = null },
        )
    }
    moreReactions?.let { m ->
        MoreReactionsSheet(onPick = { emoji -> onReact(m, emoji); moreReactions = null; onClearSelection() }, onDismiss = { moreReactions = null })
    }
    reactionsOf?.let { m ->
        val fresh = uiState.page.messages.firstOrNull { it.id == m.id } ?: m
        val knownNames = remember(uiState.page.messages) {
            uiState.page.messages.mapNotNull { msg ->
                val name = msg.senderName?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                msg.senderId to name
            }.toMap()
        }
        ReactionsSheet(
            message = fresh,
            me = uiState.myUserId,
            nameOf = { uid ->
                if (group == null) peerName.ifBlank { "Contact" }
                else knownNames[uid] ?: "Member"
            },
            onRemove = { emoji -> onReact(fresh, emoji) },
            onDismiss = { reactionsOf = null },
        )
    }

    // Context action sheet on message long-press (kept for reference; long-press now picks the message instead)
    contextMenuMessage?.let { msg ->
        val textContent = msg.content.copyableText()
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
            onForward = if (msg.content is MessageContent.Official || msg.content.attachment()?.once == true || !canPassOn(msg.content.attachment()?.transfer)) null else ({ onOpenForward(msg) }),
            onKeepSticker = msg.content.attachment()?.takeIf { it.sticker }?.ref?.let { ref ->
                {
                    stickersVm.keep(ref) { ok ->
                        android.widget.Toast.makeText(context, if (ok) "Added to your stickers" else "Could not add it", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onSelect = { onToggleSelect(msg.id) },
            starred = msg.starred,
            onInfo = if (msg.fromMe && msg.status != null && msg.status != MessageStatus.SENDING && msg.status != MessageStatus.FAILED && msg.content !is MessageContent.Deleted) {
                { tools.info(msg) { shownInfo = it } }
            } else null,
            onStar = if (msg.content !is MessageContent.Deleted && msg.content !is MessageContent.Official && msg.status != MessageStatus.SENDING && msg.status != MessageStatus.FAILED) {
                { tools.star(msg) }
            } else null,
            pinned = uiState.summary?.pinnedMessage == msg.id,
            onPin = if (relay == null && msg.content !is MessageContent.Deleted && msg.status != MessageStatus.SENDING && msg.status != MessageStatus.FAILED &&
                uiState.summary?.let { it.accepted && it.otherAccepted } != false
            ) {
                { tools.pin(if (uiState.summary?.pinnedMessage == msg.id) null else msg.id) }
            } else null,
            onDeleteForMe = { onDeleteForMe(listOf(msg.id)) },
            onDeleteForEveryone = if (msg.canDeleteForEveryone) {
                { onDeleteForEveryone(msg.id) }
            } else null,
            onReport = if (!msg.fromMe && msg.content !is MessageContent.Official) {
                {
                    reportMessageId = msg.id
                    reportUserId = msg.senderId
                    showReportDialog = true
                }
            } else null,
        )
    }

    if (uiState.forwardingMessage != null) {
        ForwardMessageSheet(
            conversations = uiState.allConversations.filter { it.otherUser?.isRelay != true },
            onDismiss = onDismissForward,
            onForward = onForwardTo,
        )
    }

    if (uiState.pendingMedia.isNotEmpty()) {
        MediaPreSendPreviewDialog(
            drafts = uiState.pendingMedia,
            to = peerName,
            onRemove = onUnstage,
            onDismiss = onDismissPendingMedia,
            onSend = onSendPendingMedia,
            onEdited = onReplaceDraft,
        )
    }

    if (panel == ComposerPanel.ATTACH) {
        AttachSheet(
            choices = {
                                AttachPanel(
                                    onGallery = {
                                        panel = ComposerPanel.NONE
                                        galleryPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                    },
                                    onCamera = { panel = ComposerPanel.NONE; camera = false },
                                    onVideo = { panel = ComposerPanel.NONE; camera = true },
                                    onDocument = { panel = ComposerPanel.NONE; filePicker.launch(arrayOf("*/*")) },
                                    onAudio = { panel = ComposerPanel.NONE; filePicker.launch(arrayOf("audio/*")) },
                                    onContact = { panel = ComposerPanel.NONE; runCatching { contactPicker.launch(null) } },
                                    onLocation = {
                                        panel = ComposerPanel.NONE
                                        val ok = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                                            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                        if (ok) onLocate() else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                    },
                                    onPoll = {
                                        panel = ComposerPanel.NONE
                                        showCreatePoll = true
                                    },
                                )
            },
            onDismiss = { panel = ComposerPanel.NONE },
            onSend = { chosen, caption, hd, once ->
                panel = ComposerPanel.NONE
                onStageAll(chosen.map { PendingMediaDraft(it.uri, it.kind, "") })
                onSendPendingMedia(caption, hd, once)
            },
        )
    }
    if (showCreatePoll) {
        CreatePollSheet(
            onDismiss = { showCreatePoll = false },
            onCreate = { q, opts ->
                showCreatePoll = false
                onSendPoll(q, opts)
            },
        )
    }
    camera?.let { video ->
        CameraScreen(
            newFile = onCreateCaptureUri,
            startWithVideo = video,
            onClose = { camera = null },
            onCaptured = { uri, kind ->
                camera = null
                // A photo opens with the editing tools and caption at hand, as WhatsApp does; a video gets the preview.
                if (kind == MessageKind.IMAGE) snapped = uri else onStageMedia(uri, kind, "")
            },
        )
    }
    snapped?.let { photo ->
        com.talkora.ui.capture.PhotoEditor(
            source = photo,
            onDone = {},
            onCancel = { snapped = null },
            sending = com.talkora.ui.capture.SendOptions { uri, caption, hd, once ->
                snapped = null
                onStageAll(listOf(PendingMediaDraft(uri, MessageKind.IMAGE, "")))
                onSendPendingMedia(caption, hd, once)
            },
        )
    }

    askDelete?.let { ids ->
        val picked = uiState.page.messages.filter { it.id in ids }
        val canUnsend = picked.isNotEmpty() && picked.all { it.canDeleteForEveryone }
        AlertDialog(
            onDismissRequest = { askDelete = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (ids.size == 1) "Delete message?" else "Delete ${ids.size} messages?", color = colors.textPrimary) },
            text = {
                Column {
                    if (canUnsend) {
                        TextButton(onClick = { askDelete = null; ids.forEach(onDeleteForEveryone) }, modifier = Modifier.fillMaxWidth()) {
                            Text("Delete for everyone", color = colors.destructive, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
                        }
                    }
                    TextButton(onClick = { askDelete = null; onDeleteForMe(ids) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Delete for me", color = colors.destructive, fontWeight = FontWeight.SemiBold, modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { askDelete = null }, modifier = Modifier.fillMaxWidth()) {
                        Text("Cancel", color = colors.textSecondary, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {},
        )
    }

    expiredOf?.let { message ->
        AlertDialog(
            onDismissRequest = { expiredOf = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Expired", color = colors.textPrimary) },
            text = { Text(expiredExplanation(kindOf(message.content), message.senderName?.ifBlank { null } ?: peerName, message.fromMe), color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { expiredOf = null }) { Text("OK", color = colors.accent, fontWeight = FontWeight.SemiBold) } },
        )
    }

    askOnce?.let { message ->
        // Seen once is enough, whichever button is pressed.
        LaunchedEffect(Unit) { hints.edit().putBoolean("onceExplained", true).apply() }
        AlertDialog(
            onDismissRequest = { if (!uiState.openingOnce) askOnce = null },
            containerColor = colors.surfaceElevated,
            title = { Text("View once", color = colors.textPrimary) },
            text = { Text("You can open this a single time. After you close it, it is gone for both of you.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(enabled = !uiState.openingOnce, onClick = { onOpenOnce(message) }) {
                    if (uiState.openingOnce) CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    else Text("Open", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { askOnce = null }) { Text("Not now", color = colors.textSecondary) } },
        )
    }
    LaunchedEffect(uiState.openedOnce, uiState.error) { if (uiState.openedOnce != null || uiState.error != null) askOnce = null }
    // Opened straight away (no explanation): still show that it is coming.
    if (uiState.openingOnce && askOnce == null) {
        androidx.compose.ui.window.Dialog(onDismissRequest = {}) {
            Box(Modifier.size(72.dp).clip(RoundedCornerShape(18.dp)).background(colors.surfaceElevated), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
            }
        }
    }
    uiState.openedOnce?.takeIf { !it.voice }?.let { OnceViewer(it, onCloseOnce) }

    LaunchedEffect(uiState.page.messages.firstOrNull()?.id) { tools.refreshScheduled() }
    if (showSchedule) {
        ScheduleDialog(onDismiss = { showSchedule = false }) { at ->
            tools.schedule(uiState.draftText.trim(), at) {
                showSchedule = false
                onDraftChange("")
            }
        }
    }
    if (showScheduled) ScheduledSheet(scheduledItems, onCancel = tools::cancelScheduled, onDismiss = { showScheduled = false })
    shownInfo?.let { MessageInfoDialog(it) { shownInfo = null } }
    confirmClear?.let { remove ->
        val keepCopy = if (group != null) "Other members keep their copy." else "$peerName keeps their copy."
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (remove) "Delete this chat?" else "Clear this chat?", color = colors.textPrimary) },
            text = {
                Text(
                    if (remove) "Its messages and the chat leave your list, on all your phones. $keepCopy A new message brings the chat back."
                    else "All messages here are removed for you, on all your phones. $keepCopy",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = null
                    onClearChat(remove)
                }) { Text(if (remove) "Delete chat" else "Clear chat", color = colors.destructive, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    if (uiState.locating) {
        AlertDialog(
            onDismissRequest = onCancelLocate,
            containerColor = colors.surfaceElevated,
            title = { Text("Finding where you are", color = colors.textPrimary) },
            text = { Row(verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp)); Spacer(Modifier.width(14.dp)); Text("This can take a few seconds.", color = colors.textSecondary) } },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onCancelLocate) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    uiState.pendingPlace?.let { place ->
        AlertDialog(
            onDismissRequest = onCancelPlace,
            containerColor = colors.surfaceElevated,
            title = { Text("Send your location?", color = colors.textPrimary) },
            text = {
                Column {
                    Text(place.address ?: "Your current location", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        "%.5f, %.5f".format(java.util.Locale.US, place.latitude, place.longitude) + (place.accuracyMeters?.let { "  \u00B7 within $it m" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("$peerName sees this place once. It does not follow you.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            },
            confirmButton = { TextButton(onClick = onSendPlace) { Text("Send", color = colors.accent, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = onCancelPlace) { Text("Cancel", color = colors.textSecondary) } },
        )
    }

    if (showDisappear) {
        val current = uiState.summary?.disappearSeconds
        AlertDialog(
            onDismissRequest = { showDisappear = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Disappearing messages", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        "New messages in this chat disappear for both of you after the time you choose. Messages already sent stay.",
                        style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    listOf(86_400 to "24 hours", 604_800 to "7 days", 7_776_000 to "90 days", null to "Off").forEach { (seconds, label) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                showDisappear = false
                                if (seconds != current) onSetDisappearing(seconds)
                            }.padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            androidx.compose.material3.RadioButton(
                                selected = seconds == current, onClick = null,
                                colors = androidx.compose.material3.RadioButtonDefaults.colors(selectedColor = colors.accent),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(label, color = colors.textPrimary, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showDisappear = false }) { Text("Close", color = colors.accent) } },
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
            onSubmit = { reason -> onReport(reportMessageId, reason, reportUserId) },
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
            is PendingPermission.Call -> PermissionRationaleDialog(
                icon = if (pending.video) TalkoraIcons.Video else TalkoraIcons.Phone,
                title = if (pending.video) "Camera & microphone" else "Microphone access",
                message = if (pending.video) {
                    "Relay needs camera and microphone permissions to place a video call."
                } else {
                    "Relay needs microphone permission to place an audio call."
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
    data class Call(val video: Boolean) : PendingPermission
}

@Composable
private fun ConversationHeader(
    title: String,
    presence: Presence,
    isTyping: Boolean,
    photo: com.talkora.core.contracts.MediaRef?,
    onBack: () -> Unit,
    onTitleClick: () -> Unit,
    /** Set for a group: how many are in it. */
    members: Int? = null,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
    menuExpanded: Boolean,
    onMenuToggle: (Boolean) -> Unit,
    canCall: Boolean,
    canTakePhoto: Boolean,
    onOpenTheme: () -> Unit,
    onOpenDetails: () -> Unit,
    onCameraCapture: () -> Unit,
    onSearch: () -> Unit,
    onDisappearing: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit,
    chatLocked: Boolean,
    onToggleLock: () -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onReport: () -> Unit,
    /** The chat with Relay: no calls, timer, reporting or deleting. */
    official: Boolean = false,
    peer: com.talkora.core.contracts.UserId? = null,
) {
    val colors = TalkoraTheme.colors
    val subtitle = when {
        official -> "Official account"
        isTyping -> "Typing..."
        members != null -> "$members members"
        else -> presence.formatLabel()
    }
    val isOnline = !official && (isTyping || presence is Presence.Online)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderIcon(TalkoraIcons.Back, "Back", onBack)
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClick = onTitleClick)
                .padding(vertical = 2.dp, horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
        TalkoraAvatar(name = title, photo = photo, size = 40.dp)
        Spacer(Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.Start,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (members == null) com.talkora.ui.relay.NameBadge(peer, 15.dp, Modifier.padding(start = 5.dp))
            }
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
                            official -> colors.textSecondary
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
        }
        Row {
            if (LocalFeatures.current.calls && canCall) {
                HeaderIcon(TalkoraIcons.Video, "Video call", onVideoCall)
                HeaderIcon(TalkoraIcons.Phone, "Audio call", onAudioCall)
            }
            Box {
                HeaderIcon(TalkoraIcons.MoreVertical, "Conversation options") { onMenuToggle(true) }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { onMenuToggle(false) },
                    containerColor = colors.surfaceElevated,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    DropdownMenuItem(
                        text = { Text(if (!official && LocalFeatures.current.media) "Details & shared media" else "Details", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.PersonCircle, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onOpenDetails() },
                    )
                    DropdownMenuItem(
                        text = { Text("Search", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Search, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onSearch() },
                    )
                    if (!official) DropdownMenuItem(
                        text = { Text("Disappearing messages", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Clock, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onDisappearing() },
                    )
                    DropdownMenuItem(
                        text = { Text("Theme & background", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Image, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onOpenTheme() },
                    )
                    if (LocalFeatures.current.media && canTakePhoto) DropdownMenuItem(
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
                        text = { Text(if (chatLocked) "Unlock chat" else "Lock chat", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Lock, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onToggleLock() },
                    )
                    DropdownMenuItem(
                        text = { Text("Clear chat", color = colors.textPrimary) },
                        leadingIcon = { Icon(TalkoraIcons.Refresh, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onClear() },
                    )
                    if (!official) DropdownMenuItem(
                        text = { Text("Delete chat", color = colors.destructive) },
                        leadingIcon = { Icon(TalkoraIcons.Trash, null, tint = colors.destructive, modifier = Modifier.size(18.dp)) },
                        onClick = { onMenuToggle(false); onDelete() },
                    )
                    if (members == null && !official) DropdownMenuItem(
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
            color = TalkoraTheme.colors.textSecondary,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(TalkoraTheme.colors.surfaceElevated.copy(alpha = 0.92f))
                .padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

private fun MessageContent.copyableText(): String? = when (this) {
    is MessageContent.Text -> text
    is MessageContent.Official -> listOfNotNull(
        message.title?.takeIf { it.isNotBlank() },
        message.text.takeIf { it.isNotBlank() },
    ).joinToString("\n").takeIf { it.isNotBlank() }
    else -> null
}

private fun MessageContent.attachment(): Attachment? = when (this) {
    is MessageContent.Image -> media
    is MessageContent.Video -> media
    is MessageContent.File -> media
    is MessageContent.Voice -> media
    else -> null
}

private object PickPhoneNumber : ActivityResultContract<Void?, Uri?>() {
    override fun createIntent(context: Context, input: Void?) =
        Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = intent?.data.takeIf { resultCode == Activity.RESULT_OK }
}

private fun documentName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: "Document"

/** Instead of the composer, until a new person is answered. */
/** Only friends can write; this says where the two stand and offers the next step. */
@Composable
private fun NotFriendsBar(name: String, state: com.talkora.core.contracts.FriendState?, onAdd: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = colors.surfaceElevated,
        shadowElevation = 6.dp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Row(Modifier.padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    com.talkora.core.contracts.FriendState.OUTGOING -> "Friend request sent. You can write once $name accepts."
                    com.talkora.core.contracts.FriendState.INCOMING -> "$name wants to be your friend."
                    else -> "You and $name are not friends. Add them to chat and call."
                },
                style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f),
            )
            if (state != com.talkora.core.contracts.FriendState.OUTGOING) {
                Spacer(Modifier.width(10.dp))
                ChoiceButton(
                    if (state == com.talkora.core.contracts.FriendState.INCOMING) "Accept" else "Add friend",
                    colors.accent, colors.onAccent, Modifier, onAdd,
                )
            }
        }
    }
}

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
    panel: ComposerPanel,
    canAttach: Boolean,
    onPanel: (ComposerPanel) -> Unit,
    onCamera: () -> Unit,
    onMic: (() -> Unit)? = null,
    onSchedule: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    fun toggle(wanted: ComposerPanel) {
        if (panel == wanted) {
            onPanel(ComposerPanel.NONE)
            focus.requestFocus()
        } else {
            // The panel takes the keyboard's place.
            focusManager.clearFocus()
            keyboard?.hide()
            onPanel(wanted)
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier.weight(1f),
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                if (canAttach) ComposerIcon(
                    TalkoraIcons.Sticker, "Stickers", panel == ComposerPanel.STICKERS, Modifier.padding(start = 4.dp),
                ) { toggle(ComposerPanel.STICKERS) } else Spacer(Modifier.width(18.dp))
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 15.dp, horizontal = 2.dp),
                ) {
                    if (draftText.isEmpty()) {
                        Text(
                            text = "Message",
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { if (it.isFocused) onPanel(ComposerPanel.NONE) },
                    )
                }
                if (canAttach) {
                    ComposerIcon(TalkoraIcons.Paperclip, "Attach", panel == ComposerPanel.ATTACH) { toggle(ComposerPanel.ATTACH) }
                    AnimatedVisibility(
                        draftText.isEmpty(),
                        enter = expandHorizontally(Bounce.soft()) + fadeIn(), exit = shrinkHorizontally() + fadeOut(tween(90)),
                    ) {
                        ComposerIcon(TalkoraIcons.Camera, "Camera", false, Modifier.padding(end = 4.dp), onCamera)
                    }
                }
            }
        }

        val sendInteraction = remember { MutableInteractionSource() }
        val fly = remember { Animatable(0f) }
        val scope = rememberCoroutineScope()
        val reduced = rememberReducedMotion()
        val mic = draftText.isBlank() && onMic != null
        val ready by animateFloatAsState(if (draftText.isNotBlank() || mic) 1f else 0.94f, tween(140), label = "sendReady")
        val sendColor by animateColorAsState(
            targetValue = if (draftText.isNotBlank() || mic) colors.accent else colors.accent.copy(alpha = 0.45f),
            animationSpec = tween(160),
            label = "sendColor",
        )
        Surface(
            shape = CircleShape,
            color = sendColor,
            modifier = Modifier
                .pressScale(sendInteraction, pressedScale = 0.86f)
                .graphicsLayer { scaleX = ready; scaleY = ready }
                .size(52.dp)
                .clip(CircleShape)
                .combinedClickable(
                    interactionSource = sendInteraction,
                    indication = null,
                    enabled = draftText.isNotBlank() || mic,
                    onLongClick = if (!mic && onSchedule != null) onSchedule else null,
                    onLongClickLabel = "Schedule",
                ) {
                if (mic) {
                    onMic?.invoke()
                    return@combinedClickable
                }
                onSend()
                },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (mic) TalkoraIcons.Mic else TalkoraIcons.Send,
                    contentDescription = if (mic) "Record voice message" else "Send message",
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
private fun ComposerIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(width = 44.dp, height = 52.dp)
            .pressScale(interaction, 0.82f)
            .clip(CircleShape)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon, contentDescription = label, tint = if (active) colors.accent else colors.textSecondary,
            modifier = Modifier.size(24.dp).popOn(active, from = 0.7f, onFirst = false),
        )
    }
}

/**
 * While recording, as WhatsApp lays it out: the time and the moving bars with view once on top; delete, a wide
 * pause (or resume) button and send below.
 */
@Composable
private fun VoiceRecorderPanel(
    state: RecorderState.Recording,
    once: Boolean,
    onOnce: () -> Unit,
    onCancel: () -> Unit,
    onPauseResume: () -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = colors.surfaceElevated,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    formatDurationMs(state.elapsedMs),
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (state.paused) colors.textSecondary else colors.textPrimary,
                )
                Spacer(Modifier.weight(0.25f))
                LiveVoiceBars(
                    state.levels, if (state.paused) colors.textSecondary else colors.textPrimary.copy(alpha = 0.7f),
                    colors.textSecondary.copy(alpha = 0.45f), Modifier.weight(0.75f).height(40.dp),
                )
                Spacer(Modifier.width(12.dp))
                Surface(
                    onClick = onOnce,
                    shape = CircleShape,
                    color = if (once) colors.accent else Color.Transparent,
                    modifier = Modifier.size(42.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            TalkoraIcons.Once, contentDescription = if (once) "Play once: on" else "Play once: off",
                            tint = if (once) colors.onAccent else colors.textPrimary, modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(onClick = onCancel, shape = CircleShape, color = colors.destructiveSoft, modifier = Modifier.size(58.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Trash, contentDescription = "Delete recording", tint = colors.destructive, modifier = Modifier.size(26.dp))
                    }
                }
                Surface(
                    onClick = onPauseResume,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.weight(1f).height(58.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            if (state.paused) TalkoraIcons.Mic else TalkoraIcons.Pause, contentDescription = null,
                            tint = if (state.paused) colors.destructive else colors.textPrimary, modifier = Modifier.size(24.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            if (state.paused) "Resume" else "Pause", style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                        )
                    }
                }
                Surface(onClick = onSend, shape = CircleShape, color = colors.accent, modifier = Modifier.size(58.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Send, contentDescription = "Send voice message", tint = colors.onAccent, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

/** The newest loudness on the right; dots where nothing has been said yet. */
@Composable
private fun LiveVoiceBars(levels: List<Float>, color: Color, empty: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val slot = 5.dp.toPx()
        val barW = 2.5.dp.toPx()
        val count = (size.width / slot).toInt().coerceAtLeast(1)
        val shown = levels.takeLast(count)
        val start = count - shown.size
        for (i in 0 until count) {
            val x = i * slot + (slot - barW) / 2f
            val level = if (i >= start) shown[i - start] else null
            if (level == null) {
                drawCircle(empty, barW / 2f, androidx.compose.ui.geometry.Offset(x + barW / 2f, size.height / 2f))
            } else {
                val h = (size.height * level).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color, androidx.compose.ui.geometry.Offset(x, (size.height - h) / 2f), androidx.compose.ui.geometry.Size(barW, h),
                    androidx.compose.ui.geometry.CornerRadius(barW / 2f, barW / 2f),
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
                    iconTint = colors.onAccent,
                    onClick = onTogglePreview,
                    size = 40.dp,
                    iconSize = 18.dp,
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
                    tint = colors.onAccent,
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

@Composable
private fun HeaderIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TalkoraTheme.colors.textPrimary, modifier = Modifier.size(22.dp))
    }
}
