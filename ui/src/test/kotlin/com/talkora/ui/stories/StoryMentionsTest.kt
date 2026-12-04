package com.talkora.ui.stories

import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.UserId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class StoryMentionsTest {
    private fun friend(id: String, username: String) =
        Friend(UserId(id), username, username.replaceFirstChar { it.uppercase() }, null, FriendState.FRIEND, Instant.EPOCH, null)

    private val sam = friend("1", "sam")
    private val samantha = friend("2", "samantha")
    private val rita = friend("3", "rita_k")
    private val all = listOf(sam, samantha, rita)

    @Test
    fun `picked sticker mentions that friend`() {
        assertEquals(listOf(sam), storyMentions(listOf("@sam"), all))
    }

    @Test
    fun `whole username only`() {
        assertEquals(listOf(samantha), storyMentions(listOf("hi @samantha!"), all))
    }

    @Test
    fun `typed mentions in words count, any case, once each`() {
        val found = storyMentions(listOf("With @Rita_K and @sam", "@sam again"), all)
        assertEquals(setOf(sam, rita), found.toSet())
        assertEquals(2, found.size)
    }

    @Test
    fun `no at sign, no mentions`() {
        assertTrue(storyMentions(listOf("sam", "📍 Location"), all).isEmpty())
    }

    @Test
    fun `message carries their username so it shows in their mentions`() {
        assertTrue(storyMentionMessage("sam").endsWith("@sam"))
    }
}
