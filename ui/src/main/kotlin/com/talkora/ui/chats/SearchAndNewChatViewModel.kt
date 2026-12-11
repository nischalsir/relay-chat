package com.talkora.ui.chats

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchUiState(
    val query: String = "",
    val matchingConversations: List<ConversationSummary> = emptyList(),
    val userResults: List<Profile> = emptyList(),
    val searchingUsers: Boolean = false,
    val openingUserId: UserId? = null,
    val error: String? = null,
    val lockedChatIds: Set<String> = emptySet(),
    val lockedUserIds: Set<String> = emptySet(),
)

@OptIn(FlowPreview::class)
@HiltViewModel
class SearchAndNewChatViewModel @Inject constructor(
    private val profileRepository: ProfileRepository,
    private val conversationRepository: ConversationRepository,
    private val locks: PrivacyLocks,
) : ViewModel() {

    private val queryFlow = MutableStateFlow("")
    private val userResults = MutableStateFlow<List<Profile>>(emptyList())
    private val searchingUsers = MutableStateFlow(false)
    private val openingUserId = MutableStateFlow<UserId?>(null)
    private val error = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            queryFlow
                .debounce(260)
                .collectLatest { raw ->
                    val clean = raw.trim().removePrefix("@").lowercase()
                    if (clean.length < 3) {
                        userResults.value = emptyList()
                        searchingUsers.value = false
                        error.value = null
                    } else {
                        searchingUsers.value = true
                        error.value = null
                        when (val res = profileRepository.search(clean)) {
                            is AppResult.Success -> {
                                userResults.value = res.value
                                searchingUsers.value = false
                            }
                            is AppResult.Failure -> {
                                userResults.value = emptyList()
                                searchingUsers.value = false
                                error.value = res.error.toUserMessage()
                            }
                        }
                    }
                }
        }
    }

    val uiState: StateFlow<SearchUiState> = combine(
        queryFlow,
        combine(
            conversationRepository.observeInbox(archived = false),
            conversationRepository.observeInbox(archived = true),
        ) { active, archived -> active to archived },
        locks.chats,
        userResults,
        searchingUsers,
        openingUserId,
        error,
    ) { values ->
        val q = values[0] as String
        @Suppress("UNCHECKED_CAST")
        val (rawInbox, archivedInbox) = values[1] as Pair<List<ConversationSummary>, List<ConversationSummary>>
        @Suppress("UNCHECKED_CAST")
        val locked = values[2] as Set<String>
        @Suppress("UNCHECKED_CAST")
        val users = values[3] as List<Profile>
        val searching = values[4] as Boolean
        val opening = values[5] as UserId?
        val err = values[6] as String?

        val inbox = rawInbox.filterNot { it.id.value in locked }
        val lockedUsers = (rawInbox + archivedInbox).filter { it.id.value in locked }.mapNotNull { it.otherUser?.value }.toSet()
        val filteredChats = if (q.isBlank()) {
            inbox
        } else {
            val lower = q.trim().lowercase()
            inbox.filter {
                it.title.lowercase().contains(lower) ||
                    it.lastMessage?.text?.lowercase()?.contains(lower) == true
            }
        }

        SearchUiState(
            query = q,
            matchingConversations = filteredChats,
            userResults = users,
            searchingUsers = searching,
            openingUserId = opening,
            error = err,
            lockedChatIds = locked,
            lockedUserIds = lockedUsers,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SearchUiState(),
    )

    fun onQueryChange(value: String) {
        val clean = value.trim().removePrefix("@").lowercase()
        // Searching from the first keystroke, so "No users found" doesn't flash while the search waits to start.
        if (clean.length >= 3 && clean != queryFlow.value.trim().removePrefix("@").lowercase()) searchingUsers.value = true
        queryFlow.value = value
    }

    fun dismissError() {
        error.value = null
    }

    fun openChatWith(userId: UserId, onOpened: (ConversationId) -> Unit) {
        if (openingUserId.value != null) return
        viewModelScope.launch {
            openingUserId.value = userId
            error.value = null
            when (val res = conversationRepository.openDirect(userId)) {
                is AppResult.Success -> {
                    openingUserId.value = null
                    onOpened(res.value)
                }
                is AppResult.Failure -> {
                    openingUserId.value = null
                    error.value = res.error.toUserMessage()
                }
            }
        }
    }
}
