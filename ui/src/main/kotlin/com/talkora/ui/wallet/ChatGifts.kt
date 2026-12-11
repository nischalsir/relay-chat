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
    val stars: Long,
    val accentHex: String,
    val txId: String,
    val note: String? = null,
)

/** Encodes/decodes rich Gift Card messages cleanly over E2E encrypted text messages. */
object RelayGiftMessage {
    private const val PREFIX = "[[RELAY_GIFT]]"

    fun encode(result: SentGiftResult, note: String?): String {
        val obj = JSONObject().apply {
            put("id", result.giftId)
            put("name", result.giftName)
            put("emoji", result.giftEmoji)
            put("stars", result.stars)
            put("accent", result.accentHex)
            put("tx", result.txId)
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
            GiftMessagePayload(
                giftId = o.optString("id").ifBlank { "gift" },
                name = name,
                emoji = o.optString("emoji").ifBlank { "🎁" },
                stars = stars,
                accentHex = o.optString("accent").ifBlank { "#F59E0B" },
                txId = o.optString("tx"),
                note = o.optString("note").trim().ifEmpty { null },
            )
        }.getOrNull()
    }

    fun previewSummary(raw: String): String? {
        val g = parse(raw) ?: return null
        return "${g.emoji} ${g.name} · ${giftStars(g.stars)}"
    }
}

private fun parseAccentColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** A gift in chat: the gift itself, free of any card, with a small caption under it. */
@Composable
fun GiftMessageBubble(
    gift: GiftMessagePayload,
    fromMe: Boolean,
    onOpenWallet: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.then(if (onOpenWallet != null) Modifier.clickable(onClick = onOpenWallet) else Modifier),
    ) {
        // The big gifts play a burst of confetti once, the first time this message shows.
        val premium = remember(gift.giftId) { RelayGifts.byId(gift.giftId)?.premium == true }
        GiftVisual(
            id = gift.giftId,
            emoji = gift.emoji,
            accentHex = gift.accentHex,
            size = 150.dp,
            celebrate = premium,
            celebrationKey = gift.txId,
        )
        // No card or pill: the gift, its name and its price, on a clear background.
        Text(
            text = gift.name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        GiftPriceTag(stars = gift.stars, fontSize = 12.sp, color = StarGold, modifier = Modifier.padding(top = 1.dp))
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
    }
}

/** Bottom sheet opened when picking a gift in a 1-on-1 chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GiftPickerSheet(
    recipientName: String,
    balance: Long,
    gifts: List<GiftItem>,
    initialGiftId: String? = null,
    busy: Boolean,
    securingText: String?,
    error: String?,
    onDismiss: () -> Unit,
    onBuyStars: () -> Unit,
    onConfirmSend: (gift: GiftItem, note: String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val catalog = remember(gifts) {
        gifts.ifEmpty { RelayGifts.catalog() }
    }
    val initialSelected = remember(catalog, initialGiftId) {
        initialGiftId?.takeIf { id -> catalog.any { it.id == id } }
            ?: catalog.first().id
    }
    var selectedId by rememberSaveable(initialSelected) { mutableStateOf(initialSelected) }
    var note by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable(initialGiftId) { mutableStateOf(initialGiftId != null) }
    val selected = catalog.firstOrNull { it.id == selectedId } ?: catalog.first()
    val canAfford = balance >= selected.stars
    val deficit = (selected.stars - balance).coerceAtLeast(0L)

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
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
                        text = "Its price in Stars goes straight to $recipientName's wallet",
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
                            text = "$balance ★",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Icon(TalkoraIcons.Plus, contentDescription = "Buy Stars", tint = StarGoldDeep, modifier = Modifier.size(13.dp))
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
                GiftVisual(id = selected.id, emoji = selected.emoji, accentHex = selected.accentHex, size = 84.dp)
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
                    GiftPriceTag(stars = selected.stars, fontSize = 13.sp, color = StarGold)
                    val moving = remember(selected.id) { RelayGifts.byId(selected.id)?.animated == true }
                    Text(
                        text = if (moving) "✦ Moving gift, plays full screen when it arrives" else "Still gift",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            // 4-column gift grid. Lazy, with a fixed height, so only the gifts on screen are drawn.
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
            ) {
                items(catalog, key = { it.id }) { gift ->
                    val isSelected = gift.id == selected.id
                    val accent = remember(gift.accentHex) { parseAccentColor(gift.accentHex, StarGold) }
                    Surface(
                        onClick = {
                            if (!busy) {
                                selectedId = gift.id
                                confirming = false
                            }
                        },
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
                            GiftVisual(id = gift.id, emoji = gift.emoji, accentHex = gift.accentHex, size = 50.dp, thumbnail = true)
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

            Spacer(Modifier.height(14.dp))
            SoftPillTextField(
                value = note,
                onValueChange = { note = it.take(120) },
                placeholder = "Add a short note (optional)",
                enabled = !busy,
                cornerRadius = 18.dp,
            )

            Spacer(Modifier.height(14.dp))
            if (!canAfford) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.groupedCard,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "You need ${giftStars(deficit)} more to send ${selected.emoji} ${selected.name}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onBuyStars,
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = StarGold, contentColor = Color(0xFF1A1200)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Text("Buy Stars", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                }
            } else if (confirming) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.groupedCard,
                    border = BorderStroke(1.dp, StarGold.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = "Confirm your gift",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${giftStars(selected.stars)} will move securely from your wallet to $recipientName's wallet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton(
                                onClick = { confirming = false },
                                enabled = !busy,
                                shape = CircleShape,
                                modifier = Modifier.weight(1f).height(46.dp),
                            ) {
                                Text("Back")
                            }
                            Button(
                                onClick = { onConfirmSend(selected, note) },
                                enabled = !busy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = StarGold, contentColor = Color(0xFF1A1200)),
                                modifier = Modifier.weight(1.4f).height(46.dp),
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = Color(0xFF1A1200), modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(securingText ?: "Sending…", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                } else {
                                    Text("Send · -${giftPrice(selected.stars)} ★", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            } else {
                Button(
                    onClick = { confirming = true },
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Text(
                        text = "Send ${selected.emoji} ${selected.name} · ${giftPrice(selected.stars)} ★",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
    }
}
