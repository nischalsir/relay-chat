package com.talkora.ui.chats

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelApplication
import com.talkora.core.contracts.ChannelForm
import com.talkora.core.contracts.ChannelInfo
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequest
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupInvite
import com.talkora.core.testing.InMemoryGroups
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class PaidChannels(var price: Int) : ChannelRepository {
    val id = ConversationId("c1")
    var following = false
    var paid = 0
    var follows = 0
    private fun now() = ChannelInfo(id, "Paid news", null, 3, following, price = if (following) 0 else price)

    override suspend fun info(id: ConversationId): AppResult<ChannelInfo?> = AppResult.Success(now())
    override suspend fun search(words: String): AppResult<List<ChannelInfo>> = AppResult.Success(listOf(now()))
    override suspend fun join(id: ConversationId, price: Int): AppResult<Unit> {
        if (price != this.price) return AppResult.Failure(AppError.InvalidInput("priceChanged"))
        paid += price
        following = true
        return AppResult.Success(Unit)
    }
    override suspend fun follow(id: ConversationId): AppResult<Unit> {
        if (price > 0) return AppResult.Failure(AppError.InvalidInput("starsNeeded"))
        follows++
        following = true
        return AppResult.Success(Unit)
    }
    override suspend fun unfollow(id: ConversationId) = AppResult.Success(Unit)
    override suspend fun apply(form: ChannelForm) = AppResult.Success(Unit)
    override suspend fun myRequest(): AppResult<ChannelRequest?> = AppResult.Success(null)
    override suspend fun setAbout(id: ConversationId, about: String?) = AppResult.Success(Unit)
    override suspend fun applications(): AppResult<List<ChannelApplication>> = AppResult.Success(emptyList())
    override suspend fun decide(application: String, approve: Boolean, reason: String?) = AppResult.Success(Unit)
}

@OptIn(ExperimentalCoroutinesApi::class)
class JoinWithStarsTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun priceWords() {
        assertEquals("Free", starsText(0))
        assertEquals("1 Star", starsText(1))
        assertEquals("50 Stars", starsText(50))
    }

    @Test fun freeIsFreeWhateverWasTyped() {
        assertEquals(0, chosenPrice(paid = false, text = ""))
        assertEquals(0, chosenPrice(paid = false, text = "50"))
    }

    @Test fun starsNeedAnAmountWithinTheLimit() {
        assertEquals(50, chosenPrice(paid = true, text = "050"))
        assertEquals(10_000, chosenPrice(paid = true, text = "10000"))
        assertNull(chosenPrice(paid = true, text = "10001"))
        assertNull(chosenPrice(paid = true, text = "0"))
        assertNull(chosenPrice(paid = true, text = ""))
    }

    @Test fun aPaidResultAsksBeforePaying() = runTest(dispatcher) {
        val channels = PaidChannels(50)
        val vm = ChannelsViewModel(channels)
        var opened: ConversationId? = null
        vm.search("paid"); advanceUntilIdle()
        vm.follow(vm.results.single()) { opened = it }; advanceUntilIdle()
        assertEquals(50, vm.joining?.price)
        assertEquals(0, channels.paid)
        assertNull(opened)
        vm.confirmJoin { opened = it }; advanceUntilIdle()
        assertEquals(50, channels.paid)
        assertEquals(channels.id, opened)
        assertNull(vm.joining)
        assertTrue(vm.results.single().following)
    }

    @Test fun aFreeResultIsFollowedAtOnce() = runTest(dispatcher) {
        val channels = PaidChannels(0)
        val vm = ChannelsViewModel(channels)
        vm.search("paid"); advanceUntilIdle()
        vm.follow(vm.results.single()) {}; advanceUntilIdle()
        assertNull(vm.joining)
        assertEquals(1, channels.follows)
    }

    @Test fun aNewPriceIsShownInsteadOfPaid() = runTest(dispatcher) {
        val channels = PaidChannels(50)
        val vm = ChannelsViewModel(channels)
        vm.search("paid"); advanceUntilIdle()
        vm.follow(vm.results.single()) {}
        channels.price = 80
        vm.confirmJoin {}; advanceUntilIdle()
        assertEquals(0, channels.paid)
        assertEquals(80, vm.joining?.price)
        assertNotNull(vm.error)
    }

    @Test fun theChannelsOwnPageAlsoShowsTheNewPrice() = runTest(dispatcher) {
        val channels = PaidChannels(50)
        val vm = ChannelInfoViewModel(channels)
        vm.load(channels.id); advanceUntilIdle()
        channels.price = 80
        vm.join(50) {}; advanceUntilIdle()
        assertEquals(0, channels.paid)
        assertEquals(80, vm.info?.price)
        assertNotNull(vm.error)
        vm.join(80) {}; advanceUntilIdle()
        assertEquals(80, channels.paid)
        assertTrue(vm.info?.following == true)
    }

    private val group = ConversationId("g1")
    private fun invited(price: Int) = InMemoryGroups().apply { invited += GroupInvite(group, "Paid group", 3, price, "Asha") }

    @Test fun joiningAnInviteOpensTheGroup() = runTest(dispatcher) {
        val groups = invited(20)
        val vm = GroupInvitesViewModel(groups)
        var opened: ConversationId? = null
        vm.refresh(); advanceUntilIdle()
        vm.join(vm.invites.single()) { opened = it }; advanceUntilIdle()
        assertEquals(group, opened)
        assertEquals(20, groups.paid)
        assertTrue(vm.invites.isEmpty())
    }

    @Test fun aNewGroupPriceIsShownInsteadOfPaid() = runTest(dispatcher) {
        val groups = invited(20)
        val vm = GroupInvitesViewModel(groups)
        vm.refresh(); advanceUntilIdle()
        val seen = vm.invites.single()
        groups.invited[0] = seen.copy(price = 30)
        vm.join(seen) {}; advanceUntilIdle()
        assertEquals(0, groups.paid)
        assertEquals(30, vm.invites.single().price)
        assertNotNull(vm.error)
    }

    @Test fun decliningRemovesTheCard() = runTest(dispatcher) {
        val vm = GroupInvitesViewModel(invited(20))
        vm.refresh(); advanceUntilIdle()
        vm.decline(vm.invites.single()); advanceUntilIdle()
        assertTrue(vm.invites.isEmpty())
        assertNull(vm.error)
    }
}
