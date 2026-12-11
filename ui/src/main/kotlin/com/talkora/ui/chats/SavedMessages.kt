package com.talkora.ui.chats

import android.widget.Toast
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Opens Saved messages, my own chat for notes, links and files, making it the first time. */
@HiltViewModel
class SavedMessagesViewModel @Inject constructor(private val conversations: ConversationRepository) : ViewModel() {
    private var opening = false

    fun open(context: Context, onOpen: (ConversationId) -> Unit) {
        if (opening) return
        opening = true
        viewModelScope.launch {
            when (val r = conversations.openSaved()) {
                is AppResult.Success -> onOpen(r.value)
                is AppResult.Failure -> Toast.makeText(context, r.error.toUserMessage(), Toast.LENGTH_SHORT).show()
            }
            opening = false
        }
    }
}
