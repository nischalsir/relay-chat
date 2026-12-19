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
    /** Price of one gift. The server charges from its own catalogue, never from this number. */
    val stars: Long,
    val accentHex: String,
    /** basic, standard, special, premium, legendary or ultra; worked out by the server from the price. */
    val tier: String? = null,
    /** love, nature, animals, celebration, luxury, fantasy or special. */
    val category: String? = null,
    /** How it moves, for example "bloom" or "launch". */
    val animation: String? = null,
    /** Optional sound file name, played only if the app has it. */
    val sound: String? = null,
    /** Optional finished art file name (Lottie), used only if the app has it. */
    val artKey: String? = null,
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
    /** Joining a channel or group: paid by me, earned as its owner, or given back (the note is its name). */
    JOIN_PAID,
    JOIN_EARNED,
    JOIN_REFUND,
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
    /** How many of the gift were sent together; 1 for everything else. */
    val quantity: Int = 1,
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
    /** The total charged, for all of them. */
    val stars: Long,
    val accentHex: String,
    val balance: Long,
    val quantity: Int = 1,
    /** Price of one. */
    val unitStars: Long = stars,
    val tier: String? = null,
)

/** A gift transaction the server confirms. Only the sender and the recipient can see it. */
data class VerifiedGift(
    val txId: String,
    val senderId: UserId,
    val recipientId: UserId,
    val giftId: String,
    val quantity: Int,
    val stars: Long,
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
        quantity: Int = 1,
    ): AppResult<SentGiftResult>

    /**
     * Of [txIds] (gift transaction ids seen in a chat), the ones that are real gifts I sent or received. Ids left out
     * of the answer are not gifts of mine, so a gift message carrying one was not made by a real send.
     */
    suspend fun verifyGifts(txIds: List<String>): AppResult<List<VerifiedGift>> = AppResult.Failure(AppError.Unknown)

    /** Of [txIds], the gifts whose full-screen animation I already watched, on any of my devices. */
    suspend fun giftViewsSeen(txIds: List<String>): AppResult<Set<String>> = AppResult.Failure(AppError.Unknown)

    /** Records that I watched or skipped a gift's full-screen animation. Recording it twice changes nothing. */
    suspend fun markGiftViewed(txId: String, messageId: String?): AppResult<Unit> = AppResult.Failure(AppError.Unknown)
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
