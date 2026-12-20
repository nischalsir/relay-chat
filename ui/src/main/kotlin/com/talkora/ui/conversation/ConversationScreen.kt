package com.talkora.ui.conversation

import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.layout.onGloballyPositioned
import kotlinx.coroutines.flow.first
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.positionInRoot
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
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
@androidx.compose.runtime.Immutable
data class ConversationExtras(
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
    /** Share where I am for this many minutes, following me. */
    val onSendLivePlace: (Int) -> Unit = {},
    val onCancelPlace: () -> Unit = {},
    val onSendPoll: (String, List<String>) -> Unit = { _, _ -> },
    val onDismissLinkPreview: () -> Unit = {},
    val onClearChat: (Boolean) -> Unit = {},
    val textScale: Float = 1f,
    val codeChanged: Boolean = false,
    val onVerifyCode: () -> Unit = {},
    val onCodeSeen: () -> Unit = {},
    val relay: com.talkora.ui.relay.RelayChatHooks? = null,
    val onTranslateMessage: (MessageId, String, String) -> Unit = { _, _, _ -> },
    val onDismissTranslation: (MessageId) -> Unit = {},
    /** Opens the gift panel on this chat screen. Null where gifts can't be sent here. */
    val onOpenGifts: (() -> Unit)? = null,
    /** A channel's page header, drawn above the posts in place of the pinned bar; told whether the posts were scrolled, and given a way to jump to a post. */
    val channelHeader: (@Composable (scrolled: Boolean, jumpTo: (MessageId) -> Unit) -> Unit)? = null,
    /** Channel mode: the title gets a ⌄ that opens the switcher. */
    val onSwitchMode: (() -> Unit)? = null,
    /** A channel waiting to be deleted: read only, for its admins too. */
    val channelHeld: Boolean = false,
)

private val IDLE_PLAYBACK = com.talkora.core.contracts.PlaybackState(null, false, false, 0L, 0L, 1f, null)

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
    /** Sends a recorded video message. */
    onSendVideoNote: (Uri) -> Unit = {},
    onStageMedia: (Uri, MessageKind, String) -> Unit,
    onStageAll: (List<PendingMediaDraft>) -> Unit,
    onUnstage: (PendingMediaDraft) -> Unit,
    onDismissPendingMedia: () -> Unit,
    onSendPendingMedia: (String, Boolean, Boolean) -> Unit,
    onSendMediaNow: (List<PendingMediaDraft>, String, Boolean, Boolean) -> Unit = { drafts, caption, hd, once ->
        onStageAll(drafts)
        onSendPendingMedia(caption, hd, once)
    },
    onSendSticker: (Uri) -> Unit,
    onSendGif: (com.talkora.core.contracts.Gif) -> Unit = {},
    onReplaceDraft: (PendingMediaDraft, Uri) -> Unit = { _, _ -> },
    onSendContact: (String, String) -> Unit,
    onSendProfile: (displayName: String, username: String) -> Unit = { _, _ -> },
    /** What an edited message said before, on this phone. */
    onLoadEditHistory: suspend (MessageId) -> List<com.talkora.core.contracts.MessageEdit> = { emptyList() },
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
    /** A voice call going on in this group, which I'm not in. */
    liveGroupCall: com.talkora.core.contracts.LiveGroupCall? = null,
    onJoinGroupCall: () -> Unit = {},
    onTogglePin: () -> Unit,
    onReport: (MessageId?, String, com.talkora.core.contracts.UserId?) -> Unit,
    look: ChatLook?,
    onAcceptRequest: () -> Unit,
    onDeclineRequest: () -> Unit,
    onBlockRequest: () -> Unit,
    onOpenTheme: () -> Unit,
    onDismissFeedback: () -> Unit,
    extras: ConversationExtras = ConversationExtras(),
    onSendWithEffect: (MessageEffect) -> Unit = {},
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
    val onSendLivePlace = extras.onSendLivePlace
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

    val chatKey = uiState.conversationId
    var snapped by remember(chatKey) { mutableStateOf<android.net.Uri?>(null) }
    // Long-press: the message is picked, and quick reactions float above it.
    var reactingTo by remember(chatKey) { mutableStateOf<MessageId?>(null) }
    var reactAnchor by remember(chatKey) { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var moreReactions by remember(chatKey) { mutableStateOf<Message?>(null) }
    var remindFor by remember(chatKey) { mutableStateOf<Message?>(null) }
    var reactionsOf by remember(chatKey) { mutableStateOf<Message?>(null) }
    LaunchedEffect(uiState.selectedMessageIds) {
        if (uiState.selectedMessageIds.size != 1 || reactingTo !in uiState.selectedMessageIds) {
            reactingTo = null
            reactAnchor = null
        }
    }
    // Where each message row last sat on screen. A row that doesn't move is not laid out again on a long-press,
    // so the strip takes its place from here instead of waiting for a layout that never comes.
    val rowBounds = remember(chatKey) { HashMap<MessageId, androidx.compose.ui.geometry.Rect>() }
    LaunchedEffect(reactingTo) {
        reactAnchor = reactingTo?.let { rowBounds[it] }
    }
    var reportMessageId by remember(chatKey) { mutableStateOf<MessageId?>(null) }
    var reportUserId by remember(chatKey) { mutableStateOf<com.talkora.core.contracts.UserId?>(null) }
    var showReportDialog by remember(chatKey) { mutableStateOf(false) }
    var headerMenuExpanded by remember(chatKey) { mutableStateOf(false) }
    var touchedId by remember(chatKey) { mutableStateOf<MessageId?>(null) }
    var permissionRationale by remember(chatKey) { mutableStateOf<PendingPermission?>(null) }
    // Kept across rotation, so a video call asked for before the permission prompt stays a video call.
    var pendingCallVideo by androidx.compose.runtime.saveable.rememberSaveable(chatKey.toString()) { mutableStateOf(false) }
    var pendingJoinGroupCall by androidx.compose.runtime.saveable.rememberSaveable(chatKey.toString()) { mutableStateOf(false) }

    val selectionMode = uiState.selectedMessageIds.isNotEmpty()
    val group = uiState.summary?.group
    val isOutgoingRequest = uiState.summary?.accepted == true && !uiState.summary.otherAccepted
    // A channel: its admins post; followers read, react and vote.
    val channel = uiState.summary?.channel
    // Saved messages: my own chat, nobody else in it.
    val saved = uiState.summary?.saved
    val canCompose = !uiState.isBlocked && group?.left != true && channel?.admin != false && !extras.channelHeld &&
        (group != null || channel != null || isOutgoingRequest || !friendKnown || friendState == com.talkora.core.contracts.FriendState.FRIEND)
    val canReact = canCompose || (channel != null && !uiState.isBlocked && !extras.channelHeld)
    val peerName = uiState.summary?.title?.ifBlank { null } ?: uiState.peerProfile?.displayName.orEmpty()
    val peerPhoto = uiState.peerProfile?.photo ?: uiState.summary?.photo
    val myName = uiState.myProfile?.displayName ?: "You"
    val myPhoto = uiState.myProfile?.photo

    // Activity result launchers for Android Photo Picker, Document Picker, and Camera Capture
    var panel by remember(chatKey) { mutableStateOf(ComposerPanel.NONE) }
    BackHandler(enabled = panel != ComposerPanel.NONE) { panel = ComposerPanel.NONE }
    // The paperclip panel sits exactly where the keyboard was: opened from the keyboard, the keyboard slides away
    // and uncovers it while the message bar stays still.
    val dock = remember(chatKey) { com.talkora.ui.capture.AttachDockState() }
    val dockDensity = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val navInsets = WindowInsets.navigationBars
    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
    val imeTarget = WindowInsets.imeAnimationTarget
    var composerFocused by remember(chatKey) { mutableStateOf(false) }
    var rootHeight by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var rootTop by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    var headerBottom by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val least = with(dockDensity) { 200.dp.toPx() }
        androidx.compose.runtime.snapshotFlow { imeTarget.getBottom(dockDensity) }.collect { h ->
            if (h > least) com.talkora.ui.capture.KeyboardHeight.px = h
        }
    }
    val dockRest = com.talkora.ui.capture.KeyboardHeight.px.takeIf { it > 0 }?.toFloat()
        ?: (with(dockDensity) { 300.dp.toPx() } + navInsets.getBottom(dockDensity))
    val attachOpen = panel == ComposerPanel.ATTACH
    val dockShown by remember(dock) { derivedStateOf { dock.reveal > 0f } }
    LaunchedEffect(attachOpen) {
        if (attachOpen) {
            dock.show(keyboardUp = imeInsets.getBottom(dockDensity) > dockRest * 0.4f)
        } else if (dock.reveal > 0f) {
            if (composerFocused && dock.expand == 0f) {
                // The keyboard rises over the panel; the panel goes once the keyboard covers it.
                kotlinx.coroutines.withTimeoutOrNull(700) {
                    androidx.compose.runtime.snapshotFlow { imeInsets.getBottom(dockDensity) }.first { it >= dockRest * 0.85f }
                }
                dock.drop()
            } else {
                dock.hide()
            }
        }
    }
    val stickersVm: StickersViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    // Full-screen gift moments for this chat; kept across rotation.
    val giftsVm: GiftPlaybackViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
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
    var jumpTo by remember(chatKey) { mutableStateOf<MessageId?>(null) }
    var flashId by remember(chatKey) { mutableStateOf<MessageId?>(null) }
    // A message picked in search across all chats.
    LaunchedEffect(chatKey) { PendingJump.take(chatKey.value)?.let { jumpTo = MessageId(it) } }
    // Tapping "Edited" shows what the message said before.
    var historyOf by remember(chatKey) { mutableStateOf<Message?>(null) }
    var historyItems by remember(chatKey) { mutableStateOf<List<com.talkora.core.contracts.MessageEdit>?>(null) }
    LaunchedEffect(historyOf?.id) {
        val picked = historyOf ?: return@LaunchedEffect
        historyItems = null
        historyItems = onLoadEditHistory(picked.id)
    }
    val openEditHistory: (Message) -> Unit = { historyOf = it }
    historyOf?.let { picked ->
        val current = uiState.page.messages.firstOrNull { it.id == picked.id } ?: picked
        EditHistoryDialog(
            now = (current.content as? MessageContent.Text)?.text.orEmpty(),
            edits = historyItems,
            onDismiss = { historyOf = null },
        )
    }
    val latest by rememberUpdatedState(uiState)
    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        delay(120)
        repeat(60) {
            val state = latest
            // A picture inside an album is shown by the album's bubble.
            val albums = PhotoAlbums.group(state.page.messages)
            val shown = albums.shownFor(target)
            val at = albums.display.indexOfFirst { it.id == shown }
            if (at >= 0) {
                listState.animateScrollToItem(at + if (state.typingUsers.isNotEmpty()) 1 else 0)
                flashId = shown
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
    var videoNote by remember { mutableStateOf(false) }
    var showCreatePoll by remember { mutableStateOf(false) }
    var showShareProfile by remember { mutableStateOf(false) }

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
        val wantVideo = pendingCallVideo
        val joiningGroup = pendingJoinGroupCall
        pendingJoinGroupCall = false
        permissionRationale = null
        if (grants[Manifest.permission.RECORD_AUDIO] == true &&
            (!wantVideo || grants[Manifest.permission.CAMERA] == true)
        ) {
            if (joiningGroup) onJoinGroupCall() else onStartCall(wantVideo)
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
    // A new message is pinned to the bottom in the same frame it arrives. Otherwise the list keeps the old
    // last message in place, lays the new one out under the composer, and then has to scroll up to it (a jump).
    val lastNewest = remember(chatKey) { arrayOfNulls<MessageId>(1) }
    val typingNow = uiState.typingUsers.isNotEmpty()
    val lastTyping = remember(chatKey) { booleanArrayOf(false) }
    SideEffect {
        val newId = newest?.id
        val isNew = newId != lastNewest[0]
        val typingStarted = typingNow && !lastTyping[0]
        lastNewest[0] = newId
        lastTyping[0] = typingNow
        val atBottom = listState.firstVisibleItemIndex <= 2
        if (newest != null && ((isNew && (newest.fromMe || atBottom)) || (typingStarted && atBottom))) {
            listState.requestScrollToItem(0)
        }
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
    val live = LocalLive.current
    /** A tap on a picture, video, file or place in a message: open, download or explain, as it needs. */
    fun openMediaOf(message: Message) {
        val attached = message.content.attachment()
        when {
            message.content is MessageContent.Location -> (live?.positions?.get(message.id)?.place ?: (message.content as MessageContent.Location).place).let { p ->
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
    }

    // Photos and videos sent together are drawn as one album bubble.
    val albumLayout = remember(uiState.page.messages) { PhotoAlbums.group(uiState.page.messages) }

    // Mentions button: in a group, an @ button leads to the messages that mention me, oldest first.
    // A mention counts until it has been on screen, and ones older than my own last message are taken as read.
    val mentionsSeen = remember(chatKey) { androidx.compose.runtime.mutableStateListOf<MessageId>() }
    val myHandle = uiState.myProfile?.username
    val inGroupChat = uiState.groupMembers.isNotEmpty()
    val pendingMentions = remember(albumLayout, myHandle, inGroupChat, mentionsSeen.size) {
        if (myHandle.isNullOrBlank() || !inGroupChat) {
            emptyList()
        } else {
            val named = Regex("(^|[^A-Za-z0-9_])@" + Regex.escape(myHandle) + "(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
            val shown = albumLayout.display // newest first
            val myLast = shown.indexOfFirst { it.fromMe }.let { if (it < 0) Int.MAX_VALUE else it }
            shown.withIndex()
                .filter { (at, m) ->
                    !m.fromMe && at < myLast && m.id !in mentionsSeen && mentionText(m)?.let(named::containsMatchIn) == true
                }
                .map { it.value.id }
        }
    }
    val onScreenKeys by remember(chatKey) {
        derivedStateOf { listState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? String }.toSet() }
    }
    LaunchedEffect(onScreenKeys, pendingMentions) {
        pendingMentions.filter { it.value in onScreenKeys }.forEach { if (it !in mentionsSeen) mentionsSeen.add(it) }
    }

    /** Selecting an album selects every picture in it, so delete and forward take them all. */
    fun toggleSelected(message: Message) {
        val album = albumLayout.members[message.id]
        if (album == null) {
            onToggleSelect(message.id)
            return
        }
        val on = message.id in uiState.selectedMessageIds
        album.filter { (it.id in uiState.selectedMessageIds) == on }.forEach { onToggleSelect(it.id) }
    }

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

    // 1-tap message translation (with one-time E2E disclosure).
    var pendingTranslate by remember(chatKey) { mutableStateOf<Pair<Message, String?>?>(null) }

    fun translatableText(m: Message): String? = when (val c = m.content) {
        is MessageContent.Text -> {
            val clean = MessageEffect.strip(c.text)
            val gift = com.talkora.ui.wallet.RelayGiftMessage.parse(clean)
            when {
                RelayPoll.parse(clean) != null -> null
                RelayProfileCard.parse(clean) != null -> null
                com.talkora.ui.wallet.RelayStarSticker.parse(clean) != null -> null
                gift != null -> gift.note?.takeIf { it.isNotBlank() }
                else -> StoryReplyCodec.displayBody(clean).trim().takeIf { it.isNotEmpty() }
            }
        }
        is MessageContent.Image -> StoryReplyCodec.displayBody(c.caption).trim().takeIf { it.isNotEmpty() }
        is MessageContent.Video -> c.caption.trim().takeIf { it.isNotEmpty() }
        else -> null
    }

    fun runTranslate(m: Message, targetLang: String? = null) {
        val text = translatableText(m) ?: return
        val lang = targetLang ?: MessageTranslator.defaultTargetFor(text)
        extras.onTranslateMessage(m.id, text, lang)
    }

    fun translateMessage(m: Message, targetLang: String? = null) {
        if (translatableText(m) == null) return
        if (!hints.getBoolean("translateExplained", false)) {
            pendingTranslate = m to targetLang
            return
        }
        runTranslate(m, targetLang)
    }

    // Messages that were here when the chat opened do not bounce in.
    val seen = remember(chatKey) { mutableSetOf<MessageId>() }
    var settled by remember(chatKey) { mutableStateOf(false) }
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
            .onSizeChanged { rootHeight = it.height }
            .onGloballyPositioned { rootTop = it.positionInRoot().y },
    ) {
    // The wallpaper runs under the whole screen, so the glass top bar floats over it as in the kit.
    Crossfade(look?.background ?: ChatBackdrops.DEFAULT, animationSpec = tween(320), label = "backdrop") {
        ChatBackdropView(it, Modifier.fillMaxSize())
    }
    // A frosted band behind the status bar and the top bar: the same wallpaper, blurred and lightly tinted,
    // that fades out softly along its bottom edge into the sharp chat below.
    val barPx = (headerBottom - rootTop).coerceAtLeast(0f)
    if (barPx > 0f && rootHeight > 0 && !search.open) {
        val fadePx = with(density) { BAR_FADE.toPx() }
        val tint = colors.background
        Box(
            Modifier
                .fillMaxWidth()
                .height(with(density) { (barPx + fadePx).toDp() })
                .clipToBounds()
                .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    val solid = (barPx / (barPx + fadePx)).coerceIn(0f, 1f)
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            0f to Color.Black, solid to Color.Black, 1f to Color.Transparent,
                        ),
                        blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
                    )
                },
        ) {
            ChatBackdropView(
                look?.background ?: ChatBackdrops.DEFAULT,
                Modifier
                    .fillMaxWidth()
                    .requiredHeight(with(density) { rootHeight.toDp() })
                    .align(Alignment.TopCenter)
                    .blur(28.dp),
            )
            // The tint covers only the bar; below it the list's own fade carries the same tint on, so they meet evenly.
            Box(Modifier.fillMaxWidth().height(with(density) { barPx.toDp() }).background(tint.copy(alpha = BAR_TINT)))
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top bar (either Selection bar or signature Conversation header)
            Box(Modifier.fillMaxWidth().then(if (search.open) Modifier.background(colors.background) else Modifier).onGloballyPositioned { headerBottom = it.positionInRoot().y + it.size.height }) {
            // The normal bar, the selection bar and the search bar slide and fade into one another.
            androidx.compose.animation.AnimatedContent(
                targetState = when { selectionMode -> 1; search.open -> 2; else -> 0 },
                transitionSpec = {
                    val down = targetState != 0
                    (androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.85f, stiffness = 600f)) { if (down) -it / 2 else it / 2 } +
                        androidx.compose.animation.fadeIn(tween(180)) +
                        androidx.compose.animation.scaleIn(tween(220), initialScale = 0.96f))
                        .togetherWith(
                            androidx.compose.animation.slideOutVertically(tween(180)) { if (down) it / 2 else -it / 2 } +
                                androidx.compose.animation.fadeOut(tween(120)),
                        )
                        .using(androidx.compose.animation.SizeTransform(clip = false))
                },
                label = "topBar",
            ) { mode ->
            if (mode == 1) {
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
                    onEdit = one?.takeIf {
                        canCompose && it.canEdit &&
                            (it.content as? MessageContent.Text)?.let { t ->
                                val clean = MessageEffect.strip(t.text)
                                StoryReplyCodec.parse(clean) == null &&
                                    RelayPoll.parse(clean) == null &&
                                    com.talkora.ui.wallet.RelayGiftMessage.parse(clean) == null &&
                                    com.talkora.ui.wallet.RelayStarSticker.parse(clean) == null &&
                                    RelayProfileCard.parse(clean) == null
                            } == true
                    }?.let { m -> { onClearSelection(); onStartEdit(m) } },
                    onStar = one?.takeIf(passable)?.let { m -> { tools.star(m); onClearSelection() } },
                    starred = one?.starred == true,
                    onDelete = { askDelete = uiState.selectedMessageIds },
                    onForward = one?.takeIf { passable(it) && it.content.attachment()?.once != true && canPassOn(it.content.attachment()?.transfer) }
                        ?.let { m -> { onOpenForward(m) } },
                    menu = buildList {
                        if (one != null) {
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
                        if (one != null && usable(one) && chatKey != null) add(MenuAction("Remind me") { remindFor = one; onClearSelection() })
                        if (copyText.isNotBlank()) add(MenuAction("Copy") { copyToClipboard(context, copyText); onClearSelection() })
                        if (one != null && !one.fromMe && relay == null) add(MenuAction("Report", danger = true) { reportMessageId = one.id; reportUserId = one.senderId; showReportDialog = true; onClearSelection() })
                    },
                )
            } else if (mode == 2) {
                ChatSearchBar(search, tools::find, tools::closeSearch)
            } else {
                ConversationHeader(
                    title = peerName,
                    photo = peerPhoto,
                    presence = uiState.peerPresence,
                    isTyping = uiState.typingUsers.isNotEmpty(),
                    members = group?.members?.size,
                    onBack = onBack,
                    onTitleClick = { if (saved != true) onOpenDetails() },
                    onAudioCall = { requestCall(video = false) },
                    onVideoCall = { requestCall(video = true) },
                    menuExpanded = headerMenuExpanded,
                    onMenuToggle = { headerMenuExpanded = it },
                    canCall = relay == null && channel == null && saved != true && canCompose &&
                        (group != null || uiState.summary?.let { it.accepted && it.otherAccepted } != false),
                    canTakePhoto = canCompose && uiState.summary?.let { it.accepted && it.otherAccepted } != false,
                    official = relay != null,
                    peer = uiState.summary?.otherUser,
                    channelLabel = if (channel != null) "Channel" else if (saved == true) "Notes to yourself" else null,
                    onSwitch = extras.onSwitchMode,
                    onOpenTheme = onOpenTheme,
                    onOpenDetails = onOpenDetails,
                    onCameraCapture = { camera = false },
                    onSearch = tools::openSearch,
                    onDisappearing = { showDisappear = true },
                    onClear = { confirmClear = false },
                    onDelete = { confirmClear = true },
                    chatLocked = chatLocked,
                    pinned = uiState.summary?.pinned == true,
                    muted = uiState.summary?.mutedUntil?.isAfter(java.time.Instant.now()) == true,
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
            }
            }

            if (liveGroupCall != null) {
                Surface(
                    onClick = {
                        val micOk = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                        if (micOk) onJoinGroupCall() else permissionRationale = PendingPermission.Call(video = false, joinGroup = true)
                    },
                    shape = RoundedCornerShape(14.dp),
                    color = colors.accentSoft,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(TalkoraIcons.Phone, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = if (liveGroupCall.people == 1) "1 person is in a voice call" else "${liveGroupCall.people} people are in a voice call",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.accent,
                            modifier = Modifier.weight(1f),
                        )
                        Text("Join", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.accent)
                    }
                }
            }
            if (uiState.error != null) {
                // A warning goes away by itself; it is not left over the chat after the problem is fixed.
                LaunchedEffect(uiState.error) {
                    kotlinx.coroutines.delay(6_000)
                    onDismissFeedback()
                }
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
                            // A 40dp tall target around the small word.
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onDismissFeedback)
                                .heightIn(min = 40.dp).padding(horizontal = 8.dp).wrapContentHeight(),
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
            val channelHeader = extras.channelHeader
            if (channelHeader != null && !search.open && !selectionMode) {
                val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 2 } }
                channelHeader(scrolled) { jumpTo = it }
            } else if (!search.open && !selectionMode) {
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
                    modifier = Modifier.weight(1f).background(colors.background),
                )
            } else Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (!uiState.loaded && uiState.page.messages.isEmpty()) {
                    com.talkora.ui.components.ChatThreadSkeleton(
                        modifier = Modifier.padding(bottom = with(density) { composerHeight.toDp() } + 8.dp),
                    )
                } else if (uiState.page.messages.isEmpty() && !uiState.page.loadingMore && uiState.loaded) {
                    TalkoraEmptyState(
                        icon = TalkoraIcons.ChatBubble,
                        title = if (channel != null) "No posts yet" else "Start the conversation",
                        subtitle = when {
                            channel == null -> "Say hello to $peerName."
                            extras.channelHeld -> "Nothing was posted here."
                            channel.admin -> "Your first post goes to everyone who follows the channel."
                            else -> "New posts show up here."
                        },
                    )
                } else androidx.compose.runtime.CompositionLocalProvider(
                    LocalDensity provides androidx.compose.ui.unit.Density(density.density, density.fontScale * textScale),
                    LocalVideoNoteFile provides { ref, done -> onDownloadMedia(ref) { uri, _ -> done(uri) } },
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

                        // Photos and videos sent together are drawn as one album.
                        val albums = albumLayout
                        val msgs = albums.display
                        val newestMineId = msgs.firstOrNull { it.fromMe && it.content !is MessageContent.Deleted }?.id
                        itemsIndexed(
                            items = msgs,
                            key = { _, m -> m.id.value },
                            contentType = { _, m -> m.content::class.simpleName },
                        ) { index, message ->
                            val adsCtx = com.talkora.ui.ads.LocalAds.current
                            val channelAdInterval = adsCtx.status.settings.channelAdInterval.coerceAtLeast(2)
                            val showChannelAd = channel != null &&
                                adsCtx.status.nativeEnabled(com.talkora.core.contracts.NativeAdPlacement.CHANNELS) &&
                                index > 0 &&
                                index % channelAdInterval == 0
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
                                        .onGloballyPositioned {
                                            val bounds = it.boundsInWindow()
                                            rowBounds[message.id] = bounds
                                            if (message.id == reactingTo) reactAnchor = bounds
                                        },
                                ) { androidx.compose.runtime.CompositionLocalProvider(LocalEditHistory provides openEditHistory) {
                                MessageItemRow(
                                    message = message,
                                    inGroup = group != null,
                                    onceVoiceId = uiState.onceVoiceId,
                                    myUserId = uiState.myUserId,
                                    senderName = if (message.fromMe) myName else message.senderName ?: peerName,
                                    senderPhoto = if (message.fromMe) myPhoto else if (group != null) uiState.groupMembers.firstOrNull { it.id == message.senderId }?.photo else peerPhoto,
                                    showAvatar = showAvatar,
                                    groupSender = message.senderName?.takeIf {
                                        group != null && (older == null || older.senderId != message.senderId || older.content is MessageContent.System ||
                                            older.sentAt.localDate() != message.sentAt.localDate())
                                    },
                                    showDetails = message.id == touchedId,
                                    showStatus = message.id == newestMineId,
                                    // Only while my message is still the newest: their reply takes "Seen" away.
                                    showSeen = index == 0 && message.fromMe,
                                    selected = message.id in uiState.selectedMessageIds,
                                    selectionMode = selectionMode,
                                    playbackState = if (uiState.playbackState.messageId == message.id) uiState.playbackState else IDLE_PLAYBACK,
                                    onClick = {
                                        if (selectionMode) toggleSelected(message)
                                        else touchedId = if (touchedId == message.id) null else message.id
                                    },
                                    onLongClick = {
                                        if (selectionMode) toggleSelected(message)
                                        else {
                                            toggleSelected(message)
                                            if (message.content !is MessageContent.Deleted && message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED) reactingTo = message.id
                                        }
                                    },
                                    onDoubleClick = if (!selectionMode && canReact && message.content !is MessageContent.Deleted && message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED) {
                                        { onReact(message, "❤️") }
                                    } else null,
                                    onMediaClick = { openMediaOf(message) },
                                    album = albums.members[message.id],
                                    onAlbumItemClick = { openMediaOf(it) },
                                    onVoiceToggle = { ref ->
                                        if (message.content.attachment()?.transfer == TransferState.Expired) expiredOf = message
                                        else onToggleVoicePlay(message.id, ref)
                                    },
                                    onVoiceSeek = onSeekVoice,
                                    onSpeedCycle = onCycleSpeed,
                                    // Who reacted; one's own can be removed there.
                                    onReactionClick = { _ -> reactionsOf = message },
                                    onPollVote = { optionKey ->
                                        if (canReact && message.status != MessageStatus.SENDING && message.status != MessageStatus.FAILED) {
                                            onReact(message, optionKey)
                                        }
                                    },
                                    onRetryClick = { onRetry(message.id) },
                                    onCancelSendClick = { onCancelSend(message.id) },
                                    onCallBackClick = { video -> if (canCompose && relay == null && group == null && channel == null && uiState.summary?.let { it.accepted && it.otherAccepted } != false) requestCall(video) },
                                    relay = relay,
                                    latest = index == 0,
                                    smart = run {
                                        val tr = uiState.translations[message.id]
                                        val trBusy = message.id in uiState.translatingIds
                                        if (tr != null || trBusy) {
                                            MessageSmartState(
                                                translation = tr,
                                                translating = trBusy,
                                                onChangeTranslationLang = { lang -> translateMessage(message, lang) },
                                                onDismissTranslation = { extras.onDismissTranslation(message.id) },
                                            )
                                        } else null
                                    },
                                )
                                }
                                }
                                }
                                if (showChannelAd) {
                                    com.talkora.ui.ads.ChannelNativeAdCard(slot = ((index / channelAdInterval) - 1) % 3)
                                }
                            }
                        }

                        if (uiState.page.loadingMore) {
                            item(key = "loading_more") {
                                com.talkora.ui.components.ChatThreadSkeleton(
                                    bubbleCount = 3,
                                    modifier = Modifier.height(190.dp),
                                )
                            }
                        }
                    }
                }

                // Carries the frosted band's tint on under the bar and fades it out over the same distance as its blur,
                // so the bar's bottom edge melts into the chat with no seam.
                if (!search.open) Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .height(BAR_FADE)
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(colors.background.copy(alpha = BAR_TINT), Color.Transparent),
                            ),
                        ),
                )
                // Bottom frosted gradient + floating attachment pills + pill composer / voice recorder
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .onSizeChanged { composerHeight = it.height }
                        // The kit's soft bottom edge: messages fade away behind the write bar.
                        .background(
                            androidx.compose.ui.graphics.Brush.verticalGradient(
                                listOf(Color.Transparent, colors.background.copy(alpha = 0.6f), colors.background.copy(alpha = 0.88f)),
                            ),
                        )
                        // No strip of its own: the field and the round button float over the chat's wallpaper.
                        .padding(top = 2.dp, bottom = 4.dp),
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
                                    modifier = Modifier.size(40.dp),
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
                    if (isOutgoingRequest) {
                        Text(
                            text = if (uiState.page.messages.isEmpty()) {
                                "Send a message request to $peerName. You can send up to 5 text messages until they accept."
                            } else {
                                "Waiting for $peerName to accept. Until then, only a few text messages."
                            },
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
                    } else if (channel != null && (!channel.admin || extras.channelHeld)) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = colors.surfaceSubtle,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                        ) {
                            Text(
                                text = when {
                                    !extras.channelHeld -> "Only the channel's admins post here. You can react to posts."
                                    channel.admin -> "Nobody can post while Relay checks the request to delete this channel."
                                    else -> "This channel was deleted. You can still read it."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            )
                        }
                    } else if (summary != null && !summary.accepted) {
                        RequestBar(peerName, onAcceptRequest, onDeclineRequest, onBlockRequest)
                    } else if (!uiState.isBlocked && !isOutgoingRequest && friendKnown && friendState != com.talkora.core.contracts.FriendState.FRIEND) {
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
                        // Only while verifying: Relay's latest message is the payment request for this open request.
                        val latestRelayCard = uiState.page.messages.firstOrNull { !it.fromMe }
                            ?.let { (it.content as? com.talkora.core.contracts.MessageContent.Official)?.message?.verification }
                        val openReceiptReq = relay?.info?.request?.takeIf {
                            it.status in setOf("awaiting_payment", "needs_more") &&
                                latestRelayCard?.request == it.id &&
                                latestRelayCard.stage in setOf(
                                    com.talkora.core.contracts.VerificationStage.PAYMENT,
                                    com.talkora.core.contracts.VerificationStage.MORE,
                                )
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
                        when {
                            uiState.linkPreview != null -> LinkPreviewDraft(uiState.linkPreview, onDismissLinkPreview)
                            uiState.linkPreviewLoading -> LinkPreviewLoadingBar(onDismissLinkPreview)
                        }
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
                                    val verifiedCtx = com.talkora.ui.relay.LocalVerified.current
                                    TextComposerRow(
                                        draftText = uiState.draftText,
                                        onDraftChange = onDraftChange,
                                        onSend = onSend,
                                        onSendWithEffect = if (uiState.editingMessage == null && relay == null) ({ effect ->
                                            if (verifiedCtx.isVerified) onSendWithEffect(effect)
                                            else verifiedCtx.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.MESSAGE_EFFECTS)
                                        }) else null,
                                        panel = panel,
                                        canAttach = canAttach,
                                        onPanel = { panel = it },
                                        onCamera = { camera = false },
                                        onFocus = { composerFocused = it },
                                        onGift = if (relay == null && canAttach) extras.onOpenGifts else null,
                                        onMic = if (relay == null && features.voice && canAttach) ({ requestVoiceRecord() }) else null,
                                        onVideoNote = if (relay == null && features.voice && canAttach) ({ videoNote = true }) else null,
                                        onSchedule = if (relay == null && canAttach) ({
                                            if (!verifiedCtx.isVerified && scheduledItems.size >= 2) {
                                                verifiedCtx.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.UNLIMITED_SCHEDULED)
                                            } else {
                                                showSchedule = true
                                            }
                                        }) else null,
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
                                    onCreate = { android.widget.Toast.makeText(context, "Cutting out your sticker...", android.widget.Toast.LENGTH_SHORT).show(); stickersVm.add(it) { android.widget.Toast.makeText(context, "That picture could not be used.", android.widget.Toast.LENGTH_SHORT).show() } },
                                    onRemove = stickersVm::remove,
                                    onGif = onSendGif,
                                )
                            }
                        }
                        // Room for the paperclip panel, worked out while laying out so the keyboard's slide stays smooth.
                        Spacer(
                            Modifier.fillMaxWidth().layout { measurable, constraints ->
                                val h = com.talkora.ui.capture.dockLift(dockRest, dock.reveal, imeInsets.getBottom(this), navInsets.getBottom(this))
                                val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(constraints.maxWidth, h))
                                layout(constraints.maxWidth, h) { placeable.place(0, 0) }
                            },
                        )
                    }
                }
                if (pendingMentions.isNotEmpty()) {
                    MentionsJumpButton(
                        count = pendingMentions.size,
                        onClick = {
                            val target = pendingMentions.last() // the oldest
                            mentionsSeen.add(target)
                            jumpTo = target
                        },
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 14.dp, bottom = with(density) { composerHeight.toDp() } + 14.dp),
                    )
                }
            }
        }
        MessageEffectPlayer(uiState.page.messages.firstOrNull())
        GiftEffectPlayer(
            vm = giftsVm,
            messages = uiState.page.messages,
            peerName = peerName,
            inGroup = group != null,
            me = uiState.myUserId?.value,
        )
    }
    if (dockShown || attachOpen) {
        com.talkora.ui.capture.AttachDock(
            state = dock,
            restPx = dockRest,
            fullPx = (rootHeight - (headerBottom - rootTop)).coerceAtLeast(dockRest),
            draft = uiState.draftText,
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
                                    onContact = { panel = ComposerPanel.NONE; showShareProfile = true },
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
            onClose = { panel = ComposerPanel.NONE },
            onSend = { chosen, caption, hd, once ->
                panel = ComposerPanel.NONE
                onSendMediaNow(chosen.map { PendingMediaDraft(it.uri, it.kind, "") }, caption, hd, once)
                // What was typed went out as the caption.
                onDraftChange("")
            },
            modifier = Modifier.align(Alignment.BottomCenter),
        )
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
    remindFor?.let { m ->
        RemindMeDialog(
            onPick = { at, label ->
                chatKey?.let { key ->
                    MessageReminders.schedule(
                        context = context,
                        conversation = key.value,
                        message = m.id.value,
                        title = uiState.summary?.title ?: "Chat",
                        preview = reminderPreview(m),
                        at = at,
                        userId = uiState.myUserId?.value,
                    )
                    android.widget.Toast.makeText(context, "I'll remind you: ${label.replaceFirstChar { it.lowercase() }}", android.widget.Toast.LENGTH_SHORT).show()
                }
                remindFor = null
            },
            onDismiss = { remindFor = null },
        )
    }
    moreReactions?.let { m ->
        MoreReactionsSheet(onPick = { emoji -> onReact(m, emoji); moreReactions = null; onClearSelection() }, onDismiss = { moreReactions = null })
    }
    reactionsOf?.let { m ->
        val fresh = uiState.page.messages.firstOrNull { it.id == m.id } ?: m
        val knownNames = remember(uiState.page.messages, uiState.groupMembers) {
            buildMap {
                uiState.page.messages.forEach { msg ->
                    val name = msg.senderName?.takeIf { it.isNotBlank() } ?: return@forEach
                    put(msg.senderId, name)
                }
                uiState.groupMembers.forEach { member ->
                    val name = member.displayName.ifBlank { member.username }.takeIf { it.isNotBlank() }
                    if (name != null) put(member.id, name)
                }
            }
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

    if (showShareProfile) {
        ShareProfileSheet(
            onDismiss = { showShareProfile = false },
            onPick = { person ->
                showShareProfile = false
                onSendProfile(person.displayName, person.username)
            },
            onPhoneContact = {
                showShareProfile = false
                runCatching { contactPicker.launch(null) }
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
    if (videoNote) {
        VideoNoteRecorder(
            newFile = onCreateCaptureUri,
            onClose = { videoNote = false },
            onRecorded = { uri ->
                videoNote = false
                onSendVideoNote(uri)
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
        AlertDialog(
            onDismissRequest = { if (!uiState.openingOnce) askOnce = null },
            containerColor = colors.surfaceElevated,
            title = { Text("View once", color = colors.textPrimary) },
            text = { Text("You can open this a single time. After you close it, it is gone for both of you.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(enabled = !uiState.openingOnce, onClick = {
                    hints.edit().putBoolean("onceExplained", true).apply()
                    onOpenOnce(message)
                }) {
                    if (uiState.openingOnce) CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                    else Text("Open", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(enabled = !uiState.openingOnce, onClick = { askOnce = null }) {
                    Text("Not now", color = colors.textSecondary)
                }
            },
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

    LaunchedEffect(uiState.conversationId) { tools.refreshScheduled() }
    val scheduling by tools.scheduling.collectAsStateWithLifecycle()
    if (showSchedule) {
        ScheduleDialog(
            onDismiss = { if (!scheduling) showSchedule = false },
            busy = scheduling,
        ) { at ->
            tools.schedule(uiState.draftText.trim(), at) {
                showSchedule = false
                onDraftChange("")
            }
        }
    }
    if (showScheduled) ScheduledSheet(scheduledItems, onCancel = tools::cancelScheduled, onDismiss = { showScheduled = false })
    shownInfo?.let { MessageInfoDialog(it) { shownInfo = null } }
    confirmClear?.let { remove ->
        val isRelayChat = relay != null || uiState.summary?.otherUser?.isRelay == true
        val keepCopy = if (isRelayChat) "" else if (group != null) "Other members keep their copy." else "$peerName keeps their copy."
        AlertDialog(
            onDismissRequest = { confirmClear = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (remove) "Delete this chat?" else "Clear this chat?", color = colors.textPrimary) },
            text = {
                Text(
                    if (remove && isRelayChat) "Its messages and the chat leave your list, on all your phones. A new message from Relay brings the chat back."
                    else if (remove) "Its messages and the chat leave your list, on all your phones. $keepCopy A new message brings the chat back."
                    else "All messages here are removed for you, on all your phones. $keepCopy".trim(),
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
                    Text("Send this place once, or share it live: it follows you until the time is up or you stop it.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    Spacer(Modifier.height(12.dp))
                    Text("Share live location for", style = MaterialTheme.typography.labelLarge, color = colors.textPrimary)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(15 to "15 min", 60 to "1 hour", 480 to "8 hours").forEach { (minutes, label) ->
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(colors.accent.copy(alpha = 0.14f))
                                    .clickable { onSendLivePlace(minutes) }
                                    .padding(horizontal = 14.dp, vertical = 8.dp),
                            ) { Text(label, color = colors.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onSendPlace) { Text("Send once", color = colors.accent, fontWeight = FontWeight.SemiBold) } },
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
            feedback = uiState.snackbarMessage ?: uiState.error,
            onDismissFeedback = onDismissFeedback,
        )
    }

    pendingTranslate?.let { (msg, lang) ->
        AlertDialog(
            onDismissRequest = { pendingTranslate = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Translate message?", color = colors.textPrimary) },
            text = {
                Text(
                    "To translate this end-to-end encrypted message, only the selected message text will be sent to Google Translate over HTTPS.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    hints.edit().putBoolean("translateExplained", true).apply()
                    pendingTranslate = null
                    runTranslate(msg, lang)
                }) { Text("Translate", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingTranslate = null }) { Text("Cancel", color = colors.textSecondary) }
            },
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
                    pendingCallVideo = pending.video
                    pendingJoinGroupCall = pending.joinGroup
                    permissionRationale = null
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
    data class Call(val video: Boolean, val joinGroup: Boolean = false) : PendingPermission
}

private fun MessageContent.copyableText(): String? = when (this) {
    is MessageContent.Text -> {
        val clean = MessageEffect.strip(text)
        val gift = com.talkora.ui.wallet.RelayGiftMessage.parse(clean)
        when {
            gift != null -> listOfNotNull(
                "${gift.emoji} ${gift.name} · ${gift.stars} ${if (gift.stars == 1L) "Star" else "Stars"}",
                gift.note?.takeIf { it.isNotBlank() },
            ).joinToString("\n")
            com.talkora.ui.wallet.RelayStarSticker.parse(clean) != null -> null
            else -> StoryReplyCodec.displayBody(clean).takeIf { it.isNotBlank() }
        }
    }
    is MessageContent.Image -> StoryReplyCodec.displayBody(caption).takeIf { it.isNotBlank() }
    is MessageContent.Video -> caption.takeIf { it.isNotBlank() }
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

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Message", text))
}

/** How far the frosted top bar fades into the chat, and how strongly it is tinted. */
private val BAR_FADE = 48.dp
private const val BAR_TINT = 0.55f

/** What a message says, for finding @mentions: its text or a picture's caption. */
private fun mentionText(message: Message): String? = when (val c = message.content) {
    is MessageContent.Text -> c.text
    is MessageContent.Image -> c.caption
    is MessageContent.Video -> c.caption
    else -> null
}

/** A round @ button with how many mentions of me are left to see. */
@Composable
private fun MentionsJumpButton(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Box(modifier = modifier) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = colors.surfaceElevated,
            shadowElevation = 4.dp,
            modifier = Modifier.size(44.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text("@", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.accent)
            }
        }
        Surface(
            shape = CircleShape,
            color = colors.accent,
            modifier = Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp),
        ) {
            Text(
                text = if (count > 99) "99+" else count.toString(),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = androidx.compose.ui.graphics.Color.White,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}
