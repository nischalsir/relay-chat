package com.talkora.ui.profile

import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.MyChannel
import androidx.lifecycle.viewModelScope
import com.talkora.ui.components.toUserMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** The same sign-in, a different set of screens: like switching to a page you run. */
sealed interface AppMode {
    data object Account : AppMode
    data class Channel(val id: ConversationId, val title: String, val followers: Int) : AppMode
    data object Admin : AppMode
}

/** Empty for someone with no channel and no admin role, so their switcher stays exactly as it was. */
fun switchModes(admin: Boolean, channels: List<MyChannel>): List<AppMode> =
    if (!admin && channels.isEmpty()) emptyList()
    else buildList {
        add(AppMode.Account)
        channels.forEach { add(AppMode.Channel(it.id, it.title, it.followers)) }
        if (admin) add(AppMode.Admin)
    }

fun modeTitle(m: AppMode, myName: String): String = when (m) {
    AppMode.Account -> myName
    is AppMode.Channel -> m.title
    AppMode.Admin -> "Relay admin"
}

fun modeSubtitle(m: AppMode): String = when (m) {
    AppMode.Account -> "Your chats and profile"
    is AppMode.Channel -> "Channel · ${m.followers} " + if (m.followers == 1) "follower" else "followers"
    AppMode.Admin -> "Relay admin tools"
}

/** The channels I run, for the switcher; loaded when it opens, empty on any failure. */
@dagger.hilt.android.lifecycle.HiltViewModel
class MyChannelsViewModel @javax.inject.Inject constructor(
    private val channels: com.talkora.core.contracts.ChannelRepository,
    private val conversations: com.talkora.core.contracts.ConversationRepository,
) : androidx.lifecycle.ViewModel() {
    private val _mine = kotlinx.coroutines.flow.MutableStateFlow<List<MyChannel>>(emptyList())
    val mine: kotlinx.coroutines.flow.StateFlow<List<MyChannel>> = _mine

    fun load() {
        viewModelScope.launch {
            (channels.mine() as? com.talkora.core.contracts.AppResult.Success)?.let { _mine.value = it.value }
        }
    }

    /** Opens a channel I'm in. One I deleted from my chats comes back first, or it would open empty and nameless. */
    fun open(id: ConversationId, onOpen: (ConversationId) -> Unit, onError: (String) -> Unit) {
        viewModelScope.launch {
            if (conversations.observe(id).first() == null) {
                val back = channels.follow(id)
                if (back is com.talkora.core.contracts.AppResult.Failure) {
                    onError(back.error.toUserMessage())
                    return@launch
                }
            }
            onOpen(id)
        }
    }
}
