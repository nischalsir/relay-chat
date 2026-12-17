package com.talkora.ui.conversation

import androidx.compose.animation.togetherWith
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.border
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.UserId
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/** One more thing the ⋮ menu offers for the picked message(s). */
internal class MenuAction(val label: String, val danger: Boolean = false, val onClick: () -> Unit)

/**
 * The top bar while messages are picked: back, how many, and the common actions as icons; the rest under ⋮.
 * An action that does not apply (Reply with two messages picked, say) is left out.
 */
@Composable
internal fun MessageActionBar(
    count: Int,
    onClose: () -> Unit,
    onReply: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onStar: (() -> Unit)?,
    starred: Boolean,
    onDelete: () -> Unit,
    onForward: (() -> Unit)?,
    menu: List<MenuAction>,
    onTranslate: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    var open by remember { mutableStateOf(false) }
    // Keep at most 5 action buttons on the bar so 360dp phones never clip the count or ⋮ menu.
    val overflowMenu = remember(menu, onEdit, onTranslate) {
        buildList {
            if (onEdit != null) add(MenuAction("Edit", onClick = onEdit))
            if (onTranslate != null && menu.none { it.label.equals("Translate", ignoreCase = true) }) {
                add(MenuAction("Translate", onClick = onTranslate))
            }
            addAll(menu)
        }
    }
    // The kit's selection bar: a glass close button, the count centred, and the actions in one glass group.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.talkora.ui.components.SoftCircleIconButton(icon = TalkoraIcons.Close, contentDescription = "Done", onClick = onClose)
        // The count in its own glass capsule, so it reads clearly over any wallpaper.
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            // The number rolls up as more are picked (down as fewer), and the capsule grows with it.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.glass)
                    .border(0.5.dp, colors.glassBorder, CircleShape)
                    .animateContentSize(androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                val style = MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp, fontFeatureSettings = "tnum")
                androidx.compose.animation.AnimatedContent(
                    targetState = count,
                    transitionSpec = {
                        val up = targetState > initialState
                        (androidx.compose.animation.slideInVertically { if (up) it else -it } + androidx.compose.animation.fadeIn()) togetherWith
                            (androidx.compose.animation.slideOutVertically { if (up) -it else it } + androidx.compose.animation.fadeOut()) using
                            androidx.compose.animation.SizeTransform(clip = false)
                    },
                    label = "count",
                ) { n ->
                    Text("$n", style = style, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1)
                }
                Text(" selected", style = style, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, maxLines = 1)
            }
        }
        // Buttons that only fit one message (Reply) narrow away when a second is picked: the pill's right edge stays put
        // and its left edge draws in, with nothing sliding about.
        com.talkora.ui.components.GlassButtonGroup {
            AnimatedBarIcon(onReply) { BarIcon(TalkoraIcons.Reply, "Reply", it) }
            AnimatedBarIcon(onStar) { BarIcon(TalkoraIcons.Star, if (starred) "Unstar" else "Star", tint = if (starred) colors.accent else null, onClick = it) }
            BarIcon(TalkoraIcons.Trash, "Delete", onDelete, tint = colors.destructive)
            AnimatedBarIcon(onForward) { BarIcon(TalkoraIcons.Forward, "Forward", it) }
            if (overflowMenu.isNotEmpty()) {
                Box {
                    BarIcon(TalkoraIcons.MoreHorizontal, "More options", { open = true })
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.surfaceElevated, shape = RoundedCornerShape(18.dp)) {
                        overflowMenu.forEach { item ->
                            DropdownMenuItem(
                                text = { Text(item.label, color = if (item.danger) colors.destructive else colors.textPrimary) },
                                onClick = { open = false; item.onClick() },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Shows [content] while [action] exists, popping in and out instead of jumping. Keeps the last action while leaving. */
@Composable
private fun AnimatedBarIcon(action: (() -> Unit)?, content: @Composable (() -> Unit) -> Unit) {
    var last by remember { mutableStateOf(action) }
    androidx.compose.runtime.SideEffect { if (action != null) last = action }
    val shown = action ?: last
    androidx.compose.animation.AnimatedVisibility(
        visible = action != null,
        enter = androidx.compose.animation.expandHorizontally(PillSpring, expandFrom = Alignment.End) +
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(160, delayMillis = 60)),
        exit = androidx.compose.animation.shrinkHorizontally(PillSpring, shrinkTowards = Alignment.End) +
            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120)),
    ) {
        shown?.let { content(it) }
    }
}

/** The pill's width change: a short ease that ends cleanly (a spring crawled through its last pixels and looked stuck). */
private val PillSpring = androidx.compose.animation.core.tween<androidx.compose.ui.unit.IntSize>(
    durationMillis = 220,
    easing = androidx.compose.animation.core.FastOutSlowInEasing,
)

@Composable
private fun BarIcon(icon: ImageVector, label: String, onClick: () -> Unit, tint: androidx.compose.ui.graphics.Color? = null) {
    // 36dp each inside the glass group, as the kit's group icons.
    Box(
        Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = tint ?: TalkoraTheme.colors.textPrimary, modifier = Modifier.size(22.dp)) }
}

internal val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

/**
 * The quick reactions, floating just above the picked message ([anchor], in window coordinates), or below it near the
 * top of the screen. Taps elsewhere still reach the chat, so more messages can be picked.
 */
@Composable
internal fun ReactionStrip(anchor: Rect, alignEnd: Boolean, mine: Set<String>, onPick: (String) -> Unit, onMore: () -> Unit) {
    val colors = TalkoraTheme.colors
    val verified = com.talkora.ui.relay.LocalVerified.current
    val customReactions by com.talkora.ui.relay.VerifiedPrefs.quickReactions.collectAsStateWithLifecycle()
    val shownReactions = if (verified.isVerified) customReactions else QUICK_REACTIONS
    val gap = with(LocalDensity.current) { 8.dp.roundToPx() }
    val top = with(LocalDensity.current) { 96.dp.roundToPx() }
    val place = remember(anchor, alignEnd) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val x = (if (alignEnd) anchor.right.toInt() - popupContentSize.width else anchor.left.toInt())
                    .coerceIn(gap, (windowSize.width - popupContentSize.width - gap).coerceAtLeast(gap))
                val above = anchor.top.toInt() - popupContentSize.height - gap
                val rawY = if (above >= top) above else anchor.bottom.toInt() + gap
                val maxY = (windowSize.height - popupContentSize.height - gap).coerceAtLeast(top)
                val y = rawY.coerceIn(top, maxY)
                return IntOffset(x, y)
            }
        }
    }
    Popup(popupPositionProvider = place, properties = PopupProperties(focusable = false)) {
        // The kit's reaction capsule: glass, with a soft shadow.
        Surface(
            shape = RoundedCornerShape(28.dp), color = colors.glass, shadowElevation = 10.dp,
            border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.glassBorder),
        ) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                shownReactions.forEach { emoji ->
                    Box(
                        Modifier.size(44.dp).clip(CircleShape)
                            .background(if (emoji in mine) colors.accent.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { onPick(emoji) }
                            .semantics { contentDescription = "React $emoji" },
                        contentAlignment = Alignment.Center,
                    ) { Text(emoji, fontSize = 26.sp) }
                }
                Box(
                    Modifier.padding(start = 2.dp).size(36.dp).clip(CircleShape).background(colors.glassSelection).clickable(onClick = onMore)
                        .semantics { contentDescription = "More reactions" },
                    contentAlignment = Alignment.Center,
                ) { Icon(TalkoraIcons.Plus, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

private data class EmojiCategory(
    val id: String,
    val icon: String,
    val label: String,
    val keywords: String,
    val emojis: List<String>,
)

private val EMOJI_CATEGORIES = listOf(
    EmojiCategory(
        id = "smileys",
        icon = "😀",
        label = "Smileys",
        keywords = "smile happy laugh love cry angry sad face wink blush cool crazy heart eyes tear",
        emojis = (
            "😀 😃 😄 😁 😆 😅 🤣 😂 🙂 🙃 😉 😊 😇 🥰 😍 🤩 😘 😗 😚 😙 🥲 " +
                "😋 😛 😜 🤪 😝 🤑 🤗 🤭 🫢 🫣 🤫 🤔 🫡 🤐 🤨 😐 😑 😶 🫥 😏 😒 " +
                "🙄 😬 😮‍💨 🤥 😌 😔 😪 🤤 😴 😷 🤒 🤕 🤢 🤮 🤧 🥵 🥶 🥴 😵 😵‍💫 🤯 " +
                "🤠 🥳 🥸 😎 🤓 🧐 😕 🫤 😟 🙁 ☹️ 😮 😯 😲 😳 🥺 🥹 😦 😧 😨 😰 " +
                "😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬 😈 👿 💀 ☠️ 💩 🤡 " +
                "👹 👺 👻 👽 👾 🤖 😺 😸 😹 😻 😼 😽 🙀 😿 😾"
            ).split(' '),
    ),
    EmojiCategory(
        id = "gestures",
        icon = "👋",
        label = "Gestures",
        keywords = "hand clap pray ok thumb up down wave peace muscle finger fist hug",
        emojis = (
            "👋 🤚 🖐️ ✋ 🖖 🫱 🫲 🫳 🫴 👌 🤌 🤏 ✌️ 🤞 🫰 🤟 🤘 🤙 👈 👉 👆 " +
                "🖕 👇 ☝️ 🫵 👍 👎 ✊ 👊 🤛 🤜 👏 🙌 🫶 👐 🤲 🤝 🙏 ✍️ 💅 🤳 💪 " +
                "🦾 🦵 🦶 👂 🦻 👃 🧠 🫀 🫁 🦷 🦴 👀 👁️ 👅 👄 🫦 💋 🫂 🗣️ 👤 👥"
            ).split(' '),
    ),
    EmojiCategory(
        id = "hearts",
        icon = "❤️",
        label = "Hearts",
        keywords = "heart love fire sparkle star 100 check cross warning broken kiss hug",
        emojis = (
            "❤️ 🧡 💛 💚 💙 🩵 💜 🤎 🖤 🩶 🤍 🩷 💔 ❤️‍🔥 ❤️‍🩹 ❣️ 💕 💞 💓 💗 💖 " +
                "💘 💝 💟 🔥 ✨ 🌟 💫 💥 💢 💦 💨 🕳️ 💤 💯 ✅ ❌ ⭕ 🛑 ⛔ 🚫 ❗ ❓ " +
                "‼️ ⁉️ ⚠️ ♻️ ⚜️ 🔱 📛 🔰 ⭐ 🌙 ☀️ 🌈 ⚡ ❄️ 🎵 🎶 ➕ ➖ ✖️ ➗ ♾️"
            ).split(' '),
    ),
    EmojiCategory(
        id = "animals",
        icon = "🐶",
        label = "Animals",
        keywords = "dog cat bear panda lion tiger monkey bird flower rose tree sun moon",
        emojis = (
            "🐶 🐱 🐭 🐹 🐰 🦊 🐻 🐼 🐻‍❄️ 🐨 🐯 🦁 🐮 🐷 🐸 🐵 🙈 🙉 🙊 🐔 🐧 " +
                "🐦 🐤 🦆 🦅 🦉 🦇 🐺 🐗 🐴 🦄 🐝 🪱 🐛 🦋 🐌 🐞 🐜 🦟 🐢 🐍 🦎 " +
                "🦖 🦕 🐙 🦑 🦐 🦞 🦀 🐡 🐠 🐟 🐬 🐳 🐋 🦈 🐊 🐘 🦒 🦓 🦘 🐎 🐄 " +
                "🌸 💮 🪷 🏵️ 🌹 🥀 🌺 🌻 🌼 🌷 🌱 🪴 🌲 🌳 🌴 🌵 🍀 🍁 🍂 🍃"
            ).split(' '),
    ),
    EmojiCategory(
        id = "food",
        icon = "🍔",
        label = "Food",
        keywords = "food pizza burger coffee tea beer cake ice cream fruit apple banana mango momo",
        emojis = (
            "🍏 🍎 🍐 🍊 🍋 🍌 🍉 🍇 🍓 🫐 🍈 🍒 🍑 🥭 🍍 🥥 🥝 🍅 🥑 🥦 🌶️ " +
                "🌽 🥕 🧄 🧅 🥔 🥐 🥖 🥨 🧀 🥚 🍳 🥞 🧇 🥓 🥩 🍗 🍖 🌭 🍔 🍟 🍕 " +
                "🫓 🥪 🌮 🌯 🫔 🥙 🧆 🥗 🍝 🍜 🍲 🍛 🍣 🍱 🥟 🍤 🍙 🍚 🍘 🍥 🥠 " +
                "🍦 🍧 🍨 🍩 🍪 🎂 🍰 🧁 🥧 🍫 🍬 🍭 🍮 🍯 🍼 🥛 ☕ 🫖 🍵 🍶 🍾 " +
                "🍷 🍸 🍹 🍺 🍻 🥂 🥃 🧋 🧃 🧉 🧊"
            ).split(' '),
    ),
    EmojiCategory(
        id = "activities",
        icon = "⚽",
        label = "Activities",
        keywords = "party game sport soccer football basketball cricket trophy medal music dance gift",
        emojis = (
            "⚽ 🏀 🏈 ⚾ 🥎 🎾 🏐 🏉 🥏 🎱 🪀 🏓 🏸 🏒 🏑 🥍 🏏 🪃 🥅 ⛳ 🪁 " +
                "🏹 🎣 🤿 🥊 🥋 🎽 🛹 🛼 🛷 ⛸️ 🥌 🎿 ⛷️ 🏂 🏋️ 🤼 🤸 ⛹️ 🤺 🤾 🏌️ " +
                "🧘 🏄 🏊 🚴 🚵 🏆 🥇 🥈 🥉 🏅 🎖️ 🏵️ 🎗️ 🎫 🎟️ 🎪 🎭 🎨 🎬 🎤 🎧 " +
                "🎼 🎹 🥁 🎷 🎺 🎸 🎻 🎲 ♟️ 🎯 🎳 🎮 🎰 🧩 🎉 🎊 🎈 🎁 🎀 🪅 🪩"
            ).split(' '),
    ),
    EmojiCategory(
        id = "travel",
        icon = "✈️",
        label = "Travel",
        keywords = "car plane train rocket ship beach mountain home city globe earth",
        emojis = (
            "🚗 🚕 🚙 🚌 🚎 🏎️ 🚓 🚑 🚒 🚐 🛻 🚚 🚛 🚜 🛵 🏍️ 🚲 🛴 🚂 🚆 🚇 " +
                "🚊 🚉 ✈️ 🛫 🛬 🛩️ 🚀 🛸 🚁 🛶 ⛵ 🚤 🛥️ 🛳️ ⛴️ 🚢 ⚓ ⛽ 🚦 🚥 🗺️ " +
                "🗿 🗽 🗼 🏰 🏯 🏟️ 🎡 🎢 🎠 ⛲ ⛱️ 🏖️ 🏝️ 🏜️ 🌋 ⛰️ 🏔️ 🗻 🏕️ ⛺ " +
                "🏠 🏡 🏢 🏥 🏦 🏨 🏩 🏪 🏫 🏬 🏭 💒 🌆 🌇 🌉 🌌 🌍 🌎 🌏"
            ).split(' ').distinct(),
    ),
    EmojiCategory(
        id = "objects",
        icon = "💡",
        label = "Objects",
        keywords = "phone camera laptop watch money crown diamond book pen lock key bell gift",
        emojis = (
            "⌚ 📱 📲 💻 ⌨️ 🖥️ 🖨️ 🖱️ 🕹️ 💽 💾 💿 📀 📼 📷 📸 📹 🎥 📽️ 📞 ☎️ " +
                "📟 📠 📺 📻 🎙️ 🎚️ 🎛️ 🧭 ⏱️ ⏲️ ⏰ 🕰️ ⌛ ⏳ 📡 🔋 🪫 🔌 💡 🔦 🕯️ " +
                "💸 💵 💴 💶 💷 🪙 💰 💳 💎 ⚖️ 🔧 🔨 ⚒️ 🛠️ ⛏️ 🪛 🔩 ⚙️ ⛓️ 🔫 💣 " +
                "🧨 🪓 🔪 🗡️ ⚔️ 🛡️ 🚬 ⚰️ 🪦 ⚱️ 🔮 📿 🧿 💈 ⚗️ 🔭 🔬 💊 🩹 🩺 🚪 " +
                "🛏️ 🛋️ 🪑 🚽 🪠 🚿 🛁 🧼 🪥 🧽 🧺 🧻 🔑 🗝️ 🔒 🔓 🔔 🔕 📣 📢 📖 ✏️ 👑"
            ).split(' '),
    ),
    EmojiCategory(
        id = "flags",
        icon = "🏳️",
        label = "Flags",
        keywords = "flag nepal india usa uk japan korea france germany brazil canada australia",
        emojis = (
            "🇳🇵 🇮🇳 🇺🇸 🇬🇧 🇨🇦 🇦🇺 🇯🇵 🇰🇷 🇨🇳 🇫🇷 🇩🇪 🇮🇹 🇪🇸 🇵🇹 🇧🇷 🇦🇷 🇲🇽 🇷🇺 🇺🇦 " +
                "🇹🇷 🇸🇦 🇦🇪 🇵🇰 🇧🇩 🇱🇰 🇧🇹 🇹🇭 🇻🇳 🇮🇩 🇵🇭 🇲🇾 🇸🇬 🇳🇿 🇨🇭 🇳🇱 🇸🇪 🇳🇴 🇩🇰 " +
                "🇵🇱 🇧🇪 🇦🇹 🇮🇪 🇿🇦 🇪🇬 🇳🇬 🇰🇪 🏳️ 🏴 🏁 🚩 🏳️‍🌈 🏳️‍⚧️ 🏴‍☠️"
            ).split(' '),
    ),
)

private object RecentReactionsStore {
    private const val PREFS = "relay_recent_reactions"
    private const val KEY = "emojis"
    private const val MAX = 16

    fun load(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.split('\u001F')
            ?.filter { it.isNotBlank() }
            .orEmpty()

    fun record(context: Context, emoji: String): List<String> {
        val next = (listOf(emoji) + load(context).filterNot { it == emoji }).take(MAX)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, next.joinToString("\u001F"))
            .apply()
        return next
    }
}

/**
 * Detects a single emoji grapheme typed from the system keyboard (including ZWJ sequences,
 * variation selectors, skin-tone modifiers, and regional indicator flags) so users can react
 * with literally any emoji on their device keyboard.
 */
internal fun extractKeyboardEmoji(input: String): String? {
    val trimmed = input.trim()
    if (trimmed.isEmpty() || trimmed.length > 32) return null
    val hasEmojiCodePoint = trimmed.codePoints().anyMatch { cp ->
        cp in 0x1F000..0x1FAFF ||
            cp in 0x2600..0x27BF ||
            cp in 0x2300..0x23FF ||
            cp == 0x200D ||
            cp == 0xFE0F ||
            cp == 0x20E3
    }
    if (!hasEmojiCodePoint) return null
    val hasPlainWordChar = trimmed.codePoints().anyMatch { cp ->
        (cp in 'a'.code..'z'.code) || (cp in 'A'.code..'Z'.code)
    }
    if (hasPlainWordChar) return null
    return trimmed
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoreReactionsSheet(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var recent by remember { mutableStateOf(RecentReactionsStore.load(context)) }
    var selectedCategory by remember { mutableIntStateOf(0) }
    var search by remember { mutableStateOf("") }

    fun pick(emoji: String) {
        recent = RecentReactionsStore.record(context, emoji)
        onPick(emoji)
    }

    val filteredEmojis = remember(search, selectedCategory) {
        val q = search.trim().lowercase()
        if (q.isEmpty()) {
            EMOJI_CATEGORIES[selectedCategory].emojis.distinct()
        } else {
            EMOJI_CATEGORIES
                .filter { it.label.lowercase().contains(q) || it.keywords.contains(q) }
                .flatMap { it.emojis }
                .distinct()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Search or pick directly from the phone's full emoji keyboard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceSubtle)
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (search.isEmpty()) {
                        Text(
                            "Search or type any emoji from keyboard…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = colors.textSecondary,
                            maxLines = 1,
                        )
                    }
                    BasicTextField(
                        value = search,
                        onValueChange = { typed ->
                            val directEmoji = extractKeyboardEmoji(typed)
                            if (directEmoji != null) {
                                pick(directEmoji)
                            } else {
                                search = typed.take(32)
                            }
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (search.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.divider)
                            .clickable { search = "" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Close, contentDescription = "Clear", tint = colors.textPrimary, modifier = Modifier.size(12.dp))
                    }
                }
            }

            // Recent emojis strip
            if (search.isEmpty() && recent.isNotEmpty()) {
                Text(
                    text = "Recent",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(start = 18.dp, top = 8.dp, bottom = 4.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    lazyItems(recent, key = { "rec_$it" }) { emoji ->
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable { pick(emoji) }
                                .semantics { contentDescription = "React $emoji" },
                            contentAlignment = Alignment.Center,
                        ) { Text(emoji, fontSize = 26.sp) }
                    }
                }
            }

            // Category selector tabs
            if (search.isEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    items(EMOJI_CATEGORIES.size, key = { EMOJI_CATEGORIES[it].id }) { idx ->
                        val cat = EMOJI_CATEGORIES[idx]
                        val active = idx == selectedCategory
                        Surface(
                            onClick = { selectedCategory = idx },
                            shape = RoundedCornerShape(12.dp),
                            color = if (active) colors.accentSoft else colors.surfaceSubtle,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(cat.icon, fontSize = 16.sp)
                                if (active) {
                                    Text(
                                        text = cat.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.accent,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(6.dp))
            }

            if (filteredEmojis.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Tip: Switch to your keyboard's emoji tab and tap any emoji to react instantly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(8),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(340.dp),
                ) {
                    items(filteredEmojis, key = { "${selectedCategory}_$it" }) { emoji ->
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .clickable { pick(emoji) }
                                .semantics { contentDescription = "React $emoji" },
                            contentAlignment = Alignment.Center,
                        ) { Text(emoji, fontSize = 26.sp) }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
    }
}

/** Who reacted with what; a tap on one's own removes it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReactionsSheet(
    message: Message,
    me: UserId?,
    nameOf: (UserId) -> String,
    onRemove: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var selectedEmoji by androidx.compose.runtime.remember(message.id) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val isPollMessage = (message.content as? com.talkora.core.contracts.MessageContent.Text)?.let { RelayPoll.parse(it.text) != null } == true
    val visibleReactions = if (isPollMessage) {
        message.reactions.filterKeys { it !in RelayPoll.OPTION_KEYS }
    } else {
        message.reactions
    }
    val allRows = visibleReactions.flatMap { (emoji, people) -> people.map { it to emoji } }
    val shownRows = if (selectedEmoji == null) allRows else allRows.filter { it.second == selectedEmoji }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 24.dp)) {
            Text(
                if (allRows.size == 1) "1 reaction" else "${allRows.size} reactions",
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (visibleReactions.size > 1) {
                    item(key = "all") {
                        val active = selectedEmoji == null
                        Surface(
                            onClick = { selectedEmoji = null },
                            shape = CircleShape,
                            color = if (active) colors.accent else colors.accent.copy(alpha = 0.14f),
                        ) {
                            Text(
                                "All ${allRows.size}",
                                color = if (active) colors.onAccent else colors.textPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                lazyItems(visibleReactions.entries.toList(), key = { it.key }) { (emoji, people) ->
                    val active = selectedEmoji == emoji
                    Surface(
                        onClick = { selectedEmoji = if (active) null else emoji },
                        shape = CircleShape,
                        color = if (active) colors.accent else colors.accent.copy(alpha = 0.14f),
                    ) {
                        Text(
                            "$emoji ${people.size}",
                            color = if (active) colors.onAccent else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            androidx.compose.foundation.lazy.LazyColumn(
                modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp),
            ) {
                lazyItems(shownRows, key = { (who, emoji) -> "${who.value}:$emoji" }) { (who, emoji) ->
                    val mine = who == me
                    Row(
                        Modifier.fillMaxWidth()
                            .then(if (mine) Modifier.clickable { onRemove(emoji); onDismiss() } else Modifier)
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (mine) "You" else nameOf(who),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                            if (mine) Text("Tap to remove", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(emoji, fontSize = 24.sp)
                    }
                }
            }
        }
    }
    }
}
