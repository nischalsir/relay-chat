package com.talkora.ui.auth

import com.talkora.core.contracts.SessionState
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryProfileRepository
import com.talkora.core.testing.InMemorySettingsRepository
import com.talkora.ui.profile.ProfileViewModel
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PasskeyAuthTest {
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
    fun `register, list, sign in logged-out, and delete passkey`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val authRepo = InMemoryAuthRepository(backend)
        val profileRepo = InMemoryProfileRepository(backend)
        val settingsRepo = InMemorySettingsRepository(backend)

        val profileVm = ProfileViewModel(profileRepo, settingsRepo, authRepo)
        val pJob = backgroundScope.launch { profileVm.uiState.collect() }
        advanceUntilIdle()

        // Register a passkey while signed in.
        profileVm.addPasskey { req ->
            assertTrue(req.contains("relay-chat-1fg.pages.dev"))
            PasskeyCeremonyResult.Success("""{"id":"cred-1","type":"public-key"}""")
        }
        advanceUntilIdle()
        assertEquals(1, profileVm.uiState.value.passkeys.size)
        assertNull(profileVm.uiState.value.error)

        // Sign out and test logged-out passkey sign-in.
        authRepo.signOut()
        advanceUntilIdle()
        assertEquals(SessionState.SignedOut, authRepo.session.value)

        val authVm = AuthViewModel(authRepo, profileRepo)
        val aJob = backgroundScope.launch { authVm.uiState.collect() }
        advanceUntilIdle()

        // Cancelled ceremony clears loading with no error.
        authVm.signInWithPasskey { PasskeyCeremonyResult.Cancelled }
        advanceUntilIdle()
        assertNull(authVm.uiState.value.error)
        assertEquals(SessionState.SignedOut, authRepo.session.value)

        // Successful ceremony signs the user back in.
        authVm.signInWithPasskey { req ->
            assertTrue(req.contains("relay-chat-1fg.pages.dev"))
            PasskeyCeremonyResult.Success("""{"id":"cred-1","type":"public-key"}""")
        }
        advanceUntilIdle()
        assertTrue(authRepo.session.value is SessionState.Ready)
        assertNull(authVm.uiState.value.error)

        // Remove passkey.
        val pkId = profileVm.uiState.value.passkeys.first().id
        profileVm.deletePasskey(pkId)
        advanceUntilIdle()
        assertTrue(profileVm.uiState.value.passkeys.isEmpty())

        pJob.cancel()
        aJob.cancel()
    }
}
