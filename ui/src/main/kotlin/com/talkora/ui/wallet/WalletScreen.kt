package com.talkora.ui.wallet

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.SentGiftResult
import com.talkora.core.contracts.StarPack
import com.talkora.core.contracts.StarTopupSummary
import com.talkora.core.contracts.StarTransaction
import com.talkora.core.contracts.StarTxKind
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.WalletRepository
import com.talkora.core.contracts.WalletSummary
import com.talkora.core.contracts.WithdrawalBill
import com.talkora.ui.components.SkeletonBox
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import javax.inject.Inject

internal val StarGold = Color(0xFFF59E0B)
internal val StarGoldDeep = Color(0xFFD97706)
internal val StarEmerald = Color(0xFF10B981)
private const val SECURE_DEDUCT_MIN_MS = 1_300L

data class WalletUiState(
    val refreshing: Boolean = false,
    val busy: Boolean = false,
    val securingText: String? = null,
    val error: String? = null,
    val notice: String? = null,
)

@HiltViewModel
class WalletViewModel @Inject constructor(
    private val wallet: WalletRepository,
) : ViewModel() {
    val summary: StateFlow<WalletSummary?> = wallet.summary

    private val _state = MutableStateFlow(WalletUiState())
    val state: StateFlow<WalletUiState> = _state.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            _state.update { it.copy(refreshing = true) }
            val res = wallet.refresh()
            _state.update {
                when (res) {
                    is AppResult.Success -> it.copy(refreshing = false)
                    is AppResult.Failure -> it.copy(refreshing = false, error = res.error.walletMessage())
                }
            }
        }
    }

    fun startTopup(packId: String, onOpenRelayChat: (ConversationId) -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val res = wallet.startTopup(packId)) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false) }
                    onOpenRelayChat(res.value)
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, error = res.error.walletMessage()) }
                }
            }
        }
    }

    fun submitTopupReceipt(
        topupId: String,
        file: Uri,
        transactionId: String,
        amount: String,
        note: String,
        onDone: () -> Unit,
    ) {
        if (_state.value.busy) return
        val paid = amount.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            raw.toDoubleOrNull()?.takeIf { it > 0.0 }
                ?: return _state.update { it.copy(error = "Check the amount paid.") }
        }
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val res = wallet.submitTopupReceipt(topupId, file, transactionId, paid, note)) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false, notice = "Receipt sent! Our team will verify your payment and add your Stars.") }
                    onDone()
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, error = res.error.walletMessage()) }
                }
            }
        }
    }

    fun cancelTopup(topupId: String) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            when (val res = wallet.cancelTopup(topupId)) {
                is AppResult.Success -> _state.update { it.copy(busy = false, notice = "Top-up request cancelled.") }
                is AppResult.Failure -> _state.update { it.copy(busy = false, error = res.error.walletMessage()) }
            }
        }
    }

    /** Securely deducts stars with idempotency key + minimum processing window, then activates Relay Verified. */
    fun buyVerifiedWithStars(months: Int, onSuccess: () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            val txId = UUID.randomUUID().toString()
            val started = System.currentTimeMillis()
            _state.update { it.copy(busy = true, securingText = "Verifying Stars & activating…", error = null) }
            val res = wallet.buyVerifiedWithStars(months, txId)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false, securingText = null, notice = "Relay Verified activated! Remaining balance: ${res.value} ★") }
                    onSuccess()
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, securingText = null, error = res.error.walletMessage()) }
                }
            }
        }
    }

    /** Securely transfers stars from sender to recipient with idempotency + deliberate confirmation delay. */
    fun sendGift(
        recipient: UserId,
        giftId: String,
        conversationId: ConversationId,
        note: String?,
        onSent: (SentGiftResult) -> Unit,
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            val txId = UUID.randomUUID().toString()
            val started = System.currentTimeMillis()
            _state.update { it.copy(busy = true, securingText = "Securing transfer…", error = null) }
            val res = wallet.sendGift(recipient, giftId, conversationId, note, txId)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false, securingText = null) }
                    onSent(res.value)
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, securingText = null, error = res.error.walletMessage()) }
                }
            }
        }
    }

    /** Securely deducts stars and sends an eSewa withdrawal request + QR to Relay chat. */
    fun requestWithdrawal(
        stars: Long,
        qrUri: Uri,
        esewaNote: String,
        onOpenRelayChat: (ConversationId) -> Unit,
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            val txId = UUID.randomUUID().toString()
            val started = System.currentTimeMillis()
            _state.update { it.copy(busy = true, securingText = "Securing withdrawal…", error = null) }
            val res = wallet.requestWithdrawal(stars, qrUri, esewaNote, txId)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    _state.update { it.copy(busy = false, securingText = null, notice = "eSewa withdrawal request sent! Check Relay chat for your payout bill.") }
                    onOpenRelayChat(res.value)
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, securingText = null, error = res.error.walletMessage()) }
                }
            }
        }
    }

    fun dismissFeedback() = _state.update { it.copy(error = null, notice = null) }
}

fun AppError.walletMessage(): String = when (this) {
    is AppError.InvalidInput if field == "insufficientStars" -> "Not enough Stars. Buy more Stars to continue."
    is AppError.InvalidInput if field == "slowDown" -> "Please wait a moment before making another Star transaction."
    is AppError.InvalidInput if field == "duplicateReceipt" -> "That receipt screenshot has already been used."
    is AppError.InvalidInput if field == "duplicateTransaction" -> "That transaction ID has already been submitted."
    is AppError.InvalidInput if field == "noReceipt" -> "A payment receipt must be uploaded before approving."
    is AppError.InvalidInput if field == "invalidPack" -> "That Star pack is no longer available."
    is AppError.InvalidInput if field == "invalidGift" -> "That gift is no longer available."
    is AppError.InvalidInput if field == "withdrawalPending" -> "You already have a pending eSewa withdrawal. Wait for it to finish before requesting another."
    is AppError.InvalidInput if field == "notAdmin" -> "Only the Relay team can do that."
    is AppError.UnsupportedType, is AppError.TooLarge -> "Send a clear screenshot (JPG, PNG or WebP) or PDF up to 5 MB."
    else -> toUserMessage()
}

private enum class HistoryFilter(val label: String) {
    ALL("All"),
    ADDED("Added"),
    GIFTS("Gifts"),
    PAYOUTS("Payouts"),
    SPENT("Spent"),
}

@Composable
fun WalletScreen(
    vm: WalletViewModel,
    onBack: () -> Unit,
    onOpenRelayChat: (ConversationId) -> Unit,
    onOpenVerified: () -> Unit,
    relayConversationId: ConversationId? = null,
) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val summary by vm.summary.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    var filter by rememberSaveable { mutableStateOf(HistoryFilter.ALL) }
    var showBuySheet by rememberSaveable { mutableStateOf(false) }
    var showWithdrawSheet by rememberSaveable { mutableStateOf(false) }
    var viewingBill by remember { mutableStateOf<WithdrawalBill?>(null) }

    LaunchedEffect(Unit) { vm.refresh() }

    if (showBuySheet && summary != null) {
        BuyStarsSheet(
            packs = summary!!.packs,
            busy = state.busy,
            error = state.error,
            onDismiss = { showBuySheet = false; vm.dismissFeedback() },
            onSelectPack = { pack ->
                vm.startTopup(pack.id) { cid ->
                    showBuySheet = false
                    onOpenRelayChat(cid)
                }
            },
        )
    }
    if (showWithdrawSheet && summary != null) {
        WithdrawStarsSheet(
            balance = summary!!.balance,
            config = summary!!.withdrawConfig,
            currency = summary!!.currency,
            busy = state.busy,
            securingText = state.securingText,
            error = state.error,
            onDismiss = { showWithdrawSheet = false; vm.dismissFeedback() },
            onSubmit = { stars, qrUri, note ->
                vm.requestWithdrawal(stars, qrUri, note) { cid ->
                    showWithdrawSheet = false
                    onOpenRelayChat(cid)
                }
            },
        )
    }
    viewingBill?.let { bill ->
        WithdrawalBillSheet(bill = bill, onDismiss = { viewingBill = null })
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(TalkoraIcons.Back, contentDescription = "Back", tint = colors.textPrimary)
            }
            Text(
                text = "Stars Wallet",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = vm::refresh, enabled = !state.refreshing) {
                if (state.refreshing) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(18.dp))
                } else {
                    Icon(TalkoraIcons.Refresh, contentDescription = "Refresh wallet", tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }

        val data = summary
        if (data == null) {
            WalletSkeleton(Modifier.fillMaxSize())
            return
        }

        val filteredHistory = remember(data.history, filter) {
            when (filter) {
                HistoryFilter.ALL -> data.history
                HistoryFilter.ADDED -> data.history.filter { it.delta > 0 }
                HistoryFilter.GIFTS -> data.history.filter { it.kind == StarTxKind.GIFT_SENT || it.kind == StarTxKind.GIFT_RECEIVED }
                HistoryFilter.PAYOUTS -> data.history.filter { it.kind == StarTxKind.WITHDRAW || it.kind == StarTxKind.WITHDRAW_REFUND }
                HistoryFilter.SPENT -> data.history.filter { it.delta < 0 }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "hero") {
                WalletBalanceCard(
                    summary = data,
                    isVerified = verified.isVerified,
                    onBuyStars = { showBuySheet = true },
                    onWithdraw = { showWithdrawSheet = true },
                    onOpenVerified = onOpenVerified,
                )
            }

            if (state.error != null) {
                item(key = "err") {
                    TalkoraErrorBanner(message = state.error!!, onDismiss = vm::dismissFeedback)
                }
            }
            if (state.notice != null) {
                item(key = "notice") {
                    Surface(
                        onClick = vm::dismissFeedback,
                        shape = RoundedCornerShape(16.dp),
                        color = colors.accentSoft,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = state.notice!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
            }

            data.openTopup?.let { topup ->
                item(key = "openTopup") {
                    OpenTopupBanner(
                        topup = topup,
                        onOpenChat = {
                            if (relayConversationId != null) {
                                onOpenRelayChat(relayConversationId)
                            } else {
                                vm.startTopup(topup.packId, onOpenRelayChat)
                            }
                        },
                    )
                }
            }

            data.openWithdrawal?.let { wd ->
                item(key = "openWithdrawal") {
                    OpenWithdrawalBanner(
                        bill = wd,
                        onViewBill = { viewingBill = wd },
                    )
                }
            }

            item(key = "historyHeader") {
                Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                    Text(
                        text = "Transaction history",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        HistoryFilter.entries.forEach { tab ->
                            val selected = filter == tab
                            Surface(
                                onClick = { filter = tab },
                                shape = CircleShape,
                                color = if (selected) colors.textPrimary else colors.surfaceElevated,
                                border = if (selected) null else BorderStroke(0.75.dp, colors.divider),
                            ) {
                                Text(
                                    text = tab.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) colors.background else colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (filteredHistory.isEmpty()) {
                item(key = "empty") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(0.75.dp, colors.divider.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text("★", fontSize = 30.sp, color = StarGold)
                            Spacer(Modifier.height(8.dp))
                            Text(
                                text = "No transactions yet",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "Star purchases, Verified plans, and gifts sent or received appear here.",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                items(filteredHistory, key = { it.id }) { tx ->
                    WalletTransactionRow(
                        tx = tx,
                        onOpenBill = tx.bill?.let { bill -> { viewingBill = bill } },
                    )
                }
            }

            item(key = "footer") {
                Spacer(Modifier.height(20.dp))
            }
        }
    }
}

@Composable
private fun WalletBalanceCard(
    summary: WalletSummary,
    isVerified: Boolean,
    onBuyStars: () -> Unit,
    onWithdraw: () -> Unit,
    onOpenVerified: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, StarGold.copy(alpha = if (colors.isDark) 0.35f else 0.45f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            StarGold.copy(alpha = if (colors.isDark) 0.18f else 0.14f),
                            Color(0xFFFB923C).copy(alpha = if (colors.isDark) 0.08f else 0.05f),
                            Color.Transparent,
                        ),
                    ),
                )
                .padding(20.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = CircleShape,
                        color = StarGold.copy(alpha = 0.2f),
                        modifier = Modifier.size(34.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Star, contentDescription = null, tint = StarGold, modifier = Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "Relay Stars",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.weight(1f))
                    Surface(
                        onClick = onOpenVerified,
                        shape = CircleShape,
                        color = colors.background.copy(alpha = 0.72f),
                        border = BorderStroke(0.75.dp, colors.divider),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            VerifiedMark(size = 13.dp)
                            Text(
                                text = if (isVerified) "Verified" else "Get Verified",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "${summary.balance}",
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "★ Stars",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = StarGoldDeep,
                        modifier = Modifier.padding(bottom = 5.dp),
                    )
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatChip(
                        label = "Added & Received",
                        value = "+${summary.totalEarned} ★",
                        tint = StarEmerald,
                        modifier = Modifier.weight(1f),
                    )
                    StatChip(
                        label = "Spent & Gifted",
                        value = "-${summary.totalSpent} ★",
                        tint = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onBuyStars,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = StarGold,
                            contentColor = Color(0xFF1A1200),
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Icon(TalkoraIcons.Plus, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Buy Stars", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = onWithdraw,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, Color(0xFF60BB46).copy(alpha = 0.65f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.textPrimary),
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp),
                    ) {
                        Text(
                            text = "Withdraw · eSewa",
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatChip(label: String, value: String, tint: Color, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.background.copy(alpha = if (colors.isDark) 0.5f else 0.78f),
        border = BorderStroke(0.5.dp, colors.divider.copy(alpha = 0.7f)),
        modifier = modifier,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = tint)
        }
    }
}

@Composable
private fun OpenTopupBanner(topup: StarTopupSummary, onOpenChat: () -> Unit) {
    val colors = TalkoraTheme.colors
    val label = when (topup.status) {
        "pending" -> "Payment receipt under review"
        "needs_more" -> "Relay asked for another receipt"
        else -> "Waiting for payment receipt"
    }
    Surface(
        onClick = onOpenChat,
        shape = RoundedCornerShape(18.dp),
        color = colors.accentSoft,
        border = BorderStroke(0.75.dp, colors.accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = CircleShape, color = colors.accent.copy(alpha = 0.18f), modifier = Modifier.size(38.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Clock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(19.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "$label · ${topup.stars} ★",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Tap to open the official Relay chat",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun OpenWithdrawalBanner(bill: WithdrawalBill, onViewBill: () -> Unit) {
    val colors = TalkoraTheme.colors
    val esewaGreen = Color(0xFF60BB46)
    Surface(
        onClick = onViewBill,
        shape = RoundedCornerShape(18.dp),
        color = esewaGreen.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
        border = BorderStroke(0.75.dp, esewaGreen.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(shape = CircleShape, color = esewaGreen.copy(alpha = 0.2f), modifier = Modifier.size(38.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Clock, contentDescription = null, tint = esewaGreen, modifier = Modifier.size(19.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "eSewa payout pending · ${bill.stars} ★",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Net ${formatMoney(bill.currency, bill.netAmount)} · Tap to view payout bill",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = esewaGreen, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun WalletTransactionRow(
    tx: StarTransaction,
    onOpenBill: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val positive = tx.delta > 0
    val cpLabel = tx.counterparty?.let { cp ->
        if (cp.username.isNotBlank()) "@${cp.username}" else cp.name
    }
    val title = when (tx.kind) {
        StarTxKind.TOPUP -> "Stars added"
        StarTxKind.ADMIN_GRANT -> "Stars added by Relay"
        StarTxKind.VERIFIED -> "Relay Verified"
        StarTxKind.GIFT_SENT -> buildString {
            append("Sent ${tx.giftName ?: "gift"}")
            if (!cpLabel.isNullOrBlank()) append(" to $cpLabel")
        }
        StarTxKind.GIFT_RECEIVED -> buildString {
            append("Received ${tx.giftName ?: "gift"}")
            if (!cpLabel.isNullOrBlank()) append(" from $cpLabel")
        }
        StarTxKind.WITHDRAW -> when (tx.bill?.status) {
            "completed" -> "eSewa payout · Paid"
            "rejected" -> "eSewa withdrawal · Rejected"
            else -> "eSewa withdrawal · Pending"
        }
        StarTxKind.WITHDRAW_REFUND -> "eSewa withdrawal refunded"
    }
    val subtitle = when {
        tx.bill != null -> buildString {
            append("Net ${formatMoney(tx.bill!!.currency, tx.bill!!.netAmount)}")
            tx.bill!!.billNo?.let { append(" · #$it") }
        }
        !tx.note.isNullOrBlank() -> tx.note!!
        tx.kind == StarTxKind.GIFT_SENT -> "Gift sent in chat"
        tx.kind == StarTxKind.GIFT_RECEIVED -> "Added directly to your wallet"
        else -> "Relay Wallet"
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(0.65.dp, colors.divider.copy(alpha = 0.65f)),
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onOpenBill != null) Modifier.clickable(onClick = onOpenBill) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(
                        when (tx.kind) {
                            StarTxKind.TOPUP, StarTxKind.ADMIN_GRANT -> StarGold.copy(alpha = 0.16f)
                            StarTxKind.VERIFIED -> Color(0xFF0095F6).copy(alpha = 0.15f)
                            StarTxKind.GIFT_SENT -> Color(0xFFE11D48).copy(alpha = 0.14f)
                            StarTxKind.GIFT_RECEIVED -> StarEmerald.copy(alpha = 0.15f)
                            StarTxKind.WITHDRAW -> Color(0xFF60BB46).copy(alpha = 0.16f)
                            StarTxKind.WITHDRAW_REFUND -> StarGold.copy(alpha = 0.16f)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                when (tx.kind) {
                    StarTxKind.VERIFIED -> VerifiedMark(size = 20.dp)
                    StarTxKind.GIFT_SENT, StarTxKind.GIFT_RECEIVED -> Text(tx.giftEmoji ?: "🎁", fontSize = 20.sp)
                    StarTxKind.TOPUP, StarTxKind.ADMIN_GRANT -> Icon(TalkoraIcons.Star, contentDescription = null, tint = StarGold, modifier = Modifier.size(20.dp))
                    StarTxKind.WITHDRAW -> Icon(TalkoraIcons.Document, contentDescription = null, tint = Color(0xFF60BB46), modifier = Modifier.size(20.dp))
                    StarTxKind.WITHDRAW_REFUND -> Icon(TalkoraIcons.Refresh, contentDescription = null, tint = StarGoldDeep, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "$subtitle · ${tx.createdAt.formatChatListTime()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (onOpenBill != null) {
                    Spacer(Modifier.height(4.dp))
                    Surface(
                        shape = CircleShape,
                        color = Color(0xFF60BB46).copy(alpha = 0.16f),
                    ) {
                        Text(
                            text = "View payout bill",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFF60BB46),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "${if (positive) "+" else ""}${tx.delta} ★",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (positive) StarEmerald else colors.destructive,
                )
                Text(
                    text = "Bal ${tx.balanceAfter} ★",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMuted,
                )
            }
        }
    }
}

@Composable
private fun WalletSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SkeletonBox(Modifier.fillMaxWidth().height(195.dp), shape = RoundedCornerShape(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) { SkeletonBox(Modifier.width(68.dp).height(32.dp), shape = CircleShape) }
        }
        repeat(4) {
            SkeletonBox(Modifier.fillMaxWidth().height(68.dp), shape = RoundedCornerShape(18.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuyStarsSheet(
    packs: List<StarPack>,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSelectPack: (StarPack) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val safePacks = remember(packs) {
        packs.ifEmpty {
            listOf(
                StarPack("pack_50", "Starter", 50, 75.0, "NPR"),
                StarPack("pack_100", "Standard", 100, 140.0, "NPR", "1 mo Verified"),
                StarPack("pack_250", "Plus", 250, 330.0, "NPR", "3 mo Verified"),
                StarPack("pack_500", "Popular", 500, 625.0, "NPR", "Popular"),
                StarPack("pack_1000", "Pro", 1000, 1200.0, "NPR", "1 yr Verified"),
                StarPack("pack_2500", "Super", 2500, 2900.0, "NPR", "Best value"),
                StarPack("pack_5000", "Mega", 5000, 5500.0, "NPR", "Mega pack"),
            )
        }
    }
    var selectedId by rememberSaveable(safePacks) {
        mutableStateOf(safePacks.firstOrNull { it.id == "pack_500" }?.id ?: safePacks.first().id)
    }
    val chosen = safePacks.firstOrNull { it.id == selectedId } ?: safePacks.first()

    ModalBottomSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Buy Relay Stars",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Use Stars to unlock Relay Verified or send gifts in chat.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            if (error != null) {
                TalkoraErrorBanner(message = error, onDismiss = {})
                Spacer(Modifier.height(10.dp))
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                safePacks.forEach { pack ->
                    val selected = pack.id == chosen.id
                    val priceText = formatMoney(pack.currency, pack.amount)
                    Surface(
                        onClick = { if (!busy) selectedId = pack.id },
                        shape = RoundedCornerShape(18.dp),
                        color = if (selected) StarGold.copy(alpha = if (colors.isDark) 0.16f else 0.12f) else colors.surfaceElevated,
                        border = BorderStroke(
                            width = if (selected) 1.5.dp else 0.75.dp,
                            color = if (selected) StarGold else colors.divider,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = StarGold.copy(alpha = 0.2f),
                                modifier = Modifier.size(36.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Star, contentDescription = null, tint = StarGold, modifier = Modifier.size(18.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        text = "${pack.stars} ★",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.textPrimary,
                                    )
                                    pack.badge?.let { badge ->
                                        Surface(shape = CircleShape, color = colors.accentSoft) {
                                            Text(
                                                text = badge,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = colors.accent,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = "${pack.title} pack",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            Text(
                                text = priceText,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(14.dp))
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = colors.surfaceSubtle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(TalkoraIcons.Shield, contentDescription = null, tint = StarEmerald, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Opens the official Relay chat with the payment QR code. Upload your screenshot there — Stars are credited only after payment is verified.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))

            Button(
                onClick = { onSelectPack(chosen) },
                enabled = !busy,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = StarGold,
                    contentColor = Color(0xFF1A1200),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = Color(0xFF1A1200), modifier = Modifier.size(20.dp))
                } else {
                    Text(
                        text = "Pay ${formatMoney(chosen.currency, chosen.amount)} in Relay chat",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
    }
}

private fun formatMoney(currency: String, amount: Double): String =
    "$currency ${if (amount % 1.0 == 0.0) amount.toLong().toString() else "%.2f".format(Locale.US, amount)}"
