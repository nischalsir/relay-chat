package com.talkora.core.data

import com.talkora.core.contracts.GuideStep
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.OfficialKind
import com.talkora.core.contracts.VerificationStage
import org.junit.Assert.assertEquals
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
    fun `the payment card shows the fee, QR code and requirements`() {
        val m = officialOf(
            "Welcome to account verification!",
            """{"k":"verification","stage":"payment","request":"r1","fee":500,"currency":"NPR","method":"eSewa","note":"",
               "qr":"settings/qr.png","requirements":["A real photo"]}""",
        )
        val card = m.verification!!
        assertEquals(VerificationStage.PAYMENT, card.stage)
        assertEquals("r1", card.request)
        assertEquals("500", card.fee)
        assertEquals("NPR", card.currency)
        assertNull("an empty note isn't shown", card.note)
        assertEquals(MediaRef("relay-files/settings/qr.png"), card.qr)
        assertEquals(listOf("A real photo"), card.requirements)
    }

    @Test
    fun `a fee with cents keeps them`() {
        assertEquals("499.5", officialOf("", """{"k":"verification","stage":"payment","fee":499.5}""").verification!!.fee)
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
