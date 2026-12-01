package com.talkora.core.testing

import com.talkora.core.contracts.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class InMemoryTest {
    @Test
    fun registrationReachesReady() = runTest {
        val b = InMemoryBackend(this)
        val auth = InMemoryAuthRepository(b)
        auth.register("a@example.com", "long enough pw")
        assertEquals(AppResult.Failure(AppError.InvalidCode), auth.verifyEmail("a@example.com", "1"))
        auth.verifyEmail("a@example.com", InMemoryBackend.CODE)
        assertTrue(b.session.value is SessionState.NeedsProfile)

        val profiles = InMemoryProfileRepository(b)
        assertEquals(AppResult.Failure(AppError.UsernameTaken), profiles.claimUsername("asha"))
        profiles.claimUsername("someone")
        assertTrue(b.session.value is SessionState.Ready)
    }

    @Test
    fun sentMessageBecomesRead() = runTest {
        val b = InMemoryBackend(this)
        val repo = InMemoryMessageRepository(b)
        val c = b.conversationIdFor(b.people[0].id)
        val id = (repo.sendText(c, "hi") as AppResult.Success).value
        assertEquals(MessageStatus.SENDING, repo.observe(c).first().messages.first().status)
        advanceUntilIdle()
        assertEquals(MessageStatus.READ, b.find(c, id)?.status)
    }

    @Test
    fun pagingAndReactions() = runTest {
        val b = InMemoryBackend(this)
        val repo = InMemoryMessageRepository(b)
        val c = b.conversationIdFor(b.people[2].id)
        assertEquals(50, repo.observe(c).first().messages.size)
        repeat(2) { repo.loadOlder(c) }
        assertFalse(repo.observe(c).first().hasMore)

        val m = repo.observe(c).first().messages.first().id
        repo.react(c, m, "A")
        repo.react(c, m, "B")
        assertEquals(mapOf("B" to listOf(b.me.id)), b.find(c, m)?.reactions)
        repo.react(c, m, null)
        assertEquals(emptyMap<String, List<UserId>>(), b.find(c, m)?.reactions)
    }

    @Test
    fun inboxPutsPinnedFirst() = runTest {
        val b = InMemoryBackend(this)
        val repo = InMemoryConversationRepository(b)
        val carla = b.conversationIdFor(b.people[2].id)
        repo.setPinned(b.conversationIdFor(b.people[0].id), false)
        repo.setPinned(carla, true)
        assertEquals(carla, repo.observeInbox().first().first().id)
    }

    @Test
    fun incomingCallCanBeAnsweredAndEnded() = runTest {
        val b = InMemoryBackend(this)
        val calls = InMemoryCallManager(b)
        calls.simulateIncoming(b.people[0], video = true)
        val id = calls.current.value!!.id
        calls.accept(id)
        advanceUntilIdle()
        assertEquals(CallPhase.ACTIVE, calls.current.value?.phase)
        calls.end(id)
        assertEquals(CallOutcome.COMPLETED, calls.observeHistory().first().first().outcome)
        advanceUntilIdle()
        assertNull(calls.current.value)
    }
}
