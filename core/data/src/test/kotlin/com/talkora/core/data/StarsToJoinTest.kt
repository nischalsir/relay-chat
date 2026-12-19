package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.StarTxKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StarsToJoinTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun thePageHasWhatIPayAndWhatTheOwnerSet() {
        val page = parseChannelPage(obj("""{"id":"c1","title":"Book club","price":50,"join_stars":60}"""))
        assertEquals(50, page.info.price)
        assertEquals(60, page.joinStars)
    }

    @Test fun aServerWithoutPricesMeansFree() {
        val page = parseChannelPage(obj("""{"id":"c1","title":"Book club"}"""))
        assertEquals(0, page.info.price)
        assertNull(page.joinStars)
    }

    @Test fun aGroupsSettingsListWhoIsInvited() {
        val s = parseJoinSettings(obj("""{"price":20,"owner":true,"invites":[
            {"id":"u1","username":"asha","name":"Asha","avatar":"u1/a.webp"},{"id":"u2","username":"bo","name":"","avatar":null}]}"""))
        assertEquals(20, s.price)
        assertTrue(s.owner)
        assertEquals(listOf("Asha", "bo"), s.invited.map { it.displayName })
        assertEquals(MediaRef("avatars/u1/a.webp"), s.invited[0].photo)
        assertNull(s.invited[1].photo)
        assertFalse(parseJoinSettings(obj("""{"price":0,"owner":false,"invites":[]}""")).owner)
    }

    @Test fun anInviteAlwaysHasSomethingToShow() {
        val i = GroupInviteCard(conversationId = "g1", title = null, members = 3, price = 20, invitedBy = null).toInvite()
        assertEquals(ConversationId("g1"), i.id)
        assertEquals("Group", i.title)
        assertEquals(20, i.price)
        assertNull(i.invitedBy)
    }

    @Test fun theWalletKnowsJoining() {
        assertEquals(StarTxKind.JOIN_PAID, starTxKind("join_paid"))
        assertEquals(StarTxKind.JOIN_EARNED, starTxKind("join_earned"))
        assertEquals(StarTxKind.JOIN_REFUND, starTxKind("join_refund"))
        assertNull(starTxKind("something_new"))
    }

    @Test fun refusalsKeepTheirReason() {
        assertEquals(AppError.InvalidInput("starsNeeded"), serverCode("stars_needed"))
        assertEquals(AppError.InvalidInput("priceChanged"), serverCode("price_changed"))
        assertEquals(AppError.InvalidInput("ownerAway"), serverCode("owner_away"))
        assertEquals(AppError.InvalidInput("refundShort"), serverCode("refund_short"))
    }
}
