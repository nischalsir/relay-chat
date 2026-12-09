package com.talkora.core.data

import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendRowTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `decodes friend row with mutual count and avatars`() {
        val raw = """
            {
              "user_id": "u-1",
              "username": "deepak",
              "display_name": "Deepak Gupta",
              "avatar_path": "u-1/p.webp",
              "state": "incoming",
              "since": "2026-12-08T10:00:00Z",
              "conversation_id": null,
              "mutual_count": 15,
              "mutual_avatars": [
                {"name": "Asha R.", "avatar_path": "u-2/a.webp"},
                {"name": "Ben T.", "avatar_path": null}
              ]
            }
        """.trimIndent()
        val friend = json.decodeFromString<FriendRow>(raw).toFriend()
        assertEquals(FriendState.INCOMING, friend.state)
        assertEquals(15, friend.mutualCount)
        assertEquals(2, friend.mutualPreviews.size)
        assertEquals("Asha R.", friend.mutualPreviews[0].name)
        assertEquals(MediaRef("avatars/u-2/a.webp"), friend.mutualPreviews[0].photo)
        assertEquals("Ben T.", friend.mutualPreviews[1].name)
        assertNull(friend.mutualPreviews[1].photo)
    }

    @Test
    fun `defaults mutual fields when absent`() {
        val raw = """
            {
              "user_id": "u-2",
              "username": "nishu",
              "display_name": "Nishu",
              "state": "friend",
              "since": "2026-12-08T10:00:00Z"
            }
        """.trimIndent()
        val friend = json.decodeFromString<FriendRow>(raw).toFriend()
        assertEquals(FriendState.FRIEND, friend.state)
        assertEquals(0, friend.mutualCount)
        assertEquals(emptyList<Any>(), friend.mutualPreviews)
    }
}
