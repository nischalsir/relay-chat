package com.talkora.ui.profile

import com.talkora.core.contracts.UserId
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryExtrasRepository
import com.talkora.core.testing.InMemoryProfileRepository
import com.talkora.core.testing.InMemorySettingsRepository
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExtrasAndPerksTest {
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
    fun `devices, verified accent, referrals, notes, close friends, and deep links work`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val extras = InMemoryExtrasRepository(backend)
        val vm = ProfileViewModel(
            profileRepository = InMemoryProfileRepository(backend),
            settingsRepository = InMemorySettingsRepository(backend),
            authRepository = InMemoryAuthRepository(backend),
            extrasRepository = extras,
        )
        val collector = backgroundScope.launch { vm.uiState.collect() }
        advanceUntilIdle()

        // Active devices load & revoke
        vm.loadDevices()
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.devices.size)
        vm.revokeDevice("dev-1")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.devices.isEmpty())

        // Verified profile accent perk
        vm.setProfileAccent("#10B981")
        advanceUntilIdle()
        assertEquals("#10B981", vm.uiState.value.me?.accentColor)

        // Referrals load & claim
        vm.loadReferrals()
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.referrals.invitedCount)
        assertNull(vm.uiState.value.referrals.referredBy)

        vm.claimReferral("@maya")
        advanceUntilIdle()
        assertEquals("maya", vm.uiState.value.referrals.referredBy)

        // 24h status notes (friends & close friends audience) + close friends
        extras.setStatusNote("Shipping Relay v20!", closeFriendsOnly = true)
        assertEquals("Shipping Relay v20!", extras.notes.value[backend.me.id]?.text)
        assertTrue(extras.notes.value[backend.me.id]?.isCloseFriends == true)
        extras.setStatusNote("")
        assertFalse(backend.me.id in extras.notes.value)

        // Story reply thumbnail codec
        val encodedPhoto = com.talkora.ui.conversation.StoryReplyCodec.encodeMediaReply(isVideo = false, reply = "Love this!")
        val parsedPhoto = com.talkora.ui.conversation.StoryReplyCodec.parse(encodedPhoto)
        assertEquals("photo", parsedPhoto?.kind)
        assertEquals("Love this!", parsedPhoto?.replyText)
        assertEquals("Replied to story: Love this!", com.talkora.ui.conversation.StoryReplyCodec.previewSummary(encodedPhoto))

        val encodedVideo = com.talkora.ui.conversation.StoryReplyCodec.encodeMediaReply(isVideo = true, reply = "So cool")
        assertEquals("video", com.talkora.ui.conversation.StoryReplyCodec.parse(encodedVideo)?.kind)

        val friend = UserId("friend-1")
        extras.setCloseFriend(friend, true)
        assertTrue(friend in extras.closeFriends.value)
        extras.setCloseFriend(friend, false)
        assertFalse(friend in extras.closeFriends.value)

        // Web deep link parsing
        assertEquals("https://relay-chat-1fg.pages.dev/u/nischal", Invite.webLink("nischal"))
        assertEquals("nischal", Invite.username("https://relay-chat-1fg.pages.dev/u/nischal"))
        assertEquals("nischal", Invite.username("https://relay-chat-1fg.pages.dev/u/nischal?ref=alice"))
        assertEquals("nischal", Invite.username("relay://add/nischal"))

        collector.cancel()
    }

    @Test
    fun `verified free trial lasts 1 month and story trim enforces free vs verified caps`() = runTest(dispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val badges = com.talkora.core.testing.InMemoryBadges()
        val relay = com.talkora.core.testing.InMemoryRelay(backend, badges)
        relay.refresh()
        val before = relay.info.value!!
        assertFalse(before.verified)
        assertTrue(before.trialEligible)
        assertFalse(before.trialUsed)

        // First-time claim activates 1-month verified pass immediately
        val firstClaim = relay.claimTrial()
        assertTrue(firstClaim is com.talkora.core.contracts.AppResult.Success)
        val after = relay.info.value!!
        assertTrue(after.verified)
        assertFalse(after.trialEligible)
        assertTrue(after.trialUsed)
        assertTrue(after.verifiedUntil != null && after.verifiedUntil!!.isAfter(java.time.Instant.now()))

        // Second trial claim is rejected
        val secondClaim = relay.claimTrial()
        assertTrue(secondClaim is com.talkora.core.contracts.AppResult.Failure)

        // Video story trim cap: 30s free vs 60s verified
        val freeTrim = com.talkora.ui.stories.StoryArt.trim(
            old = 0L..com.talkora.ui.stories.StoryArt.FREE_MAX_VIDEO_MS,
            start = 0L,
            end = 50_000L,
            duration = 60_000L,
            maxMs = com.talkora.ui.stories.StoryArt.FREE_MAX_VIDEO_MS,
        )
        assertEquals(30_000L, freeTrim.last - freeTrim.first)

        val verifiedTrim = com.talkora.ui.stories.StoryArt.trim(
            old = 0L..com.talkora.ui.stories.StoryArt.MAX_VIDEO_MS,
            start = 0L,
            end = 50_000L,
            duration = 60_000L,
            maxMs = com.talkora.ui.stories.StoryArt.MAX_VIDEO_MS,
        )
        assertEquals(50_000L, verifiedTrim.last - verifiedTrim.first)
    }
}
