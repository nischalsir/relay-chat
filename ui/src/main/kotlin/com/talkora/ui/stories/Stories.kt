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
    @dagger.hilt.android.qualifiers.ApplicationContext private val appContext: android.content.Context,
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

    fun saveNote(text: String?, closeFriendsOnly: Boolean = false, song: com.talkora.core.contracts.NoteSong? = null) {
        viewModelScope.launch {
            when (val res = extras.setStatusNote(text, closeFriendsOnly, song)) {
                is AppResult.Success -> message = when {
                    text.isNullOrBlank() && song == null -> "Note cleared."
                    closeFriendsOnly -> "Note shared with Close Friends for 24h."
                    else -> "Note shared for 24 hours."
                }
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

    private suspend fun posted(r: AppResult<Unit>, closeFriends: Boolean = false) {
        message = when (r) {
            is AppResult.Success -> {
                val missing = (stories.notShownTo(closeFriends) as? AppResult.Success)?.value.orEmpty()
                val who = if (closeFriends) "Close Friends can see it for 24 hours." else "Friends can see it for 24 hours."
                "Added to your story. $who" + if (missing.isEmpty()) "" else " " + notShownText(missing)
            }
            is AppResult.Failure -> r.error.toUserMessage()
        }
        posting = false
    }

    fun newFile(kind: MessageKind): Uri = media.createCaptureUri(kind)

    fun post(uri: Uri, video: Boolean, closeFriends: Boolean = false) {
        posting = true
        viewModelScope.launch {
            posted(stories.post(OutgoingMedia(uri, if (video) MessageKind.VIDEO else MessageKind.IMAGE), closeFriends), closeFriends)
        }
    }

    fun postText(text: String, closeFriends: Boolean = false) {
        if (text.isBlank()) return
        posting = true
        viewModelScope.launch { posted(stories.postText(text.trim(), closeFriends), closeFriends) }
    }

    fun seen(ring: StoryRing, story: Story) {
        if (!story.seen) viewModelScope.launch { stories.markSeen(ring, story.message.id) }
    }

    /** Optimistic local heart state so tapping Like on a story fills solid red on frame 1 without waiting on network. */
    val optimisticLikes = androidx.compose.runtime.mutableStateMapOf<com.talkora.core.contracts.MessageId, Boolean>()

    fun react(ring: StoryRing, story: Story, emoji: String?, onResult: (String?) -> Unit = {}) {
        val conv = story.conversation ?: ring.conversation
        optimisticLikes[story.message.id] = emoji != null
        viewModelScope.launch {
            when (val res = messages.react(conv, story.message.id, emoji)) {
                is AppResult.Success -> onResult(null)
                is AppResult.Failure -> {
                    optimisticLikes.remove(story.message.id)
                    val err = res.error.toUserMessage()
                    message = err
                    onResult(err)
                }
            }
        }
    }

    private suspend fun prepareStoryReplyThumb(att: com.talkora.core.contracts.Attachment, isVideo: Boolean): Uri? {
        val candidates = buildList {
            if (!isVideo && att.localPreview != null) add(att.localPreview!!)
            att.thumbnail?.let { (media.download(it) as? AppResult.Success)?.value?.let(::add) }
            att.ref?.let { (media.download(it) as? AppResult.Success)?.value?.let(::add) }
            if (isVideo && att.localPreview != null) add(att.localPreview!!)
        }
        if (candidates.isEmpty()) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            for (src in candidates) {
                val bmp = runCatching {
                    appContext.contentResolver.openInputStream(src)?.use {
                        android.graphics.BitmapFactory.decodeStream(it)
                    }
                }.getOrNull() ?: if (isVideo) {
                    runCatching {
                        val retriever = android.media.MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(appContext, src)
                            retriever.getFrameAtTime(0)
                        } finally {
                            retriever.release()
                        }
                    }.getOrNull()
                } else null
                if (bmp != null) {
                    val maxSide = 480
                    val scaled = if (bmp.width > maxSide || bmp.height > maxSide) {
                        val s = maxSide.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
                        android.graphics.Bitmap.createScaledBitmap(
                            bmp,
                            (bmp.width * s).toInt().coerceAtLeast(1),
                            (bmp.height * s).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== bmp) bmp.recycle() }
                    } else bmp
                    val dir = java.io.File(appContext.cacheDir, "capture").apply { mkdirs() }
                    val outFile = java.io.File(dir, "story_reply_${java.util.UUID.randomUUID()}.jpg")
                    val ok = runCatching {
                        outFile.outputStream().use { out ->
                            scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                        }
                    }.getOrDefault(false)
                    scaled.recycle()
                    if (ok && outFile.length() > 0L) return@withContext Uri.fromFile(outFile)
                }
            }
            null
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
            val content = story.message.content
            val mediaAttach = when (content) {
                is MessageContent.Image -> content.media to false
                is MessageContent.Video -> content.media to true
                else -> null
            }
            if (mediaAttach != null) {
                val (att, isVideo) = mediaAttach
                val thumbUri = prepareStoryReplyThumb(att, isVideo)
                if (thumbUri != null) {
                    val caption = com.talkora.ui.conversation.StoryReplyCodec.encodeMediaReply(isVideo, clean)
                    val sent = messages.sendMedia(dm, listOf(OutgoingMedia(thumbUri, MessageKind.IMAGE, caption = caption)))
                    return@launch when (sent) {
                        is AppResult.Success -> onResult(null)
                        is AppResult.Failure -> {
                            val err = sent.error.toUserMessage()
                            message = err
                            onResult(err)
                        }
                    }
                }
            }
            val snippet = (content as? MessageContent.Text)?.text?.takeIf { it.isNotBlank() }
                ?: if (content is MessageContent.Video) "Video story" else "Photo story"
            val body = com.talkora.ui.conversation.StoryReplyCodec.encodeTextReply(snippet, clean)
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
    var viewingOwnNote by remember { mutableStateOf(false) }
    var viewingNote by remember { mutableStateOf<Triple<UserId, String, Pair<MediaRef?, StatusNote>>?>(null) }
    var manageCloseFriends by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refreshExtras() }
    if (rings.isEmpty()) return

    val ringOwnerIds = remember(rings) { rings.map { it.owner }.toSet() }
    val noteOnlyFriends = remember(allFriends, notes, ringOwnerIds) {
        allFriends.filter { it.user in notes && it.user !in ringOwnerIds }
    }

    val myRing = rings.firstOrNull { it.mine }

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(rings, key = { it.owner.value.ifEmpty { "mine" } }) { ring ->
                val note = notes[ring.owner]
                val ringCloseGreen = !ring.mine && ring.hasUnseenCloseFriends
                val showCloseStar = (!ring.mine && ring.hasCloseFriends) || (ring.mine && ring.hasCloseFriends)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(80.dp),
                ) {
                    // Instagram-style merged Note thought-bubble overlapping the top edge of the circular profile picture.
                    Box(
                        modifier = Modifier.width(80.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        // Circular story ring + avatar sits beneath the overlapping thought bubble.
                        Box(
                            modifier = Modifier
                                .padding(top = 20.dp)
                                .clickable {
                                    if (ring.mine && ring.stories.isEmpty()) camera = true else open = rings.indexOf(ring)
                                },
                        ) {
                            Box(
                                Modifier
                                    .size(68.dp)
                                    .border(
                                        width = 2.5.dp,
                                        color = when {
                                            ring.stories.isEmpty() -> Color.Transparent
                                            ringCloseGreen -> Color(0xFF22C55E)
                                            ring.unseen -> colors.accent
                                            ring.mine && ring.hasCloseFriends -> Color(0xFF22C55E).copy(alpha = 0.7f)
                                            else -> colors.textSecondary.copy(alpha = 0.35f)
                                        },
                                        shape = CircleShape,
                                    )
                                    .padding(4.dp),
                            ) {
                                TalkoraAvatar(name = ring.name, photo = ring.photo, size = 60.dp)
                            }
                            if (ring.mine) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (vm.posting) CircularProgressIndicator(color = Color.White, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                                    else Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                            } else if (showCloseStar) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(TalkoraIcons.Star, contentDescription = "Close Friends story", tint = Color.White, modifier = Modifier.size(11.dp))
                                }
                            }
                        }

                        // Thought-bubble pill merged onto the top edge of the profile avatar (Instagram style).
                        val bubbleLabel = note?.text ?: if (ring.mine) "Note…" else null
                        if (bubbleLabel != null) {
                            InstagramThoughtPill(
                                text = bubbleLabel,
                                hasNote = note != null,
                                closeFriends = note?.isCloseFriends == true,
                                songTitle = note?.song?.title,
                                onClick = {
                                    if (ring.mine) {
                                        if (note != null) viewingOwnNote = true else editingNote = true
                                    } else if (note != null) {
                                        viewingNote = Triple(ring.owner, ring.name, ring.photo to note)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = if (ring.mine) "Your note" else ring.name.substringBefore(' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ring.unseen || note != null) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            items(noteOnlyFriends, key = { "note_${it.user.value}" }) { friend ->
                val note = notes[friend.user] ?: return@items
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(80.dp)
                        .clickable { viewingNote = Triple(friend.user, friend.name, friend.photo to note) },
                ) {
                    Box(modifier = Modifier.width(80.dp), contentAlignment = Alignment.TopCenter) {
                        Box(modifier = Modifier.padding(top = 20.dp)) {
                            Box(Modifier.size(68.dp).padding(4.dp)) {
                                TalkoraAvatar(name = friend.name, photo = friend.photo, size = 60.dp)
                            }
                            if (note.isCloseFriends) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(TalkoraIcons.Star, contentDescription = "Close Friends note", tint = Color.White, modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                        InstagramThoughtPill(
                            text = note.text,
                            hasNote = true,
                            closeFriends = note.isCloseFriends,
                            songTitle = note.song?.title,
                            onClick = { viewingNote = Triple(friend.user, friend.name, friend.photo to note) },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = friend.name.substringBefore(' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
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

    if (viewingOwnNote) {
        val myOwnerId = myRing?.owner ?: meId
        val existingNote = myOwnerId?.let { notes[it] }
        if (existingNote == null) {
            viewingOwnNote = false
        } else {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { viewingOwnNote = false },
                containerColor = colors.surfaceElevated,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.padding(top = 34.dp)) {
                            TalkoraAvatar(name = myRing?.name ?: "You", photo = myRing?.photo, size = 84.dp)
                        }
                        InstagramThoughtPill(
                            text = existingNote.text,
                            hasNote = true,
                            closeFriends = existingNote.isCloseFriends,
                            songTitle = existingNote.song?.title,
                            maxLines = 3,
                            onClick = {},
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (existingNote.isCloseFriends) "Shared with Close Friends" else "Shared with Friends",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (existingNote.isCloseFriends) Color(0xFF22C55E) else colors.textSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                    existingNote.song?.let { song ->
                        Spacer(Modifier.height(14.dp))
                        NoteMusicCard(song = song, autoPlay = true)
                    }
                    Spacer(Modifier.height(18.dp))
                    androidx.compose.material3.Button(
                        onClick = {
                            viewingOwnNote = false
                            editingNote = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Leave a new note", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            viewingOwnNote = false
                            vm.saveNote(null, false)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Delete note", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (editingNote) {
        val myOwnerId = myRing?.owner ?: meId
        val existingNote = myOwnerId?.let { notes[it] }
        InstagramNoteComposerDialog(
            myName = myRing?.name ?: "You",
            myPhoto = myRing?.photo,
            initialText = "",
            initialCloseFriends = existingNote?.isCloseFriends == true,
            closeFriendsCount = closeFriends.size,
            onEditCloseFriends = {
                vm.refreshCloseFriendsList()
                manageCloseFriends = true
            },
            onDismiss = { editingNote = false },
            onClear = {
                editingNote = false
                vm.saveNote(null, false)
            },
            onShare = { text, cfOnly, song ->
                editingNote = false
                vm.saveNote(text, cfOnly, song)
            },
        )
    }

    viewingNote?.let { (ownerId, ownerName, photoAndNote) ->
        val (ownerPhoto, note) = photoAndNote
        var reply by remember(note.userId) { mutableStateOf("") }
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { viewingNote = null },
            containerColor = colors.surfaceElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.padding(top = 34.dp)) {
                        TalkoraAvatar(name = ownerName, photo = ownerPhoto, size = 84.dp)
                    }
                    InstagramThoughtPill(
                        text = note.text,
                        hasNote = true,
                        closeFriends = note.isCloseFriends,
                        songTitle = note.song?.title,
                        maxLines = 3,
                        onClick = {},
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ownerName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                    if (note.isCloseFriends) {
                        Surface(shape = CircleShape, color = Color(0xFF22C55E).copy(alpha = 0.16f)) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(TalkoraIcons.Star, null, tint = Color(0xFF22C55E), modifier = Modifier.size(11.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Close Friends", style = MaterialTheme.typography.labelSmall, color = Color(0xFF22C55E), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                note.song?.let { song ->
                    Spacer(Modifier.height(12.dp))
                    NoteMusicCard(song = song, autoPlay = true)
                }
                Spacer(Modifier.height(14.dp))
                // Quick emoji reactions that send straight to DM
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("❤️", "😂", "🔥", "😮", "👏").forEach { emoji ->
                        Surface(
                            onClick = {
                                viewingNote = null
                                vm.replyToNote(ownerId, note.text, emoji) {}
                            },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 20.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (reply.isEmpty()) {
                                Text("Reply to ${ownerName.substringBefore(' ')}…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                            }
                            BasicTextField(
                                value = reply,
                                onValueChange = { reply = it.take(500) },
                                textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                                cursorBrush = SolidColor(colors.accent),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = {
                                    if (reply.isNotBlank()) {
                                        val txt = reply
                                        viewingNote = null
                                        vm.replyToNote(ownerId, note.text, txt) {}
                                    }
                                }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (reply.isNotBlank()) {
                                val txt = reply
                                viewingNote = null
                                vm.replyToNote(ownerId, note.text, txt) {}
                            }
                        },
                        enabled = reply.isNotBlank(),
                        shape = CircleShape,
                        color = if (reply.isNotBlank()) colors.accent else colors.surfaceSubtle,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Send, contentDescription = "Send reply", tint = if (reply.isNotBlank()) Color.White else colors.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (manageCloseFriends) {
        androidx.compose.material3.ModalBottomSheet(
            onDismissRequest = { manageCloseFriends = false },
            containerColor = colors.surfaceElevated,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF22C55E)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Star, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Text("Close Friends", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Choose who sees your Close Friends stories and notes. Nobody is notified when you edit this list.",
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
                                    colors = androidx.compose.material3.CheckboxDefaults.colors(checkedColor = Color(0xFF22C55E)),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                androidx.compose.material3.Button(
                    onClick = { manageCloseFriends = false },
                    shape = RoundedCornerShape(14.dp),
                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Done (${closeFriends.size})", fontWeight = FontWeight.SemiBold)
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
            closeFriendsCount = closeFriends.size,
            onEditCloseFriends = {
                vm.refreshCloseFriendsList()
                manageCloseFriends = true
            },
            onCancel = { editing = null },
            onShare = { uri, video, cf ->
                editing = null
                vm.post(uri, video, closeFriends = cf)
            },
        )
    }

    open?.let { start ->
        StoryViewer(vm, rings, start, onClose = { open = null }, onAdd = { open = null; camera = true })
    }
}

/** Instagram-style thought-bubble pill with its two signature trailing dots resting on the avatar. */
@Composable
private fun InstagramThoughtPill(
    text: String,
    hasNote: Boolean,
    closeFriends: Boolean,
    songTitle: String? = null,
    maxLines: Int = 2,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val green = Color(0xFF22C55E)
    val bg = when {
        hasNote -> colors.surfaceElevated
        else -> colors.surfaceSubtle
    }
    val stroke = when {
        closeFriends -> green.copy(alpha = 0.75f)
        hasNote -> colors.divider
        else -> colors.divider.copy(alpha = 0.7f)
    }
    Column(horizontalAlignment = Alignment.Start) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(14.dp),
            color = bg,
            shadowElevation = if (hasNote) 3.dp else 1.dp,
            border = androidx.compose.foundation.BorderStroke(if (closeFriends) 1.dp else 0.75.dp, stroke),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            ) {
                if (!songTitle.isNullOrBlank()) {
                    Text(
                        text = "🎵 $songTitle",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val showText = songTitle.isNullOrBlank() || !text.startsWith("🎵 ")
                if (showText) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (closeFriends) {
                            Icon(TalkoraIcons.Star, contentDescription = "Close Friends note", tint = green, modifier = Modifier.size(10.dp))
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelSmall.copy(lineHeight = 13.sp),
                            color = if (hasNote) colors.textPrimary else colors.textSecondary,
                            maxLines = maxLines,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }
        // Signature two thought-bubble dots connecting pill to the top of the avatar.
        Box(
            modifier = Modifier
                .padding(start = 12.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(bg)
                .border(0.75.dp, stroke, CircleShape),
        )
        Box(
            modifier = Modifier
                .padding(start = 18.dp, top = 1.dp)
                .size(4.5.dp)
                .clip(CircleShape)
                .background(bg)
                .border(0.5.dp, stroke, CircleShape),
        )
    }
}

/** Instagram-style full-screen visual Note composer: type directly inside the thought bubble floating over your avatar. */
@Composable
private fun InstagramNoteComposerDialog(
    myName: String,
    myPhoto: MediaRef?,
    initialText: String,
    initialCloseFriends: Boolean,
    closeFriendsCount: Int,
    onEditCloseFriends: () -> Unit,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onShare: (text: String, closeFriendsOnly: Boolean, song: com.talkora.core.contracts.NoteSong?) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var draft by remember(initialText) { mutableStateOf(initialText) }
    var closeFriendsOnly by remember(initialCloseFriends) { mutableStateOf(initialCloseFriends) }
    var selectedSong by remember { mutableStateOf<com.talkora.core.contracts.NoteSong?>(null) }
    var pickingMusic by remember { mutableStateOf(false) }
    val green = Color(0xFF22C55E)
    val canShare = draft.trim().isNotEmpty() || selectedSong != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Top bar: Close · "New note" · Share
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    text = "New note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = {
                        if (closeFriendsOnly && closeFriendsCount == 0) {
                            onEditCloseFriends()
                        } else if (canShare) {
                            onShare(draft.trim(), closeFriendsOnly, selectedSong)
                        }
                    },
                    enabled = canShare,
                    shape = CircleShape,
                    color = if (canShare) (if (closeFriendsOnly) green else colors.accent) else colors.surfaceSubtle,
                ) {
                    Text(
                        text = "Share",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canShare) Color.White else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            // Center visual stage: live thought-bubble right on top of your large circular avatar
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.padding(top = 62.dp)) {
                            TalkoraAvatar(name = myName, photo = myPhoto, size = 108.dp)
                        }
                        Column(horizontalAlignment = Alignment.Start) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = colors.surfaceElevated,
                                shadowElevation = 6.dp,
                                border = androidx.compose.foundation.BorderStroke(
                                    width = if (closeFriendsOnly) 1.5.dp else 1.dp,
                                    color = if (closeFriendsOnly) green else colors.divider,
                                ),
                                modifier = Modifier.width(240.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        selectedSong?.let { song ->
                                            Text(
                                                text = "🎵 ${song.title}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.accent,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(bottom = 4.dp),
                                            )
                                        }
                                        Box(contentAlignment = Alignment.Center) {
                                            if (draft.isEmpty()) {
                                                Text(
                                                    text = if (selectedSong != null) "Add a thought (optional)…" else "Share a thought…",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = colors.textSecondary,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                            BasicTextField(
                                                value = draft,
                                                onValueChange = { draft = it.replace('\n', ' ').take(60) },
                                                textStyle = TextStyle(
                                                    color = colors.textPrimary,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    textAlign = TextAlign.Center,
                                                ),
                                                cursorBrush = SolidColor(if (closeFriendsOnly) green else colors.accent),
                                                maxLines = 3,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(start = 42.dp)
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceElevated)
                                    .border(1.dp, if (closeFriendsOnly) green else colors.divider, CircleShape),
                            )
                            Box(
                                modifier = Modifier
                                    .padding(start = 54.dp, top = 2.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceElevated)
                                    .border(1.dp, if (closeFriendsOnly) green else colors.divider, CircleShape),
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "${draft.length}/60 · Disappears in 24h",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    val chosen = selectedSong
                    if (chosen != null) {
                        NoteMusicCard(
                            song = chosen,
                            autoPlay = true,
                            onRemove = { selectedSong = null },
                            onClick = { pickingMusic = true },
                        )
                    } else {
                        Surface(
                            onClick = { pickingMusic = true },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            border = androidx.compose.foundation.BorderStroke(0.75.dp, colors.divider),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("🎵", fontSize = 15.sp)
                                Text("Add music", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                            }
                        }
                    }
                    if (initialText.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = onClear) {
                            Text("Leave empty / Delete note", color = colors.destructive, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            if (pickingMusic) {
                MusicPickerSheet(
                    initialSong = selectedSong,
                    onDismiss = { pickingMusic = false },
                    onPick = { picked ->
                        selectedSong = picked
                        pickingMusic = false
                    },
                )
            }

            // Bottom Instagram-style audience bar: Friends vs Close Friends (+ Edit list)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = { closeFriendsOnly = false },
                    shape = CircleShape,
                    color = if (!closeFriendsOnly) colors.accentSoft else colors.surfaceSubtle,
                    border = if (!closeFriendsOnly) androidx.compose.foundation.BorderStroke(1.dp, colors.accent) else null,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(TalkoraIcons.Friends, null, tint = if (!closeFriendsOnly) colors.accent else colors.textSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Friends",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!closeFriendsOnly) colors.accent else colors.textSecondary,
                        )
                    }
                }
                Surface(
                    onClick = {
                        closeFriendsOnly = true
                        if (closeFriendsCount == 0) onEditCloseFriends()
                    },
                    shape = CircleShape,
                    color = if (closeFriendsOnly) green.copy(alpha = 0.16f) else colors.surfaceSubtle,
                    border = if (closeFriendsOnly) androidx.compose.foundation.BorderStroke(1.dp, green) else null,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(TalkoraIcons.Star, null, tint = if (closeFriendsOnly) green else colors.textSecondary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (closeFriendsCount > 0) "Close Friends ($closeFriendsCount)" else "Close Friends",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (closeFriendsOnly) green else colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                }
                Surface(
                    onClick = onEditCloseFriends,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Edit, contentDescription = "Edit Close Friends", tint = colors.textPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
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
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (ring.mine) "Your story" else ring.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            if (story.closeFriends) {
                                Surface(shape = CircleShape, color = Color(0xFF22C55E)) {
                                    Row(
                                        Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(TalkoraIcons.Star, null, tint = Color.White, modifier = Modifier.size(10.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("Close Friends", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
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
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StoryReplyBar(
                            value = replyText,
                            placeholder = "Reply to ${ring.name.substringBefore(' ')}…",
                            sending = sendingReply,
                            onValueChange = { replyText = it.take(1_000) },
                            onFocusChanged = { replyFocused = it },
                            onSend = ::submitReply,
                            modifier = Modifier.weight(1f),
                        )
                        val effectiveMe = meId ?: rings.firstOrNull { it.mine }?.owner
                        val serverLiked = effectiveMe != null && story.message.reactions.any { (emoji, users) ->
                            emoji.isNotBlank() && users.any { it.value.equals(effectiveMe.value, ignoreCase = true) }
                        }
                        val liked = vm.optimisticLikes[story.message.id] ?: serverLiked
                        val fillAlpha by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (liked) 1f else 0f,
                            animationSpec = tween(durationMillis = 160),
                            label = "storyHeartFill",
                        )
                        val heartScale by androidx.compose.animation.core.animateFloatAsState(
                            targetValue = if (liked) 1.16f else 1f,
                            animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.42f, stiffness = 520f),
                            label = "storyHeart",
                        )
                        // Clean Instagram-style single Love heart icon (no circle ring, fills solid red instantly on like).
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clickable(
                                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    val nextLiked = !liked
                                    vm.react(ring, story, if (nextLiked) "❤️" else null) { err ->
                                        if (err != null) replyFeedback = err
                                    }
                                    if (nextLiked) burst = "❤️" to ((burst?.second ?: 0) + 1)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            androidx.compose.foundation.Canvas(
                                modifier = Modifier
                                    .size(28.dp)
                                    .graphicsLayer {
                                        scaleX = heartScale
                                        scaleY = heartScale
                                    },
                            ) {
                                val w = size.width
                                val h = size.height
                                val heart = androidx.compose.ui.graphics.Path().apply {
                                    moveTo(w * 0.5f, h * 0.86f)
                                    cubicTo(w * 0.14f, h * 0.62f, w * 0.04f, h * 0.34f, w * 0.24f, h * 0.18f)
                                    cubicTo(w * 0.36f, h * 0.09f, w * 0.47f, h * 0.17f, w * 0.5f, h * 0.27f)
                                    cubicTo(w * 0.53f, h * 0.17f, w * 0.64f, h * 0.09f, w * 0.76f, h * 0.18f)
                                    cubicTo(w * 0.96f, h * 0.34f, w * 0.86f, h * 0.62f, w * 0.5f, h * 0.86f)
                                    close()
                                }
                                if (fillAlpha > 0.01f) {
                                    drawPath(
                                        path = heart,
                                        color = Color(0xFFFF3040).copy(alpha = fillAlpha),
                                        style = androidx.compose.ui.graphics.drawscope.Fill,
                                    )
                                }
                                if (fillAlpha < 0.99f) {
                                    drawPath(
                                        path = heart,
                                        color = Color.White.copy(alpha = 1f - fillAlpha),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(
                                            width = 2.2.dp.toPx(),
                                            cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                            join = androidx.compose.ui.graphics.StrokeJoin.Round,
                                        ),
                                    )
                                }
                            }
                        }
                    }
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
    modifier: Modifier = Modifier,
) {
    val accent = TalkoraTheme.colors.accent
    val onAccent = TalkoraTheme.colors.onAccent
    val canSend = value.isNotBlank() && !sending
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Black.copy(alpha = 0.55f),
        border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        modifier = modifier,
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
