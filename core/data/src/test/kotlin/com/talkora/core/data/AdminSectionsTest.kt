package com.talkora.core.data

import com.talkora.core.contracts.AdminSection
import com.talkora.core.contracts.AppError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdminSectionsTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun keysMatchTheServerInOrder() {
        assertEquals(
            listOf("stars", "verification", "inbox", "tickets", "channels", "announcements", "festivals", "packs", "faq", "settings"),
            AdminSection.entries.map { it.key },
        )
        assertEquals("FAQ", AdminSection.FAQ.label)
    }

    @Test fun parseKeepsKnownKeysOnly() {
        assertNull(AdminSection.parse(null))
        assertEquals(setOf(AdminSection.INBOX), AdminSection.parse(listOf("inbox", "bogus")))
        assertEquals(emptySet<AdminSection>(), AdminSection.parse(emptyList()))
    }

    @Test fun anOlderServerMeansEverySection() {
        val o = parseOverview(obj("""{"users":3,"pending":2,"waiting":1,"openTickets":0,"role":"admin"}"""))
        assertEquals(AdminSection.entries.toSet(), o.sections)
        assertEquals(2, o.pending)
        assertNull(o.starRequests)
    }

    @Test fun hiddenCountsStayNull() {
        val o = parseOverview(obj("""{"users":3,"pending":null,"waiting":4,"openTickets":null,"starRequests":null,"channelRequests":null,"sections":["inbox"],"role":"admin"}"""))
        assertEquals(setOf(AdminSection.INBOX), o.sections)
        assertEquals(4, o.waiting)
        assertNull(o.pending)
        assertNull(o.openTickets)
        assertNull(o.channelRequests)
    }

    @Test fun ownerCountsComeThrough() {
        val o = parseOverview(obj("""{"starRequests":3,"channelRequests":1,"sections":[],"role":"owner"}"""))
        assertEquals(3, o.starRequests)
        assertEquals(1, o.channelRequests)
        assertEquals(emptySet<AdminSection>(), o.sections)
        assertEquals(true, o.owner)
    }

    @Test fun refusedSectionHasItsOwnError() {
        assertEquals(AppError.InvalidInput("noSection"), serverCode("no_section"))
    }
}
