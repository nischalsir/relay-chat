package com.talkora.ui.calls

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.CallRecord
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.CallVideoSurfaces
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class CallHistoryFilter(val label: String) {
    ALL("All"),
    MISSED("Missed"),
}

data class CallHistoryUiState(
    val filter: CallHistoryFilter = CallHistoryFilter.ALL,
    val records: List<CallRecord> = emptyList(),
    val loading: Boolean = true,
    val missedCount: Int = 0,
    /** When the newest missed call came, or 0. */
    val lastMissedAt: Long = 0,
    /** When each missed call came, so the app can count only those not seen yet. */
    val missedTimes: List<Long> = emptyList(),
    val error: String? = null,
)

@HiltViewModel
class CallHistoryViewModel @Inject constructor(
    private val callManager: CallManager,
) : ViewModel() {

    private val filter = MutableStateFlow(CallHistoryFilter.ALL)
    private val error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<CallHistoryUiState> = combine(
        filter,
        callManager.observeHistory(),
        error,
    ) { selectedFilter, all, err ->
        val filtered = when (selectedFilter) {
            CallHistoryFilter.ALL -> all
            CallHistoryFilter.MISSED -> all.filter { it.outcome == CallOutcome.MISSED && !it.outgoing }
        }
        CallHistoryUiState(
            filter = selectedFilter,
            records = filtered,
            loading = false,
            missedCount = all.count { it.outcome == CallOutcome.MISSED && !it.outgoing },
            lastMissedAt = all.filter { it.outcome == CallOutcome.MISSED && !it.outgoing }.maxOfOrNull { it.startedAt.toEpochMilli() } ?: 0,
            missedTimes = all.filter { it.outcome == CallOutcome.MISSED && !it.outgoing }.map { it.startedAt.toEpochMilli() },
            error = err,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = CallHistoryUiState(),
    )

    fun selectFilter(value: CallHistoryFilter) {
        filter.value = value
    }

    fun dismissError() {
        error.value = null
    }

    /** From my call history only; null clears it. Call entries in chats are not touched. */
    fun delete(ids: Set<com.talkora.core.contracts.CallId>?) {
        viewModelScope.launch {
            if (callManager.deleteHistory(ids) is com.talkora.core.contracts.AppResult.Failure) {
                error.value = "Those calls could not be removed. Check your connection and try again."
            }
        }
    }

    fun startCall(userId: UserId, video: Boolean) {
        viewModelScope.launch {
            val res = callManager.start(userId, video)
            if (res is AppResult.Failure) error.value = res.error.toUserMessage()
        }
    }
}

@HiltViewModel
class ActiveCallViewModel @Inject constructor(
    private val callManager: CallManager,
    val videoSurfaces: CallVideoSurfaces,
) : ViewModel() {

    val currentCall: StateFlow<CallState?> = callManager.current

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun clearError() {
        _error.value = null
    }

    fun accept(id: CallId) {
        viewModelScope.launch {
            val res = callManager.accept(id)
            if (res is AppResult.Failure) _error.value = res.error.toUserMessage()
        }
    }

    fun decline(id: CallId) {
        viewModelScope.launch {
            val res = callManager.decline(id)
            if (res is AppResult.Failure) _error.value = res.error.toUserMessage()
        }
    }

    fun end(id: CallId) {
        viewModelScope.launch {
            val res = callManager.end(id)
            if (res is AppResult.Failure) _error.value = res.error.toUserMessage()
        }
    }

    fun toggleNoiseCancelling() {
        val state = currentCall.value ?: return
        callManager.setNoiseCancelling(!state.noiseCancelling)
    }

    fun toggleMic() {
        val state = currentCall.value ?: return
        callManager.setMicMuted(!state.micMuted)
    }

    fun turnIntoVideo() = callManager.turnIntoVideo()

    fun sendReaction(emoji: String) = callManager.sendReaction(emoji)

    fun startScreenShare(permissionData: android.content.Intent) = callManager.startScreenShare(permissionData)

    fun stopScreenShare() = callManager.stopScreenShare()

    fun toggleCamera() {
        val state = currentCall.value ?: return
        callManager.setCameraOn(!state.cameraOn)
    }

    fun switchCamera() = callManager.switchCamera()

    fun cycleAudioRoute() {
        val state = currentCall.value ?: return
        val routes = state.availableRoutes
        if (routes.size <= 1) return
        val nextIndex = (routes.indexOf(state.audioRoute) + 1) % routes.size
        callManager.setAudioRoute(routes[nextIndex])
    }
}
