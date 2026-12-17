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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
        Choice("Camera", TalkoraIcons.Camera, Color(0xFFEC4899), onCamera),
        Choice("Document", TalkoraIcons.Document, Color(0xFF1E90E8), onDocument),
        Choice("Contact", TalkoraIcons.PersonCircle, Color(0xFF16A6D9), onContact),
        Choice("Audio", TalkoraIcons.Waveform, Color(0xFFF2554A), onAudio),
        Choice("Video", TalkoraIcons.Video, Color(0xFFF08C1C), onVideo),
        Choice("Location", TalkoraIcons.MapPin, Color(0xFF1FA855), onLocation),
        Choice("Poll", TalkoraIcons.Star, Color(0xFF8B5CF6), onPoll),
    )
    // Small coloured marks in two rows of four, so the newest photos show right under them.
    Column(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        choices.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { choice ->
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .pressScale(interaction, 0.88f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(interactionSource = interaction, indication = null, onClick = choice.onClick)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // The kit's attach buttons: a round coloured button with a white mark, the name under it.
                        Box(
                            Modifier.size(52.dp).clip(CircleShape).background(choice.tint),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(choice.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(25.dp))
                        }
                        Text(
                            choice.label, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary,
                            maxLines = 1, modifier = Modifier.padding(top = 7.dp),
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

/** Large emoji, GIFs, and stickers made from one's own photos. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPanel(
    mine: List<Uri>, onSticker: (Uri) -> Unit, onEmoji: (String) -> Unit, onCreate: (Uri) -> Unit, onRemove: (Uri) -> Unit,
    onGif: (com.talkora.core.contracts.Gif) -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val gifVm: GifViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val packsVm: com.talkora.ui.packs.PacksViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val installed by packsVm.installed.collectAsStateWithLifecycle()
    val stickerPacks = installed.filter { it.pack.kind == com.talkora.core.contracts.PackKind.STICKERS }
    val verified = com.talkora.ui.relay.LocalVerified.current
    val openPacks = com.talkora.ui.packs.LocalOpenPacks.current
    // Gifts have their own button beside the composer, which opens the gift panel straight away.
    val baseTabs = listOf("Emoji", "GIFs", "Stickers", "Memes", "Mine")
    var tab by rememberSaveable {
        androidx.compose.runtime.mutableIntStateOf(if (mine.isNotEmpty()) 4 else 0)
    }
    val tabCount = baseTabs.size + stickerPacks.size
    androidx.compose.runtime.LaunchedEffect(tabCount) { if (tab >= tabCount) tab = 0 }
    val activeTab = tab.coerceIn(0, (tabCount - 1).coerceAtLeast(0))
    var removing by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onCreate) }
    Column(Modifier.fillMaxWidth().heightIn(min = 250.dp, max = 370.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            (baseTabs + stickerPacks.map { it.pack.name }).forEachIndexed { index, label ->
                val chosen = activeTab == index
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { tab = index }, interactionSource = interaction, shape = CircleShape,
                    color = if (chosen) colors.accentSoft else Color.Transparent,
                    modifier = Modifier.pressScale(interaction, 0.93f),
                ) {
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = if (chosen) colors.accent else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp),
                    )
                }
            }
            if (openPacks != null) {
                Surface(onClick = openPacks, shape = CircleShape, color = Color.Transparent, border = BorderStroke(1.dp, colors.surfaceBorder)) {
                    Text(
                        "+ More", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.accent,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
        Crossfade(activeTab, label = "stickerTab") { current ->
            val shifted = current
            if (shifted in 1..3) {
                val kind = listOf(com.talkora.core.contracts.GifKind.GIF, com.talkora.core.contracts.GifKind.STICKER, com.talkora.core.contracts.GifKind.MEME)[shifted - 1]
                GifShelfView(kind, gifVm, onGif)
                return@Crossfade
            }
            stickerPacks.getOrNull(current - baseTabs.size)?.let { have ->
                val locked = have.pack.verifiedOnly && !verified.isVerified
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(have.files, key = { it.path }) { file ->
                        val interaction = remember { MutableInteractionSource() }
                        AsyncImage(
                            model = file, contentDescription = "Sticker", contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .padding(6.dp)
                                .aspectRatio(1f)
                                .pressScale(interaction, 0.85f)
                                .clickable(interactionSource = interaction, indication = null) {
                                    if (locked) verified.onOpenVerifiedPage() else onSticker(android.net.Uri.fromFile(file))
                                },
                        )
                    }
                }
                return@Crossfade
            }
            val showOwn = shifted == 4
            LazyVerticalGrid(
                columns = GridCells.Fixed(if (showOwn) 4 else 6),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                if (showOwn) {
                    item(key = "make_sticker") {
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
                    items(emojiStickers, key = { it }) { emoji ->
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
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black)
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            if (opened.video) VideoPlayer(opened.file)
            else AsyncImage(opened.file, contentDescription = "View-once photo", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            Surface(
                onClick = onClose, shape = CircleShape, color = Color.Black.copy(alpha = 0.5f),
                modifier = Modifier.align(Alignment.TopStart).padding(start = 16.dp, top = 12.dp).size(44.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
            Text(
                "This closes for good", style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f),
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp),
            )
        }
    }
}
