package com.talkora.ui.conversation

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
) {
    val choices = listOf(
        Choice("Gallery", TalkoraIcons.Image, Color(0xFF3B7DDD), onGallery),
        Choice("Camera", TalkoraIcons.Camera, Color(0xFFE0446D), onCamera),
        Choice("Video", TalkoraIcons.Video, Color(0xFFD9822B), onVideo),
        Choice("Document", TalkoraIcons.Document, Color(0xFF7C5CDB), onDocument),
        Choice("Audio", TalkoraIcons.Waveform, Color(0xFF2E9E6B), onAudio),
        Choice("Contact", TalkoraIcons.PersonCircle, Color(0xFF2B95B8), onContact),
    )
    val colors = TalkoraTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        choices.chunked(3).forEachIndexed { line, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEachIndexed { column, choice ->
                    val interaction = remember { MutableInteractionSource() }
                    Column(
                        Modifier
                            .weight(1f)
                            .popIn(line * 3 + column)
                            .pressScale(interaction, 0.9f)
                            .clip(RoundedCornerShape(22.dp))
                            .clickable(interactionSource = interaction, indication = null, onClick = choice.onClick)
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = choice.tint.copy(alpha = if (colors.isDark) 0.2f else 0.12f),
                            modifier = Modifier.fillMaxWidth().height(58.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(choice.icon, contentDescription = null, tint = choice.tint, modifier = Modifier.size(25.dp))
                            }
                        }
                        Text(
                            choice.label, style = MaterialTheme.typography.labelMedium, color = colors.textPrimary,
                            modifier = Modifier.padding(top = 7.dp),
                        )
                    }
                }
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
) {
    val colors = TalkoraTheme.colors
    var own by rememberSaveable { mutableStateOf(mine.isNotEmpty()) }
    var removing by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onCreate) }
    Column(Modifier.fillMaxWidth().height(310.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(false to "Emoji", true to "My stickers").forEach { (tab, label) ->
                val chosen = own == tab
                val interaction = remember { MutableInteractionSource() }
                Surface(
                    onClick = { own = tab }, interactionSource = interaction, shape = CircleShape,
                    color = if (chosen) colors.accentSoft else Color.Transparent, modifier = Modifier.pressScale(interaction, 0.93f),
                ) {
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = if (chosen) colors.accent else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                    )
                }
            }
        }
        Crossfade(own, label = "stickerTab") { showOwn ->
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
            if (opened.video) VideoPlayer(opened.file)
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
