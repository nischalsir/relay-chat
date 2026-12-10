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
        return "${g.emoji} Sent ${g.name} (${g.stars} ★)"
    }
}

private fun parseAccentColor(hex: String, fallback: Color): Color =
    runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)

/** Celebratory Gift Card rendered inside chat conversations. */
@Composable
fun GiftMessageBubble(
    gift: GiftMessagePayload,
    fromMe: Boolean,
    onOpenWallet: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val accent = remember(gift.accentHex) { parseAccentColor(gift.accentHex, StarGold) }
    val pulse by rememberInfiniteTransition(label = "gift").animateFloat(
        initialValue = 0.96f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(tween(1500), RepeatMode.Reverse),
        label = "giftScale",
    )

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpenWallet != null) Modifier.clickable(onClick = onOpenWallet) else Modifier),
    ) {
        Column(
            modifier = Modifier
                .background(
                    Brush.verticalGradient(
                        listOf(
                            accent.copy(alpha = if (colors.isDark) 0.24f else 0.14f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val stickerSpec = remember(gift.giftId) { RelayStarSticker.byId(gift.giftId) }
            if (stickerSpec != null) {
                AnimatedStarSticker(
                    spec = stickerSpec,
                    size = 96.dp,
                )
            } else {
                AnimatedGiftArt(
                    emoji = gift.emoji,
                    accent = accent,
                    size = 76.dp,
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (fromMe) "You sent ${gift.name}" else "Sent you ${gift.name}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Surface(
                shape = CircleShape,
                color = (if (fromMe) StarGold else StarEmerald).copy(alpha = 0.16f),
            ) {
                Text(
                    text = if (fromMe) "-${gift.stars} ★ Stars" else "+${gift.stars} ★ added to wallet",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (fromMe) StarGoldDeep else StarEmerald,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
            gift.note?.let { note ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "“$note”",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Bottom sheet opened when picking an animated Star Gift Sticker in a 1-on-1 chat. */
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
        gifts.ifEmpty { RelayStarSticker.defaultGiftCatalog() }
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
                        text = "Send Star Gift",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Stars transfer straight to $recipientName's wallet",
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

            // 4-column aligned gift grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                catalog.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { gift ->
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
                                modifier = Modifier.weight(1f),
                            ) {
                                Column(
                                    modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    val stickerSpec = remember(gift.id) { RelayStarSticker.byId(gift.id) }
                                    if (stickerSpec != null) {
                                        AnimatedStarSticker(
                                            spec = stickerSpec,
                                            size = 50.dp,
                                        )
                                    } else {
                                        AnimatedGiftArt(
                                            emoji = gift.emoji,
                                            accent = accent,
                                            size = 48.dp,
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = gift.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${gift.stars} ★",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = StarGoldDeep,
                                    )
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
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
                        text = "You need $deficit more ★ Stars to send ${selected.emoji} ${selected.name}.",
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
                            text = "Confirm gift transfer",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "${selected.stars} ★ will move securely from your wallet to $recipientName's wallet.",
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
                                    Text("Confirm · -${selected.stars} ★", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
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
                        text = "Send ${selected.emoji} ${selected.name} · ${selected.stars} ★",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
    }
}
