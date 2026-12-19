package com.talkora.ui.chats

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelDeletion
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.testing.InMemoryChannels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
import java.time.Instant

private class DeletionRequests(private val refuse: Boolean = false) : ChannelRepository by InMemoryChannels() {
    val decided = mutableListOf<String>()
    override suspend fun deletions(): AppResult<List<ChannelDeletion>> = AppResult.Success(
        listOf("d1", "d2").map { ChannelDeletion(it, "Channel $it", null, 3, 5, "We closed", Instant.EPOCH) },
    )
    override suspend fun decideDeletion(request: String, approve: Boolean, reason: String?): AppResult<Unit> {
        decided += "$request:$approve:$reason"
        return if (refuse) AppResult.Failure(AppError.InvalidInput("ownApplication")) else AppResult.Success(Unit)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelReviewViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun decidingADeletionTakesItsCardAway() = runTest(dispatcher) {
        val repo = DeletionRequests()
        val vm = ChannelReviewViewModel(repo)
        vm.refresh()
        advanceUntilIdle()
        assertEquals(listOf("d1", "d2"), vm.deletions.map { it.id })
        vm.decideDeletion(vm.deletions[0], approve = false, reason = " Talk to us ")
        advanceUntilIdle()
        assertEquals(listOf("d2"), vm.deletions.map { it.id })
        assertEquals(listOf("d1:false:Talk to us"), repo.decided)
    }

    @Test fun aRefusedDecisionKeepsTheCardAndSaysWhy() = runTest(dispatcher) {
        val vm = ChannelReviewViewModel(DeletionRequests(refuse = true))
        vm.refresh()
        advanceUntilIdle()
        vm.decideDeletion(vm.deletions[0], approve = true, reason = null)
        advanceUntilIdle()
        assertEquals(2, vm.deletions.size)
        assertNotNull(vm.error)
    }
}
