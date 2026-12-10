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
        assertEquals("🌹 Sent Rose (25 ★)", RelayGiftMessage.previewSummary(raw))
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
}
