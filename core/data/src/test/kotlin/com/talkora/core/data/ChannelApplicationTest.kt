package com.talkora.core.data

import com.talkora.core.contracts.ChannelForm
import com.talkora.core.contracts.ChannelKind
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.IdType
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.channelFormProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChannelApplicationTest {
    private val full = ChannelForm(
        name = "Book club", kind = ChannelKind.CLUB,
        about = "Monthly book picks, meetups and short reviews.",
        why = "Our club outgrew one group chat and needs one place.",
        link = "", idName = "Asha Rai", idType = IdType.CITIZENSHIP, idFront = null, idBack = null, consent = true,
    )

    @Test fun aFullFormHasNoProblem() = assertNull(channelFormProblem(full, hasFront = true))

    @Test fun eachMissingPartIsNamed() {
        assertEquals("Add a name", channelFormProblem(full.copy(name = "  "), true))
        assertEquals("Pick what kind of channel it is", channelFormProblem(full.copy(kind = null), true))
        assertEquals("Tell us what you'll post (at least 30 characters)", channelFormProblem(full.copy(about = "x".repeat(29)), true))
        assertEquals("Tell us why you want a channel (at least 30 characters)", channelFormProblem(full.copy(why = "short"), true))
        assertEquals("Check the link — it should start with https://", channelFormProblem(full.copy(link = "www.club.com"), true))
        assertEquals("Type your name as it is on your ID", channelFormProblem(full.copy(idName = "A"), true))
        assertEquals("Pick your ID type", channelFormProblem(full.copy(idType = null), true))
        assertEquals("Add a photo of the front of your ID", channelFormProblem(full, hasFront = false))
        assertEquals("Tick the box to confirm it's your real ID", channelFormProblem(full.copy(consent = false), true))
    }

    @Test fun linksNeedHttp() {
        assertNull(channelFormProblem(full.copy(link = "http://x.y"), true))
        assertNull(channelFormProblem(full.copy(link = "https://club.example/page"), true))
    }

    @Test fun reviewCardsPointAtTheIdBucket() {
        val card = ChannelRequestAdminCard(
            id = "r1", userId = "u1", username = "asha", name = "Book club", status = "pending", createdAt = "2026-12-18T10:00:00Z",
            kind = "club", why = "because", idName = "Asha Rai", idType = "passport", idFront = "u1/f.webp", idBack = null,
            joinedAt = "2026-01-01T00:00:00Z",
        )
        val app = card.toApplication()
        assertEquals(MediaRef("relay-ids/u1/f.webp"), app.idFront)
        assertNull(app.idBack)
        assertEquals(ChannelKind.CLUB, app.kind)
        assertEquals(IdType.PASSPORT, app.idType)
    }

    @Test fun needsMoreIsItsOwnStatus() {
        assertEquals(ChannelRequestStatus.NEEDS_MORE, requestStatus("needs_more"))
        assertEquals(ChannelRequestStatus.PENDING, requestStatus("pending"))
        assertEquals(ChannelRequestStatus.REJECTED, requestStatus("rejected"))
    }
}
