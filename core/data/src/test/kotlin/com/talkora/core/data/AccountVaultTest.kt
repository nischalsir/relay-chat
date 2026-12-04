package com.talkora.core.data

import com.talkora.core.contracts.UserId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountVaultTest {
    private class FakeVaultStore : VaultStore {
        val map = mutableMapOf<String, String>()
        val purged = mutableListOf<String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun purgeSlot(slotId: String) {
            purged += slotId
        }
    }

    @Test
    fun `default slot keeps legacy names while secondary slots isolate DB and prefs`() {
        val store = FakeVaultStore()
        var restarts = 0
        var nextId = 1
        val v1 = AccountVault(store, restart = { restarts++ }, newSlotId = { "slot${nextId++}" }, nowMs = { 100L })

        assertEquals("default", v1.activeSlot)
        assertEquals("chats.db", v1.scopedName("chats.db"))
        assertEquals("secure", v1.scopedName("secure"))

        v1.recordSignedIn("u1", "alice", "Alice", "a@example.com", null)
        assertEquals(1, v1.accounts.value.size)
        assertTrue(v1.accounts.value.first().active)

        // Add second account -> allocates isolated slot and requests restart.
        v1.addAccount()
        assertEquals(1, restarts)

        // Simulate restarted process reading updated vault state.
        val v2 = AccountVault(store, restart = { restarts++ }, newSlotId = { "slot${nextId++}" }, nowMs = { 200L })
        assertEquals("slot1", v2.activeSlot)
        assertEquals("chats_slot1.db", v2.scopedName("chats.db"))
        assertEquals("secure_slot1", v2.scopedName("secure"))
        assertTrue(v2.canReturnToPrevious.value)

        // Cancelling add-account purges the unused slot and returns to default.
        v2.cancelAddAccount()
        assertEquals(2, restarts)
        assertTrue("slot1" in store.purged)
        assertEquals("default", store.getString("active_slot"))
    }

    @Test
    fun `switching accounts and signing out isolates slots and falls back to remaining account`() {
        val store = FakeVaultStore()
        var restarts = 0
        val v1 = AccountVault(store, restart = { restarts++ }, newSlotId = { "slot2" }, nowMs = { 100L })
        v1.recordSignedIn("u1", "alice", "Alice", "a@example.com", null)
        v1.addAccount()

        // Second process signs in as Bob.
        val v2 = AccountVault(store, restart = { restarts++ }, newSlotId = { "slot3" }, nowMs = { 200L })
        v2.recordSignedIn("u2", "bob", "Bob", "b@example.com", "bob/a.webp")
        assertFalse(v2.canReturnToPrevious.value)
        assertEquals(2, v2.accounts.value.size)
        assertEquals(UserId("u2"), v2.accounts.value.first().userId)
        assertTrue(v2.accounts.value.first().active)

        // Switch to Alice.
        v2.switchTo(UserId("u1"))
        assertEquals("default", store.getString("active_slot"))

        // Process as Alice signs out -> automatically switches to Bob and purges Alice's slot.
        val v3 = AccountVault(store, restart = { restarts++ })
        assertEquals("default", v3.activeSlot)
        v3.onActiveSignedOut()
        assertEquals("slot2", store.getString("active_slot"))
        assertTrue("default" in store.purged)
        assertEquals(1, v3.accounts.value.size)
        assertEquals(UserId("u2"), v3.accounts.value.first().userId)
    }

    @Test
    fun `re-signing into an already saved user deduplicates the older slot`() {
        val store = FakeVaultStore()
        val v1 = AccountVault(store, restart = {}, newSlotId = { "slot2" })
        v1.recordSignedIn("u1", "alice", "Alice", "a@example.com", null)
        v1.addAccount()

        // In slot2, user signs in as Alice again.
        val v2 = AccountVault(store, restart = {})
        v2.recordSignedIn("u1", "alice", "Alice New", "a@example.com", null)
        assertEquals(1, v2.accounts.value.size)
        assertEquals("Alice New", v2.accounts.value.first().displayName)
        assertTrue("default" in store.purged)
    }
}
