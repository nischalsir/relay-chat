package com.talkora.core.contracts

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

data class StarPack(
    val id: String,
    val title: String,
    val stars: Long,
    val amount: Double,
    val currency: String,
    val badge: String? = null,
)

data class GiftItem(
    val id: String,
    val name: String,
    val emoji: String,
    val stars: Long,
    val accentHex: String,
)

data class StarTopupSummary(
    val id: String,
    val packId: String,
    val stars: Long,
    val amount: Double,
    val currency: String,
    val status: String,
    val reason: String? = null,
    val createdAt: Instant? = null,
)

data class WithdrawConfig(
    val minStars: Long = 100L,
    val txFee: Double = 10.0,
    val taxPercent: Double = 5.0,
    val platformPercent: Double = 10.0,
    val method: String = "eSewa",
    val currency: String = "NPR",
)

data class WithdrawalBill(
    val billNo: String? = null,
    val withdrawalId: String? = null,
    val method: String = "eSewa",
    val status: String = "pending",
    val stars: Long = 0L,
    val gross: Double = 0.0,
    val txFee: Double = 0.0,
    val taxAmount: Double = 0.0,
    val platformFee: Double = 0.0,
    val netAmount: Double = 0.0,
    val currency: String = "NPR",
    val esewaRef: String? = null,
    val esewaNote: String? = null,
    val reason: String? = null,
    val requestedAt: Instant? = null,
    val paidAt: Instant? = null,
)

enum class StarTxKind {
    TOPUP,
    VERIFIED,
    GIFT_SENT,
    GIFT_RECEIVED,
    ADMIN_GRANT,
    WITHDRAW,
    WITHDRAW_REFUND,
    REFERRAL_BONUS,
}

data class StarCounterparty(
    val id: UserId,
    val username: String,
    val name: String,
    val photo: MediaRef?,
)

data class StarTransaction(
    val id: String,
    val kind: StarTxKind,
    val delta: Long,
    val balanceAfter: Long,
    val giftId: String? = null,
    val giftName: String? = null,
    val giftEmoji: String? = null,
    val note: String? = null,
    val bill: WithdrawalBill? = null,
    val createdAt: Instant,
    val counterparty: StarCounterparty? = null,
)

data class WalletSummary(
    val balance: Long,
    val totalEarned: Long,
    val totalSpent: Long,
    val currency: String = "NPR",
    val verifiedCosts: Map<Int, Long> = mapOf(1 to 100L, 3 to 250L, 12 to 850L),
    val withdrawConfig: WithdrawConfig = WithdrawConfig(),
    val openTopup: StarTopupSummary? = null,
    val openWithdrawal: WithdrawalBill? = null,
    val packs: List<StarPack> = emptyList(),
    val gifts: List<GiftItem> = emptyList(),
    val history: List<StarTransaction> = emptyList(),
)

data class SentGiftResult(
    val txId: String,
    val giftId: String,
    val giftName: String,
    val giftEmoji: String,
    val stars: Long,
    val accentHex: String,
    val balance: Long,
)

data class AdminStarTopup(
    val id: String,
    val person: AdminPerson,
    val packId: String,
    val stars: Long,
    val amount: Double,
    val currency: String,
    val status: String,
    val reason: String?,
    val created: Instant?,
    val submitted: Instant?,
    val decided: Instant?,
    val receipts: List<AdminReceipt>,
)

data class AdminStarWithdrawal(
    val id: String,
    val person: AdminPerson,
    val stars: Long,
    val method: String,
    val qr: MediaRef,
    val esewaNote: String?,
    val grossAmount: Double,
    val txFee: Double,
    val taxAmount: Double,
    val platformFee: Double,
    val netAmount: Double,
    val currency: String,
    val status: String,
    val billNo: String?,
    val esewaRef: String?,
    val reason: String?,
    val created: Instant?,
    val decided: Instant?,
)

/** Server-authoritative Stars Wallet, Star Top-ups, eSewa Withdrawals + Bills, Star Verified, and Star Gifts. */
interface WalletRepository {
    val summary: StateFlow<WalletSummary?>
    suspend fun refresh(): AppResult<WalletSummary>
    suspend fun startTopup(packId: String): AppResult<ConversationId>
    suspend fun submitTopupReceipt(
        topupId: String,
        file: Uri,
        transactionId: String?,
        amount: Double?,
        note: String?,
    ): AppResult<Unit>
    suspend fun cancelTopup(topupId: String): AppResult<Unit>
    suspend fun buyVerifiedWithStars(months: Int, clientTxId: String): AppResult<Long>
    suspend fun sendGift(
        recipient: UserId,
        giftId: String,
        conversationId: ConversationId,
        note: String?,
        clientTxId: String,
    ): AppResult<SentGiftResult>
    /** Uploads the user's eSewa QR privately, deducts stars, and posts a withdrawal request to Relay chat. */
    suspend fun requestWithdrawal(
        stars: Long,
        qrFile: Uri,
        esewaNote: String?,
        clientTxId: String,
    ): AppResult<ConversationId>

    // Relay Admin tools (checked on server via require_relay_admin)
    suspend fun adminTopups(status: String?): AppResult<List<AdminStarTopup>>
    suspend fun adminDecideTopup(topupId: String, decision: String, reason: String?): AppResult<Unit>
    suspend fun adminGrantStars(username: String, stars: Long, reason: String): AppResult<Long>
    suspend fun adminWithdrawals(status: String?): AppResult<List<AdminStarWithdrawal>>
    suspend fun adminDecideWithdrawal(id: String, decision: String, esewaRef: String?, reason: String?): AppResult<Unit>
}
