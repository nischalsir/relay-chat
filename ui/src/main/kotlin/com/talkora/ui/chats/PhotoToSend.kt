package com.talkora.ui.chats

import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.isRelay
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.ui.capture.CameraScreen
import com.talkora.ui.capture.PhotoEditor
import com.talkora.ui.capture.SendOptions
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CameraViewModel @Inject constructor(
    private val media: MediaRepository,
    private val messages: MessageRepository,
) : ViewModel() {
    fun newFile(kind: MessageKind): Uri = media.createCaptureUri(kind)

    /** The same photo or video to each chosen chat; each chat gets its own copy. */
    fun sendTo(chats: List<ConversationId>, item: OutgoingMedia, done: (sent: Int) -> Unit) {
        viewModelScope.launch {
            val results = chats.map { id -> async { messages.sendMedia(id, listOf(item)) } }.awaitAll()
            done(results.count { it is AppResult.Success })
        }
    }
}

/** What was taken, and how it should go, until people are picked. */
private class Taken(val uri: Uri, val kind: MessageKind, val caption: String = "", val hd: Boolean = false, val once: Boolean = false)

/**
 * The camera on the chat list, as WhatsApp does it: take a photo, edit it and write a caption, then pick one or more
 * chats and send it to all of them. A video skips the editing. Sent to one chat, that chat opens ([onOpen]).
 */
@Composable
fun rememberPhotoToSend(chats: List<ConversationSummary>, onOpen: (ConversationId) -> Unit): () -> Unit {
    val camera: CameraViewModel = hiltViewModel()
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Uri?>(null) }
    var taken by remember { mutableStateOf<Taken?>(null) }

    if (open) {
        CameraScreen(
            newFile = camera::newFile,
            onClose = { open = false },
            onCaptured = { uri, kind ->
                open = false
                if (kind == MessageKind.IMAGE) editing = uri else taken = Taken(uri, kind)
            },
        )
    }
    editing?.let { photo ->
        PhotoEditor(
            source = photo,
            onDone = {},
            onCancel = { editing = null },
            sending = SendOptions(next = true) { uri, caption, hd, once ->
                editing = null
                taken = Taken(uri, MessageKind.IMAGE, caption, hd, once)
            },
        )
    }
    taken?.let { item ->
        SendToChats(
            chats = chats.filter {
                it.otherAccepted &&
                    it.accepted &&
                    it.otherUser?.isRelay != true &&
                    (it.channel == null || it.channel?.admin == true) &&
                    it.group?.left != true
            },
            video = item.kind == MessageKind.VIDEO,
            onBack = { taken = null },
            onSend = { picked, caption ->
                taken = null
                camera.sendTo(picked, OutgoingMedia(item.uri, item.kind, caption ?: item.caption, item.hd, item.once)) { sent ->
                    if (sent < picked.size) {
                        Toast.makeText(context, "Sent to $sent of ${picked.size} chats", Toast.LENGTH_SHORT).show()
                    } else if (sent > 1) {
                        Toast.makeText(context, "Sent to $sent chats", Toast.LENGTH_SHORT).show()
                    }
                    if (picked.size == 1 && sent > 0) onOpen(picked.single())
                }
            },
        )
    }

    return { open = true }
}

/**
 * Pick one or more chats; the chosen names show at the bottom beside the send button. A video skips the photo editor,
 * where photos get their caption, so its caption is written here and passed to [onSend] (null for a photo).
 */
@Composable
private fun SendToChats(chats: List<ConversationSummary>, video: Boolean, onBack: () -> Unit, onSend: (List<ConversationId>, String?) -> Unit) {
    val colors = TalkoraTheme.colors
    val picked = remember { mutableStateListOf<ConversationId>() }
    var caption by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    val shown = chats.filter { query.isBlank() || it.title.contains(query.trim(), ignoreCase = true) }

    Dialog(
        onDismissRequest = { if (searching) { searching = false; query = "" } else onBack() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { if (searching) { searching = false; query = "" } else onBack() }.semantics { contentDescription = "Back" },
                    contentAlignment = Alignment.Center,
                ) { Icon(TalkoraIcons.Back, contentDescription = null, tint = colors.textPrimary) }
                if (searching) {
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        if (query.isEmpty()) Text("Search...", color = colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
                        BasicTextField(
                            value = query, onValueChange = { query = it.take(60) }, singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary), cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search chats" },
                        )
                    }
                } else {
                    Text(
                        if (video) "Send video to" else "Send photo to", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
                        modifier = Modifier.weight(1f).padding(start = 8.dp),
                    )
                }
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { searching = !searching; if (!searching) query = "" }
                        .semantics { contentDescription = if (searching) "Close search" else "Search" },
                    contentAlignment = Alignment.Center,
                ) { Icon(if (searching) TalkoraIcons.Close else TalkoraIcons.Search, contentDescription = null, tint = colors.textPrimary) }
            }
            if (chats.isEmpty()) {
                Text("Start a chat first.", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
            } else if (shown.isEmpty()) {
                Text("No matching chats.", color = colors.textSecondary, modifier = Modifier.padding(20.dp))
            }
            LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (shown.isNotEmpty()) item {
                    Text(
                        "Recent chats", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
                items(shown, key = { it.id.value }) { chat ->
                    val on = chat.id in picked
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable { if (on) picked.remove(chat.id) else picked.add(chat.id) }
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                            .semantics { contentDescription = (if (on) "Chosen: " else "") + chat.title },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box {
                            TalkoraAvatar(name = chat.title, photo = chat.photo, size = 46.dp)
                            if (on) {
                                Surface(shape = CircleShape, color = colors.accent, modifier = Modifier.align(Alignment.BottomEnd).size(20.dp)) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(TalkoraIcons.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(13.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(chat.title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (video) {
                Box(Modifier.fillMaxWidth().background(colors.surfaceSubtle).padding(horizontal = 20.dp, vertical = 12.dp)) {
                    if (caption.isEmpty()) Text("Add a caption...", color = colors.textSecondary, style = MaterialTheme.typography.bodyLarge)
                    BasicTextField(
                        value = caption, onValueChange = { caption = it.take(1000) }, maxLines = 4,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary), cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Caption" },
                    )
                }
            }
            AnimatedVisibility(picked.isNotEmpty(), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
                Row(
                    Modifier.fillMaxWidth().background(colors.surfaceSubtle).padding(start = 20.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        picked.mapNotNull { id -> chats.firstOrNull { it.id == id }?.title }.joinToString(", "),
                        style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    Surface(
                        onClick = { onSend(picked.toList(), if (video) caption.trim() else null) }, shape = CircleShape, color = colors.accent,
                        modifier = Modifier.size(54.dp).semantics { contentDescription = "Send" },
                    ) {
                        Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Send, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(20.dp)) }
                    }
                }
            }
        }
    }
}
