package com.talkora.ui.wallet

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

    /** Clears cached gift verification verdicts on account switch / sign-out. */
    fun clear() {
        synchronized(asked) { asked.clear() }
        _results.value = emptyMap()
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
            // A tap plays it again: the bubble's own burst, and the full-screen moment. Gifts are silent.
            // A gift the server says isn't real only bursts in place.
            replays++
            if (!unconfirmed) {
                val toLabel = if (inGroup && gift.toId != null && gift.toId != GiftChecks.me) gift.toName else null
                GiftReplay.play(gift, senderLabel, toLabel)
            }
        },
    ) {
        // 3D gifts play live in the bubble too, a few at a time (see Live3DSlots); vector gifts always play.
        val slotKey = remember(gift.txId) { Any() }
        var live3d by remember(gift.txId) { mutableStateOf(false) }
        androidx.compose.runtime.DisposableEffect(slotKey) {
            onDispose { Live3DSlots.give(slotKey) }
        }
        LaunchedEffect(slotKey) {
            androidx.compose.runtime.snapshotFlow { Live3DSlots.taken }.collect {
                if (!live3d) live3d = Live3DSlots.take(slotKey)
            }
        }
        Box(contentAlignment = Alignment.TopEnd) {
            // Standard gifts and up burst once when they first show; a tap plays it again.
            // The key restarts the 3D gift from its entry when it's tapped.
            androidx.compose.runtime.key(replays) {
                GiftVisual(
                    id = gift.giftId,
                    emoji = gift.emoji,
                    accentHex = gift.accentHex,
                    size = 150.dp,
                    celebrate = tier >= GiftTier.STANDARD || replays > 0,
                    celebrationKey = "${gift.txId}:$replays",
                    live3d = live3d,
                )
            }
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

/** The gift panel's own dark look, the same in light and dark mode, so the art stands out. */
private val PanelBackground = Color(0xFF15131D)
private val PanelCard = Color(0xFF221F2C)
private val PanelLine = Color(0x1FFFFFFF)
private val PanelMuted = Color(0x99FFFFFF)

/** Relay's send colour: a warm pink to orange. */
private val SendBrush = Brush.horizontalGradient(listOf(Color(0xFFFF3B6B), Color(0xFFFF8A3D)))

/** How long Send stays locked if the send never reports back, so a lost reply can't freeze the panel. */
private const val SEND_GUARD_MS = 15_000L

/**
 * The gift panel, all on one screen over the chat. The chosen gift plays at the top with its name, tier, rarity,
 * description and price; below are search, category tabs and a grid of gifts. Send Gift sends straight away with no
 * second step. While it sends the button shows a spinner and ignores more taps; on success the caller closes the panel,
 * and on failure the panel stays open with the error. Only gifts whose art is in the app are listed. The total is only
 * shown; the server charges from its own prices.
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
    val context = LocalContext.current
    val finished = remember { GiftAssets.finishedIds(context) }
    val catalog = remember(gifts, finished) {
        // Every gift with finished art in this build. The server's list sets the price and name; a finished gift
        // the server list leaves out still comes from the app's own catalogue, so a stale list can't empty the panel.
        val server = gifts.filter { it.id in finished }
        val local = RelayGifts.catalog().filter { it.id in finished && server.none { s -> s.id == it.id } }
        (server + local).sortedBy { it.stars }
    }
    val initialSelected = remember(catalog, initialGiftId) {
        initialGiftId?.takeIf { id -> catalog.any { it.id == id } } ?: catalog.firstOrNull()?.id
    }
    var selectedId by rememberSaveable(initialSelected) { mutableStateOf(initialSelected) }
    var quantity by rememberSaveable { mutableIntStateOf(1) }
    var categoryKey by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var recipientId by rememberSaveable(recipients) { mutableStateOf(recipients.singleOrNull()?.id?.value) }

    // Guards against a double tap: set on tap, cleared once the send has finished either way.
    var sending by remember { mutableStateOf(false) }
    LaunchedEffect(busy, error) { if (!busy) sending = false }
    LaunchedEffect(sending) {
        if (sending) {
            kotlinx.coroutines.delay(SEND_GUARD_MS)
            sending = false
        }
    }
    val locked = busy || sending

    val selected = catalog.firstOrNull { it.id == selectedId } ?: catalog.firstOrNull()
    val selectedArt = rememberGiftArt(selected?.id.orEmpty())
    val recipient = recipients.firstOrNull { it.id.value == recipientId }
    val total = (selected?.stars ?: 0L) * quantity
    val canAfford = balance >= total
    val categories = remember(catalog) {
        val present = catalog.mapNotNull { it.categoryOrNull() }.toSet()
        GiftCategory.entries.filter { it in present }
    }
    val shown = remember(catalog, categoryKey, query) {
        val q = query.trim()
        catalog.filter { g ->
            (categoryKey == null || g.categoryOrNull()?.key == categoryKey) &&
                (q.isEmpty() || g.name.contains(q, ignoreCase = true) ||
                    g.categoryOrNull()?.label?.contains(q, ignoreCase = true) == true)
        }
    }

    fun onSendTapped() {
        val gift = selected ?: return
        val r = recipient ?: return
        if (locked) return
        if (!canAfford) {
            onBuyStars()
            return
        }
        sending = true
        onConfirmSend(gift, quantity, r)
    }

    ModalBottomSheet(
        onDismissRequest = { if (!locked) onDismiss() },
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
            if (selected == null) {
                Text(
                    text = "No gifts are ready on this device yet. Update Relay to get them.",
                    color = PanelMuted,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 40.dp, bottom = 8.dp),
                )
                val problem = remember { GiftAssets.problem(context) }
                Text(
                    text = problem ?: "${finished.size} gifts in this build, ${gifts.size} from the server.",
                    color = PanelMuted.copy(alpha = 0.7f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 40.dp),
                )
                return@Column
            }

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
                            onClick = { if (!locked) recipientId = r.id.value },
                        )
                    }
                }
            }

            // The chosen gift, playing right here: 3D models turn live, vector gifts loop.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(PanelCard)
                    .padding(10.dp),
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(124.dp)) {
                    androidx.compose.runtime.key(selected.id) {
                        GiftVisual(
                            id = selected.id, emoji = selected.emoji, accentHex = selected.accentHex, size = 124.dp,
                            artKey = selected.artKey, live3d = true,
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = selected.name,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GiftTierBadge(selected.tierOf())
                        selectedArt?.rarity?.let { Text(it, color = StarGold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                    }
                    selectedArt?.description?.takeIf { it.isNotBlank() }?.let {
                        Spacer(Modifier.height(4.dp))
                        Text(it, color = PanelMuted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Spacer(Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GiftPriceTag(stars = selected.stars, fontSize = 14.sp, color = StarGold)
                        Text(" each", color = PanelMuted, fontSize = 12.sp)
                    }
                }
            }

            // Search and category tabs.
            GiftSearchField(
                value = query,
                onValueChange = { query = it.take(40) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
            )
            if (categories.size > 1) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    CategoryTab("All", selected = categoryKey == null) { categoryKey = null }
                    categories.forEach { c ->
                        CategoryTab(c.label, selected = categoryKey == c.key) { categoryKey = c.key }
                    }
                }
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(PanelLine))

            // The gifts, four across. Thumbnails are still; only the gift at the top moves.
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
                    Text("No gifts match.", color = PanelMuted, fontSize = 14.sp)
                }
            } else {
                androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
                    columns = androidx.compose.foundation.lazy.grid.GridCells.Fixed(4),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                    modifier = Modifier.fillMaxWidth().height(200.dp),
                ) {
                    items(count = shown.size, key = { shown[it].id }) { i ->
                        val gift = shown[i]
                        GiftCell(
                            gift = gift,
                            selected = gift.id == selected.id,
                            enabled = !locked,
                            onSelect = { selectedId = gift.id },
                        )
                    }
                }
            }

            // Balance with Recharge, and how many.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Surface(
                    onClick = { if (!locked) onBuyStars() },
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
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    QUICK_QUANTITIES.forEach { q ->
                        QuantityChip(q, selected = quantity == q, enabled = !locked) { quantity = q }
                    }
                }
            }

            if (error != null) {
                Text(
                    text = error,
                    color = Color(0xFFFF8A8A),
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                )
            }

            // Total and the one Send button.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 10.dp),
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Total ", color = PanelMuted, fontSize = 12.sp)
                        GiftPriceTag(stars = total, fontSize = 15.sp, color = StarGold)
                    }
                    Text(
                        text = when {
                            locked -> securingText ?: "Sending…"
                            recipient == null -> "Choose who it's for"
                            !canAfford -> "You need ${giftStars(total - balance)} more"
                            else -> "To ${recipient.name}"
                        },
                        color = PanelMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val sendEnabled = !locked && recipient != null
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .height(46.dp)
                        .width(150.dp)
                        .clip(CircleShape)
                        .background(SendBrush, alpha = if (sendEnabled || locked) 1f else 0.4f)
                        .clickable(enabled = sendEnabled) { onSendTapped() },
                ) {
                    if (locked) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(20.dp))
                    } else {
                        Text(
                            text = if (recipient != null && !canAfford) "Recharge" else "Send Gift",
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** The search box at the top of the gift list. */
@Composable
private fun GiftSearchField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier) {
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier = modifier
            .height(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .padding(horizontal = 14.dp),
    ) {
        if (value.isEmpty()) Text("Search gifts", color = PanelMuted, fontSize = 14.sp)
        androidx.compose.foundation.text.BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 14.sp),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** One gift in the grid. Selected, it grows a little and gets a bright outline. */
@Composable
private fun GiftCell(
    gift: GiftItem,
    selected: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = remember(gift.accentHex) { parseAccentColor(gift.accentHex, StarGold) }
    val lift by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = androidx.compose.animation.core.spring(dampingRatio = 0.6f, stiffness = 500f),
        label = "giftCell",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .height(96.dp)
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
            .clickable(enabled = enabled) { onSelect() }
            .padding(top = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(50.dp)
                .graphicsLayer {
                    val s = 1f + 0.10f * lift
                    scaleX = s
                    scaleY = s
                },
        ) {
            GiftVisual(
                id = gift.id, emoji = gift.emoji, accentHex = gift.accentHex, size = 48.dp,
                thumbnail = true, artKey = gift.artKey,
            )
        }
        Text(
            text = gift.name,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        GiftPriceTag(stars = gift.stars, fontSize = 10.sp, color = StarGold)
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
