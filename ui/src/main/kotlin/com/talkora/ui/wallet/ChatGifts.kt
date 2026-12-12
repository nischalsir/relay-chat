package com.talkora.ui.wallet

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.LocalContext
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.GiftItem
import com.talkora.core.contracts.SentGiftResult
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import org.json.JSONObject

data class GiftMessagePayload(
    val giftId: String,
    val name: String,
    val emoji: String,
    /** The total, for all of them. */
    val stars: Long,
    val accentHex: String,
    val txId: String,
    val note: String? = null,
    val quantity: Int = 1,
    /** Price of one. */
    val unitStars: Long = stars,
    val tier: String? = null,
    /** In a group: who it was for. Null in one-to-one chats and in gifts from older versions. */
    val toId: String? = null,
    val toName: String? = null,
) {
    val giftTier: GiftTier get() = GiftTier.of(tier, unitStars)

    /** "Blooming Rose" or "3 × Blooming Rose". */
    val title: String get() = if (quantity > 1) "$quantity × $name" else name
}

/** Encodes/decodes rich Gift Card messages cleanly over E2E encrypted text messages. */
object RelayGiftMessage {
    private const val PREFIX = "[[RELAY_GIFT]]"

    /**
     * [toId] and [toName] say who the gift was for in a group. Older versions read only id, name, emoji, stars (the
     * total), accent, tx and note, so they still show the gift and its full price.
     */
    fun encode(result: SentGiftResult, note: String?, toId: String? = null, toName: String? = null): String {
        val obj = JSONObject().apply {
            put("id", result.giftId)
            put("name", result.giftName)
            put("emoji", result.giftEmoji)
            put("stars", result.stars)
            put("accent", result.accentHex)
            put("tx", result.txId)
            if (result.quantity > 1) put("qty", result.quantity)
            put("unit", result.unitStars)
            result.tier?.let { put("tier", it) }
            toId?.let { put("to", it) }
            toName?.trim()?.take(60)?.ifEmpty { null }?.let { put("toName", it) }
            val cleanNote = note?.trim()?.take(120).orEmpty()
            if (cleanNote.isNotEmpty()) put("note", cleanNote)
        }
        return "$PREFIX$obj"
    }

    fun parse(raw: String): GiftMessagePayload? {
        if (!raw.startsWith(PREFIX)) return null
        return runCatching {
            val o = JSONObject(raw.removePrefix(PREFIX))
            val name = o.optString("name").trim()
            val stars = o.optLong("stars", 0L)
            if (name.isEmpty() || stars <= 0L) return null
            val qty = o.optInt("qty", 1).coerceIn(1, 99)
            GiftMessagePayload(
                giftId = o.optString("id").ifBlank { "gift" },
                name = name,
                emoji = o.optString("emoji").ifBlank { "🎁" },
                stars = stars,
                accentHex = o.optString("accent").ifBlank { "#F59E0B" },
                txId = o.optString("tx"),
                note = o.optString("note").trim().ifEmpty { null },
                quantity = qty,
                unitStars = o.optLong("unit", 0L).takeIf { it > 0 } ?: (stars / qty).coerceAtLeast(1L),
                tier = o.optString("tier").ifBlank { null },
                toId = o.optString("to").ifBlank { null },
                toName = o.optString("toName").trim().ifEmpty { null },
            )
        }.getOrNull()
    }

    fun previewSummary(raw: String): String? {
        val g = parse(raw) ?: return null
        return "${g.emoji} ${g.title} · ${giftStars(g.stars)}"
    }
}

/** What the server said about a gift message's transaction. */
enum class GiftCheck { CONFIRMED, NOT_FOUND }

/**
 * Checks gift messages against the server. Gift messages travel end to end encrypted, so anyone could type one by
 * hand; the server only confirms gifts that really moved Stars between the two people. Bubbles ask here, and the
 * wallet screen's view model sends the questions in batches (see WalletViewModel).
 */
object GiftChecks {
    private val _results = MutableStateFlow<Map<String, GiftCheck>>(emptyMap())
    val results: StateFlow<Map<String, GiftCheck>> = _results.asStateFlow()
    private val asked = HashSet<String>()
    internal val queue = Channel<String>(Channel.UNLIMITED)

    /** My user id, so a bubble knows whether a group gift was mine to check. Set by the chat screen. */
    @Volatile var me: String? = null

    fun request(txId: String) {
        if (txId.isBlank()) return
        if (synchronized(asked) { !asked.add(txId) }) return
        queue.trySend(txId)
    }

    fun record(askedIds: List<String>, found: Set<String>) {
        _results.update { old -> old + askedIds.associateWith { if (it in found) GiftCheck.CONFIRMED else GiftCheck.NOT_FOUND } }
    }

    /** The check failed (offline, older server): ask again next time the gift shows. */
    fun retryLater(ids: List<String>) {
        synchronized(asked) { asked.removeAll(ids.toSet()) }
    }

    fun confirmed(txId: String) {
        if (txId.isNotBlank()) _results.update { it + (txId to GiftCheck.CONFIRMED) }
    }
}

/**
 * Asks the chat screen to play a gift full screen now: the sender's own gift right after it goes through, or a tap on
 * a gift in the chat. [record] says whether finishing it counts as having watched it; a replay doesn't need to.
 */
object GiftReplay {
    data class Request(
        val key: String,
        val gift: GiftMessagePayload,
        val senderLabel: String,
        val toLabel: String? = null,
        val messageId: String? = null,
        val record: Boolean = false,
    )

    private val _requests = MutableSharedFlow<Request>(extraBufferCapacity = 8)
    val requests: SharedFlow<Request> = _requests.asSharedFlow()

    fun play(gift: GiftMessagePayload, senderLabel: String, toLabel: String? = null) {
        _requests.tryEmit(Request("replay:${gift.txId}:${System.nanoTime()}", gift, senderLabel, toLabel))
    }

    /** The gift I just sent, played over my chat once. */
    fun sent(gift: GiftMessagePayload, toLabel: String?) {
        _requests.tryEmit(Request("sent:${gift.txId}", gift, "You", toLabel))
    }
}

private fun parseAccentColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** A small rounded label with the gift's tier. */
@Composable
fun GiftTierBadge(tier: GiftTier, modifier: Modifier = Modifier) {
    Text(
        text = tier.label,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        color = tier.color,
        modifier = modifier
            .clip(CircleShape)
            .background(tier.color.copy(alpha = 0.14f))
            .padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/**
 * A gift in chat: the gift itself, free of any card, with a small caption under it. Tap it to play its animation
 * again, with its full-screen moment.
 */
@Composable
fun GiftMessageBubble(
    gift: GiftMessagePayload,
    fromMe: Boolean,
    senderLabel: String = if (fromMe) "You" else "A friend",
    inGroup: Boolean = false,
    onOpenWallet: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val tier = gift.giftTier
    var replays by rememberSaveable(gift.txId) { mutableIntStateOf(0) }
    // Ask the server whether this gift really happened. In a one-to-one chat every gift is mine to check; in a group,
    // gifts from 2.6 name who they were for, and anyone in the group can check those. Older group gifts can only be
    // checked by the two people in them, so for everyone else they show without a verdict.
    val mine = fromMe || gift.toId == GiftChecks.me || (gift.toId == null && !inGroup)
    val checkable = mine || gift.toId != null
    LaunchedEffect(gift.txId, checkable) { if (checkable) GiftChecks.request(gift.txId) }
    val checks by GiftChecks.results.collectAsState()
    val unconfirmed = checkable && checks[gift.txId] == GiftCheck.NOT_FOUND

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable {
            // A tap plays it again: the bubble's own burst, and the full-screen moment (which brings its sound).
            // A gift the server says isn't real only bursts in place.
            replays++
            if (!unconfirmed) {
                val toLabel = if (inGroup && gift.toId != null && gift.toId != GiftChecks.me) gift.toName else null
                GiftReplay.play(gift, senderLabel, toLabel)
            } else {
                GiftAssets.playSound(context, gift.giftId)
            }
        },
    ) {
        Box(contentAlignment = Alignment.TopEnd) {
            // Standard gifts and up burst once when they first show; a tap plays it again.
            GiftVisual(
                id = gift.giftId,
                emoji = gift.emoji,
                accentHex = gift.accentHex,
                size = 150.dp,
                celebrate = tier >= GiftTier.STANDARD || replays > 0,
                celebrationKey = "${gift.txId}:$replays",
            )
            if (gift.quantity > 1) {
                Text(
                    text = "×${gift.quantity}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Black,
                    color = Color.White,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clip(CircleShape)
                        .background(Brush.horizontalGradient(listOf(tier.color, StarGoldDeep)))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }
        }
        Text(
            text = gift.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(top = 2.dp),
        ) {
            GiftPriceTag(stars = gift.stars, fontSize = 12.sp, color = StarGold)
            GiftTierBadge(tier)
        }
        gift.toName?.let { to ->
            Text(
                text = if (gift.toId != null && gift.toId == GiftChecks.me) "for you" else "for $to",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        gift.note?.let { note ->
            Text(
                text = "“$note”",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (unconfirmed) {
            Text(
                text = "Not a confirmed gift. No Stars moved for it.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.destructive,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (onOpenWallet != null) {
            TextButton(onClick = onOpenWallet) { Text("Open wallet", style = MaterialTheme.typography.labelSmall) }
        }
    }
}

/** Someone a gift can go to. In a one-to-one chat there is one; in a group, everyone else. */
data class GiftRecipient(val id: UserId, val name: String)

private const val MAX_QUANTITY = 99
private val QUICK_QUANTITIES = listOf(1, 5, 10, 99)

/**
 * The gift picker: a grid of the catalogue with category filters and search, the chosen gift moving at the top,
 * how many to send, the total, and the wallet balance. Send asks once more before any Stars move. The total here is
 * only shown; the server charges from its own prices.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GiftPickerSheet(
    recipients: List<GiftRecipient>,
    balance: Long,
    gifts: List<GiftItem>,
    initialGiftId: String? = null,
    busy: Boolean,
    securingText: String?,
    error: String?,
    onDismiss: () -> Unit,
    onBuyStars: () -> Unit,
    onConfirmSend: (gift: GiftItem, quantity: Int, recipient: GiftRecipient, note: String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val catalog = remember(gifts) { gifts.ifEmpty { RelayGifts.catalog() }.sortedBy { it.stars } }
    val initialSelected = remember(catalog, initialGiftId) {
        initialGiftId?.takeIf { id -> catalog.any { it.id == id } } ?: catalog.first().id
    }
    var selectedId by rememberSaveable(initialSelected) { mutableStateOf(initialSelected) }
    var quantity by rememberSaveable { mutableIntStateOf(1) }
    var query by rememberSaveable { mutableStateOf("") }
    var categoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var recipientId by rememberSaveable(recipients) { mutableStateOf(recipients.singleOrNull()?.id?.value) }
    var note by rememberSaveable { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }

    val selected = catalog.firstOrNull { it.id == selectedId } ?: catalog.first()
    val recipient = recipients.firstOrNull { it.id.value == recipientId }
    val total = selected.stars * quantity
    val canAfford = balance >= total
    val deficit = (total - balance).coerceAtLeast(0L)
    val selectedTier = selected.tierOf()
    val shown = remember(catalog, query, categoryKey) {
        val q = query.trim()
        catalog.filter { g ->
            (categoryKey == null || g.categoryOrNull()?.key == categoryKey) &&
                (q.isEmpty() || g.name.contains(q, ignoreCase = true) || g.tierOf().label.contains(q, ignoreCase = true))
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Box(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Send a gift",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = recipient?.let { "Its price in Stars goes straight to ${it.name}'s wallet" }
                            ?: "Choose who it's for",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                Surface(
                    onClick = { if (!busy) onBuyStars() },
                    shape = CircleShape,
                    color = StarGold.copy(alpha = 0.16f),
                    border = BorderStroke(0.75.dp, StarGold.copy(alpha = 0.45f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(TalkoraIcons.Star, contentDescription = null, tint = StarGold, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${giftPrice(balance)} ★",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Icon(TalkoraIcons.Plus, contentDescription = "Buy Stars", tint = StarGoldDeep, modifier = Modifier.size(13.dp))
                    }
                }
            }

            // In a group: who it's for.
            if (recipients.size > 1) {
                Spacer(Modifier.height(12.dp))
                Text("For", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(top = 6.dp),
                ) {
                    recipients.forEach { r ->
                        FilterPill(
                            label = r.name,
                            selected = r.id.value == recipientId,
                            onClick = { if (!busy) recipientId = r.id.value },
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            if (error != null) {
                TalkoraErrorBanner(message = error, onDismiss = {})
                Spacer(Modifier.height(10.dp))
            }

            // The chosen gift, big and moving. The grid below stays still so it scrolls smoothly.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                GiftVisual(
                    id = selected.id, emoji = selected.emoji, accentHex = selected.accentHex, size = 96.dp,
                    artKey = selected.artKey,
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = selected.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GiftPriceTag(stars = selected.stars, fontSize = 13.sp, color = StarGold)
                        GiftTierBadge(selectedTier)
                    }
                    Text(
                        text = when {
                            selectedTier >= GiftTier.LEGENDARY -> "✦ Plays full screen with the biggest effects"
                            selectedTier >= GiftTier.SPECIAL -> "Plays full screen with extra effects"
                            else -> "Plays full screen when it arrives"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            SoftPillTextField(
                value = query,
                onValueChange = { query = it.take(40) },
                placeholder = "Search gifts",
                leadingIcon = TalkoraIcons.Search,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 10.dp),
            ) {
                FilterPill(label = "All", selected = categoryKey == null, onClick = { categoryKey = null })
                GiftCategory.entries.forEach { c ->
                    FilterPill(label = c.label, selected = categoryKey == c.key, onClick = { categoryKey = c.key })
                }
            }

            // 4-column gift grid. Lazy, with a fixed height, so only the gifts on screen are drawn.
            if (shown.isEmpty()) {
                Text(
                    text = "No gifts match.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 40.dp).height(320.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 170.dp),
                    modifier = Modifier.fillMaxWidth().height(400.dp),
                ) {
                    items(shown, key = { it.id }) { gift ->
                        val isSelected = gift.id == selected.id
                        val accent = remember(gift.accentHex) { parseAccentColor(gift.accentHex, StarGold) }
                        Surface(
                            onClick = { if (!busy) selectedId = gift.id },
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.groupedCard,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 0.75.dp,
                                color = if (isSelected) accent else colors.divider,
                            ),
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                GiftVisual(
                                    id = gift.id, emoji = gift.emoji, accentHex = gift.accentHex, size = 50.dp,
                                    thumbnail = true, artKey = gift.artKey,
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = gift.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                GiftPriceTag(stars = gift.stars)
                            }
                        }
                    }
                }
            }
        }

        // Floating over the bottom of the gifts: how many, the total, Back and Send.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        0f to colors.groupedBackground.copy(alpha = 0f),
                        0.25f to colors.groupedBackground.copy(alpha = 0.95f),
                        1f to colors.groupedBackground,
                    ),
                )
                .padding(horizontal = 20.dp)
                .padding(top = 26.dp, bottom = 14.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
                StepButton("−", enabled = !busy && quantity > 1) { quantity-- }
                Text(
                    text = quantity.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(40.dp),
                )
                StepButton("+", enabled = !busy && quantity < MAX_QUANTITY) { quantity++ }
                Spacer(Modifier.width(10.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                ) {
                    QUICK_QUANTITIES.forEach { q ->
                        FilterPill(label = "×$q", selected = quantity == q, onClick = { if (!busy) quantity = q })
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                Text("Total", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.weight(1f))
                GiftPriceTag(stars = total, fontSize = 15.sp, color = StarGold)
            }
            if (!canAfford) {
                Text(
                    text = "You need ${giftStars(deficit)} more to send ${if (quantity > 1) "$quantity × " else ""}${selected.name}.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = onDismiss,
                    enabled = !busy,
                    shape = CircleShape,
                    modifier = Modifier.weight(1f).height(50.dp),
                ) {
                    Text("Back", fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = { if (canAfford) confirming = true else onBuyStars() },
                    enabled = !busy && (recipient != null || !canAfford),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = StarGold, contentColor = Color(0xFF1A1200)),
                    modifier = Modifier.weight(1.6f).height(50.dp),
                ) {
                    when {
                        busy -> {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = Color(0xFF1A1200), modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(securingText ?: "Sending…", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        }
                        canAfford && recipient == null -> Text("Choose who it's for", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        canAfford -> Text(
                            "Send Gift · ${giftPrice(total)} ★",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                        )
                        else -> Text("Buy Stars", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
        }
        }
    }

    // One more look before any Stars move.
    if (confirming && recipient != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Send ${if (quantity > 1) "$quantity × " else ""}${selected.name}?") },
            text = {
                Column {
                    Text("${giftStars(total)} go from your wallet to ${recipient.name}. This can't be undone.")
                    Spacer(Modifier.height(12.dp))
                    SoftPillTextField(
                        value = note,
                        onValueChange = { note = it.take(120) },
                        placeholder = "Add a note (optional)",
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    onConfirmSend(selected, quantity, recipient, note)
                }) { Text("Send", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) StarGold.copy(alpha = 0.18f) else colors.groupedCard,
        border = BorderStroke(if (selected) 1.25.dp else 0.75.dp, if (selected) StarGold else colors.divider),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = colors.textPrimary,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun StepButton(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = colors.groupedCard,
        border = BorderStroke(0.75.dp, colors.divider),
        modifier = Modifier.size(36.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                symbol,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (enabled) colors.textPrimary else colors.textMuted,
            )
        }
    }
}
