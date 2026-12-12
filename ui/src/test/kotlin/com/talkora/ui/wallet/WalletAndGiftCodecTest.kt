package com.talkora.ui.wallet

import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.SentGiftResult
import com.talkora.core.contracts.StarTxKind
import com.talkora.core.contracts.UserId
import com.talkora.core.testing.InMemoryWallet
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalletAndGiftCodecTest {
    @Test
    fun `gift message round-trips with note and generates clean preview`() {
        val sent = SentGiftResult(
            txId = "tx-1",
            giftId = "rose",
            giftName = "Rose",
            giftEmoji = "🌹",
            stars = 25L,
            accentHex = "#E11D48",
            balance = 75L,
        )
        val raw = RelayGiftMessage.encode(sent, "Happy birthday!")
        val parsed = RelayGiftMessage.parse(raw)

        assertNotNull(parsed)
        assertEquals("rose", parsed!!.giftId)
        assertEquals("Rose", parsed.name)
        assertEquals("🌹", parsed.emoji)
        assertEquals(25L, parsed.stars)
        assertEquals("#E11D48", parsed.accentHex)
        assertEquals("Happy birthday!", parsed.note)
        assertEquals("🌹 Rose · 25 Stars", RelayGiftMessage.previewSummary(raw))
    }

    @Test
    fun `non-gift text returns null`() {
        assertNull(RelayGiftMessage.parse("hello world"))
        assertNull(RelayGiftMessage.previewSummary("plain message"))
    }

    @Test
    fun `all animated star stickers round-trip cleanly`() {
        assertTrue(RelayStarSticker.all.size >= 8)
        RelayStarSticker.all.forEach { spec ->
            val encoded = RelayStarSticker.encode(spec.id)
            assertEquals(spec, RelayStarSticker.parse(encoded))
            assertEquals("✨ ${spec.label} sticker", RelayStarSticker.previewSummary(encoded))
        }
        assertNull(RelayStarSticker.parse("[[RELAY_STAR_STICKER:unknown]]"))
    }

    @Test
    fun `wallet deducts stars for gifts, verified, and esewa withdrawals`() = runBlocking {
        val wallet = InMemoryWallet(initialBalance = 120L)
        val giftRes = wallet.sendGift(UserId("u2"), "lucky_star", ConversationId("c1"), "Thanks!", "tx-gift-1")
        assertTrue(giftRes is AppResult.Success)
        assertEquals(95L, (giftRes as AppResult.Success).value.balance)
        assertEquals(StarTxKind.GIFT_SENT, wallet.summary.value!!.history.first().kind)

        // 100-star verified plan should fail with 95 stars remaining
        val failRes = wallet.buyVerifiedWithStars(1, "tx-ver-1")
        assertTrue(failRes is AppResult.Failure)

        // With 100+ stars, verified succeeds
        val rich = InMemoryWallet(initialBalance = 350L)
        val okRes = rich.buyVerifiedWithStars(1, "tx-ver-2")
        assertTrue(okRes is AppResult.Success)
        assertEquals(250L, (okRes as AppResult.Success).value)
        assertEquals(StarTxKind.VERIFIED, rich.summary.value!!.history.first().kind)

        // Withdraw 200 stars via eSewa -> gross 200, tx 10, tax 10 (5%), platform 20 (10%) -> net 160
        val wdRes = rich.requestWithdrawalForTest(200L, "9800000000")
        assertTrue(wdRes is AppResult.Success)
        assertEquals(50L, rich.summary.value!!.balance)
        val wdTx = rich.summary.value!!.history.first()
        assertEquals(StarTxKind.WITHDRAW, wdTx.kind)
        assertNotNull(wdTx.bill)
        assertEquals(160.0, wdTx.bill!!.netAmount, 0.01)

        // Below-minimum withdrawal fails
        val tooSmall = rich.requestWithdrawalForTest(50L, null)
        assertTrue(tooSmall is AppResult.Failure)
    }

    @Test
    fun `catalogue has exactly 50 animated gifts from 1 to 5000 Stars across every tier and category`() {
        val live = RelayGifts.catalog()
        assertEquals(50, live.size)
        assertEquals(live.size, live.map { it.id }.toSet().size)
        assertEquals(1L, live.minOf { it.stars })
        assertEquals(5000L, live.maxOf { it.stars })
        // No gift is a still emoji: every one has its own motion.
        assertTrue(RelayGifts.all.filterNot { it.retired }.all { it.animated })
        assertEquals(GiftTier.entries.toSet(), live.map { it.tierOf() }.toSet())
        assertEquals(GiftCategory.entries.toSet(), live.mapNotNull { it.categoryOrNull() }.toSet())
        assertTrue(live.none { it.id == "high_five" || it.id == "thumbs_up" })
        // Retired gifts still draw in old chats.
        assertNotNull(RelayGifts.byId("high_five"))
        // None of the ids clash with the old Star stickers, which older chats still show.
        assertTrue(RelayGifts.all.none { g -> RelayStarSticker.all.any { it.id == g.id } })
        assertEquals("5,000 Stars", giftStars(5000L))
        assertEquals("1 Star", giftStars(1L))
    }

    @Test
    fun `tiers follow the price bands`() {
        assertEquals(GiftTier.BASIC, GiftTier.of(50))
        assertEquals(GiftTier.STANDARD, GiftTier.of(51))
        assertEquals(GiftTier.SPECIAL, GiftTier.of(750))
        assertEquals(GiftTier.PREMIUM, GiftTier.of(751))
        assertEquals(GiftTier.LEGENDARY, GiftTier.of(3000))
        assertEquals(GiftTier.ULTRA, GiftTier.of(3001))
        assertEquals(GiftTier.ULTRA, GiftTier.of("ultra", 10))
    }

    @Test
    fun `several of a gift round-trip with who it was for, and old messages still read as one`() {
        val sent = SentGiftResult(
            txId = "tx-9", giftId = "blooming_rose", giftName = "Blooming Rose", giftEmoji = "🌹",
            stars = 150L, accentHex = "#E11D48", balance = 10L, quantity = 3, unitStars = 50L, tier = "basic",
        )
        val parsed = RelayGiftMessage.parse(RelayGiftMessage.encode(sent, null, "u-asha", "Asha"))!!
        assertEquals(3, parsed.quantity)
        assertEquals(50L, parsed.unitStars)
        assertEquals(150L, parsed.stars)
        assertEquals("u-asha", parsed.toId)
        assertEquals("Asha", parsed.toName)
        assertEquals("3 × Blooming Rose", parsed.title)
        assertEquals(GiftTier.BASIC, parsed.giftTier)

        val old = RelayGiftMessage.parse("[[RELAY_GIFT]]{\"id\":\"fireworks\",\"name\":\"Fireworks\",\"emoji\":\"🎆\",\"stars\":999,\"tx\":\"t\"}")!!
        assertEquals(1, old.quantity)
        assertEquals(999L, old.unitStars)
        assertNull(old.toId)
    }

    @Test
    fun `quantity charges the total once, and a retry with the same id charges nothing more`() = runBlocking {
        val wallet = InMemoryWallet(initialBalance = 200L)
        val first = wallet.sendGift(UserId("u2"), "lucky_star", ConversationId("c1"), null, "tx-q", quantity = 3)
        assertEquals(125L, (first as AppResult.Success).value.balance)
        assertEquals(75L, first.value.stars)
        val again = wallet.sendGift(UserId("u2"), "lucky_star", ConversationId("c1"), null, "tx-q", quantity = 3)
        assertEquals(first.value, (again as AppResult.Success).value)
        assertEquals(125L, wallet.summary.value!!.balance)
        assertEquals(1, wallet.summary.value!!.history.size)
        assertTrue(wallet.sendGift(UserId("u2"), "lucky_star", ConversationId("c1"), null, "tx-z", quantity = 100) is AppResult.Failure)
        assertTrue(wallet.sendGift(UserId("u2"), "supernova", ConversationId("c1"), null, "tx-big", quantity = 1) is AppResult.Failure)
    }

    @Test
    fun `gift views are recorded once and only real gifts verify`() = runBlocking {
        val wallet = InMemoryWallet(initialBalance = 100L)
        val sent = (wallet.sendGift(UserId("u2"), "golden_star", ConversationId("c1"), null, "tx-v") as AppResult.Success).value
        val checked = (wallet.verifyGifts(listOf(sent.txId, "made-up")) as AppResult.Success).value
        assertEquals(listOf(sent.txId), checked.map { it.txId })
        assertEquals(emptySet<String>(), (wallet.giftViewsSeen(listOf(sent.txId)) as AppResult.Success).value)
        wallet.markGiftViewed(sent.txId, "m1")
        wallet.markGiftViewed(sent.txId, "m1")
        assertEquals(setOf(sent.txId), (wallet.giftViewsSeen(listOf(sent.txId)) as AppResult.Success).value)
    }
}
