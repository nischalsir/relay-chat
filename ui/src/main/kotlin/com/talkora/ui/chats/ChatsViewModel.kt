package com.talkora.ui.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject

enum class ChatFilter(val label: String) {
    ALL("All"),
    FAVORITES("Favorites"),
    UNREAD("Unread"),
    ARCHIVED("Archived"),
}

data class ChatsUiState(
    val filter: ChatFilter = ChatFilter.ALL,
    val conversations: List<ConversationSummary> = emptyList(),
    val allActiveConversations: List<ConversationSummary> = emptyList(),
    val onlineUsers: Set<UserId> = emptySet(),
    val totalUnread: Int = 0,
    val unreadChatsCount: Int = 0,
    val lockedCount: Int = 0,
    val loading: Boolean = true,
    val error: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ChatsViewModel @Inject constructor(
    private val conversationRepository: ConversationRepository,
    private val presenceRepository: PresenceRepository,
    private val locks: com.talkora.core.contracts.PrivacyLocks,
    drafts: com.talkora.core.contracts.Drafts = com.talkora.ui.conversation.NoDrafts,
) : ViewModel() {
    /** What is left unsent, by chat. */
    val drafts = drafts.all

    private val selectedFilter = MutableStateFlow(ChatFilter.ALL)
    private val errorMessage = MutableStateFlow<String?>(null)

    private val activeInbox = conversationRepository.observeInbox(archived = false)
    private val archivedInbox = conversationRepository.observeInbox(archived = true)

    private val onlineUsersFlow: Flow<Set<UserId>> = activeInbox.flatMapLatest { list ->
        val peerIds = list.mapNotNull { it.otherUser }.distinct()
        if (peerIds.isEmpty()) {
            flowOf(emptySet())
        } else {
            combine(
                peerIds.map { uid ->
                    presenceRepository.observe(uid).map { presence -> uid to (presence is Presence.Online) }
                },
            ) { pairs ->
                pairs.filter { it.second }.map { it.first }.toSet()
            }
        }
    }

    val uiState: StateFlow<ChatsUiState> = combine(
        selectedFilter,
        activeInbox,
        archivedInbox,
        onlineUsersFlow,
        conversationRepository.observeTotalUnread(),
        errorMessage,
        locks.chats,
    ) { values ->
        val filter = values[0] as ChatFilter
        @Suppress("UNCHECKED_CAST")
        val active = values[1] as List<ConversationSummary>
        @Suppress("UNCHECKED_CAST")
        val archived = values[2] as List<ConversationSummary>
        @Suppress("UNCHECKED_CAST")
        val online = values[3] as Set<UserId>
        val totalUnread = values[4] as Int
        val err = values[5] as String?
        @Suppress("UNCHECKED_CAST")
        val locked = values[6] as Set<String>
        val open = active.filterNot { it.id.value in locked }

        val filtered = when (filter) {
            ChatFilter.ALL -> open
            ChatFilter.FAVORITES -> open.filter { it.pinned }
            ChatFilter.UNREAD -> open.filter { it.unreadCount > 0 }
            ChatFilter.ARCHIVED -> archived.filterNot { it.id.value in locked }
        }

        ChatsUiState(
            filter = filter,
            conversations = filtered,
            allActiveConversations = open,
            onlineUsers = online,
            totalUnread = totalUnread,
            unreadChatsCount = open.count { it.unreadCount > 0 },
            lockedCount = (active + archived).count { it.id.value in locked },
            loading = false,
            error = err,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ChatsUiState(),
    )

    fun selectFilter(filter: ChatFilter) {
        selectedFilter.value = filter
    }

    fun dismissError() {
        errorMessage.value = null
    }

    fun togglePin(summary: ConversationSummary) {
        viewModelScope.launch {
            val res = conversationRepository.setPinned(summary.id, !summary.pinned)
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }

    /** The whole chat leaves the list (for this person only); the contact stays. */
    fun deleteChat(summary: ConversationSummary) {
        viewModelScope.launch {
            val res = conversationRepository.clear(summary.id, remove = true)
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }

    fun toggleArchive(summary: ConversationSummary) {
        viewModelScope.launch {
            val res = conversationRepository.setArchived(summary.id, !summary.archived)
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }

    fun toggleMute(summary: ConversationSummary) {
        viewModelScope.launch {
            val isMuted = summary.mutedUntil?.isAfter(Instant.now()) == true
            val until = if (isMuted) null else Instant.now().plus(365, ChronoUnit.DAYS)
            val res = conversationRepository.mute(summary.id, until)
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }
}
