package com.talkora.core.data

import com.talkora.core.contracts.GuideStep
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.OfficialKind
import com.talkora.core.contracts.VerificationStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Relay's messages as the server writes them (relay_say, relay_payment_card, relay_announcement_payload). */
class RelayMessagesTest {
    @Test
    fun `an automatic answer keeps its title and quick replies`() {
        val m = officialOf(
            "Tap the paperclip, then Gallery.",
            """{"k":"auto","title":"How do I send photos?","chips":["How do I send voice messages?","Talk to a person"],"faq":"x"}""",
        )
        assertEquals(OfficialKind.AUTO, m.kind)
        assertEquals("How do I send photos?", m.title)
        assertEquals(listOf("How do I send voice messages?", "Talk to a person"), m.chips)
        assertEquals("Tap the paperclip, then Gallery.", m.text)
    }

    @Test
    fun `an answer about Verified opens the ads page`() {
        val m = officialOf("Open Settings → Free Verified.", """{"k":"ai","chips":[],"open":"free_verified"}""")
        assertTrue(m.opensFreeVerified)
        assertFalse(officialOf("Hi", """{"k":"ai","open":"something_new"}""").opensFreeVerified)
        assertFalse(officialOf("Hi", """{"k":"ai"}""").opensFreeVerified)
    }

    @Test
    fun `old payment messages keep only their words`() {
        val pay = officialOf("Pay the fee", """{"k":"verification","stage":"payment","request":"r1","fee":500,"qr":"settings/qr.png"}""")
        assertEquals(VerificationStage.PAYMENT, pay.verification!!.stage)
        for (k in listOf("topup", "withdraw")) {
            val m = officialOf("Your Stars", """{"k":"$k","stage":"pending","request":"t1","stars":50,"qr":"x.png"}""")
            assertEquals(OfficialKind.SYSTEM, m.kind)
            assertEquals("Your Stars", m.text)
            assertNull(m.verification)
        }
    }

    @Test
    fun `a rejection carries its reason`() {
        val card = officialOf("No", """{"k":"verification","stage":"rejected","request":"r1","reason":"Wrong amount"}""").verification!!
        assertEquals(VerificationStage.REJECTED, card.stage)
        assertEquals("Wrong amount", card.reason)
    }

    @Test
    fun `an announcement shows its own body, picture and link`() {
        val m = officialOf(
            "Big news\n\nBody text\n\nhttps://example.com",
            """{"k":"announcement","id":"a1","title":"Big news","body":"Body text","category":"feature","image":"announcements/p.jpg",
               "link":"https://example.com","pinned":true}""",
        )
        assertEquals(OfficialKind.ANNOUNCEMENT, m.kind)
        assertEquals("Body text", m.text)
        val a = m.announcement!!
        assertEquals("feature", a.category)
        assertEquals(MediaRef("relay-files/announcements/p.jpg"), a.image)
        assertEquals("https://example.com", a.link)
        assertTrue(a.pinned)
    }

    @Test
    fun `only https links can be opened`() {
        assertNull(officialOf("x", """{"k":"announcement","id":"a","link":"javascript:alert(1)"}""").announcement!!.link)
        assertNull(officialOf("x", """{"k":"announcement","id":"a","link":"http://plain.example"}""").announcement!!.link)
    }

    @Test
    fun `admin replies and tickets are labelled`() {
        assertEquals(OfficialKind.ADMIN, officialOf("Hi", """{"k":"admin"}""").kind)
        assertEquals(12L, officialOf("Got it", """{"k":"auto","ticket":12}""").ticket)
    }

    @Test
    fun `anything unexpected still shows its words`() {
        for (payload in listOf(null, "", "not json", "[]", """{"k":"something-new","stage":"later"}""")) {
            val m = officialOf("Still readable", payload)
            assertEquals(OfficialKind.AUTO, m.kind)
            assertEquals("Still readable", m.text)
        }
        assertEquals(VerificationStage.PENDING, officialOf("x", """{"k":"verification","stage":"someday"}""").verification!!.stage)
    }

    @Test
    fun `at most six quick replies`() {
        val chips = (1..10).joinToString(",") { "\"c$it\"" }
        assertEquals(6, officialOf("x", """{"k":"auto","chips":[$chips]}""").chips.size)
    }

    @Test
    fun `an AI reply carries its screenshot steps in order`() {
        val m = officialOf(
            "Start one like this",
            """{"k":"ai","chips":[],"steps":[{"image":"guides/start-channel/1.png","caption":"Chats ⋯ → Channels"},{"image":"guides/start-channel/2.png","caption":"Start a channel"}]}""",
        )
        assertEquals(
            listOf(
                GuideStep(MediaRef("relay-files/guides/start-channel/1.png"), "Chats ⋯ → Channels"),
                GuideStep(MediaRef("relay-files/guides/start-channel/2.png"), "Start a channel"),
            ),
            m.steps,
        )
    }

    @Test
    fun `steps outside the guides folder are dropped`() {
        val m = officialOf("x", """{"k":"ai","steps":[{"image":"receipts/a.png","caption":"no"},{"image":"guides/ok/1.png"}]}""")
        assertEquals(listOf(GuideStep(MediaRef("relay-files/guides/ok/1.png"), "")), m.steps)
    }

    @Test
    fun `a reply without steps has none`() {
        assertTrue(officialOf("x", """{"k":"ai","chips":["menu"]}""").steps.isEmpty())
    }
}
