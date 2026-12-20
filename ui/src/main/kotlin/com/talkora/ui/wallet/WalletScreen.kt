package com.talkora.ui.wallet

import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.drawBehind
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

    init {
        // Gift bubbles ask whether their gift really happened; answer them in batches, a moment after they ask.
        viewModelScope.launch {
            while (true) {
                val first = GiftChecks.queue.receive()
                delay(400)
                val batch = mutableListOf(first)
                while (batch.size < 100) batch += GiftChecks.queue.tryReceive().getOrNull() ?: break
                val ids = batch.distinct()
                when (val res = wallet.verifyGifts(ids)) {
                    is AppResult.Success -> GiftChecks.record(ids, res.value.map { it.txId }.toSet())
                    is AppResult.Failure -> GiftChecks.retryLater(ids)
                }
            }
        }
    }

    /**
     * The id of the gift send being tried now. A retry of the same send (same person, gift, quantity, chat and note)
     * reuses it, so the server charges once however many times the button is pressed or the network drops; any change
     * starts a new one. Cleared once a send goes through.
     */
    private var pendingGift: Pair<String, String>? = null
    private var pendingVerified: Pair<Int, String>? = null
    private var pendingWithdrawal: Pair<String, String>? = null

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
            raw.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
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
        val txId = pendingVerified?.takeIf { it.first == months }?.second
            ?: UUID.randomUUID().toString().also { pendingVerified = months to it }
        _state.update { it.copy(busy = true, securingText = "Verifying Stars & activating…", error = null) }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val res = wallet.buyVerifiedWithStars(months, txId)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    if (pendingVerified?.second == txId) pendingVerified = null
                    _state.update { it.copy(busy = false, securingText = null, notice = "Relay Verified activated! Remaining balance: ${res.value} ★") }
                    onSuccess()
                }
                is AppResult.Failure -> {
                    _state.update { it.copy(busy = false, securingText = null, error = res.error.walletMessage()) }
                }
            }
        }
    }

    /**
     * Sends [quantity] of a gift. The server takes the price from its own catalogue and checks the balance; the app
     * only says which gift and how many. Waits a moment on purpose so it reads as a deliberate transfer.
     */
    fun sendGift(
        recipient: UserId,
        giftId: String,
        conversationId: ConversationId,
        note: String?,
        quantity: Int = 1,
        onSent: (SentGiftResult) -> Unit,
    ) {
        if (_state.value.busy) return
        val qty = quantity.coerceIn(1, 99)
        val selection = listOf(recipient.value, giftId, qty, conversationId.value, note.orEmpty().trim()).joinToString("|")
        val txId = pendingGift?.takeIf { it.first == selection }?.second
            ?: UUID.randomUUID().toString().also { pendingGift = selection to it }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            _state.update { it.copy(busy = true, securingText = "Securing transfer…", error = null) }
            val res = wallet.sendGift(recipient, giftId, conversationId, note, txId, qty)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    if (pendingGift?.second == txId) pendingGift = null
                    GiftChecks.confirmed(res.value.txId)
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
        val key = "$stars|$qrUri|${esewaNote.trim()}"
        val txId = pendingWithdrawal?.takeIf { it.first == key }?.second
            ?: UUID.randomUUID().toString().also { pendingWithdrawal = key to it }
        _state.update { it.copy(busy = true, securingText = "Securing withdrawal…", error = null) }
        viewModelScope.launch {
            val started = System.currentTimeMillis()
            val res = wallet.requestWithdrawal(stars, qrUri, esewaNote, txId)
            val remaining = SECURE_DEDUCT_MIN_MS - (System.currentTimeMillis() - started)
            if (remaining > 0) delay(remaining)
            when (res) {
                is AppResult.Success -> {
                    if (pendingWithdrawal?.second == txId) pendingWithdrawal = null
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
    is AppError.InvalidInput if field == "bonusStarsNotWithdrawable" -> "Invite bonus Stars can be used for gifts and Relay Verified, but can't be withdrawn to eSewa."
    is AppError.InvalidInput if field == "slowDown" -> "Please wait a moment before making another Star transaction."
    is AppError.InvalidInput if field == "duplicateReceipt" -> "That receipt screenshot has already been used."
    is AppError.InvalidInput if field == "duplicateTransaction" -> "That transaction ID has already been submitted."
    is AppError.InvalidInput if field == "noReceipt" -> "A payment receipt must be uploaded before approving."
    is AppError.InvalidInput if field == "invalidPack" -> "That Star pack is no longer available."
    is AppError.InvalidInput if field == "invalidGift" -> "That gift is no longer available."
    is AppError.InvalidInput if field == "invalidQuantity" -> "You can send 1 to 99 of a gift at a time."
    is AppError.InvalidInput if field == "withdrawalPending" -> "You already have a pending eSewa withdrawal. Wait for it to finish before requesting another."
    is AppError.InvalidInput if field == "notAdmin" -> "Only the Relay team can do that."
    is AppError.UnsupportedType, is AppError.TooLarge -> "Send a clear screenshot (JPG, PNG or WebP) or PDF up to 5 MB."
    else -> toUserMessage()
}

@Composable
fun WalletScreen(
    vm: WalletViewModel,
    onBack: () -> Unit,
    onOpenRelayChat: (ConversationId) -> Unit,
    onOpenVerified: () -> Unit,
    relayConversationId: ConversationId? = null,
    adsVm: com.talkora.ui.ads.AdsViewModel? = null,
    myUserId: String? = null,
) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val adStatus = adsVm?.status?.collectAsStateWithLifecycle()?.value ?: com.talkora.ui.ads.LocalAds.current.status
    val rewardUi = adsVm?.rewardUi?.collectAsStateWithLifecycle()?.value ?: com.talkora.ui.ads.RewardedAdUiState()
    val loadStates = adsVm?.loadStates?.collectAsStateWithLifecycle()?.value ?: emptyMap()
    val loadState = loadStates[com.talkora.core.contracts.AdRewardKind.VERIFIED] ?: com.talkora.ui.ads.RewardedLoadState.IDLE

    LaunchedEffect(Unit) {
        adsVm?.refresh()
        adsVm?.preloadForUser()
    }

    val adsEnabled = adStatus.settings.adsEnabled && adStatus.settings.rewardedVerifiedEnabled
    val isOffline = rewardUi.offline || loadState == com.talkora.ui.ads.RewardedLoadState.OFFLINE
    val isLoadingAd = rewardUi.busy || loadState == com.talkora.ui.ads.RewardedLoadState.LOADING
    val noAd = rewardUi.noAdAvailable || loadState == com.talkora.ui.ads.RewardedLoadState.NO_AD
    val verifiedUntil = adStatus.verifiedUntil ?: verified.info?.verifiedUntil
    val verifiedUntilText = remember(verifiedUntil, verified.isVerified) {
        when {
            verifiedUntil != null -> {
                val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
                "Until ${fmt.format(verifiedUntil.atZone(java.time.ZoneId.systemDefault()))}"
            }
            verified.isVerified -> "Active"
            else -> "Not active"
        }
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
                com.talkora.ui.profile.SubScreenTopBar(title = "Free Verified", onBack = onBack, trailing = {
                    Box(contentAlignment = Alignment.Center) {
                        com.talkora.ui.components.SoftCircleIconButton(
                            icon = TalkoraIcons.Refresh,
                            contentDescription = "Refresh",
                            onClick = { if (!rewardUi.refreshing) adsVm?.refresh() },
                        )
                        if (rewardUi.refreshing) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(44.dp))
                        }
                    }
                })
            }

            if (!adStatus.loaded && rewardUi.refreshing) {
                WalletSkeleton(Modifier.fillMaxSize())
                return@Column
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "hero") {
                    FreeVerifiedHeroCard(
                        status = adStatus,
                        adsEnabled = adsEnabled,
                        isOffline = isOffline,
                        isLoadingAd = isLoadingAd,
                        isVerifying = rewardUi.verifying,
                        noAd = noAd,
                        onWatchAd = {
                            val act = com.talkora.ui.ads.findActivity(context)
                            val uid = myUserId ?: verified.myUserId
                            if (act != null && !uid.isNullOrBlank()) {
                                adsVm?.watchRewardedAd(act, com.talkora.core.contracts.AdRewardKind.VERIFIED, uid)
                            }
                        },
                        onRetry = {
                            adsVm?.dismissFeedback()
                            adsVm?.refresh()
                        },
                    )
                }

                if (rewardUi.error != null) {
                    item(key = "err") {
                        TalkoraErrorBanner(
                            message = rewardUi.error,
                            onDismiss = { adsVm?.dismissFeedback() },
                        )
                    }
                }
                if (rewardUi.message != null) {
                    item(key = "notice") {
                        Surface(
                            onClick = { adsVm?.dismissFeedback() },
                            shape = com.talkora.ui.components.GroupedCardShape,
                            color = colors.accentSoft,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = rewardUi.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.accent,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }

                item(key = "details") {
                    com.talkora.ui.components.SettingsSectionCard(title = "Status") {
                        com.talkora.ui.components.KitInfoRow(
                            "Progress",
                            "${adStatus.adsDone} of ${adStatus.adsNeeded} ads watched",
                            bold = true,
                        )
                        com.talkora.ui.components.KitInfoRow(
                            "Ads left today",
                            "${adStatus.adsLeftToday} of ${adStatus.settings.dailyVerifiedAdCap}",
                        )
                        com.talkora.ui.components.KitInfoRow(
                            "Reward",
                            "${adStatus.verifiedDays} days of Verified",
                        )
                        com.talkora.ui.components.KitInfoRow(
                            "Verified ends",
                            verifiedUntilText,
                            valueColor = if (verifiedUntil != null || verified.isVerified) StarEmerald else colors.textSecondary,
                            showDivider = false,
                        )
                    }
                }

                item(key = "perks_link") {
                    com.talkora.ui.components.SettingsSectionCard {
                        com.talkora.ui.components.SettingsRow(
                            icon = TalkoraIcons.Verified,
                            title = "See Relay Verified perks",
                            value = if (verified.isVerified) "Active" else null,
                            onClick = onOpenVerified,
                            tone = com.talkora.ui.relay.VerifiedAccent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FreeVerifiedHeroCard(
    status: com.talkora.core.contracts.AdStatus,
    adsEnabled: Boolean,
    isOffline: Boolean,
    isLoadingAd: Boolean,
    isVerifying: Boolean,
    noAd: Boolean,
    onWatchAd: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val needed = status.adsNeeded.coerceAtLeast(1)
    val done = status.adsDone.coerceIn(0, needed)
    val fraction = (done.toFloat() / needed.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = com.talkora.ui.components.GroupedCardShape,
        color = colors.groupedCard,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VerifiedMark(size = 32.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Get Relay Verified free",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Watch $needed short ads to get ${status.verifiedDays} days of Verified.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$done of $needed ads watched",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${status.adsLeftToday} left today",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceBorder),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(colors.accent, StarEmerald))),
                    )
                }
            }

            when {
                isOffline -> {
                    Text(
                        text = "You're offline. Connect to the internet to watch ads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Retry", fontWeight = FontWeight.SemiBold)
                    }
                }
                !status.loaded -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Loading progress…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
                !adsEnabled -> {
                    Text(
                        text = "Rewarded ads are currently off.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                status.adsLeftToday <= 0 -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Daily limit reached — come back tomorrow", fontWeight = FontWeight.Medium)
                    }
                }
                noAd && !isLoadingAd -> {
                    Text(
                        text = "No ad is available right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = onWatchAd,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Try again", fontWeight = FontWeight.SemiBold)
                    }
                }
                else -> {
                    Button(
                        onClick = onWatchAd,
                        enabled = !isLoadingAd,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isLoadingAd) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.onAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isVerifying) "Verifying reward…" else "Loading ad…",
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            Text("Watch ad", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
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
        SkeletonBox(Modifier.fillMaxWidth().height(210.dp), shape = RoundedCornerShape(26.dp))
        SkeletonBox(Modifier.fillMaxWidth().height(150.dp), shape = RoundedCornerShape(20.dp))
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
        containerColor = colors.groupedBackground,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        com.talkora.ui.components.GroupedPage {
        // The packs scroll; the pay button stays pinned under them, above the navigation bar.
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 12.dp),
        ) {
            // The kit's sheet hero, in gold.
            com.talkora.ui.components.KitHeroCard(colors = listOf(Color(0xFFFFC53D), Color(0xFFFF9F1C), Color(0xFFF2711C))) {
                com.talkora.ui.components.HeroArt(size = 60.dp) {
                    Icon(TalkoraIcons.Star, contentDescription = null, tint = Color.White, modifier = Modifier.size(32.dp))
                }
                com.talkora.ui.components.HeroTitle(
                    title = "Buy Relay Stars",
                    subtitle = "Unlock Relay Verified or send gifts in chat.",
                )
            }
            Spacer(Modifier.height(20.dp))

            if (error != null) {
                var hidden by remember(error) { mutableStateOf(false) }
                if (!hidden) {
                    TalkoraErrorBanner(message = error, onDismiss = { hidden = true })
                    Spacer(Modifier.height(12.dp))
                }
            }

            com.talkora.ui.components.SettingsSectionCard(
                title = "Choose a pack",
                footer = "Opens the official Relay chat with the payment QR code. Upload your screenshot there; Stars are added once the payment is checked.",
            ) {
                safePacks.forEachIndexed { i, pack ->
                    val selected = pack.id == chosen.id
                    val line = colors.surfaceBorder
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !busy) { selectedId = pack.id }
                            .then(if (i < safePacks.lastIndex) Modifier.drawBehind {
                                drawLine(line, androidx.compose.ui.geometry.Offset(56.dp.toPx(), size.height), androidx.compose.ui.geometry.Offset(size.width, size.height), 0.5.dp.toPx())
                            } else Modifier)
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        com.talkora.ui.components.IosCheck(selected)
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("★", fontSize = 17.sp, color = StarGold)
                                Text(
                                    text = "${pack.stars} Stars",
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                )
                                pack.badge?.let { com.talkora.ui.components.KitTag(it, colors.accent) }
                            }
                            Text(
                                text = "${pack.title} pack",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSecondary,
                            )
                        }
                        Text(
                            text = formatMoney(pack.currency, pack.amount),
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (selected) colors.accent else colors.textSecondary,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
            com.talkora.ui.components.KitPillButton(
                text = "Pay ${formatMoney(chosen.currency, chosen.amount)} in Relay chat",
                onClick = { onSelectPack(chosen) },
                loading = busy,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            )
        }
        }
    }
}

private fun formatMoney(currency: String, amount: Double): String =
    "$currency ${if (amount % 1.0 == 0.0) amount.toLong().toString() else "%.2f".format(Locale.US, amount)}"
