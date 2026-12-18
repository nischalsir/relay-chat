package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.ChannelCountdown
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelPage
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class ChannelPageTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject
    private val now = Instant.parse("2026-12-18T10:00:00Z")

    @Test fun aFullPage() {
        val page = parseChannelPage(obj("""
            {"id":"c1","title":"Book club","about":"Books","photo":"channels/c1/p.webp","cover":"channels/c1/c.webp",
             "followers":12,"following":true,"admin":true,
             "countdown":{"title":"Book fair","at":"2026-12-20T10:00:00+00:00","by_me":true},
             "announcement":{"id":"m1","text":"Doors open at 10","kind":"text"}}
        """))
        assertEquals(MediaRef("avatars/channels/c1/p.webp"), page.photo)
        assertEquals(MediaRef("covers/channels/c1/c.webp"), page.cover)
        assertEquals(ChannelCountdown("Book fair", Instant.parse("2026-12-20T10:00:00Z"), true), page.countdown)
        assertEquals(MessageId("m1"), page.announcement?.id)
        assertEquals("Doors open at 10", page.announcement?.text)
        assertEquals("Book club", page.info.title)
        assertEquals(12, page.info.followers)
        assertTrue(page.info.admin)
        assertEquals(MediaRef("avatars/channels/c1/p.webp"), page.info.photo)
    }

    @Test fun anEmptyPage() {
        val page = parseChannelPage(obj("""
            {"id":"c1","title":"Book club","about":null,"photo":null,"cover":null,"followers":1,"following":false,
             "admin":false,"countdown":null,"announcement":null}
        """))
        assertNull(page.photo)
        assertNull(page.cover)
        assertNull(page.countdown)
        assertNull(page.announcement)
        assertEquals(1, page.info.followers)
        val bare = parseChannelPage(obj("""{"id":"c1","title":"Book club"}"""))
        assertNull(bare.countdown)
        assertEquals(0, bare.info.followers)
    }

    @Test fun theChatListShowsTheChannelPhoto() {
        val channel = InboxCard(id = "c1", changeCounter = 1, type = "channel", otherAvatarPath = "channels/c1/p.webp")
        assertEquals("avatars/channels/c1/p.webp", channel.toRow().avatarPath)
        val group = InboxCard(id = "g1", changeCounter = 1, type = "group", otherAvatarPath = "x/y.webp")
        assertNull(group.toRow().avatarPath)
    }

    @Test fun namesAreChecked() {
        assertTrue(channelTitleProblem("  ") is AppError.InvalidInput)
        assertTrue(channelTitleProblem("x".repeat(51)) is AppError.InvalidInput)
        assertNull(channelTitleProblem("  Book club "))
    }

    @Test fun countdownsAreChecked() {
        val future = now.plusSeconds(3600)
        assertTrue(countdownProblem("x", now.minusSeconds(60), now) is AppError.InvalidInput)
        assertTrue(countdownProblem("x".repeat(61), future, now) is AppError.InvalidInput)
        assertTrue(countdownProblem(" ", future, now) is AppError.InvalidInput)
        assertTrue(countdownProblem("x", now.plusSeconds(367L * 24 * 3600), now) is AppError.InvalidInput)
        assertTrue(countdownProblem("x", null, now) is AppError.InvalidInput)
        assertNull(countdownProblem("Book fair", future, now))
        assertNull(countdownProblem(null, null, now))
    }

    @Test fun anOlderServerStillGivesThePage() = runTest {
        val info = ChannelInfo(ConversationId("c1"), "Book club", null, 3, following = true)
        val page = pageOrInfo(page = { null }, info = { info })
        assertEquals(ChannelPage(info, null, null, null, null), page)
        assertNull(pageOrInfo(page = { null }, info = { null }))
    }
}
