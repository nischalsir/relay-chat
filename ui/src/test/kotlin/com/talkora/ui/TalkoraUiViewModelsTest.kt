package com.talkora.ui

import androidx.lifecycle.SavedStateHandle
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageStatus
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.SessionState
import com.talkora.core.testing.InMemoryActiveConversation
import com.talkora.core.testing.InMemoryAuthRepository
import com.talkora.core.testing.InMemoryBackend
import com.talkora.core.testing.InMemoryCallManager
import com.talkora.core.testing.InMemoryConversationRepository
import com.talkora.core.testing.InMemoryMediaRepository
import com.talkora.core.testing.InMemoryMessageRepository
import com.talkora.core.testing.InMemoryPresenceRepository
import com.talkora.core.testing.InMemoryProfileRepository
import com.talkora.core.testing.InMemoryVoicePlayer
import com.talkora.core.testing.InMemoryVoiceRecorder
import com.talkora.ui.auth.AuthViewModel
import com.talkora.ui.chats.ChatFilter
import com.talkora.ui.chats.ChatsViewModel
import com.talkora.ui.components.formatDurationSeconds
import com.talkora.ui.components.formatFileSize
import com.talkora.ui.components.formatUnreadCount
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.conversation.ConversationViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TalkoraUiViewModelsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun authFlow_registerVerifyAndClaimUsername() = runTest(testDispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val vm = AuthViewModel(InMemoryAuthRepository(backend), InMemoryProfileRepository(backend))

        // Wrong password returns clear error
        vm.signIn("a@b.com", "wrong")
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.error)

        // Register moves to NeedsEmailVerification
        vm.register("new@talkora.test", "Quietriver42", "Quietriver42")
        advanceUntilIdle()
        assertTrue(vm.session.value is SessionState.NeedsEmailVerification)

        // Verify with 000000 moves to NeedsProfile
        vm.verifyEmail("new@talkora.test", InMemoryBackend.CODE)
        advanceUntilIdle()
        assertTrue(vm.session.value is SessionState.NeedsProfile)

        // Complete profile setup moves to Ready
        vm.completeProfileSetup("talkora_user", "Talkora User", "Hello")
        advanceUntilIdle()
        assertTrue(vm.session.value is SessionState.Ready)
    }

    @Test
    fun chatsViewModel_filtersPinnedUnreadAndArchived() = runTest(testDispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val vm = ChatsViewModel(
            InMemoryConversationRepository(backend),
            InMemoryPresenceRepository(backend),
            com.talkora.core.testing.InMemoryLocks(),
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        // Asha, Ben, Carla and Relay; Dev's request waits apart.
        assertEquals(4, vm.uiState.value.conversations.size)

        vm.selectFilter(ChatFilter.FAVORITES)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.conversations.size)
        assertTrue(vm.uiState.value.conversations.first().pinned)

        vm.selectFilter(ChatFilter.UNREAD)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.conversations.size)

        val toArchive = backend.conversations.value.first()
        vm.toggleArchive(toArchive)
        vm.selectFilter(ChatFilter.ARCHIVED)
        advanceUntilIdle()
        assertEquals(1, vm.uiState.value.conversations.size)
        assertEquals(toArchive.id, vm.uiState.value.conversations.first().id)

        job.cancel()
    }

    @Test
    fun conversationViewModel_sendEditReactAndVoice() = runTest(testDispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val ashaCid = backend.conversationIdFor(backend.people[0].id)
        val active = InMemoryActiveConversation()
        val vm = ConversationViewModel(
            savedStateHandle = SavedStateHandle(mapOf("conversationId" to ashaCid.value)),
            authRepository = InMemoryAuthRepository(backend),
            conversationRepository = InMemoryConversationRepository(backend),
            messageRepository = InMemoryMessageRepository(backend),
            profileRepository = InMemoryProfileRepository(backend),
            presenceRepository = InMemoryPresenceRepository(backend),
            activeConversation = active,
            mediaRepository = InMemoryMediaRepository(),
            voiceRecorder = InMemoryVoiceRecorder(backend),
            voicePlayer = InMemoryVoicePlayer(backend),
            callManager = InMemoryCallManager(backend),
            linkPreviews = object : com.talkora.core.contracts.LinkPreviews { override suspend fun fetch(url: String) = null },
            deviceLocation = object : com.talkora.core.contracts.DeviceLocation {
                override suspend fun current() = com.talkora.core.contracts.AppResult.Success(com.talkora.core.contracts.Place(1.0, 2.0))
            },
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(ashaCid, active.current)

        vm.onDraftChange("Hello from Talkora UI")
        vm.sendCurrentDraft()
        advanceUntilIdle()

        val latest = vm.uiState.value.page.messages.first()
        assertEquals("Hello from Talkora UI", (latest.content as MessageContent.Text).text)
        assertEquals("", vm.uiState.value.draftText)

        // React and toggle off
        vm.react(latest, "❤️")
        advanceUntilIdle()
        assertTrue(vm.uiState.value.page.messages.first().reactions.containsKey("❤️"))

        // Edit
        vm.startEdit(vm.uiState.value.page.messages.first())
        vm.onDraftChange("Edited hello")
        vm.sendCurrentDraft()
        advanceUntilIdle()
        val edited = vm.uiState.value.page.messages.first()
        assertTrue(edited.edited)
        assertEquals("Edited hello", (edited.content as MessageContent.Text).text)

        // Voice record -> cancel (avoids unmocked android.net.Uri.EMPTY in JVM unit tests)
        vm.startVoiceRecording()
        advanceTimeBy(350)
        runCurrent()
        assertTrue(vm.uiState.value.recorderState is RecorderState.Recording)
        vm.cancelVoiceRecording()
        runCurrent()
        assertTrue(vm.uiState.value.recorderState is RecorderState.Idle)
        assertNull(vm.uiState.value.error)

        job.cancel()
    }

    @Test
    fun searchViewModel_hidesLockedChatsFromListAndQuery() = runTest(testDispatcher) {
        val backend = InMemoryBackend(backgroundScope)
        val locks = com.talkora.core.testing.InMemoryLocks()
        val lockedChat = backend.conversations.value.first()
        locks.setChatLocked(lockedChat.id, true)
        val vm = com.talkora.ui.chats.SearchAndNewChatViewModel(
            InMemoryProfileRepository(backend),
            InMemoryConversationRepository(backend),
            locks,
            InMemoryMessageRepository(backend),
        )
        val job = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertTrue(vm.uiState.value.matchingConversations.none { it.id == lockedChat.id })

        vm.onQueryChange(lockedChat.title)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.matchingConversations.none { it.id == lockedChat.id })

        locks.setChatLocked(lockedChat.id, false)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.matchingConversations.any { it.id == lockedChat.id })

        job.cancel()
    }

    @Test
    fun formattingHelpers_produceExpectedLabels() {
        assertEquals("99+", formatUnreadCount(100))
        assertEquals("3", formatUnreadCount(3))
        assertEquals("6:12", formatDurationSeconds(372))
        assertEquals("0:12", formatDurationSeconds(12))
        assertEquals("234 KB", formatFileSize(240_000))
        assertTrue(AppError.WeakPassword.toUserMessage().contains("8"))
    }
}
