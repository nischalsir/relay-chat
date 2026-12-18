package com.talkora.ui.chats

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelForm
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelKind
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.IdType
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

private class ApplyFake(var request: ChannelRequest? = null, var fail: Boolean = false) : ChannelRepository {
    val calls = mutableListOf<String>()
    override suspend fun apply(form: ChannelForm): AppResult<Unit> { calls += "apply"; return result() }
    override suspend fun resubmit(request: String, form: ChannelForm): AppResult<Unit> { calls += "resubmit:$request"; return result() }
    private fun result(): AppResult<Unit> = if (fail) AppResult.Failure(AppError.InvalidInput("invalidFile")) else AppResult.Success(Unit)

    override suspend fun myRequest(): AppResult<ChannelRequest?> = AppResult.Success(request)
    override suspend fun search(words: String): AppResult<List<ChannelInfo>> = AppResult.Success(emptyList())
    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = AppResult.Success(null)
    override suspend fun follow(id: ConversationId) = AppResult.Success(Unit)
    override suspend fun unfollow(id: ConversationId) = AppResult.Success(Unit)
    override suspend fun setAbout(id: ConversationId, about: String?) = AppResult.Success(Unit)
    override suspend fun applications(): AppResult<List<ChannelApplication>> = AppResult.Success(emptyList())
    override suspend fun decide(application: String, approve: Boolean, reason: String?) = AppResult.Success(Unit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChannelApplyViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val channelPart = ChannelForm(
        name = "Book club", kind = ChannelKind.CLUB,
        about = "Monthly book picks, meetups and short reviews.",
        why = "Our club outgrew one group chat and needs one place.",
    )
    private val asked = ChannelRequest(
        id = "r1", name = "Book club", about = channelPart.about, status = ChannelRequestStatus.NEEDS_MORE,
        reason = "The front photo is blurry.", channel = null, createdAt = Instant.now(), kind = ChannelKind.CLUB,
        why = channelPart.why, link = null, idName = "Asha Rai", idType = IdType.PASSPORT,
    )

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun aShortAboutStaysOnTheFirstStep() {
        val vm = ChannelApplyViewModel(ApplyFake())
        vm.update(channelPart.copy(about = "x".repeat(10)))
        vm.next()
        assertEquals(0, vm.step)
        assertEquals("Tell us what you'll post (at least 30 characters)", vm.problem)
    }

    @Test fun theChannelPartLeadsToTheIdStep() {
        val vm = ChannelApplyViewModel(ApplyFake())
        vm.update(channelPart)
        vm.next()
        assertEquals(1, vm.step)
        vm.update(vm.form.copy(idName = "Asha Rai", idType = IdType.PASSPORT))
        vm.next()
        assertEquals("a new application needs a front photo", 1, vm.step)
        assertEquals("Add a photo of the front of your ID", vm.problem)
    }

    @Test fun nothingIsSentWithoutAFrontPhotoOrTheTick() = runTest(dispatcher) {
        val fake = ApplyFake()
        val vm = ChannelApplyViewModel(fake)
        vm.update(channelPart.copy(idName = "Asha Rai", idType = IdType.PASSPORT, consent = true))
        var done = false
        vm.send { done = true }
        advanceUntilIdle()
        assertTrue(fake.calls.isEmpty())
        assertFalse(done)
        assertEquals("Add a photo of the front of your ID", vm.problem)
    }

    @Test fun askedForMoreFillsTheFormAndSendsItAgain() = runTest(dispatcher) {
        val fake = ApplyFake(request = asked)
        val vm = ChannelApplyViewModel(fake)
        vm.load()
        advanceUntilIdle()
        assertEquals("Book club", vm.form.name)
        assertEquals(IdType.PASSPORT, vm.form.idType)
        assertEquals("The front photo is blurry.", vm.askedFor)
        assertFalse("the tick is given again each time", vm.form.consent)
        var done = false
        vm.send { done = true }
        advanceUntilIdle()
        assertTrue(fake.calls.isEmpty())
        vm.update(vm.form.copy(consent = true))
        vm.send { done = true }
        advanceUntilIdle()
        assertEquals(listOf("resubmit:r1"), fake.calls)
        assertTrue(done)
    }

    @Test fun aRefusedSendKeepsTheFormAndSaysWhy() = runTest(dispatcher) {
        val fake = ApplyFake(request = asked, fail = true)
        val vm = ChannelApplyViewModel(fake)
        vm.load()
        advanceUntilIdle()
        vm.update(vm.form.copy(consent = true))
        var done = false
        vm.send { done = true }
        advanceUntilIdle()
        assertFalse(done)
        assertNotNull(vm.error)
        assertEquals("Book club", vm.form.name)
        assertFalse(vm.busy)
    }
}
