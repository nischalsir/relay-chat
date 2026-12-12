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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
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

    private data class OptimisticFlag(
        val pinned: Boolean? = null,
        val pinnedAt: Long? = null,
        val archived: Boolean? = null,
        val mutedUntil: Instant? = null,
        val mutedSet: Boolean = false,
    ) {
        val isEmpty: Boolean get() = pinned == null && archived == null && !mutedSet
    }

    private val selectedFilter = MutableStateFlow(ChatFilter.ALL)
    private val errorMessage = MutableStateFlow<String?>(null)
    private val optimistic = MutableStateFlow<Map<ConversationId, OptimisticFlag>>(emptyMap())

    private val activeInbox = conversationRepository.observeInbox(archived = false)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)
    private val archivedInbox = conversationRepository.observeInbox(archived = true)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    // Archived chats show the dot too.
    private val onlineUsersFlow: Flow<Set<UserId>> = combine(activeInbox, archivedInbox) { a, b -> a + b }
        .map { list -> list.mapNotNull { it.otherUser }.distinct().sortedBy { it.value } }
        .distinctUntilChanged()
        .flatMapLatest { peerIds ->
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
        optimistic,
        errorMessage,
        locks.chats,
    ) { values ->
        val filter = values[0] as ChatFilter
        @Suppress("UNCHECKED_CAST")
        val rawActive = values[1] as List<ConversationSummary>
        @Suppress("UNCHECKED_CAST")
        val rawArchived = values[2] as List<ConversationSummary>
        @Suppress("UNCHECKED_CAST")
        val online = values[3] as Set<UserId>
        @Suppress("UNCHECKED_CAST")
        val overrides = values[4] as Map<ConversationId, OptimisticFlag>
        val err = values[5] as String?
        @Suppress("UNCHECKED_CAST")
        val locked = values[6] as Set<String>

        fun applyOverride(c: ConversationSummary): ConversationSummary {
            val f = overrides[c.id] ?: return c
            return c.copy(
                pinned = f.pinned ?: c.pinned,
                archived = f.archived ?: c.archived,
                mutedUntil = if (f.mutedSet) f.mutedUntil else c.mutedUntil,
            )
        }
        // A chat being pinned right now goes straight to the top of the pins, before the server answers.
        val combined = (rawActive + rawArchived).map(::applyOverride).sortedWith(
            compareByDescending<ConversationSummary> { it.pinned }
                .thenByDescending { overrides[it.id]?.takeIf { o -> o.pinned == true }?.pinnedAt ?: 0L },
        )
        val active = combined.filterNot { it.archived }
        val archived = combined.filter { it.archived }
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
            totalUnread = open.sumOf { it.unreadCount },
            unreadChatsCount = open.count { it.unreadCount > 0 },
            lockedCount = combined.count { it.id.value in locked },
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

    private fun clearOptimistic(id: ConversationId, transform: (OptimisticFlag) -> OptimisticFlag) {
        optimistic.update { map ->
            val current = map[id] ?: return@update map
            val next = transform(current)
            if (next.isEmpty) map - id else map + (id to next)
        }
    }

    fun togglePin(summary: ConversationSummary) {
        val next = !summary.pinned
        val now = if (next) System.currentTimeMillis() else null
        optimistic.update { it + (summary.id to (it[summary.id] ?: OptimisticFlag()).copy(pinned = next, pinnedAt = now)) }
        viewModelScope.launch {
            val res = conversationRepository.setPinned(summary.id, next)
            clearOptimistic(summary.id) { cur ->
                if (cur.pinned == next && cur.pinnedAt == now) cur.copy(pinned = null, pinnedAt = null) else cur
            }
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

    /** Every message goes for this person; the chat stays in the list. */
    fun clearChat(summary: ConversationSummary) {
        viewModelScope.launch {
            val res = conversationRepository.clear(summary.id, remove = false)
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }

    fun toggleArchive(summary: ConversationSummary) {
        val next = !summary.archived
        optimistic.update { it + (summary.id to (it[summary.id] ?: OptimisticFlag()).copy(archived = next)) }
        viewModelScope.launch {
            val res = conversationRepository.setArchived(summary.id, next)
            clearOptimistic(summary.id) { cur ->
                if (cur.archived == next) cur.copy(archived = null) else cur
            }
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }

    fun toggleMute(summary: ConversationSummary) {
        val isMuted = summary.mutedUntil?.isAfter(Instant.now()) == true
        val until = if (isMuted) null else Instant.now().plus(365, ChronoUnit.DAYS)
        optimistic.update { it + (summary.id to (it[summary.id] ?: OptimisticFlag()).copy(mutedUntil = until, mutedSet = true)) }
        viewModelScope.launch {
            val res = conversationRepository.mute(summary.id, until)
            clearOptimistic(summary.id) { cur ->
                if (cur.mutedSet && cur.mutedUntil == until) cur.copy(mutedUntil = null, mutedSet = false) else cur
            }
            if (res is AppResult.Failure) errorMessage.value = res.error.toUserMessage()
        }
    }
}
