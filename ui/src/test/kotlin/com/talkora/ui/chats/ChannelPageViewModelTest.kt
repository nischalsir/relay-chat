package com.talkora.ui.chats

import android.net.Uri
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelPage
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ConversationId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant

private class FakeChannels : ChannelRepository {
    var title = "Book club"
    var failCountdown = false
    var failAnnounce = false
    var failDeletion = false
    var held = false
    val calls = mutableListOf<String>()

    override suspend fun page(id: ConversationId): AppResult<ChannelPage?> {
        calls += "page"
        return AppResult.Success(ChannelPage(ChannelInfo(id, title, null, 3, true, admin = true), null, null, null, null, held = held, owner = true))
    }
    override suspend fun rename(id: ConversationId, title: String): AppResult<Unit> {
        calls += "rename:$title"; this.title = title; return AppResult.Success(Unit)
    }
    override suspend fun setCountdown(id: ConversationId, title: String?, at: Instant?): AppResult<Unit> =
        if (failCountdown) AppResult.Failure(AppError.InvalidInput("invalidInput")) else AppResult.Success(Unit)
    override suspend fun announce(id: ConversationId, text: String): AppResult<Unit> =
        if (failAnnounce) AppResult.Failure(AppError.Unknown) else AppResult.Success(Unit)
    override suspend fun requestDeletion(id: ConversationId, reason: String?): AppResult<Unit> {
        calls += "delete:$reason"
        if (failDeletion) return AppResult.Failure(AppError.InvalidInput("notOwner"))
        held = true
        return AppResult.Success(Unit)
    }
    override suspend fun cancelDeletion(id: ConversationId): AppResult<Unit> {
        calls += "keep"; held = false; return AppResult.Success(Unit)
    }
    override suspend fun setPhoto(id: ConversationId, source: Uri?): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun apply(form: com.talkora.core.contracts.ChannelForm) = AppResult.Success(Unit)
    override suspend fun myRequest(): AppResult<ChannelRequest?> = AppResult.Success(null)
    override suspend fun search(words: String): AppResult<List<ChannelInfo>> = AppResult.Success(emptyList())
    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = AppResult.Success(null)
    override suspend fun follow(id: ConversationId) = AppResult.Success(Unit)
    override suspend fun unfollow(id: ConversationId) = AppResult.Success(Unit)
    override suspend fun setAbout(id: ConversationId, about: String?) = AppResult.Success(Unit)
    override suspend fun applications(): AppResult<List<ChannelApplication>> = AppResult.Success(emptyList())
    override suspend fun decide(application: String, approve: Boolean, reason: String?) = AppResult.Success(Unit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelPageViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val id = ConversationId("c1")

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun loadShowsThePage() = runTest(dispatcher) {
        val vm = ChannelPageViewModel(FakeChannels())
        vm.load(id)
        advanceUntilIdle()
        assertEquals("Book club", vm.page?.info?.title)
    }

    @Test fun renameSavesThenReloads() = runTest(dispatcher) {
        val repo = FakeChannels()
        val vm = ChannelPageViewModel(repo)
        vm.load(id)
        advanceUntilIdle()
        vm.rename("New")
        advanceUntilIdle()
        assertEquals(listOf("page", "rename:New", "page"), repo.calls)
        assertEquals("New", vm.page?.info?.title)
    }

    @Test fun aRefusedCountdownShowsAnErrorAndKeepsThePage() = runTest(dispatcher) {
        val vm = ChannelPageViewModel(FakeChannels().apply { failCountdown = true })
        vm.load(id)
        advanceUntilIdle()
        vm.setCountdown("Fair", Instant.now().minusSeconds(60))
        advanceUntilIdle()
        assertNotNull(vm.error)
        assertNotNull(vm.page)
        assertFalse(vm.busy)
    }

    @Test fun announceCallsDoneOnlyWhenItWorks() = runTest(dispatcher) {
        val repo = FakeChannels()
        val vm = ChannelPageViewModel(repo)
        vm.load(id)
        advanceUntilIdle()
        var done = 0
        vm.announce("Doors open at 10") { done++ }
        advanceUntilIdle()
        repo.failAnnounce = true
        vm.announce("Again") { done++ }
        advanceUntilIdle()
        assertEquals(1, done)
        assertTrue(vm.error != null)
    }

    @Test fun askingToDeletePutsTheChannelOnHoldAndKeepingItTakesItOff() = runTest(dispatcher) {
        val repo = FakeChannels()
        val vm = ChannelPageViewModel(repo)
        vm.load(id)
        advanceUntilIdle()
        assertFalse(vm.page!!.held)
        vm.requestDeletion("  We closed  ")
        advanceUntilIdle()
        assertTrue(vm.page!!.held)
        vm.keepChannel()
        advanceUntilIdle()
        assertFalse(vm.page!!.held)
        assertEquals(listOf("page", "delete:We closed", "page", "keep", "page"), repo.calls)
    }

    @Test fun aRefusedDeletionShowsAnErrorAndABlankReasonIsNone() = runTest(dispatcher) {
        val repo = FakeChannels().apply { failDeletion = true }
        val vm = ChannelPageViewModel(repo)
        vm.load(id)
        advanceUntilIdle()
        vm.requestDeletion("  ")
        advanceUntilIdle()
        assertNotNull(vm.error)
        assertFalse(vm.page!!.held)
        assertEquals("delete:null", repo.calls.last())
    }
}
