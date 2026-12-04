package com.talkora.ui.profile

import com.talkora.core.contracts.UserId
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryExtrasRepository
import com.talkora.core.testing.InMemoryProfileRepository
import com.talkora.core.testing.InMemorySettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExtrasAndPerksTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `devices, verified accent, referrals, notes, close friends, and deep links work`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val extras = InMemoryExtrasRepository(backend)
        val vm = ProfileViewModel(
            profileRepository = InMemoryProfileRepository(backend),
            settingsRepository = InMemorySettingsRepository(backend),
            authRepository = InMemoryAuthRepository(backend),
            extrasRepository = extras,
        )
        val collector = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Active devices load & revoke
        vm.loadDevices()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.devices.size)
        vm.revokeDevice("dev-1")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.devices.isEmpty())

        // Verified profile accent perk
        vm.setProfileAccent("#10B981")
        advanceUntilIdle()
        assertEquals("#10B981", vm.uiState.value.me?.accentColor)

        // Referrals load & claim
        vm.loadReferrals()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.referrals?.invitedCount)
        assertNull(vm.uiState.value.referrals?.referredBy)

        vm.claimReferral("@maya")
        advanceUntilIdle()
        assertEquals("maya", vm.uiState.value.referrals?.referredBy)

        // 24h status notes + close friends
        extras.setStatusNote("Shipping Relay v20!")
        assertEquals("Shipping Relay v20!", extras.notes.value[backend.me.id]?.text)
        extras.setStatusNote("")
        assertFalse(backend.me.id in extras.notes.value)

        val friend = UserId("friend-1")
        extras.setCloseFriend(friend, true)
        assertTrue(friend in extras.closeFriends.value)
        extras.setCloseFriend(friend, false)
        assertFalse(friend in extras.closeFriends.value)

        // Web deep link parsing
        assertEquals("https://relay-chat-1fg.pages.dev/u/nischal", Invite.webLink("nischal"))
        assertEquals("nischal", Invite.username("https://relay-chat-1fg.pages.dev/u/nischal"))
        assertEquals("nischal", Invite.username("https://relay-chat-1fg.pages.dev/u/nischal?ref=alice"))
        assertEquals("nischal", Invite.username("relay://add/nischal"))

        collector.cancel()
    }
}
