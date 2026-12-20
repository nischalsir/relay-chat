package com.talkora.ui.profile

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryChannels
import com.talkora.core.testing.InMemoryConversationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class FollowLog(private val fail: Boolean = false) : ChannelRepository by InMemoryChannels() {
    val asked = mutableListOf<ConversationId>()
    override suspend fun follow(id: ConversationId): AppResult<Unit> {
        asked += id
        return if (fail) AppResult.Failure(AppError.Offline) else AppResult.Success(Unit)
    }
}

private class Listed(private val real: ConversationRepository, private val summary: ConversationSummary?) : ConversationRepository by real {
    override fun observe(id: ConversationId): Flow<ConversationSummary?> = flowOf(summary)
}

@OptIn(ExperimentalCoroutinesApi::class)
class OpenMyChannelTest {
    private val dispatcher = StandardTestDispatcher()
    private val id = ConversationId("c1")
    private val store = InMemoryBackend(CoroutineScope(dispatcher))
    private val backend = InMemoryConversationRepository(store)

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun aChannelDeletedFromTheListIsBroughtBackBeforeItOpens() = runTest(dispatcher) {
        val channels = FollowLog()
        val opened = mutableListOf<ConversationId>()
        MyChannelsViewModel(channels, Listed(backend, null)).open(id, onOpen = { opened += it }, onError = {})
        advanceUntilIdle()
        assertEquals(listOf(id), channels.asked)
        assertEquals(listOf(id), opened)
    }

    @Test fun aChannelInTheListOpensWithoutAskingTheServer() = runTest(dispatcher) {
        val channels = FollowLog()
        val opened = mutableListOf<ConversationId>()
        val listed = store.summary(store.people.first())
        MyChannelsViewModel(channels, Listed(backend, listed)).open(id, onOpen = { opened += it }, onError = {})
        advanceUntilIdle()
        assertTrue(channels.asked.isEmpty())
        assertEquals(listOf(id), opened)
    }

    @Test fun whenItCannotComeBackItSaysWhyInsteadOfOpeningAnEmptyChat() = runTest(dispatcher) {
        val opened = mutableListOf<ConversationId>()
        val errors = mutableListOf<String>()
        MyChannelsViewModel(FollowLog(fail = true), Listed(backend, null)).open(id, onOpen = { opened += it }, onError = { errors += it })
        advanceUntilIdle()
        assertTrue(opened.isEmpty())
        assertEquals(1, errors.size)
    }
}
