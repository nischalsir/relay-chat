package com.talkora.core.data

import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.Profile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FriendsCacheTest {
    private val oneFriend = """[{"user_id":"u1","username":"sam","display_name":"Sam","avatar_path":null,"state":"accepted",
        "since":"2026-12-01T10:00:00+00:00","conversation_id":"c1","mutual_count":2,"mutual_avatars":[]}]"""

    @Test fun decodesStoredRows() {
        val friends = decodeFriendRows(oneFriend)
        assertEquals(1, friends.size)
        assertEquals("u1", friends[0].user.value)
        assertEquals("sam", friends[0].username)
        assertEquals(FriendState.FRIEND, friends[0].state)
    }

    @Test fun keyedPerAccount() {
        val cache = MemoryProfileCache()
        cache.putFriendRows("a", oneFriend)
        assertNull(cachedFriends(cache, "b"))
        assertEquals("u1", cachedFriends(cache, "a")?.single()?.user?.value)
    }

    @Test fun brokenCacheIsIgnored() {
        val cache = MemoryProfileCache()
        cache.putFriendRows("a", "not json")
        assertNull(cachedFriends(cache, "a"))
    }
}

private class MemoryProfileCache : ProfileCache {
    private val friends = mutableMapOf<String, String>()
    override fun get(viewerId: String, userId: String): Profile? = null
    override fun put(viewerId: String, userId: String, profile: Profile?) = Unit
    override fun remove(viewerId: String, userId: String) = Unit
    override fun getBlocked(viewerId: String): List<Profile>? = null
    override fun putBlocked(viewerId: String, profiles: List<Profile>) = Unit
    override fun getFriendRows(viewerId: String): String? = friends[viewerId]
    override fun putFriendRows(viewerId: String, json: String) { friends[viewerId] = json }
    override fun clear() = friends.clear()
}
