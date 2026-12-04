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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PasswordChangeOtpTest {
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
    fun `password change requires current password, sends email code, and verifies 6-digit OTP`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val vm = ProfileViewModel(
            profileRepository = InMemoryProfileRepository(backend),
            settingsRepository = InMemorySettingsRepository(backend),
            authRepository = InMemoryAuthRepository(backend),
        )
        val collector = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Wrong current password blocks sending code.
        vm.requestPasswordChangeCode("wrong", "new-strong-pass", "new-strong-pass")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.passwordCodeSent)
        assertNotNull(vm.uiState.value.error)

        // Valid current + matching new password sends email OTP.
        var sentCallback = false
        vm.requestPasswordChangeCode("old-pass-123", "new-strong-pass", "new-strong-pass") { sentCallback = true }
        advanceUntilIdle()
        assertTrue(sentCallback)
        assertTrue(vm.uiState.value.passwordCodeSent)
        assertNull(vm.uiState.value.error)

        // Wrong 6-digit OTP keeps user on OTP step with error.
        val wrongCode = if (InMemoryBackend.CODE == "000000") "999999" else "000000"
        var completed = false
        vm.confirmPasswordChange("new-strong-pass", wrongCode) { completed = true }
        advanceUntilIdle()
        assertFalse(completed)
        assertTrue(vm.uiState.value.passwordCodeSent)
        assertNotNull(vm.uiState.value.error)

        // Valid 6-digit OTP succeeds and exits OTP step.
        vm.confirmPasswordChange("new-strong-pass", InMemoryBackend.CODE) { completed = true }
        advanceUntilIdle()
        assertTrue(completed)
        assertFalse(vm.uiState.value.passwordCodeSent)
        assertNull(vm.uiState.value.error)
        assertEquals("you@example.com", vm.uiState.value.email)

        collector.cancel()
    }
}
