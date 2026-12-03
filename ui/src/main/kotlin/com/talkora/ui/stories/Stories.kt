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
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRepository
import com.talkora.core.contracts.StoryRing
import com.talkora.ui.components.SoftPillTextField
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

@HiltViewModel
class StoriesViewModel @Inject constructor(
    private val stories: StoryRepository,
    private val media: MediaRepository,
) : ViewModel() {
    val rings: StateFlow<List<StoryRing>> = stories.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var posting by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    private fun posted(r: AppResult<Unit>) {
        message = when (r) {
            is AppResult.Success -> "Added to your story. Friends can see it for 24 hours."
            is AppResult.Failure -> r.error.toUserMessage()
        }
        posting = false
    }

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

    fun delete(story: Story) = viewModelScope.launch {
        (stories.delete(story.message.id) as? AppResult.Failure)?.let { message = it.error.toUserMessage() }
    }

    suspend fun viewers(story: Story): List<Receipt>? = (stories.viewers(story.message.id) as? AppResult.Success)?.value

    suspend fun video(ref: MediaRef): Uri? = (media.download(ref) as? AppResult.Success)?.value
}

/** The row of story circles over the chat list: mine first, then friends with something new. */
@Composable
fun StoriesRow(vm: StoriesViewModel) {
    val colors = TalkoraTheme.colors
    val rings by vm.rings.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Int?>(null) }
    var adding by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf<String?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.post(uri, video = context.contentResolver.getType(uri)?.startsWith("video/") == true)
    }
    if (rings.isEmpty()) return

    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(rings, key = { it.conversation.value.ifEmpty { "mine" } }) { ring ->
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(68.dp).clickable {
                    if (ring.mine && ring.stories.isEmpty()) adding = true else open = rings.indexOf(ring)
                },
            ) {
                Box {
                    Box(
                        Modifier.size(64.dp).border(
                            2.5.dp,
                            when {
                                ring.stories.isEmpty() -> Color.Transparent
                                ring.unseen -> colors.accent
                                else -> colors.textSecondary.copy(alpha = 0.35f)
                            },
                            CircleShape,
                        ).padding(4.dp),
                    ) { TalkoraAvatar(name = ring.name, photo = ring.photo, size = 56.dp) }
                    if (ring.mine) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(colors.background).padding(2.dp)
                                .clip(CircleShape).background(colors.accent),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (vm.posting) CircularProgressIndicator(color = Color.White, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                            else Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(14.dp))
                        }
                        DropdownMenu(expanded = adding, onDismissRequest = { adding = false }, containerColor = colors.surfaceElevated) {
                            DropdownMenuItem(
                                text = { Text("Photo or video", color = colors.textPrimary) },
                                leadingIcon = { Icon(TalkoraIcons.Image, null, tint = colors.textPrimary) },
                                onClick = {
                                    adding = false
                                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Text", color = colors.textPrimary) },
                                leadingIcon = { Icon(TalkoraIcons.Edit, null, tint = colors.textPrimary) },
                                onClick = { adding = false; writing = "" },
                            )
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
    }

    vm.message?.let { text ->
        LaunchedEffect(text) { kotlinx.coroutines.delay(3_500); vm.message = null }
        Text(text, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(horizontal = 16.dp))
    }

    writing?.let { text ->
        AlertDialog(
            onDismissRequest = { writing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Text story", color = colors.textPrimary) },
            text = { SoftPillTextField(value = text, onValueChange = { writing = it.take(500) }, placeholder = "What's new?", singleLine = false) },
            confirmButton = {
                TextButton(enabled = text.isNotBlank(), onClick = { vm.postText(text); writing = null }) { Text("Share", color = colors.accent) }
            },
            dismissButton = { TextButton(onClick = { writing = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }

    open?.let { start ->
        StoryViewer(vm, rings, start, onClose = { open = null }, onAdd = { open = null; adding = true })
    }
}

/** Full screen: one story at a time, tapping right for the next and left for the one before; photos stay 5 seconds. */
@Composable
private fun StoryViewer(vm: StoriesViewModel, rings: List<StoryRing>, start: Int, onClose: () -> Unit, onAdd: () -> Unit) {
    var ringAt by remember { mutableIntStateOf(start) }
    val ring = rings.getOrNull(ringAt)
    // Friends start at the first one they haven't seen.
    var at by remember(ringAt) { mutableIntStateOf(ring?.stories?.indexOfFirst { !it.seen }?.takeIf { it >= 0 } ?: 0) }
    val story = ring?.stories?.getOrNull(at)
    var viewers by remember { mutableStateOf<List<Receipt>?>(null) }
    var paused by remember { mutableStateOf(false) }
    val progress = remember(ringAt, at) { Animatable(0f) }

    fun next() {
        val r = ring ?: return onClose()
        if (at < r.stories.size - 1) at++ else if (ringAt < rings.size - 1 && rings[ringAt + 1].stories.isNotEmpty()) ringAt++ else onClose()
    }
    fun previous() {
        if (at > 0) at-- else if (ringAt > 0) ringAt--
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        if (ring == null || story == null) { LaunchedEffect(Unit) { onClose() }; return@Dialog }
        LaunchedEffect(ring.conversation, story.message.id) { vm.seen(ring, story) }
        val video = story.message.content is MessageContent.Video
        LaunchedEffect(ring.conversation, story.message.id, paused) {
            if (paused) return@LaunchedEffect
            val total = if (video) ((story.message.content as MessageContent.Video).media.durationMs ?: 15_000L).coerceIn(3_000L, 60_000L) else 5_000L
            progress.animateTo(1f, tween(((1f - progress.value) * total).toInt(), easing = LinearEasing))
            next()
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(ring.conversation, story.message.id) {
                detectTapGestures(
                    onPress = { paused = true; tryAwaitRelease(); paused = false },
                    onTap = { o -> if (o.x < size.width / 3f) previous() else next() },
                )
            },
        ) {
            StoryContent(vm, story)
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ring.stories.forEachIndexed { i, _ ->
                        Box(Modifier.weight(1f).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f))) {
                            val shown = when { i < at -> 1f; i == at -> progress.value; else -> 0f }
                            Box(Modifier.fillMaxWidth(shown).height(2.5.dp).background(Color.White))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TalkoraAvatar(name = ring.name, photo = ring.photo, size = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Text(if (ring.mine) "Your story" else ring.name, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Text(story.message.sentAt.formatChatListTime(), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                    }
                    Icon(
                        TalkoraIcons.Close, contentDescription = "Close", tint = Color.White,
                        modifier = Modifier.size(28.dp).clickable(onClick = onClose),
                    )
                }
            }
            if (ring.mine) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White.copy(alpha = 0.15f)).clickable {
                            paused = true
                            scope.launch { viewers = vm.viewers(story) ?: emptyList() }
                        }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(TalkoraIcons.Eye, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Text("Seen by", color = Color.White)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(TalkoraIcons.Plus, "Add to your story", tint = Color.White, modifier = Modifier.size(28.dp).clickable(onClick = onAdd))
                        Icon(
                            TalkoraIcons.Trash, "Delete", tint = Color.White,
                            modifier = Modifier.size(28.dp).clickable { vm.delete(story); if (ring.stories.size <= 1) onClose() else next() },
                        )
                    }
                }
            }
        }
        viewers?.let { list ->
            AlertDialog(
                onDismissRequest = { viewers = null; paused = false },
                containerColor = TalkoraTheme.colors.surfaceElevated,
                title = { Text(if (list.isEmpty()) "No one yet" else "Seen by ${list.size}", color = TalkoraTheme.colors.textPrimary) },
                text = {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (list.isEmpty()) item {
                            Text("Friends who have read receipts on show up here once they see it.", color = TalkoraTheme.colors.textSecondary)
                        }
                        items(list, key = { it.user.value }) { r ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TalkoraAvatar(name = r.name, size = 32.dp)
                                Column {
                                    Text(r.name, color = TalkoraTheme.colors.textPrimary)
                                    r.readAt?.let { Text(it.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = TalkoraTheme.colors.textSecondary) }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { viewers = null; paused = false }) { Text("OK", color = TalkoraTheme.colors.accent) } },
            )
        }
    }
}

@Composable
private fun StoryContent(vm: StoriesViewModel, story: Story) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val c = story.message.content) {
            is MessageContent.Image -> {
                AsyncImage(model = c.media.localPreview ?: c.media.ref, contentDescription = c.caption.ifBlank { "Story photo" },
                    contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                Caption(c.caption)
            }
            is MessageContent.Video -> {
                var uri by remember(story.message.id) { mutableStateOf(c.media.localPreview) }
                LaunchedEffect(story.message.id) { if (uri == null) c.media.ref?.let { uri = vm.video(it) } }
                val shown = uri
                if (shown != null) VideoPlayer(shown, Modifier.fillMaxSize())
                else CircularProgressIndicator(color = Color.White)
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
    Box(Modifier.fillMaxSize().navigationBarsPadding().padding(bottom = 80.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            text, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}
