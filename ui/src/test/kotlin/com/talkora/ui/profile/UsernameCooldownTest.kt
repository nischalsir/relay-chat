package com.talkora.ui.profile

import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UsernameCooldownTest {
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
    fun `username can be changed once then enforces 15-day cooldown`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val vm = ProfileViewModel(
            profileRepository = InMemoryProfileRepository(backend),
            settingsRepository = InMemorySettingsRepository(backend),
            authRepository = InMemoryAuthRepository(backend),
        )
        val collector = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        var saved = false
        vm.updateProfile("Nischal", "Hello", "nischal_new") { saved = true }
        advanceUntilIdle()
        assertTrue(saved)
        assertEquals("nischal_new", vm.uiState.value.me?.username)
        assertNotNull(vm.uiState.value.me?.usernameChangedAt)
        assertNull(vm.uiState.value.error)

        // Second change within 15 days is rejected.
        saved = false
        vm.updateProfile("Nischal", "Hello", "nischal_again") { saved = true }
        advanceUntilIdle()
        assertEquals(false, saved)
        assertEquals("nischal_new", vm.uiState.value.me?.username)
        assertNotNull(vm.uiState.value.error)

        // Updating display name / bio while keeping same username still succeeds.
        vm.updateProfile("Nischal Updated", "Bio updated", "nischal_new") { saved = true }
        advanceUntilIdle()
        assertTrue(saved)
        assertEquals("Nischal Updated", vm.uiState.value.me?.displayName)
        assertNull(vm.uiState.value.error)

        collector.cancel()
    }
}
