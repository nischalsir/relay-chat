package com.talkora.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
    Row(
        modifier = Modifier.fillMaxWidth().background(colors.surfaceSubtle).padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarIcon(TalkoraIcons.Back, "Done", onClose)
        Text(
            text = "$count", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
            modifier = Modifier.padding(start = 8.dp).weight(1f),
            maxLines = 1,
        )
        onReply?.let { BarIcon(TalkoraIcons.Reply, "Reply", it) }
        onStar?.let { BarIcon(TalkoraIcons.Star, if (starred) "Unstar" else "Star", it) }
        BarIcon(TalkoraIcons.Trash, "Delete", onDelete)
        onForward?.let { BarIcon(TalkoraIcons.Forward, "Forward", it) }
        if (overflowMenu.isNotEmpty()) {
            Box {
                BarIcon(TalkoraIcons.MoreVertical, "More options") { open = true }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }, containerColor = colors.surfaceElevated) {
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

@Composable
private fun BarIcon(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick).semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = TalkoraTheme.colors.textPrimary, modifier = Modifier.size(22.dp)) }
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
        Surface(shape = RoundedCornerShape(28.dp), color = colors.surfaceElevated, shadowElevation = 8.dp) {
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
                    Modifier.padding(start = 2.dp).size(36.dp).clip(CircleShape).background(colors.surfaceSubtle).clickable(onClick = onMore)
                        .semantics { contentDescription = "More reactions" },
                    contentAlignment = Alignment.Center,
                ) { Icon(TalkoraIcons.Plus, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

private val MORE_REACTIONS = (
    "😀 😃 😄 😁 😆 😅 🤣 😊 😇 🙂 😉 😌 " +
        "😍 🥰 😘 😋 😛 😜 🤪 😎 🤩 🥳 😏 😒 " +
        "😔 😟 😕 🙁 😣 😫 😩 🥺 😭 😤 😠 😡 " +
        "🤯 😳 🥵 🥶 😱 🤔 🤫 🙄 😬 😴 🤤 🤒 " +
        "👏 🙌 👌 ✌️ 🤞 🤝 💪 👎 👋 🫶 🔥 ✨ " +
        "🎉 💯 ✅ ❌ 💀 👀 💔 💜 💙 💚 💛 🧡"
    ).split(' ')

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MoreReactionsSheet(onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceElevated) {
        LazyVerticalGrid(GridCells.Fixed(8), Modifier.fillMaxWidth().height(320.dp).navigationBarsPadding().padding(horizontal = 8.dp)) {
            items(MORE_REACTIONS, key = { it }) { emoji ->
                Box(
                    Modifier.size(44.dp).clip(CircleShape).clickable { onPick(emoji) }.semantics { contentDescription = "React $emoji" },
                    contentAlignment = Alignment.Center,
                ) { Text(emoji, fontSize = 26.sp) }
            }
        }
        Spacer(Modifier.height(16.dp))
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
    val allRows = message.reactions.flatMap { (emoji, people) -> people.map { it to emoji } }
    val shownRows = if (selectedEmoji == null) allRows else allRows.filter { it.second == selectedEmoji }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.surfaceElevated) {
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
                if (message.reactions.size > 1) {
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
                lazyItems(message.reactions.entries.toList(), key = { it.key }) { (emoji, people) ->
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
