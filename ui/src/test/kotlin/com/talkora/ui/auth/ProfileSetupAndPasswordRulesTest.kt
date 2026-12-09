package com.talkora.ui.auth

import com.talkora.core.contracts.PasswordRules
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

@OptIn(ExperimentalCoroutinesApi::class)
class ProfileSetupAndPasswordRulesTest {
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
    fun `password rules catch name, camelCase, and digit-glued email local parts`() {
        val fromEmail = PasswordRules.personalWords("nischal123@gmail.com")
        assertTrue(PasswordRules.Rule.NOT_PERSONAL in PasswordRules.broken("Nischal99", fromEmail))
        assertTrue(PasswordRules.Rule.NOT_PERSONAL in PasswordRules.broken("Nisch.al99", fromEmail))

        val fromProfile = PasswordRules.personalWords("NischalSharma", "dark_knight99", "user@example.com")
        assertTrue(PasswordRules.Rule.NOT_PERSONAL in PasswordRules.broken("MySharma1", fromProfile))
        assertTrue(PasswordRules.Rule.NOT_PERSONAL in PasswordRules.broken("Knight2026", fromProfile))
        assertTrue(PasswordRules.isStrong("Sunbeam74!", fromProfile))
    }

    @Test
    fun `username suggestions are valid, distinct, and randomized`() {
        val pattern = Regex("^[a-z0-9_]{3,20}$")
        val first = UsernameSuggestions.candidates("nischal", Random(1))
        val second = UsernameSuggestions.candidates("nischal", Random(2))
        assertTrue(first.size >= 3)
        assertTrue(first.all { pattern.matches(it) && it != "nischal" })
        assertNotEquals(first.take(3), second.take(3))
    }

    @Test
    fun `setup profile shows exact name and taken username errors with 3 available suggestions`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val vm = AuthViewModel(InMemoryAuthRepository(backend), InMemoryProfileRepository(backend))

        // Blank name -> exact error copy.
        vm.completeProfileSetup(username = "new_user", displayName = "   ", bio = "")
        assertEquals("Please enter your name or nickname.", vm.uiState.value.setupFieldErrors[SetupField.NAME])

        // Taken username ("asha" exists in InMemoryBackend) -> live check returns TAKEN + 3 available suggestions.
        vm.onSetupUsernameChanged("asha")
        advanceTimeBy(500)
        advanceUntilIdle()
        assertEquals(UsernameAvailability.TAKEN, vm.uiState.value.usernameAvailability)
        assertEquals(3, vm.uiState.value.usernameSuggestions.size)
        assertTrue(vm.uiState.value.usernameSuggestions.all { it != "asha" })

        // Submitting taken username gives "The username asha is taken."
        vm.completeProfileSetup(username = "asha", displayName = "Asha", bio = "")
        advanceUntilIdle()
        assertEquals("The username asha is taken.", vm.uiState.value.setupFieldErrors[SetupField.USERNAME])

        // Selecting a suggestion immediately marks it available and clears error/suggestions.
        val picked = vm.uiState.value.usernameSuggestions.first()
        vm.selectUsernameSuggestion(picked)
        assertEquals(UsernameAvailability.AVAILABLE, vm.uiState.value.usernameAvailability)
        assertEquals(picked, vm.uiState.value.checkedUsername)
        assertTrue(vm.uiState.value.usernameSuggestions.isEmpty())
        assertEquals(null, vm.uiState.value.setupFieldErrors[SetupField.USERNAME])
    }
}
