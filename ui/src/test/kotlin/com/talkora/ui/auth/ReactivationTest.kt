package com.talkora.ui.auth

import com.talkora.core.contracts.SessionState
import com.talkora.core.testing.DEACTIVATED_UNTIL
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
class ReactivationTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** Signs in to a deleted account; "recent" in the email stands for a sign-in with a fresh emailed code. */
    private suspend fun TestScope.signedInDeleted(email: String): Pair<InMemoryBackend, AuthViewModel> {
        val backend = InMemoryBackend(backgroundScope)
        val repo = InMemoryAuthRepository(backend)
        val vm = AuthViewModel(repo, InMemoryProfileRepository(backend))
        backgroundScope.launch { vm.uiState.collect() }
        repo.signIn(email, "Password1")
        advanceUntilIdle()
        assertEquals(SessionState.Deactivated(email, DEACTIVATED_UNTIL, null), vm.session.value)
        return backend to vm
    }

    @Test
    fun `keep with a fresh code sign-in reactivates at once`() = runTest(dispatcher) {
        val (backend, vm) = signedInDeleted("recent.deactivated@example.com")
        vm.keepAccount()
        advanceUntilIdle()
        assertEquals(SessionState.Ready(backend.me.id), vm.session.value)
    }

    @Test
    fun `keep without one asks for a code`() = runTest(dispatcher) {
        val (_, vm) = signedInDeleted("deactivated@example.com")
        vm.keepAccount()
        advanceUntilIdle()
        assertEquals(
            SessionState.Deactivated("deactivated@example.com", DEACTIVATED_UNTIL, "deactivated@example.com"),
            vm.session.value,
        )
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun `a wrong code shows the code error and stays`() = runTest(dispatcher) {
        val (_, vm) = signedInDeleted("deactivated@example.com")
        vm.keepAccount()
        advanceUntilIdle()
        vm.confirmKeepAccount("123456")
        advanceUntilIdle()
        assertEquals("That verification code is incorrect or expired.", vm.uiState.value.error)
        assertTrue(vm.session.value is SessionState.Deactivated)
    }

    @Test
    fun `the right code reactivates`() = runTest(dispatcher) {
        val (backend, vm) = signedInDeleted("deactivated@example.com")
        vm.keepAccount()
        advanceUntilIdle()
        vm.confirmKeepAccount(InMemoryBackend.CODE)
        advanceUntilIdle()
        assertEquals(SessionState.Ready(backend.me.id), vm.session.value)
    }

    @Test
    fun `not now signs out`() = runTest(dispatcher) {
        val (_, vm) = signedInDeleted("deactivated@example.com")
        vm.signOut()
        advanceUntilIdle()
        assertEquals(SessionState.SignedOut, vm.session.value)
    }
}
