package com.talkora.ui.stories

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Highlight
import com.talkora.core.contracts.HighlightItem
import com.talkora.core.contracts.HighlightKind
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.UserId
import com.talkora.ui.conversation.VideoPlayer
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One profile's highlights. Created per profile, keyed by the user. */
@HiltViewModel
class HighlightsViewModel @Inject constructor(
    private val profiles: ProfileRepository,
    private val media: MediaRepository,
) : ViewModel() {
    private val _list = MutableStateFlow<List<Highlight>?>(null)
    val list = _list.asStateFlow()
    private var user: UserId? = null

    fun load(user: UserId) {
        this.user = user
        viewModelScope.launch {
            (profiles.highlights(user) as? AppResult.Success)?.let { _list.value = it.value }
        }
    }

    fun removeItem(item: HighlightItem) {
        viewModelScope.launch { profiles.removeHighlightItem(item.id); user?.let(::load) }
    }

    fun delete(highlight: Highlight) {
        viewModelScope.launch { profiles.deleteHighlight(highlight.id); user?.let(::load) }
    }

    fun rename(highlight: Highlight, title: String) {
        viewModelScope.launch { profiles.renameHighlight(highlight.id, title); user?.let(::load) }
    }

    suspend fun video(item: HighlightItem): Uri? = item.media?.let { (media.download(it) as? AppResult.Success)?.value }
}

/** The circles under a profile's bio. Shows nothing when there are none (or they aren't friends). */
@Composable
fun HighlightsRow(user: UserId, isMe: Boolean, modifier: Modifier = Modifier) {
    val vm: HighlightsViewModel = hiltViewModel(key = "highlights-${user.value}")
    val list by vm.list.collectAsStateWithLifecycle()
    LaunchedEffect(user) { vm.load(user) }
    val shown = list.orEmpty().filter { it.items.isNotEmpty() }
    if (shown.isEmpty()) return
    val colors = TalkoraTheme.colors
    var open by remember { mutableStateOf<Highlight?>(null) }
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        shown.forEach { h ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(68.dp).clickable { open = h }) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape).border(2.dp, colors.divider, CircleShape).padding(3.dp).clip(CircleShape)
                        .background(colors.surfaceElevated),
                    contentAlignment = Alignment.Center,
                ) {
                    val cover = h.items.firstOrNull { it.kind == HighlightKind.PHOTO }?.media
                    if (cover != null) {
                        AsyncImage(model = cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } else {
                        Text(h.title.take(1).uppercase(), color = colors.accent, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                    }
                }
                Text(
                    h.title, style = MaterialTheme.typography.labelSmall, color = colors.textPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
    open?.let { h ->
        HighlightViewer(
            highlight = shown.firstOrNull { it.id == h.id } ?: h,
            isMe = isMe,
            vm = vm,
            onClose = { open = null },
        )
    }
}

@Composable
private fun HighlightViewer(highlight: Highlight, isMe: Boolean, vm: HighlightsViewModel, onClose: () -> Unit) {
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val items = highlight.items
        var index by remember(highlight.id) { mutableIntStateOf(0) }
        if (items.isEmpty()) {
            LaunchedEffect(Unit) { onClose() }
            return@Dialog
        }
        val at = index.coerceIn(0, items.lastIndex)
        val item = items[at]
        var progress by remember(item.id) { mutableFloatStateOf(0f) }
        var paused by remember { mutableStateOf(false) }
        var menu by remember { mutableStateOf(false) }
        var renaming by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        fun next() { if (at < items.lastIndex) index = at + 1 else onClose() }
        fun previous() { if (at > 0) index = at - 1 }
        if (item.kind != HighlightKind.VIDEO) {
            LaunchedEffect(item.id, paused) {
                while (progress < 1f) {
                    if (!paused) progress += 0.01f
                    delay(50)
                }
                next()
            }
        }
        Box(
            Modifier.fillMaxSize().background(Color.Black).pointerInput(item.id) {
                detectTapGestures(
                    onPress = {
                        paused = true
                        try {
                            tryAwaitRelease()
                        } finally {
                            paused = false
                        }
                    },
                    onTap = { o -> if (o.x < size.width / 3f) previous() else next() },
                )
            },
        ) {
            when (item.kind) {
                HighlightKind.PHOTO -> AsyncImage(item.media, contentDescription = item.caption.ifBlank { highlight.title }, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                HighlightKind.VIDEO -> {
                    var uri by remember(item.id) { mutableStateOf<Uri?>(null) }
                    var failed by remember(item.id) { mutableStateOf(false) }
                    LaunchedEffect(item.id) { uri = vm.video(item); failed = uri == null }
                    val shown = uri
                    when {
                        shown != null -> VideoPlayer(
                            uri = shown, modifier = Modifier.fillMaxSize(), play = !paused, controls = false,
                            onPosition = { progress = it.coerceIn(0f, 1f) }, onEnded = { next() },
                        )
                        failed -> Text("Couldn't load this video", color = Color.White, modifier = Modifier.align(Alignment.Center))
                        else -> CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                    }
                }
                HighlightKind.TEXT -> Box(Modifier.fillMaxSize().background(TalkoraTheme.colors.accent).padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(item.caption, color = Color.White, fontSize = 26.sp, lineHeight = 34.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
                }
            }
            if (item.kind != HighlightKind.TEXT && item.caption.isNotBlank()) {
                Text(
                    item.caption, color = Color.White, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 64.dp, start = 24.dp, end = 24.dp)
                        .clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    items.forEachIndexed { i, _ ->
                        LinearProgressIndicator(
                            progress = { if (i < at) 1f else if (i == at) progress else 0f },
                            color = Color.White, trackColor = Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.weight(1f).height(3.dp).clip(CircleShape),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Text(highlight.title, color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    if (isMe) {
                        Box {
                            IconButton(onClick = { menu = true; paused = true }) {
                                Icon(TalkoraIcons.MoreHorizontal, contentDescription = "More", tint = Color.White)
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false; paused = false }, containerColor = TalkoraTheme.colors.surfaceElevated) {
                                DropdownMenuItem(text = { Text("Rename highlight") }, onClick = { menu = false; renaming = true })
                                DropdownMenuItem(
                                    text = { Text("Remove from highlight", color = TalkoraTheme.colors.destructive) },
                                    onClick = { menu = false; paused = false; vm.removeItem(item); if (items.size == 1) onClose() },
                                )
                                DropdownMenuItem(
                                    text = { Text("Delete highlight", color = TalkoraTheme.colors.destructive) },
                                    onClick = { menu = false; confirmDelete = true },
                                )
                            }
                        }
                    }
                    IconButton(onClick = onClose) { Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White) }
                }
            }
        }
        if (renaming) {
            var title by remember { mutableStateOf(highlight.title) }
            AlertDialog(
                onDismissRequest = { renaming = false; paused = false },
                containerColor = TalkoraTheme.colors.surfaceElevated,
                title = { Text("Rename highlight") },
                text = { com.talkora.ui.components.SoftPillTextField(title, { title = it.take(24) }, placeholder = "Highlight name") },
                confirmButton = { TextButton(onClick = { vm.rename(highlight, title); renaming = false; paused = false }, enabled = title.isNotBlank()) { Text("Save") } },
                dismissButton = { TextButton(onClick = { renaming = false; paused = false }) { Text("Cancel") } },
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false; paused = false },
                containerColor = TalkoraTheme.colors.surfaceElevated,
                title = { Text("Delete ${highlight.title}?") },
                text = { Text("Everything in it goes from your profile. Your stories themselves aren't affected.") },
                confirmButton = { TextButton(onClick = { vm.delete(highlight); confirmDelete = false; onClose() }) { Text("Delete", color = TalkoraTheme.colors.destructive) } },
                dismissButton = { TextButton(onClick = { confirmDelete = false; paused = false }) { Text("Cancel") } },
            )
        }
    }
}

/** From your own story: pick a highlight to keep it in, or start a new one. */
@Composable
internal fun AddToHighlightDialog(
    highlights: List<Highlight>?,
    busy: Boolean,
    onPick: (Highlight) -> Unit,
    onCreate: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var title by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        containerColor = colors.surfaceElevated,
        title = { Text("Add to highlight", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "It stays on your profile for your friends after the 24 hours. Highlights are stored like profile photos, not end-to-end encrypted.",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                )
                when {
                    busy -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 12.dp)) {
                        CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = colors.accent)
                        Spacer(Modifier.width(10.dp))
                        Text("Adding…", color = colors.textSecondary)
                    }
                    highlights == null -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(18.dp), color = colors.accent)
                    else -> highlights.forEach { h ->
                        Surface(onClick = { onPick(h) }, shape = RoundedCornerShape(12.dp), color = colors.background, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                                Text(h.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                                Text("${h.items.size}", color = colors.textSecondary)
                            }
                        }
                    }
                }
                if (!busy) {
                    com.talkora.ui.components.SoftPillTextField(
                        title, { title = it.take(24) }, placeholder = "New highlight name",
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onCreate(title.trim()) }, enabled = !busy && title.isNotBlank()) { Text("Create & add", color = colors.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("Cancel", color = colors.textSecondary) } },
    )
}
