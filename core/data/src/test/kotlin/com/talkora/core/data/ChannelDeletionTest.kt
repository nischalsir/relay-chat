package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.MediaRef
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelDeletionTest {
    private fun obj(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun thePageSaysWhenItIsHeldAndWhoOwnsIt() {
        val held = parseChannelPage(obj("""{"id":"c1","title":"Book club","held":true,"owner":true}"""))
        assertTrue(held.held)
        assertTrue(held.owner)
        val older = parseChannelPage(obj("""{"id":"c1","title":"Book club"}"""))
        assertFalse(older.held)
        assertFalse(older.owner)
    }

    @Test fun aRequestKnowsWhoAsked() {
        val d = ChannelDeletionCard(
            id = "d1", title = "Book club", userId = "u1", username = "asha", displayName = "Asha", avatarPath = "u1/a.webp",
            followers = 4, posts = 9, reason = "We closed", createdAt = "2026-12-19T10:00:00Z",
        ).toDeletion()
        assertEquals("Asha", d.owner?.displayName)
        assertEquals(MediaRef("avatars/u1/a.webp"), d.owner?.photo)
        assertEquals(9, d.posts)
    }

    @Test fun aRequestOutlivesItsOwnersAccount() {
        assertNull(ChannelDeletionCard(id = "d1", title = "Book club", createdAt = "2026-12-19T10:00:00Z").toDeletion().owner)
    }

    @Test fun refusalsKeepTheirReason() {
        assertEquals(AppError.InvalidInput("channelDeleted"), serverCode("channel_deleted"))
        assertEquals(AppError.InvalidInput("notOwner"), serverCode("not_owner"))
        assertEquals(AppError.InvalidInput("alreadyAsked"), serverCode("already_asked"))
    }
}
