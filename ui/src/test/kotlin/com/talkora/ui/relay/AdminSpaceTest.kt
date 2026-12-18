package com.talkora.ui.relay

import com.talkora.core.contracts.AdminOverview
import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.AdminSection.ANNOUNCEMENTS
import com.talkora.core.contracts.AdminSection.CHANNELS
import com.talkora.core.contracts.AdminSection.FAQ
import com.talkora.core.contracts.AdminSection.FESTIVALS
import com.talkora.core.contracts.AdminSection.INBOX
import com.talkora.core.contracts.AdminSection.PACKS
import com.talkora.core.contracts.AdminSection.SETTINGS
import com.talkora.core.contracts.AdminSection.STARS
import com.talkora.core.contracts.AdminSection.TICKETS
import com.talkora.core.contracts.AdminSection.VERIFICATION
import org.junit.Assert.assertEquals
import org.junit.Test

class AdminSpaceTest {
    private val all = AdminSection.entries.toSet()

    @Test fun anOwnerGetsEverything() {
        val s = adminSpace(all, owner = true)
        assertEquals(AdminBottom.entries, s.bottoms)
        assertEquals(listOf(VERIFICATION, STARS, INBOX, TICKETS, CHANNELS), s.requests)
        assertEquals(listOf(ANNOUNCEMENTS, FESTIVALS, PACKS, FAQ), s.content)
        assertEquals(listOf(VERIFICATION, INBOX, TICKETS, STARS, CHANNELS), s.tiles)
    }

    @Test fun inboxOnly() {
        val s = adminSpace(setOf(INBOX), owner = false)
        assertEquals(listOf(AdminBottom.HOME, AdminBottom.REQUESTS), s.bottoms)
        assertEquals(listOf(INBOX), s.requests)
        assertEquals(emptyList<AdminSection>(), s.content)
        assertEquals(listOf(INBOX), s.tiles)
    }

    @Test fun nothingTickedIsHomeOnly() {
        val s = adminSpace(emptySet(), owner = false)
        assertEquals(listOf(AdminBottom.HOME), s.bottoms)
        assertEquals(emptyList<AdminSection>(), s.tiles)
    }

    @Test fun settingsAloneOpensTeam() {
        assertEquals(listOf(AdminBottom.HOME, AdminBottom.TEAM), adminSpace(setOf(SETTINGS), owner = false).bottoms)
    }

    @Test fun aRemovedBottomFallsBackToHome() {
        val s = adminSpace(setOf(INBOX), owner = false)
        assertEquals(AdminBottom.HOME, keepBottom(AdminBottom.CONTENT, s))
        assertEquals(AdminBottom.REQUESTS, keepBottom(AdminBottom.REQUESTS, s))
    }

    @Test fun countsForEachRequestChip() {
        val o = AdminOverview(
            users = 1, verified = 0, pending = 2, awaitingPayment = 0, rejected = 0, waiting = 5, openTickets = 7, owner = true,
            announcements = emptyList(), activity = emptyList(), starRequests = 3, channelRequests = 4,
        )
        assertEquals(2, requestCount(o, VERIFICATION))
        assertEquals(3, requestCount(o, STARS))
        assertEquals(5, requestCount(o, INBOX))
        assertEquals(7, requestCount(o, TICKETS))
        assertEquals(4, requestCount(o, CHANNELS))
        assertEquals(null, requestCount(o, FAQ))
    }
}
