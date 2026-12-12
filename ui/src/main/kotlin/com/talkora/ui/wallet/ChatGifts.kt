package com.talkora.ui.wallet

import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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

private val QUICK_QUANTITIES = listOf(1, 5, 10, 99)
private const val GIFTS_PER_PAGE = 8

/** The gift panel's own dark look, the same in light and dark mode, so the art stands out. */
private val PanelBackground = Color(0xFF15131D)
private val PanelCard = Color(0xFF221F2C)
private val PanelLine = Color(0x1FFFFFFF)
private val PanelMuted = Color(0x99FFFFFF)

/** Relay's send colour: a warm pink to orange. */
private val SendBrush = Brush.horizontalGradient(listOf(Color(0xFFFF3B6B), Color(0xFFFF8A3D)))

/** Gifts under this price can be sent again with one tap (a combo) without asking each time. */
private const val COMBO_LIMIT_STARS = 251L
private const val COMBO_WINDOW_MS = 4_000

/**
 * The gift panel. A dark sheet with category tabs, then pages of gifts four across and two down that swipe sideways.
 * Tapping a gift selects it: its cell grows, the art starts moving, and a Send button appears inside the cell. The
 * bottom bar shows the wallet balance with Recharge, and how many to send. The first send asks once; after a cheaper
 * gift is sent, a combo button stays for a few seconds so it can be sent again with one tap. Preview plays the gift's
 * full-screen moment here without sending anything. The total is only shown; the server charges from its own prices.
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
    onConfirmSend: (gift: GiftItem, quantity: Int, recipient: GiftRecipient) -> Unit,
) {
    val catalog = remember(gifts) { gifts.ifEmpty { RelayGifts.catalog() }.sortedBy { it.stars } }
    val initialSelected = remember(catalog, initialGiftId) {
        initialGiftId?.takeIf { id -> catalog.any { it.id == id } } ?: catalog.first().id
    }
    var selectedId by rememberSaveable(initialSelected) { mutableStateOf(initialSelected) }
    var quantity by rememberSaveable { mutableIntStateOf(1) }
    var categoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var recipientId by rememberSaveable(recipients) { mutableStateOf(recipients.singleOrNull()?.id?.value) }
    var confirming by remember { mutableStateOf(false) }
    var previewing by remember { mutableStateOf(false) }
    var previewRound by remember { mutableIntStateOf(0) }

    // Combo: after a send goes through, the same gift can go again with one tap for a few seconds.
    var awaitingResult by remember { mutableStateOf(false) }
    var comboCount by remember { mutableIntStateOf(0) }
    var comboRound by remember { mutableIntStateOf(0) }
    val comboLeft = remember { androidx.compose.animation.core.Animatable(0f) }

    val selected = catalog.firstOrNull { it.id == selectedId } ?: catalog.first()
    val recipient = recipients.firstOrNull { it.id.value == recipientId }
    val total = selected.stars * quantity
    val canAfford = balance >= total
    val selectedTier = selected.tierOf()
    val comboAllowed = selected.stars < COMBO_LIMIT_STARS
    val shown = remember(catalog, categoryKey) {
        catalog.filter { g -> categoryKey == null || g.categoryOrNull()?.key == categoryKey }
    }
    val pages = remember(shown) { shown.chunked(GIFTS_PER_PAGE).ifEmpty { listOf(emptyList()) } }
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = remember(pages) { pages.indexOfFirst { page -> page.any { it.id == selectedId } }.coerceAtLeast(0) },
        pageCount = { pages.size },
    )
    LaunchedEffect(categoryKey) { pagerState.scrollToPage(0) }

    // A send finished: start (or extend) the combo when it went through.
    LaunchedEffect(busy) {
        if (!busy && awaitingResult) {
            awaitingResult = false
            if (error == null) {
                comboCount += 1
                comboRound += 1
            }
        }
    }
    LaunchedEffect(comboRound) {
        if (comboRound == 0) return@LaunchedEffect
        comboLeft.snapTo(1f)
        comboLeft.animateTo(0f, tween(COMBO_WINDOW_MS, easing = androidx.compose.animation.core.LinearEasing))
        comboCount = 0
    }
    // Changing the gift, how many, or who it's for ends the combo.
    LaunchedEffect(selectedId, quantity, recipientId) {
        comboCount = 0
        comboLeft.snapTo(0f)
    }
    val comboActive = comboCount > 0 && comboLeft.value > 0f && comboAllowed

    fun send() {
        val r = recipient ?: return
        if (busy) return
        awaitingResult = true
        onConfirmSend(selected, quantity, r)
    }

    fun onSendTapped() {
        when {
            recipient == null -> Unit
            !canAfford -> onBuyStars()
            comboActive -> send()
            else -> confirming = true
        }
    }

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = PanelBackground,
        contentColor = Color.White,
        scrimColor = Color.Black.copy(alpha = 0.25f),
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 8.dp, bottom = 4.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(Color.White.copy(alpha = 0.25f), CircleShape),
            )
        },
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            // Who it's for, in a group.
            if (recipients.size > 1) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                ) {
                    Text("To", color = PanelMuted, fontSize = 13.sp)
                    recipients.forEach { r ->
                        RecipientChip(
                            name = r.name,
                            selected = r.id.value == recipientId,
                            onClick = { if (!busy) recipientId = r.id.value },
                        )
                    }
                }
            }

            // Category tabs with an underline under the open one.
            Row(
                horizontalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            ) {
                CategoryTab("Gifts", selected = categoryKey == null) { categoryKey = null }
                GiftCategory.entries.forEach { c ->
                    CategoryTab(c.label, selected = categoryKey == c.key) { categoryKey = c.key }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(PanelLine))

            if (error != null) {
                Text(
                    text = error,
                    color = Color(0xFFFF8A8A),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            // The chosen gift: name, tier, and a full-screen preview that sends nothing.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 10.dp, top = 8.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = selected.name,
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        GiftTierBadge(selectedTier)
                    }
                    Text(
                        text = when {
                            selectedTier >= GiftTier.ULTRA -> "The biggest full-screen moment Relay has"
                            selectedTier >= GiftTier.LEGENDARY -> "A long full-screen scene with extra effects"
                            selectedTier >= GiftTier.SPECIAL -> "A full-screen scene with light and effects"
                            else -> "Plays full screen when it arrives"
                        },
                        color = PanelMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Surface(
                    onClick = { previewRound += 1; previewing = true },
                    enabled = !busy,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.10f),
                ) {
                    Text(
                        "▶ Preview",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            // Pages of gifts, four across and two down. Only the pages on screen are drawn.
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                beyondViewportPageCount = 0,
                modifier = Modifier.fillMaxWidth().height(262.dp).padding(top = 6.dp),
            ) { page ->
                val items = pages[page]
                if (items.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                        Text("No gifts here yet.", color = PanelMuted, fontSize = 14.sp)
                    }
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                    ) {
                        items.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                row.forEach { gift ->
                                    GiftCell(
                                        gift = gift,
                                        selected = gift.id == selected.id,
                                        sendLabel = when {
                                            busy -> "…"
                                            recipient == null -> "Pick"
                                            !canAfford -> "Recharge"
                                            else -> "Send"
                                        },
                                        enabled = !busy,
                                        onSelect = { selectedId = gift.id },
                                        onSend = { onSendTapped() },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    }
                }
            }

            // Page dots.
            if (pages.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                ) {
                    repeat(pages.size) { i ->
                        val on = i == pagerState.currentPage
                        Box(
                            Modifier
                                .size(width = if (on) 14.dp else 5.dp, height = 5.dp)
                                .background(if (on) Color.White else Color.White.copy(alpha = 0.3f), CircleShape),
                        )
                    }
                }
            }

            // Balance with Recharge, how many, and the combo button once a cheaper gift has gone.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Surface(
                    onClick = { if (!busy) onBuyStars() },
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.08f),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(start = 8.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
                    ) {
                        StarCoin(size = 16.dp)
                        Text(giftPrice(balance), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Text("Recharge ›", color = StarGold, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (comboActive) {
                    ComboButton(
                        count = comboCount,
                        left = comboLeft.value,
                        enabled = !busy && canAfford,
                        onClick = { send() },
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        QUICK_QUANTITIES.forEach { q ->
                            QuantityChip(q, selected = quantity == q, enabled = !busy) { quantity = q }
                        }
                    }
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
            ) {
                Text(
                    text = when {
                        busy -> securingText ?: "Sending…"
                        recipient == null -> "Choose who it's for"
                        !canAfford -> "You need ${giftStars(total - balance)} more"
                        comboActive -> "Tap the combo to send another"
                        else -> "Goes straight to ${recipient.name}'s wallet"
                    },
                    color = PanelMuted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (busy) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("Total ", color = PanelMuted, fontSize = 12.sp)
                GiftPriceTag(stars = total, fontSize = 13.sp, color = StarGold)
            }
        }
    }

    // One more look before the first send. No note: the gift says it.
    if (confirming && recipient != null) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("Send ${if (quantity > 1) "$quantity × " else ""}${selected.name}?") },
            text = { Text("${giftStars(total)} go from your wallet to ${recipient.name}. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    send()
                }) { Text("Send", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("Cancel") } },
        )
    }

    // The full-screen moment, played here over the panel. Nothing is sent.
    if (previewing) {
        val payload = remember(selected.id, quantity) {
            GiftMessagePayload(
                giftId = selected.id, name = selected.name, emoji = selected.emoji, stars = selected.stars * quantity,
                accentHex = selected.accentHex, txId = "preview", quantity = quantity, unitStars = selected.stars,
                tier = selected.tier,
            )
        }
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { previewing = false },
            properties = androidx.compose.ui.window.DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            Box(Modifier.fillMaxSize()) {
                GiftShowcase(
                    gift = payload,
                    senderLabel = "Preview",
                    key = "preview:${selected.id}:$previewRound",
                    toLabel = recipient?.name,
                    onDone = { previewing = false },
                )
            }
        }
    }
}

/** One gift on a page. Selected, it grows a little, moves, and shows Send in place of its price. */
@Composable
private fun GiftCell(
    gift: GiftItem,
    selected: Boolean,
    sendLabel: String,
    enabled: Boolean,
    onSelect: () -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(gift.accentHex) { parseAccentColor(gift.accentHex, StarGold) }
    val lift by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "giftCell",
    )
    Box(
        modifier = modifier
            .height(122.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) PanelCard else Color.Transparent)
            .then(
                if (selected) {
                    Modifier.border(
                        BorderStroke(1.5.dp, Brush.verticalGradient(listOf(accent, Color(0xFFFF3B6B)))),
                        RoundedCornerShape(14.dp),
                    )
                } else {
                    Modifier
                },
            )
            .clickable(enabled = enabled) { onSelect() },
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(top = 8.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(58.dp)
                    .graphicsLayer {
                        val s = 1f + 0.12f * lift
                        scaleX = s
                        scaleY = s
                        translationY = -4.dp.toPx() * lift
                    },
            ) {
                // Only the selected gift moves; the rest show a still frame, which keeps paging smooth.
                GiftVisual(
                    id = gift.id, emoji = gift.emoji, accentHex = gift.accentHex, size = 54.dp,
                    thumbnail = !selected, artKey = gift.artKey,
                )
            }
            if (!selected) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = gift.name,
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                GiftPriceTag(stars = gift.stars, fontSize = 10.sp, color = StarGold)
            }
        }
        if (selected) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(30.dp)
                    .background(SendBrush, RoundedCornerShape(bottomStart = 14.dp, bottomEnd = 14.dp))
                    .clickable(enabled = enabled) { onSend() },
            ) {
                Text(sendLabel, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            }
        }
    }
}

/** Sends the same gift again. The ring runs down while the combo is open; the count bounces on each send. */
@Composable
private fun ComboButton(count: Int, left: Float, enabled: Boolean, onClick: () -> Unit) {
    val bounce = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(count) {
        bounce.snapTo(1.25f)
        bounce.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 600f))
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "×$count",
            color = Color(0xFFFFD166),
            fontWeight = FontWeight.Black,
            fontSize = 20.sp,
            modifier = Modifier.graphicsLayer {
                scaleX = bounce.value
                scaleY = bounce.value
            },
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(54.dp)
                .clip(CircleShape)
                .background(SendBrush)
                .clickable(enabled = enabled) { onClick() },
        ) {
            androidx.compose.foundation.Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                drawArc(
                    color = Color.White.copy(alpha = 0.9f),
                    startAngle = -90f,
                    sweepAngle = 360f * left,
                    useCenter = false,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(width = 3.dp.toPx()),
                )
            }
            Text("Combo", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 11.sp)
        }
    }
}

@Composable
private fun CategoryTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.clickable(onClick = onClick).padding(vertical = 4.dp),
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else PanelMuted,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 14.sp,
            maxLines = 1,
        )
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .size(width = 18.dp, height = 2.5.dp)
                .background(if (selected) Color.White else Color.Transparent, CircleShape),
        )
    }
}

@Composable
private fun QuantityChip(value: Int, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = CircleShape,
        color = if (selected) Color.White.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f),
        border = if (selected) BorderStroke(1.dp, Color.White.copy(alpha = 0.7f)) else null,
    ) {
        Text(
            text = "×$value",
            color = Color.White,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun RecipientChip(name: String, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) Color.White.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, if (selected) Color(0xFFFF6B5B) else Color.Transparent),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(start = 3.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(22.dp).background(SendBrush, CircleShape),
            ) {
                Text(
                    name.trim().removePrefix("@").take(1).uppercase().ifEmpty { "?" },
                    color = Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(name, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
