package com.talkora.ui.friends

import com.talkora.core.contracts.ConversationId
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryConversationRepository
import com.talkora.core.testing.InMemoryFriends
import com.talkora.core.testing.InMemoryProfileRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

/** Deleting a chat and then opening the friend again from Friends must give a chat the phone has, to write in. */
@OptIn(ExperimentalCoroutinesApi::class)
class OpenDeletedChatTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a friend whose chat was deleted opens a chat that is on the phone`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val conversations = InMemoryConversationRepository(backend)
        val friends = InMemoryFriends(backend)
        val vm = FriendsViewModel(friends, InMemoryProfileRepository(backend), conversations, com.talkora.core.testing.InMemoryPresenceRepository(backend))
        // The friends list still knows the chat from before it was deleted.
        val friend = friends.observe().first()!!.first { it.conversation != null }
        val chat = friend.conversation!!
        conversations.clear(chat, remove = true)
        assertEquals(null, conversations.observe(chat).first())

        var opened: ConversationId? = null
        vm.open(friend.user, friend.conversation) { opened = it }
        advanceUntilIdle()

        assertEquals(chat, opened)
        assertNotNull("the chat is back on the phone", conversations.observe(chat).first())
    }

    @Test
    fun `a chat that is on the phone opens straight away`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val conversations = InMemoryConversationRepository(backend)
        val friends = InMemoryFriends(backend)
        val vm = FriendsViewModel(friends, InMemoryProfileRepository(backend), conversations, com.talkora.core.testing.InMemoryPresenceRepository(backend))
        val friend = friends.observe().first()!!.first { it.conversation != null }

        var opened: ConversationId? = null
        vm.open(friend.user, friend.conversation) { opened = it }
        advanceUntilIdle()

        assertEquals(friend.conversation, opened)
    }
}
