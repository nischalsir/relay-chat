package com.talkora.ui.calls

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupCallManager
import com.talkora.core.contracts.GroupCallState
import com.talkora.core.contracts.LiveGroupCall
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class GroupCallViewModel @Inject constructor(
    private val calls: GroupCallManager,
    /** The pictures in the call's tiles. */
    val video: com.talkora.core.contracts.GroupCallVideo,
) : ViewModel() {
    val current: StateFlow<GroupCallState?> = calls.current
    val live: StateFlow<List<LiveGroupCall>> = calls.live

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun clearError() {
        _error.value = null
    }

    fun start(conversation: ConversationId) = run { calls.start(conversation) }

    fun join(id: CallId) = run { calls.join(id) }

    fun decline(id: CallId) = run { calls.decline(id) }

    fun leave() = run { calls.leave() }

    fun look() = calls.look()

    fun toggleMic() {
        val state = current.value ?: return
        calls.setMicMuted(!state.micMuted)
    }

    /** Turning it on needs the camera permission first. */
    fun setCamera(on: Boolean) = calls.setCamera(on)

    fun switchCamera() = calls.switchCamera()

    fun toggleNoiseCancelling() {
        val state = current.value ?: return
        calls.setNoiseCancelling(!state.noiseCancelling)
    }

    fun cycleAudioRoute() {
        val state = current.value ?: return
        val routes = state.availableRoutes
        if (routes.size <= 1) return
        calls.setAudioRoute(routes[(routes.indexOf(state.audioRoute) + 1) % routes.size])
    }

    private fun run(block: suspend () -> AppResult<*>) {
        viewModelScope.launch {
            val result = block()
            if (result is AppResult.Failure) _error.value = groupCallMessage(result.error)
        }
    }
}

internal fun groupCallMessage(error: com.talkora.core.contracts.AppError): String = when {
    error is com.talkora.core.contracts.AppError.InvalidInput && error.field == "callFull" -> "This call is full. Up to 8 people can be in a group call."
    error is com.talkora.core.contracts.AppError.InvalidInput && error.field == "busy" -> "You're already in a call."
    error == com.talkora.core.contracts.AppError.NotFound -> "This call has ended."
    else -> error.toUserMessage()
}
