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

/** Large emoji, animated Star Gift stickers, and stickers made from one's own photos. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StickerPanel(
    mine: List<Uri>, onSticker: (Uri) -> Unit, onEmoji: (String) -> Unit, onCreate: (Uri) -> Unit, onRemove: (Uri) -> Unit,
    onGif: (com.talkora.core.contracts.Gif) -> Unit = {},
    starGifts: List<com.talkora.core.contracts.GiftItem> = emptyList(),
    starBalance: Long = 0L,
    onBuyStars: (() -> Unit)? = null,
    onPickStarGift: ((com.talkora.core.contracts.GiftItem) -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val gifVm: GifViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val packsVm: com.talkora.ui.packs.PacksViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val installed by packsVm.installed.collectAsStateWithLifecycle()
    val stickerPacks = installed.filter { it.pack.kind == com.talkora.core.contracts.PackKind.STICKERS }
    val verified = com.talkora.ui.relay.LocalVerified.current
    val openPacks = com.talkora.ui.packs.LocalOpenPacks.current
    val hasStarGifts = onPickStarGift != null
    val baseTabs = if (hasStarGifts) {
        listOf("Stars ✨", "Emoji", "GIFs", "Stickers", "Memes", "Mine")
    } else {
        listOf("Emoji", "GIFs", "Stickers", "Memes", "Mine")
    }
    val offset = if (hasStarGifts) 1 else 0
    var tab by rememberSaveable(hasStarGifts) {
        androidx.compose.runtime.mutableIntStateOf(if (mine.isNotEmpty()) 4 + offset else 0)
    }
    if (tab >= baseTabs.size + stickerPacks.size) tab = 0
    var removing by remember { mutableStateOf<Uri?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onCreate) }
    Column(Modifier.fillMaxWidth().heightIn(min = 250.dp, max = 370.dp)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            (baseTabs + stickerPacks.map { it.pack.name }).forEachIndexed { index, label ->
                val chosen = tab == index
                val interaction = remember { MutableInteractionSource() }
                val isStarTab = hasStarGifts && index == 0
                Surface(
                    onClick = { tab = index }, interactionSource = interaction, shape = CircleShape,
                    color = when {
                        chosen && isStarTab -> Color(0xFFF59E0B).copy(alpha = 0.22f)
                        chosen -> colors.accentSoft
                        else -> Color.Transparent
                    },
                    modifier = Modifier.pressScale(interaction, 0.93f),
                ) {
                    Text(
                        label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
                        color = when {
                            chosen && isStarTab -> Color(0xFFD97706)
                            chosen -> colors.accent
                            else -> colors.textSecondary
                        },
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
        Crossfade(tab, label = "stickerTab") { current ->
            if (hasStarGifts && current == 0) {
                val giftCatalog = remember(starGifts) {
                    starGifts.ifEmpty { com.talkora.ui.wallet.RelayStarSticker.defaultGiftCatalog() }
                }
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp)
                            .padding(bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Tap a Star sticker to send as a gift",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(
                            onClick = { onBuyStars?.invoke() },
                            shape = CircleShape,
                            color = Color(0xFFF59E0B).copy(alpha = 0.16f),
                            border = BorderStroke(0.75.dp, Color(0xFFF59E0B).copy(alpha = 0.45f)),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(TalkoraIcons.Star, contentDescription = null, tint = Color(0xFFF59E0B), modifier = Modifier.size(12.dp))
                                Text(
                                    text = "$starBalance ★",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.textPrimary,
                                )
                                if (onBuyStars != null) {
                                    Icon(TalkoraIcons.Plus, contentDescription = "Buy Stars", tint = Color(0xFFD97706), modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(4),
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(giftCatalog, key = { it.id }) { gift ->
                            val interaction = remember { MutableInteractionSource() }
                            val spec = remember(gift.id) { com.talkora.ui.wallet.RelayStarSticker.byId(gift.id) }
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.surfaceElevated.copy(alpha = 0.72f),
                                border = BorderStroke(0.75.dp, colors.divider.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .pressScale(interaction, 0.88f)
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(interactionSource = interaction, indication = null) {
                                        onPickStarGift?.invoke(gift)
                                    },
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(vertical = 7.dp, horizontal = 4.dp),
                                ) {
                                    if (spec != null) {
                                        com.talkora.ui.wallet.AnimatedStarSticker(spec = spec, size = 54.dp)
                                    } else {
                                        com.talkora.ui.wallet.AnimatedGiftArt(emoji = gift.emoji, accent = Color(0xFFF59E0B), size = 54.dp)
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = gift.name,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Surface(
                                        shape = CircleShape,
                                        color = Color(0xFFF59E0B).copy(alpha = 0.18f),
                                    ) {
                                        Text(
                                            text = "${gift.stars} ★",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFFD97706),
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                return@Crossfade
            }
            val shifted = current - offset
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
