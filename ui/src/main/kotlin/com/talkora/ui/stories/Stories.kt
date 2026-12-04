package com.talkora.ui.stories

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRepository
import com.talkora.core.contracts.StoryRing
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.map
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.conversation.VideoPlayer
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.material3.Surface

@HiltViewModel
class StoriesViewModel @Inject constructor(
    private val stories: StoryRepository,
    private val media: MediaRepository,
    private val messages: MessageRepository,
    private val conversations: ConversationRepository,
    private val extras: ExtrasRepository,
    private val friendsRepo: FriendRepository,
    auth: AuthRepository,
) : ViewModel() {
    val rings: StateFlow<List<StoryRing>> = stories.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val me: StateFlow<UserId?> = auth.session.map { (it as? SessionState.Ready)?.userId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val notes: StateFlow<Map<UserId, StatusNote>> = extras.notes
    val closeFriends: StateFlow<Set<UserId>> = extras.closeFriends
    val friendsLoaded: StateFlow<Boolean> = friendsRepo.observe()
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val allFriends: StateFlow<List<Friend>> = friendsRepo.observe()
        .map { list -> list.orEmpty().filter { it.state == com.talkora.core.contracts.FriendState.FRIEND } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun refreshExtras() {
        viewModelScope.launch { extras.refreshNotes() }
        viewModelScope.launch { extras.refreshCloseFriends() }
        viewModelScope.launch { friendsRepo.refresh() }
    }

    fun refreshCloseFriendsList() {
        viewModelScope.launch { friendsRepo.refresh() }
        viewModelScope.launch { extras.refreshCloseFriends() }
    }

    fun saveNote(text: String?) {
        viewModelScope.launch {
            when (val res = extras.setStatusNote(text)) {
                is AppResult.Success -> message = if (text.isNullOrBlank()) "Note cleared." else "Note shared for 24 hours."
                is AppResult.Failure -> message = res.error.toUserMessage()
            }
        }
    }

    fun toggleCloseFriend(friendId: UserId, close: Boolean) {
        viewModelScope.launch {
            (extras.setCloseFriend(friendId, close) as? AppResult.Failure)?.let {
                message = it.error.toUserMessage()
            }
        }
    }

    fun replyToNote(owner: UserId, noteText: String, reply: String, onDone: (String?) -> Unit) {
        val clean = reply.trim()
        if (clean.isEmpty()) return onDone(null)
        viewModelScope.launch {
            val dm = when (val opened = conversations.openDirect(owner)) {
                is AppResult.Success -> opened.value
                is AppResult.Failure -> return@launch onDone(opened.error.toUserMessage())
            }
            val body = "↩ Replied to your note: \"$noteText\"\n$clean"
            when (val sent = messages.sendText(dm, body)) {
                is AppResult.Success -> {
                    message = "Reply sent."
                    onDone(null)
                }
                is AppResult.Failure -> onDone(sent.error.toUserMessage())
            }
        }
    }

    var posting by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private suspend fun posted(r: AppResult<Unit>) {
        message = when (r) {
            is AppResult.Success -> {
                val missing = (stories.notShownTo() as? AppResult.Success)?.value.orEmpty()
                "Added to your story. Friends can see it for 24 hours." + if (missing.isEmpty()) "" else " " + notShownText(missing)
            }
            is AppResult.Failure -> r.error.toUserMessage()
        }
        posting = false
    }

    fun newFile(kind: MessageKind): Uri = media.createCaptureUri(kind)

    fun post(uri: Uri, video: Boolean) {
        posting = true
        viewModelScope.launch { posted(stories.post(OutgoingMedia(uri, if (video) MessageKind.VIDEO else MessageKind.IMAGE))) }
    }

    fun postText(text: String) {
        if (text.isBlank()) return
        posting = true
        viewModelScope.launch { posted(stories.postText(text.trim())) }
    }

    fun seen(ring: StoryRing, story: Story) {
        if (!story.seen) viewModelScope.launch { stories.markSeen(ring, story.message.id) }
    }

    fun react(ring: StoryRing, story: Story, emoji: String?) {
        viewModelScope.launch {
            (messages.react(ring.conversation, story.message.id, emoji) as? AppResult.Failure)?.let {
                message = it.error.toUserMessage()
            }
        }
    }

    fun reply(ring: StoryRing, story: Story, text: String, onResult: (String?) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return onResult(null)
        viewModelScope.launch {
            val dm = when (val opened = conversations.openDirect(ring.owner)) {
                is AppResult.Success -> opened.value
                is AppResult.Failure -> {
                    val err = opened.error.toUserMessage()
                    message = err
                    return@launch onResult(err)
                }
            }
            val body = "${storyReplyPrefix(story)}\n$clean"
            when (val sent = messages.sendText(dm, body)) {
                is AppResult.Success -> onResult(null)
                is AppResult.Failure -> {
                    val err = sent.error.toUserMessage()
                    message = err
                    onResult(err)
                }
            }
        }
    }

    fun delete(story: Story) = viewModelScope.launch {
        (stories.delete(story.message.id) as? AppResult.Failure)?.let { message = it.error.toUserMessage() }
    }

    suspend fun viewers(story: Story): List<Receipt>? = (stories.viewers(story.message.id) as? AppResult.Success)?.value

    suspend fun video(ref: MediaRef): Uri? = (media.download(ref) as? AppResult.Success)?.value
}

/** The row of story circles over the chat list: mine first, then friends with something new. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun StoriesRow(vm: StoriesViewModel) {
    val colors = TalkoraTheme.colors
    val rings by vm.rings.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val closeFriends by vm.closeFriends.collectAsStateWithLifecycle()
    val allFriends by vm.allFriends.collectAsStateWithLifecycle()
    val friendsLoaded by vm.friendsLoaded.collectAsStateWithLifecycle()
    val meId by vm.me.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Int?>(null) }
    var camera by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<StoryStart?>(null) }
    var editingNote by remember { mutableStateOf(false) }
    var viewingNote by remember { mutableStateOf<Triple<UserId, String, Pair<MediaRef?, StatusNote>>?>(null) }
    var manageCloseFriends by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshExtras() }
    if (rings.isEmpty()) return

    val ringOwnerIds = remember(rings) { rings.map { it.owner }.toSet() }
    val noteOnlyFriends = remember(allFriends, notes, ringOwnerIds) {
        allFriends.filter { it.user in notes && it.user !in ringOwnerIds }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(rings, key = { it.conversation.value.ifEmpty { "mine" } }) { ring ->
            val note = notes[ring.owner]
            val isClose = !ring.mine && ring.owner in closeFriends
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(74.dp),
            ) {
                // 24h Status Note bubble above the avatar (tap own to write/edit, friend's to reply).
                val bubbleLabel = note?.text ?: if (ring.mine) "Note…" else null
                Box(modifier = Modifier.height(30.dp), contentAlignment = Alignment.BottomCenter) {
                    if (bubbleLabel != null) {
                        Surface(
                            onClick = {
                                if (ring.mine) editingNote = true
                                else if (note != null) viewingNote = Triple(ring.owner, ring.name, ring.photo to note)
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (note != null) colors.surfaceElevated else colors.surfaceSubtle,
                            shadowElevation = if (note != null) 1.5.dp else 0.dp,
                            border = androidx.compose.foundation.BorderStroke(0.75.dp, colors.divider),
                        ) {
                            Text(
                                text = bubbleLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (note != null) colors.textPrimary else colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier.clickable {
                        if (ring.mine && ring.stories.isEmpty()) camera = true else open = rings.indexOf(ring)
                    },
                ) {
                    Box(
                        Modifier.size(64.dp).border(
                            2.5.dp,
                            when {
                                ring.stories.isEmpty() -> Color.Transparent
                                ring.unseen && isClose -> Color(0xFF22C55E)
                                ring.unseen -> colors.accent
                                else -> colors.textSecondary.copy(alpha = 0.35f)
                            },
                            CircleShape,
                        ).padding(4.dp),
                    ) { TalkoraAvatar(name = ring.name, photo = ring.photo, size = 56.dp) }
                    if (ring.mine) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(colors.background)
                                .padding(2.dp)
                                .clip(CircleShape).background(colors.accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (vm.posting) CircularProgressIndicator(color = Color.White, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                            else Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                    } else if (isClose) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(colors.background)
                                .padding(2.dp)
                                .clip(CircleShape).background(Color(0xFF22C55E)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(TalkoraIcons.Star, contentDescription = "Close friend", tint = Color.White, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (ring.mine) "Your story" else ring.name.substringBefore(' '),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ring.unseen) colors.textPrimary else colors.textSecondary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
        items(noteOnlyFriends, key = { "note_${it.user.value}" }) { friend ->
            val note = notes[friend.user] ?: return@items
            val isClose = friend.user in closeFriends
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .width(74.dp)
                    .clickable { viewingNote = Triple(friend.user, friend.name, friend.photo to note) },
            ) {
                Box(modifier = Modifier.height(30.dp), contentAlignment = Alignment.BottomCenter) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.surfaceElevated,
                        shadowElevation = 1.5.dp,
                        border = androidx.compose.foundation.BorderStroke(0.75.dp, colors.divider),
                    ) {
                        Text(
                            text = note.text,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Box {
                    Box(Modifier.size(64.dp).padding(4.dp)) {
                        TalkoraAvatar(name = friend.name, photo = friend.photo, size = 56.dp)
                    }
                    if (isClose) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(20.dp).clip(CircleShape).background(colors.background)
                                .padding(2.dp)
                                .clip(CircleShape).background(Color(0xFF22C55E)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(TalkoraIcons.Star, contentDescription = "Close friend", tint = Color.White, modifier = Modifier.size(11.dp))
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    friend.name.substringBefore(' '),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        item(key = "close_friends_chip") {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(68.dp).clickable {
                    vm.refreshCloseFriendsList()
                    manageCloseFriends = true
                },
            ) {
                Spacer(Modifier.height(33.dp))
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF22C55E).copy(alpha = 0.14f))
                        .border(1.5.dp, Color(0xFF22C55E).copy(alpha = 0.5f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TalkoraIcons.Star, contentDescription = "Close friends", tint = Color(0xFF22C55E), modifier = Modifier.size(24.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    if (closeFriends.isEmpty()) "Close friends" else "Close (${closeFriends.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    vm.message?.let { text ->
        LaunchedEffect(text) { kotlinx.coroutines.delay(if (text.length > 60) 7_000 else 3_500); vm.message = null }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
    }
    }

    if (editingNote) {
        val myOwnerId = rings.firstOrNull { it.mine }?.owner ?: meId
        val currentNote = myOwnerId?.let { notes[it]?.text }.orEmpty()
        var draft by remember(currentNote) { mutableStateOf(currentNote) }
        AlertDialog(
            onDismissRequest = { editingNote = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Share a 24h note", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        "Friends see your note above your story for 24 hours.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    com.talkora.ui.components.SoftPillTextField(
                        value = draft,
                        onValueChange = { draft = it.take(60) },
                        label = "What's on your mind?",
                        placeholder = "Grabbing coffee ☕",
                        supportingText = "${draft.length}/60",
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingNote = false
                        vm.saveNote(draft)
                    },
                ) {
                    Text("Share", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                Row {
                    if (currentNote.isNotEmpty()) {
                        TextButton(onClick = { editingNote = false; vm.saveNote(null) }) {
                            Text("Clear", color = colors.destructive)
                        }
                    }
                    TextButton(onClick = { editingNote = false }) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                }
            },
        )
    }

    viewingNote?.let { (ownerId, ownerName, photoAndNote) ->
        val (ownerPhoto, note) = photoAndNote
        var reply by remember(note.userId) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { viewingNote = null },
            containerColor = colors.surfaceElevated,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TalkoraAvatar(name = ownerName, photo = ownerPhoto, size = 34.dp)
                    Text(ownerName, color = colors.textPrimary)
                }
            },
            text = {
                Column {
                    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
                        Text(note.text, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.padding(14.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    com.talkora.ui.components.SoftPillTextField(
                        value = reply,
                        onValueChange = { reply = it.take(500) },
                        label = "Reply",
                        placeholder = "Reply to ${ownerName.substringBefore(' ')}…",
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = reply.isNotBlank(),
                    onClick = {
                        val txt = reply
                        viewingNote = null
                        vm.replyToNote(ownerId, note.text, txt) {}
                    },
                ) { Text("Send", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { viewingNote = null }) { Text("Close", color = colors.textSecondary) }
            },
        )
    }

    if (manageCloseFriends) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { manageCloseFriends = false },
            containerColor = colors.surfaceElevated,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text("Close friends", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Close friends get a green star ring in your Stories bar.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                vm.message?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = colors.accent)
                }
                Spacer(Modifier.height(14.dp))
                if (!friendsLoaded && allFriends.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                } else if (allFriends.isEmpty()) {
                    Text("Add friends first to build your Close Friends list.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(300.dp)) {
                        items(allFriends, key = { it.user.value }) { f ->
                            val isClose = f.user in closeFriends
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { vm.toggleCloseFriend(f.user, !isClose) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TalkoraAvatar(name = f.name, photo = f.photo, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, color = colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("@${f.username}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                                androidx.compose.material3.Checkbox(
                                    checked = isClose,
                                    onCheckedChange = { vm.toggleCloseFriend(f.user, it) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (camera) {
        com.talkora.ui.capture.CameraScreen(
            newFile = vm::newFile,
            onClose = { camera = false },
            onWords = { camera = false; editing = StoryStart.Words },
            onCaptured = { uri, kind -> camera = false; editing = StoryStart.Media(uri, video = kind == MessageKind.VIDEO) },
        )
    }

    editing?.let { start ->
        StoryEditor(
            start = start,
            onCancel = { editing = null },
            onShare = { uri, video -> editing = null; vm.post(uri, video) },
        )
    }

    open?.let { start ->
        StoryViewer(vm, rings, start, onClose = { open = null }, onAdd = { open = null; camera = true })
    }
}

/** Full screen: one story at a time, tapping right for the next and left for the one before; photos stay 5 seconds. */
@Composable
private fun StoryViewer(vm: StoriesViewModel, rings: List<StoryRing>, start: Int, onClose: () -> Unit, onAdd: () -> Unit) {
    // Keep the ring order stable while open so marking a story seen does not jump to another friend.
    val order = remember { rings.map { it.conversation } }
    val ringsById = remember(rings) { rings.associateBy { it.conversation } }
    var ringAt by remember { mutableIntStateOf(start.coerceIn(0, (order.size - 1).coerceAtLeast(0))) }
    val ring = order.getOrNull(ringAt)?.let { ringsById[it] }
    var startFromEnd by remember { mutableStateOf(false) }
    // Friends start at the first one they haven't seen (or the last one when stepping back).
    var at by remember(ringAt) {
        val initial = if (startFromEnd) {
            ((ring?.stories?.size ?: 1) - 1).coerceAtLeast(0)
        } else {
            ring?.stories?.indexOfFirst { !it.seen }?.takeIf { it >= 0 } ?: 0
        }
        startFromEnd = false
        mutableIntStateOf(initial)
    }
    val safeAt = if (ring != null && ring.stories.isNotEmpty()) at.coerceIn(0, ring.stories.lastIndex) else 0
    val story = ring?.stories?.getOrNull(safeAt)
    var viewers by remember(story?.message?.id) { mutableStateOf<List<Receipt>?>(null) }
    var paused by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Story?>(null) }
    var panel by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val opened by androidx.compose.animation.core.animateFloatAsState(
        if (panel) 1f else 0f, androidx.compose.animation.core.spring(dampingRatio = 0.86f, stiffness = 420f), label = "viewers",
    )
    val progress = remember(ring?.conversation, story?.message?.id) { Animatable(0f) }

    fun next() {
        val r = ring ?: return onClose()
        if (safeAt < r.stories.size - 1) {
            at = safeAt + 1
        } else {
            val nextRing = ((ringAt + 1) until order.size).firstOrNull { ringsById[order[it]]?.stories?.isNotEmpty() == true }
            if (nextRing != null) {
                startFromEnd = false
                ringAt = nextRing
            } else {
                onClose()
            }
        }
    }
    fun previous() {
        if (safeAt > 0) {
            at = safeAt - 1
        } else {
            val prevRing = (ringAt - 1 downTo 0).firstOrNull { ringsById[order[it]]?.stories?.isNotEmpty() == true }
            if (prevRing != null) {
                startFromEnd = true
                ringAt = prevRing
            }
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        if (ring == null || story == null) { LaunchedEffect(Unit) { onClose() }; return@Dialog }
        LaunchedEffect(ring.conversation, story.message.id) { vm.seen(ring, story) }
        val video = story.message.content is MessageContent.Video
        var videoReady by remember(ring.conversation, story.message.id) { mutableStateOf(!video) }
        var videoDurationMs by remember(ring.conversation, story.message.id) { mutableStateOf<Long?>(null) }
        var replyText by remember(ring.conversation, story.message.id) { mutableStateOf("") }
        var replyFocused by remember(ring.conversation, story.message.id) { mutableStateOf(false) }
        var sendingReply by remember(ring.conversation, story.message.id) { mutableStateOf(false) }
        var replyFeedback by remember(ring.conversation, story.message.id) { mutableStateOf<String?>(null) }
        val userPaused = paused || panel || menu || deleting != null || replyFocused || replyText.isNotEmpty() || sendingReply
        val hold = userPaused || !videoReady
        LaunchedEffect(ring.conversation, story.message.id, hold, videoDurationMs) {
            if (hold) return@LaunchedEffect
            val total = if (video) {
                (videoDurationMs ?: (story.message.content as MessageContent.Video).media.durationMs ?: 15_000L).coerceIn(1_500L, 60_000L)
            } else {
                5_000L
            }
            progress.animateTo(1f, tween(((1f - progress.value) * total).toInt().coerceAtLeast(1), easing = LinearEasing))
            next()
        }
        // Who saw my story, fetched again whenever the list is opened.
        LaunchedEffect(story.message.id, panel) { if (ring.mine) viewers = vm.viewers(story) ?: viewers ?: emptyList() }
        androidx.activity.compose.BackHandler(enabled = panel) { panel = false }
        val density = androidx.compose.ui.platform.LocalDensity.current
        val focusManager = LocalFocusManager.current
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val sheet = maxHeight * 0.6f
            val top = with(density) { WindowInsets.statusBars.getTop(this).toFloat() + 12.dp.toPx() }
            // With the list open the story sits small above it, as a card.
            val small = ((maxHeight - sheet).value - with(density) { top.toDp().value } - 16f) / maxHeight.value
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val scale = 1f - (1f - small) * opened
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                        translationY = top * opened
                        // The spring overshoots a little past closed; corners can't go below nothing.
                        shape = RoundedCornerShape((48 * opened.coerceIn(0f, 1f)).dp)
                        clip = opened > 0f
                    }
                    .pointerInput(ring.conversation, story.message.id, panel, replyFocused) {
                        detectTapGestures(
                            onPress = { if (!panel && !replyFocused) { paused = true; tryAwaitRelease(); paused = false } },
                            onTap = { o ->
                                when {
                                    replyFocused -> focusManager.clearFocus()
                                    panel -> panel = false
                                    o.x < size.width / 3f -> previous()
                                    else -> next()
                                }
                            },
                        )
                    }
                    .pointerInput(ring.mine) {
                        if (!ring.mine) return@pointerInput
                        var pulled = 0f
                        detectVerticalDragGestures(
                            onDragStart = { pulled = 0f },
                            onDragEnd = {
                                if (pulled < -120f) panel = true
                                if (pulled > 120f) panel = false
                            },
                        ) { change, amount -> pulled += amount; change.consume() }
                    },
            ) {
                StoryContent(
                    vm = vm,
                    story = story,
                    paused = userPaused,
                    onVideoReady = { videoReady = it },
                    onVideoDuration = { videoDurationMs = it },
                    onVideoEnded = { next() },
                )
            }

            Column(
                Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - opened }
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                    .statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ring.stories.forEachIndexed { i, _ ->
                        Box(Modifier.weight(1f).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f))) {
                            val shown = when { i < safeAt -> 1f; i == safeAt -> progress.value; else -> 0f }
                            Box(Modifier.fillMaxWidth(shown).height(2.5.dp).background(Color.White))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TalkoraAvatar(name = ring.name, photo = ring.photo, size = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Text(if (ring.mine) "Your story" else ring.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(story.message.sentAt.formatChatListTime(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                    }
                    Icon(
                        TalkoraIcons.Close, contentDescription = "Close", tint = Color.White,
                        modifier = Modifier.size(28.dp).clickable(onClick = onClose),
                    )
                }
            }

            val meId by vm.me.collectAsStateWithLifecycle()
            val reactionsByUser = remember(story.message.reactions) {
                buildMap {
                    story.message.reactions.forEach { (emoji, users) ->
                        users.forEach { uid -> put(uid, emoji) }
                    }
                }
            }
            val totalReactions = remember(story.message.reactions) {
                story.message.reactions.values.sumOf { it.size }
            }

            if (ring.mine) {
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { alpha = 1f - opened }
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
                        .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val seen = viewers.orEmpty()
                    val activityLabel = when {
                        seen.isEmpty() && totalReactions == 0 -> "Activity"
                        seen.isEmpty() -> "$totalReactions reaction${if (totalReactions == 1) "" else "s"}"
                        totalReactions == 0 -> "${seen.size} viewer${if (seen.size == 1) "" else "s"}"
                        else -> "${seen.size} · $totalReactions ❤"
                    }
                    StoryAction(
                        label = activityLabel,
                        onClick = { if (!panel) panel = true },
                    ) {
                        if (seen.isEmpty()) Icon(TalkoraIcons.Eye, null, tint = Color.White, modifier = Modifier.size(24.dp))
                        else Box(Modifier.width((24 + 14 * (seen.size.coerceAtMost(3) - 1)).dp).height(24.dp)) {
                            seen.take(3).forEachIndexed { i, r ->
                                Box(Modifier.padding(start = (14 * i).dp).clip(CircleShape).border(1.5.dp, Color.Black, CircleShape)) {
                                    TalkoraAvatar(name = r.name, size = 24.dp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    StoryAction(label = "Create", onClick = onAdd) {
                        Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Box {
                        StoryAction(label = "More", onClick = { menu = true }) {
                            Icon(TalkoraIcons.MoreHorizontal, contentDescription = "More", tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                        androidx.compose.material3.DropdownMenu(
                            expanded = menu, onDismissRequest = { menu = false },
                            containerColor = TalkoraTheme.colors.surfaceElevated,
                        ) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Delete story", color = TalkoraTheme.colors.destructive) },
                                leadingIcon = { Icon(TalkoraIcons.Trash, null, tint = TalkoraTheme.colors.destructive) },
                                onClick = { menu = false; deleting = story },
                            )
                        }
                    }
                }

                if (opened > 0f) {
                    ViewersPanel(
                        viewers = viewers,
                        reactions = story.message.reactions,
                        reactionsByUser = reactionsByUser,
                        onClose = { panel = false },
                        onDelete = { deleting = story },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheet)
                            .graphicsLayer { translationY = (1f - opened) * sheet.toPx() },
                    )
                }
            } else {
                val myReaction = meId?.let { reactionsByUser[it] }
                var burst by remember(story.message.id) { mutableStateOf<Pair<String, Int>?>(null) }
                val burstProgress = remember(burst) { Animatable(0f) }
                LaunchedEffect(burst) {
                    if (burst != null) {
                        burstProgress.animateTo(1f, tween(700, easing = LinearEasing))
                        burst = null
                    }
                }
                LaunchedEffect(replyFeedback) {
                    if (replyFeedback != null) {
                        kotlinx.coroutines.delay(2_200)
                        replyFeedback = null
                    }
                }
                burst?.let { (emoji, _) ->
                    val p = burstProgress.value
                    Text(
                        text = emoji,
                        fontSize = 48.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(bottom = 140.dp)
                            .graphicsLayer {
                                translationY = -p * 180f
                                val s = 0.7f + (1f - kotlin.math.abs(p - 0.35f)) * 0.55f
                                scaleX = s
                                scaleY = s
                                alpha = (1f - p).coerceIn(0f, 1f)
                            },
                    )
                }
                fun submitReply() {
                    val trimmed = replyText.trim()
                    if (trimmed.isEmpty() || sendingReply) return
                    sendingReply = true
                    focusManager.clearFocus()
                    vm.reply(ring, story, trimmed) { err ->
                        sendingReply = false
                        if (err == null) {
                            replyText = ""
                            replyFeedback = "Reply sent"
                        } else {
                            replyFeedback = err
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))))
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    replyFeedback?.let { note ->
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.72f),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        ) {
                            Text(
                                text = note,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                    StoryReactionBar(
                        selected = myReaction,
                        onPick = { emoji ->
                            val next = if (emoji == myReaction) null else emoji
                            vm.react(ring, story, next)
                            if (next != null) burst = next to ((burst?.second ?: 0) + 1)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    StoryReplyBar(
                        value = replyText,
                        placeholder = "Reply to ${ring.name.substringBefore(' ')}…",
                        sending = sendingReply,
                        onValueChange = { replyText = it.take(1_000) },
                        onFocusChanged = { replyFocused = it },
                        onSend = ::submitReply,
                    )
                }
            }
        }
        deleting?.let { gone ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                containerColor = TalkoraTheme.colors.surfaceElevated,
                title = { Text("Delete this story?", color = TalkoraTheme.colors.textPrimary) },
                text = { Text("It goes for everyone who can see it.", color = TalkoraTheme.colors.textSecondary) },
                confirmButton = {
                    TextButton(onClick = {
                        deleting = null
                        panel = false
                        vm.delete(gone)
                        if (ring.stories.size <= 1) {
                            onClose()
                        } else if (safeAt >= ring.stories.size - 1) {
                            at = (ring.stories.size - 2).coerceAtLeast(0)
                        }
                    }) { Text("Delete", color = TalkoraTheme.colors.destructive) }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = TalkoraTheme.colors.textSecondary) } },
            )
        }
    }
}

/** An icon over a word, for the bar under my own story; big enough that neighbours can't be hit by mistake. */
@Composable
private fun StoryAction(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

private val STORY_REACTIONS = listOf("❤️", "😂", "😮", "😢", "🔥", "👏")

/** Quick emoji reactions at the bottom of a friend's story. */
@Composable
private fun StoryReactionBar(
    selected: String?,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = TalkoraTheme.colors.accent
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = CircleShape,
            color = Color.Black.copy(alpha = 0.5f),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                STORY_REACTIONS.forEach { emoji ->
                    val active = emoji == selected
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(if (active) accent.copy(alpha = 0.35f) else Color.Transparent)
                            .then(if (active) Modifier.border(1.5.dp, accent, CircleShape) else Modifier)
                            .clickable { onPick(emoji) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(emoji, fontSize = 24.sp)
                    }
                }
            }
        }
    }
}

/** Slides up under my story: who has seen it and reacted, newest first. Pulled down to close. */
@Composable
private fun ViewersPanel(
    viewers: List<Receipt>?,
    reactions: Map<String, List<UserId>>,
    reactionsByUser: Map<UserId, String>,
    onClose: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    val colors = TalkoraTheme.colors
    Surface(modifier, color = colors.surfaceElevated, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
        Column(Modifier.navigationBarsPadding()) {
            Column(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    var pulled = 0f
                    detectVerticalDragGestures(
                        onDragStart = { pulled = 0f },
                        onDragEnd = { if (pulled > 60f) onClose() },
                    ) { change, amount -> pulled += amount; change.consume() }
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.padding(top = 10.dp).size(width = 38.dp, height = 4.dp).clip(CircleShape).background(colors.textSecondary.copy(alpha = 0.4f)))
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TalkoraIcons.Eye, null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            viewers == null -> "Viewers"
                            viewers.isEmpty() -> "No viewers yet"
                            else -> "${viewers.size} viewer${if (viewers.size == 1) "" else "s"}"
                        },
                        color = colors.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.IconButton(onClick = onDelete) {
                        Icon(TalkoraIcons.Trash, contentDescription = "Delete story", tint = colors.textSecondary)
                    }
                }
            }
            if (reactions.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(reactions.entries.sortedByDescending { it.value.size }, key = { it.key }) { (emoji, users) ->
                        Surface(shape = CircleShape, color = colors.surfaceSubtle) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(emoji, fontSize = 16.sp)
                                Text(users.size.toString(), style = MaterialTheme.typography.labelMedium, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            androidx.compose.material3.HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.15f))
            when {
                viewers == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(26.dp))
                }
                viewers.isEmpty() -> Text(
                    "Friends who open your story show up here. Anyone with read receipts off won't.",
                    color = colors.textSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                )
                else -> LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 6.dp)) {
                    items(viewers, key = { it.user.value }) { r ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TalkoraAvatar(name = r.name, size = 44.dp)
                            Column(Modifier.weight(1f)) {
                                Text(r.name, color = colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                r.readAt?.let { Text(it.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary) }
                            }
                            reactionsByUser[r.user]?.let { emoji ->
                                Surface(shape = CircleShape, color = colors.surfaceSubtle) {
                                    Text(emoji, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryContent(
    vm: StoriesViewModel,
    story: Story,
    paused: Boolean,
    onVideoReady: (Boolean) -> Unit,
    onVideoDuration: (Long) -> Unit,
    onVideoEnded: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val c = story.message.content) {
            is MessageContent.Image -> {
                AsyncImage(model = c.media.localPreview ?: c.media.ref, contentDescription = c.caption.ifBlank { "Story photo" },
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Caption(c.caption)
            }
            is MessageContent.Video -> {
                var uri by remember(story.message.id) { mutableStateOf(c.media.localPreview) }
                var failed by remember(story.message.id) { mutableStateOf(false) }
                var attempt by remember(story.message.id) { mutableIntStateOf(0) }
                LaunchedEffect(story.message.id, attempt) {
                    if (uri == null) {
                        failed = false
                        val ref = c.media.ref
                        if (ref == null) {
                            failed = true
                        } else {
                            val loaded = vm.video(ref)
                            if (loaded != null) uri = loaded else failed = true
                        }
                    }
                }
                val shown = uri
                when {
                    shown != null -> VideoPlayer(
                        uri = shown,
                        modifier = Modifier.fillMaxSize(),
                        play = !paused,
                        controls = false,
                        onDuration = onVideoDuration,
                        onReady = onVideoReady,
                        onEnded = onVideoEnded,
                    )
                    failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Couldn't load video", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        Surface(
                            onClick = { failed = false; attempt++ },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.2f),
                        ) {
                            Text("Try again", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                        }
                    }
                    else -> CircularProgressIndicator(color = Color.White)
                }
                Caption(c.caption)
            }
            is MessageContent.Text -> Box(
                Modifier.fillMaxSize().background(TalkoraTheme.colors.accent).padding(32.dp), contentAlignment = Alignment.Center,
            ) {
                Text(c.text, color = Color.White, fontSize = 26.sp, lineHeight = 34.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            }
            else -> Text("Can't show this story", color = Color.White)
        }
    }
}

@Composable
private fun Caption(text: String) {
    if (text.isBlank()) return
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 144.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            text, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Frosted reply pill at the bottom of a friend's story; sends into the direct chat. */
@Composable
private fun StoryReplyBar(
    value: String,
    placeholder: String,
    sending: Boolean,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onSend: () -> Unit,
) {
    val accent = TalkoraTheme.colors.accent
    val onAccent = TalkoraTheme.colors.onAccent
    val canSend = value.isNotBlank() && !sending
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Black.copy(alpha = 0.55f),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = !sending,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChanged(it.isFocused) },
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (canSend) accent else Color.White.copy(alpha = 0.14f))
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = TalkoraIcons.Send,
                        contentDescription = "Send reply",
                        tint = if (canSend) onAccent else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

private fun storyReplyPrefix(story: Story): String = when (val c = story.message.content) {
    is MessageContent.Text -> {
        val raw = c.text.trim().replace('\n', ' ')
        val snippet = if (raw.length > 48) raw.take(48) + "…" else raw
        "↩ Replied to your story: \"$snippet\""
    }
    is MessageContent.Image -> if (c.caption.isNotBlank()) {
        val raw = c.caption.trim().replace('\n', ' ')
        val snippet = if (raw.length > 48) raw.take(48) + "…" else raw
        "↩ Replied to your photo story: \"$snippet\""
    } else "↩ Replied to your photo story"
    is MessageContent.Video -> if (c.caption.isNotBlank()) {
        val raw = c.caption.trim().replace('\n', ' ')
        val snippet = if (raw.length > 48) raw.take(48) + "…" else raw
        "↩ Replied to your video story: \"$snippet\""
    } else "↩ Replied to your video story"
    else -> "↩ Replied to your story"
}

/** Who won't see a story, and what they need to do. */
internal fun notShownText(names: List<String>): String {
    val who = when (names.size) {
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
    return "$who can't see it until they update Relay and sign in."
}
