package com.talkora.ui.wallet

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.WithdrawConfig
import com.talkora.core.contracts.WithdrawalBill
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.OfficialMark
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.round

private val billTimeFmt = DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm")
private fun Instant?.fmtBillTime(): String =
    this?.let { billTimeFmt.format(it.atZone(ZoneId.systemDefault())) } ?: "—"

private fun round2(v: Double): Double = round(v * 100.0) / 100.0

private fun formatPercent(pct: Double): String {
    val rounded = round2(pct)
    return if (rounded.isFinite() && rounded % 1.0 == 0.0) {
        "${rounded.toLong()}%"
    } else {
        "%.2f".format(Locale.US, rounded).trimEnd('0').trimEnd('.') + "%"
    }
}

private fun moneyStr(currency: String, amount: Double): String =
    "$currency ${if (amount % 1.0 == 0.0) amount.toLong().toString() else "%.2f".format(Locale.US, amount)}"

private val EsewaGreen = Color(0xFF60BB46)

/**
 * eSewa-only Star withdrawal sheet.
 * Lets the user pick Stars (>= minStars), upload their eSewa QR code, preview itemized
 * transaction fee + tax + platform fee + net payout, and submit securely to Relay chat.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WithdrawStarsSheet(
    balance: Long,
    config: WithdrawConfig,
    currency: String,
    busy: Boolean,
    securingText: String?,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (stars: Long, qrUri: Uri, esewaNote: String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val minStars = config.minStars.coerceAtLeast(100L)
    var starsText by rememberSaveable {
        mutableStateOf(if (balance >= minStars) minOf(balance, 250L).coerceAtLeast(minStars).toString() else minStars.toString())
    }
    var qrUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var esewaNote by rememberSaveable { mutableStateOf("") }
    var confirming by rememberSaveable { mutableStateOf(false) }

    val pickQr = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            qrUri = uri
            confirming = false
        }
    }

    val stars = starsText.toLongOrNull() ?: 0L
    val gross = stars.toDouble()
    val txFee = if (stars > 0L) config.txFee else 0.0
    val tax = if (stars > 0L) round2(gross * config.taxPercent / 100.0) else 0.0
    val platformFee = if (stars > 0L) round2(gross * config.platformPercent / 100.0) else 0.0
    val net = (round2(gross - txFee - tax - platformFee)).coerceAtLeast(0.0)

    val validAmount = stars >= minStars && stars <= balance && net > 0.0
    val canProceed = validAmount && qrUri != null && !busy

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Withdraw Stars",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Available balance: $balance ★ · Min $minStars ★",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = EsewaGreen.copy(alpha = 0.16f),
                    border = BorderStroke(0.75.dp, EsewaGreen.copy(alpha = 0.45f)),
                ) {
                    Text(
                        text = "eSewa only",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = EsewaGreen,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            if (error != null) {
                var hidden by remember(error) { mutableStateOf(false) }
                if (!hidden) {
                    TalkoraErrorBanner(message = error, onDismiss = { hidden = true })
                    Spacer(Modifier.height(10.dp))
                }
            }

            // Quick amount chips
            val presets = listOf(100L, 250L, 500L, 1000L, 2500L)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                presets.forEach { preset ->
                    val selected = stars == preset
                    Surface(
                        onClick = {
                            if (!busy) {
                                starsText = preset.toString()
                                confirming = false
                            }
                        },
                        shape = CircleShape,
                        color = if (selected) StarGold.copy(alpha = 0.22f) else colors.groupedCard,
                        border = BorderStroke(
                            width = if (selected) 1.25.dp else 0.75.dp,
                            color = if (selected) StarGold else colors.divider,
                        ),
                    ) {
                        Text(
                            text = "$preset ★",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (selected) StarGoldDeep else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
                if (balance >= minStars) {
                    Surface(
                        onClick = {
                            if (!busy) {
                                starsText = balance.toString()
                                confirming = false
                            }
                        },
                        shape = CircleShape,
                        color = if (stars == balance) colors.accentSoft else colors.groupedCard,
                        border = BorderStroke(0.75.dp, if (stars == balance) colors.accent else colors.divider),
                    ) {
                        Text(
                            text = "Max ($balance ★)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (stars == balance) colors.accent else colors.textSecondary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = starsText,
                onValueChange = {
                    starsText = it.filter(Char::isDigit).take(6)
                    confirming = false
                },
                label = { Text("Stars to withdraw") },
                suffix = { Text("★", fontWeight = FontWeight.Bold, color = StarGoldDeep) },
                enabled = !busy,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            if (stars > balance) {
                Text(
                    text = "Exceeds your available balance ($balance ★).",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.destructive,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                )
            } else if (stars in 1 until minStars) {
                Text(
                    text = "Minimum withdrawal is $minStars ★.",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.destructive,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                )
            }

            Spacer(Modifier.height(14.dp))
            // Itemized fee breakdown card
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.groupedCard,
                border = BorderStroke(0.75.dp, colors.divider),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Text(
                        text = "Payout breakdown",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    BillLine("Gross payout", moneyStr(currency, gross), colors.textPrimary)
                    BillLine("Transaction fee", "-${moneyStr(currency, txFee)}", colors.textSecondary)
                    BillLine("Tax (${formatPercent(config.taxPercent)})", "-${moneyStr(currency, tax)}", colors.textSecondary)
                    BillLine("Platform fee (${formatPercent(config.platformPercent)})", "-${moneyStr(currency, platformFee)}", colors.textSecondary)
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Net sent to eSewa",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = moneyStr(currency, net),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = StarEmerald,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            // Upload eSewa QR
            Text(
                text = "Your eSewa QR code",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            if (qrUri != null) {
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = Color.White,
                    border = BorderStroke(1.dp, EsewaGreen.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(12.dp),
                    ) {
                        AsyncImage(
                            model = qrUri,
                            contentDescription = "Your eSewa QR",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .clip(RoundedCornerShape(12.dp)),
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { pickQr.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                            enabled = !busy,
                            shape = CircleShape,
                        ) {
                            Text("Change eSewa QR")
                        }
                    }
                }
            } else {
                Surface(
                    onClick = { if (!busy) pickQr.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    shape = RoundedCornerShape(18.dp),
                    color = colors.groupedCard,
                    border = BorderStroke(1.dp, colors.dashedBorder),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(vertical = 22.dp, horizontal = 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(TalkoraIcons.Image, contentDescription = null, tint = EsewaGreen, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Upload your eSewa QR",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "Only eSewa QR codes are supported for Star payouts.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = esewaNote,
                onValueChange = { esewaNote = it.take(120) },
                label = { Text("eSewa name or ID (optional)") },
                enabled = !busy,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))
            if (confirming && qrUri != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.groupedCard,
                    border = BorderStroke(1.dp, StarGold.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(
                            text = "Confirm eSewa withdrawal",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "$stars ★ will be deducted from your wallet now. Relay will send ${moneyStr(currency, net)} to your uploaded eSewa QR and deliver your custom Payout Bill in Relay chat and Wallet.",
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
                                onClick = { qrUri?.let { onSubmit(stars, it, esewaNote) } },
                                enabled = canProceed,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = EsewaGreen, contentColor = Color.White),
                                modifier = Modifier.weight(1.5f).height(46.dp),
                            ) {
                                if (busy) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, color = Color.White, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(securingText ?: "Submitting…", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                } else {
                                    Text("Confirm · -$stars ★", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                }
            } else {
                Button(
                    onClick = { confirming = true },
                    enabled = canProceed,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = EsewaGreen, contentColor = Color.White),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp),
                ) {
                    Text(
                        text = if (qrUri == null) "Upload eSewa QR to continue" else "Withdraw $stars ★ · Receive ${moneyStr(currency, net)}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
    }
}

/** Custom Relay Payout Bill receipt sheet shown from Wallet history & pending banner. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WithdrawalBillSheet(
    bill: WithdrawalBill,
    onDismiss: () -> Unit,
    config: WithdrawConfig? = null,
) {
    val colors = TalkoraTheme.colors
    val statusColor = when (bill.status) {
        "completed" -> StarEmerald
        "rejected" -> colors.destructive
        else -> StarGoldDeep
    }
    val statusLabel = when (bill.status) {
        "completed" -> "Paid to eSewa"
        "rejected" -> "Refunded to wallet"
        else -> "Processing payout"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 22.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.groupedCard,
                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OfficialMark(size = 20.dp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "Relay Payout Bill",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                            )
                            bill.billNo?.let { no ->
                                Text(
                                    text = "Bill #$no",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSecondary,
                                )
                            }
                        }
                        Surface(shape = CircleShape, color = statusColor.copy(alpha = 0.16f)) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColor,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }

                    HorizontalDivider(color = colors.divider.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 4.dp))

                    val taxLabel = when {
                        config != null && (bill.gross <= 0.0 || kotlin.math.abs(round2(bill.gross * config.taxPercent / 100.0) - bill.taxAmount) <= 0.01) ->
                            "Tax (${formatPercent(config.taxPercent)})"
                        bill.gross > 0.0 && bill.taxAmount > 0.0 ->
                            "Tax (${formatPercent(bill.taxAmount * 100.0 / bill.gross)})"
                        else -> "Tax"
                    }
                    val platformLabel = when {
                        config != null && (bill.gross <= 0.0 || kotlin.math.abs(round2(bill.gross * config.platformPercent / 100.0) - bill.platformFee) <= 0.01) ->
                            "Platform fee (${formatPercent(config.platformPercent)})"
                        bill.gross > 0.0 && bill.platformFee > 0.0 ->
                            "Platform fee (${formatPercent(bill.platformFee * 100.0 / bill.gross)})"
                        else -> "Platform fee"
                    }
                    BillLine("Payout method", bill.method, EsewaGreen, bold = true)
                    BillLine("Stars redeemed", "${bill.stars} ★", colors.textPrimary, bold = true)
                    BillLine("Gross amount", moneyStr(bill.currency, bill.gross), colors.textPrimary)
                    BillLine("Transaction fee", "-${moneyStr(bill.currency, bill.txFee)}", colors.textSecondary)
                    BillLine(taxLabel, "-${moneyStr(bill.currency, bill.taxAmount)}", colors.textSecondary)
                    BillLine(platformLabel, "-${moneyStr(bill.currency, bill.platformFee)}", colors.textSecondary)

                    HorizontalDivider(color = colors.divider.copy(alpha = 0.7f), modifier = Modifier.padding(vertical = 4.dp))

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (bill.status == "completed") "Net paid to eSewa" else "Net payout",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = moneyStr(bill.currency, bill.netAmount),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = statusColor,
                        )
                    }

                    if (!bill.esewaRef.isNullOrBlank() || !bill.esewaNote.isNullOrBlank() || bill.requestedAt != null || bill.paidAt != null) {
                        HorizontalDivider(color = colors.divider.copy(alpha = 0.5f), modifier = Modifier.padding(vertical = 4.dp))
                        bill.esewaRef?.let { BillLine("eSewa Ref", it, colors.textPrimary) }
                        bill.esewaNote?.let { BillLine("eSewa account", it, colors.textSecondary) }
                        bill.requestedAt?.let { BillLine("Requested", it.fmtBillTime(), colors.textSecondary) }
                        bill.paidAt?.let {
                            BillLine(if (bill.status == "completed") "Paid on" else "Updated", it.fmtBillTime(), colors.textSecondary)
                        }
                    }
                    bill.reason?.let { r ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.destructiveSoft,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            Text(
                                text = "Reason: $r",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.destructive,
                                modifier = Modifier.padding(10.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = onDismiss,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = colors.textPrimary, contentColor = colors.background),
                modifier = Modifier.fillMaxWidth().height(48.dp),
            ) {
                Text("Done", fontWeight = FontWeight.SemiBold)
            }
        }
    }
    }
}

@Composable
private fun BillLine(label: String, value: String, valueColor: Color, bold: Boolean = false) {
    val colors = TalkoraTheme.colors
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium,
            color = valueColor,
        )
    }
}
