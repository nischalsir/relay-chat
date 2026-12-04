package com.talkora.ui.conversation

import androidx.compose.foundation.horizontalScroll
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.StickerRepository
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popIn
import com.talkora.ui.theme.pressScale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class ComposerPanel { NONE, ATTACH, STICKERS }

@HiltViewModel
class StickersViewModel @Inject constructor(private val stickers: StickerRepository) : ViewModel() {
    val mine: StateFlow<List<Uri>> = stickers.observe().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun add(photo: Uri, failed: () -> Unit) {
        viewModelScope.launch { if (stickers.fromPhoto(photo) is AppResult.Failure) failed() }
    }

    fun keep(ref: MediaRef, result: (Boolean) -> Unit) {
        viewModelScope.launch { result(stickers.fromMessage(ref) is AppResult.Success) }
    }

    fun emoji(emoji: String, ready: (Uri) -> Unit) {
        viewModelScope.launch { (stickers.fromEmoji(emoji) as? AppResult.Success)?.let { ready(it.value) } }
    }

    fun remove(sticker: Uri) {
        viewModelScope.launch { stickers.remove(sticker) }
    }
}

private class Choice(val label: String, val icon: ImageVector, val tint: Color, val onClick: () -> Unit)

/** What the paperclip offers. */
@Composable
internal fun AttachPanel(
    onGallery: () -> Unit, onCamera: () -> Unit, onVideo: () -> Unit, onDocument: () -> Unit, onAudio: () -> Unit, onContact: () -> Unit,
    onLocation: () -> Unit = {},
    onPoll: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val choices = listOf(
        Choice("Gallery", TalkoraIcons.Image, Color(0xFF2F7BEA), onGallery),
        Choice("Camera", TalkoraIcons.Camera, if (colors.isDark) colors.textPrimary else Color(0xFF3B4250), onCamera),
        Choice("Document", TalkoraIcons.Document, Color(0xFF1E90E8), onDocument),
        Choice("Contact", TalkoraIcons.PersonCircle, Color(0xFF16A6D9), onContact),
        Choice("Audio", TalkoraIcons.Waveform, Color(0xFFF2554A), onAudio),
        Choice("Video", TalkoraIcons.Video, Color(0xFFF08C1C), onVideo),
        Choice("Location", TalkoraIcons.MapPin, Color(0xFF1FA855), onLocation),
        Choice("Poll", TalkoraIcons.Star, Color(0xFF8B5CF6), onPoll),
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        choices.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { choice ->
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .pressScale(interaction, 0.92f)
                            .clip(RoundedCornerShape(16.dp))
                            .clickable(interactionSource = interaction, indication = null, onClick = choice.onClick)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            shadowElevation = 1.dp,
                            border = androidx.compose.foundation.BorderStroke(1.dp, colors.surfaceBorder),
                            modifier = Modifier.size(62.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(choice.icon, contentDescription = null, tint = choice.tint, modifier = Modifier.size(28.dp))
                            }
                        }
                        Text(
                            choice.label, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

private val emojiStickers = (
    "😀 😂 🤣 😊 😍 🥰 😘 😎 🤩 🥳 😇 🙃 😉 😜 🤪 😏 😴 🤤 🥺 😭 😤 😡 🤯 😱 🥶 🤔 🤫 🙄 😬 🤗 🫡 🫠 " +
        "👍 👎 👏 🙌 🙏 💪 🤝 ✌️ 🤞 🤙 👌 👋 🫶 ❤️ 🧡 💛 💚 💙 💜 🖤 💔 💯 🔥 ✨ 🎉 🎊 🎂 🎁 🏆 ⚽ 🏏 🎮 🎵 ☕ 🍕 🍔 🍜 🥟 🍰 🍻 " +
        "🐶 🐱 🐼 🦁 🐯 🐸 🐵 🦄 🐝 🦋 🌸 🌹 🌈 ☀️ 🌙 ⭐ ⛰️ 🏖️ 🚗 ✈️ 🚀 💀 👻 🤖 💩 👀 🧠 💤 💬 ✅ ❌"
    ).split(' ')

/** Large emoji, and stickers made from one's own photos. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPanel(
    mine: List<Uri>, onSticker: (Uri) -> Unit, onEmoji: (String) -> Unit, onCreate: (Uri) -> Unit, onRemove: (Uri) -> Unit,
    onGif: (com.talkora.core.contracts.Gif) -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val gifVm: GifViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    // Emoji, GIFs, Stickers, Memes, then one's own.
    var tab by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(if (mine.isNotEmpty()) 4 else 0) }
    var removing by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onCreate) }
    Column(Modifier.fillMaxWidth().height(360.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf("Emoji", "GIFs", "Stickers", "Memes", "Mine").forEachIndexed { index, label ->
                val chosen = tab == index
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { tab = index }, interactionSource = interaction, shape = CircleShape,
                    color = if (chosen) colors.accentSoft else Color.Transparent, modifier = Modifier.pressScale(interaction, 0.93f),
                ) {
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = if (chosen) colors.accent else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
        }
        Crossfade(tab, label = "stickerTab") { current ->
            if (current in 1..3) {
                val kind = listOf(com.talkora.core.contracts.GifKind.GIF, com.talkora.core.contracts.GifKind.STICKER, com.talkora.core.contracts.GifKind.MEME)[current - 1]
                GifShelfView(kind, gifVm, onGif)
                return@Crossfade
            }
            val showOwn = current == 4
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (showOwn) 4 else 6),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showOwn) {
                    item {
                        Surface(
                            onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            shape = RoundedCornerShape(20.dp), color = Color.Transparent, border = BorderStroke(1.5.dp, colors.dashedBorder),
                            modifier = Modifier.padding(6.dp).aspectRatio(1f).semantics { contentDescription = "Make a sticker" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(TalkoraIcons.Plus, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(26.dp))
                            }
                        }
                    }
                    items(mine, key = { it.toString() }) { sticker ->
                        val interaction = remember { MutableInteractionSource() }
                        AsyncImage(
                            model = sticker, contentDescription = "Sticker", contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .animateItem()
                                .padding(6.dp)
                                .aspectRatio(1f)
                                .pressScale(interaction, 0.85f)
                                .combinedClickable(
                                    interactionSource = interaction, indication = null,
                                    onClick = { onSticker(sticker) }, onLongClick = { removing = sticker },
                                ),
                        )
                    }
                } else {
                    items(emojiStickers) { emoji ->
                        val interaction = remember { MutableInteractionSource() }
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .pressScale(interaction, 0.78f)
                                .clip(CircleShape)
                                .clickable(interactionSource = interaction, indication = null) { onEmoji(emoji) },
                            contentAlignment = Alignment.Center,
                        ) { Text(emoji, fontSize = 31.sp) }
                    }
                }
            }
        }
    }
    removing?.let { sticker ->
        AlertDialog(
            onDismissRequest = { removing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Remove this sticker?", color = colors.textPrimary) },
            text = { Text("Stickers you already sent stay in their chats.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { onRemove(sticker); removing = null }) { Text("Remove", color = colors.destructive, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

/** A picture or video that can be looked at a single time. Android keeps it out of screenshots and recordings. */
@Composable
internal fun OnceViewer(opened: com.talkora.core.contracts.OpenedOnce, onClose: () -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onClose,
        properties = androidx.compose.ui.window.DialogProperties(
            usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
            securePolicy = androidx.compose.ui.window.SecureFlagPolicy.SecureOn,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            if (opened.voice) OnceVoice(opened.file)
            else if (opened.video) VideoPlayer(opened.file)
            else AsyncImage(opened.file, contentDescription = "View-once photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Surface(
                onClick = onClose, shape = CircleShape, color = Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 44.dp).size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Text(
                "This closes for good", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 56.dp),
            )
        }
    }
}

/** Heard once, then gone. */
@Composable
private fun OnceVoice(file: android.net.Uri) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = androidx.compose.runtime.remember {
        androidx.media3.exoplayer.ExoPlayer.Builder(context).build().apply {
            setMediaItem(androidx.media3.common.MediaItem.fromUri(file))
            prepare()
            playWhenReady = true
        }
    }
    androidx.compose.runtime.DisposableEffect(player) { onDispose { player.release() } }
    var playing by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(true) }
    var position by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var length by androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    androidx.compose.runtime.LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying || (player.playWhenReady && player.playbackState == androidx.media3.common.Player.STATE_BUFFERING)
            position = player.currentPosition
            length = player.duration.coerceAtLeast(0L)
            kotlinx.coroutines.delay(100)
        }
    }
    androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(TalkoraIcons.Once, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
        androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
        Text("Voice message \u00B7 plays once", style = MaterialTheme.typography.titleMedium, color = Color.White)
        androidx.compose.foundation.layout.Spacer(Modifier.size(28.dp))
        Surface(
            onClick = {
                if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) player.seekTo(0)
                if (player.isPlaying) player.pause() else player.play()
            },
            shape = CircleShape, color = Color.White, modifier = Modifier.size(72.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(if (playing) TalkoraIcons.Pause else TalkoraIcons.Play, contentDescription = if (playing) "Pause" else "Play",
                    tint = Color.Black, modifier = Modifier.size(30.dp))
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.size(24.dp))
        androidx.compose.material3.LinearProgressIndicator(
            progress = { if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f },
            color = Color.White, trackColor = Color.White.copy(alpha = 0.25f),
            modifier = Modifier.padding(horizontal = 48.dp).fillMaxWidth(),
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        Text(
            com.talkora.ui.components.formatDurationMs(position) + " / " + com.talkora.ui.components.formatDurationMs(length),
            style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f),
        )
    }
}
