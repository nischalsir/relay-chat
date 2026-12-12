package com.talkora.core.testing

import android.net.Uri
import com.talkora.core.contracts.AdminStarTopup
import com.talkora.core.contracts.AdminStarWithdrawal
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GiftItem
import com.talkora.core.contracts.SentGiftResult
import com.talkora.core.contracts.StarPack
import com.talkora.core.contracts.StarTransaction
import com.talkora.core.contracts.StarTxKind
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VerifiedGift
import com.talkora.core.contracts.WalletRepository
import com.talkora.core.contracts.WalletSummary
import com.talkora.core.contracts.WithdrawalBill
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant
import java.util.UUID

/** In-memory Stars wallet for uiPreview and unit tests. */
class InMemoryWallet(initialBalance: Long = 500L) : WalletRepository {
    private val defaultPacks = listOf(
        StarPack("pack_50", "Starter", 50, 75.0, "NPR"),
        StarPack("pack_100", "Popular", 100, 140.0, "NPR", "1 mo Verified"),
        StarPack("pack_250", "Plus", 250, 330.0, "NPR", "3 mo Verified"),
        StarPack("pack_500", "Pro", 500, 625.0, "NPR", "Popular"),
        StarPack("pack_1000", "Elite", 1000, 1200.0, "NPR", "1 yr Verified"),
        StarPack("pack_2500", "Royal", 2500, 2900.0, "NPR", "Best value"),
        StarPack("pack_5000", "Legend", 5000, 5500.0, "NPR", "Mega pack"),
    )
    private val defaultGifts = listOf(
        GiftItem("golden_star", "Golden Star", "⭐", 10, "#F59E0B"),
        GiftItem("lucky_star", "Lucky Star", "🌟", 25, "#10B981"),
        GiftItem("star_heart", "Star Heart", "💖", 50, "#EC4899"),
        GiftItem("shooting_star", "Shooting Star", "🌠", 100, "#F97316"),
        GiftItem("star_burst", "Star Burst", "✨", 150, "#F43F5E"),
        GiftItem("star_crown", "Star Crown", "👑", 250, "#EAB308"),
        GiftItem("galaxy_star", "Galaxy Star", "🌌", 500, "#6366F1"),
        GiftItem("supernova", "Supernova", "💫", 1000, "#A855F7"),
    )

    private val _summary = MutableStateFlow<WalletSummary?>(
        WalletSummary(
            balance = initialBalance,
            totalEarned = initialBalance,
            totalSpent = 0L,
            packs = defaultPacks,
            gifts = defaultGifts,
        ),
    )
    override val summary: StateFlow<WalletSummary?> = _summary.asStateFlow()

    override suspend fun refresh(): AppResult<WalletSummary> = AppResult.Success(_summary.value!!)

    override suspend fun startTopup(packId: String): AppResult<ConversationId> =
        AppResult.Success(ConversationId("relay-preview"))

    override suspend fun submitTopupReceipt(
        topupId: String,
        file: Uri,
        transactionId: String?,
        amount: Double?,
        note: String?,
    ): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun cancelTopup(topupId: String): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun buyVerifiedWithStars(months: Int, clientTxId: String): AppResult<Long> {
        val current = _summary.value!!
        val cost = current.verifiedCosts[months] ?: return AppResult.Failure(AppError.InvalidInput("invalidInput"))
        if (current.balance < cost) return AppResult.Failure(AppError.InvalidInput("insufficientStars"))
        val next = current.balance - cost
        val tx = StarTransaction(
            id = UUID.randomUUID().toString(),
            kind = StarTxKind.VERIFIED,
            delta = -cost,
            balanceAfter = next,
            note = "Relay Verified · $months mo",
            createdAt = Instant.now(),
        )
        _summary.value = current.copy(
            balance = next,
            totalSpent = current.totalSpent + cost,
            history = listOf(tx) + current.history,
        )
        return AppResult.Success(next)
    }

    private val sentGifts = LinkedHashMap<String, Pair<SentGiftResult, UserId>>()

    override suspend fun sendGift(
        recipient: UserId,
        giftId: String,
        conversationId: ConversationId,
        note: String?,
        clientTxId: String,
        quantity: Int,
    ): AppResult<SentGiftResult> {
        // Same transaction id again: the first result, charged once, like the server.
        sentGifts[clientTxId]?.let { return AppResult.Success(it.first) }
        if (quantity !in 1..99) return AppResult.Failure(AppError.InvalidInput("invalidQuantity"))
        val current = _summary.value!!
        val gift = current.gifts.firstOrNull { it.id == giftId } ?: return AppResult.Failure(AppError.InvalidInput("invalidGift"))
        val total = gift.stars * quantity
        if (current.balance < total) return AppResult.Failure(AppError.InvalidInput("insufficientStars"))
        val next = current.balance - total
        val txId = UUID.randomUUID().toString()
        val tx = StarTransaction(
            id = txId,
            kind = StarTxKind.GIFT_SENT,
            delta = -total,
            balanceAfter = next,
            giftId = gift.id,
            giftName = gift.name,
            giftEmoji = gift.emoji,
            quantity = quantity,
            note = note,
            createdAt = Instant.now(),
        )
        _summary.value = current.copy(
            balance = next,
            totalSpent = current.totalSpent + total,
            history = listOf(tx) + current.history,
        )
        val result = SentGiftResult(
            txId = txId, giftId = gift.id, giftName = gift.name, giftEmoji = gift.emoji, stars = total,
            accentHex = gift.accentHex, balance = next, quantity = quantity, unitStars = gift.stars, tier = gift.tier,
        )
        sentGifts[clientTxId] = result to recipient
        return AppResult.Success(result)
    }

    private val viewed = HashSet<String>()

    override suspend fun giftViewsSeen(txIds: List<String>): AppResult<Set<String>> =
        AppResult.Success(txIds.filter { it in viewed }.toSet())

    override suspend fun markGiftViewed(txId: String, messageId: String?): AppResult<Unit> {
        viewed.add(txId)
        return AppResult.Success(Unit)
    }

    override suspend fun verifyGifts(txIds: List<String>): AppResult<List<VerifiedGift>> {
        val wanted = txIds.toSet()
        return AppResult.Success(
            sentGifts.values.filter { it.first.txId in wanted }.map { (r, to) ->
                VerifiedGift(r.txId, UserId("me"), to, r.giftId, r.quantity, r.stars)
            },
        )
    }

    override suspend fun requestWithdrawal(
        stars: Long,
        qrFile: Uri,
        esewaNote: String?,
        clientTxId: String,
    ): AppResult<ConversationId> = processWithdrawal(stars, esewaNote)

    /** JVM unit-test entry point avoiding Android's stubbed Uri.EMPTY. */
    suspend fun requestWithdrawalForTest(
        stars: Long,
        esewaNote: String? = null,
    ): AppResult<ConversationId> = processWithdrawal(stars, esewaNote)

    private fun processWithdrawal(
        stars: Long,
        esewaNote: String?,
    ): AppResult<ConversationId> {
        val current = _summary.value!!
        val cfg = current.withdrawConfig
        if (stars < cfg.minStars) return AppResult.Failure(AppError.InvalidInput("invalidAmount"))
        if (current.balance < stars) return AppResult.Failure(AppError.InvalidInput("insufficientStars"))
        val gross = stars.toDouble()
        val tax = Math.round(gross * cfg.taxPercent) / 100.0
        val plat = Math.round(gross * cfg.platformPercent) / 100.0
        val net = gross - cfg.txFee - tax - plat
        if (net <= 0.0) return AppResult.Failure(AppError.InvalidInput("invalidAmount"))
        val next = current.balance - stars
        val bill = WithdrawalBill(
            withdrawalId = UUID.randomUUID().toString(),
            method = "eSewa",
            status = "pending",
            stars = stars,
            gross = gross,
            txFee = cfg.txFee,
            taxAmount = tax,
            platformFee = plat,
            netAmount = net,
            currency = cfg.currency,
            esewaNote = esewaNote,
            requestedAt = Instant.now(),
        )
        val tx = StarTransaction(
            id = UUID.randomUUID().toString(),
            kind = StarTxKind.WITHDRAW,
            delta = -stars,
            balanceAfter = next,
            note = "eSewa withdrawal · ${cfg.currency} $net net",
            bill = bill,
            createdAt = Instant.now(),
        )
        _summary.value = current.copy(
            balance = next,
            totalSpent = current.totalSpent + stars,
            openWithdrawal = bill,
            history = listOf(tx) + current.history,
        )
        return AppResult.Success(ConversationId("relay-preview"))
    }

    override suspend fun adminTopups(status: String?): AppResult<List<AdminStarTopup>> = AppResult.Success(emptyList())
    override suspend fun adminDecideTopup(topupId: String, decision: String, reason: String?): AppResult<Unit> = AppResult.Success(Unit)
    override suspend fun adminGrantStars(username: String, stars: Long, reason: String): AppResult<Long> = AppResult.Success(stars)
    override suspend fun adminWithdrawals(status: String?): AppResult<List<AdminStarWithdrawal>> = AppResult.Success(emptyList())
    override suspend fun adminDecideWithdrawal(id: String, decision: String, esewaRef: String?, reason: String?): AppResult<Unit> = AppResult.Success(Unit)
}
