package com.talkora.ui.conversation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.StarredMessage
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.previewSummary
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class ChatSearch(
    val open: Boolean = false,
    val words: String = "",
    val results: List<Message> = emptyList(),
    val searching: Boolean = false,
    val error: String? = null,
)

/** Search, stars, pins and the chat lock for one chat. */
@HiltViewModel
class ChatToolsViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val messages: MessageRepository,
    private val locks: PrivacyLocks,
) : ViewModel() {
    val conversationId = ConversationId(checkNotNull(savedStateHandle.get<String>("conversationId")))
    private val _search = MutableStateFlow(ChatSearch())
    val search: StateFlow<ChatSearch> = _search
    val locked: StateFlow<Boolean> = locks.chats.map { conversationId.value in it }
        .stateIn(viewModelScope, SharingStarted.Eagerly, conversationId.value in locks.chats.value)
    private val _note = MutableStateFlow<String?>(null)
    val note: StateFlow<String?> = _note
    private var searching: Job? = null

    fun openSearch() = _search.update { ChatSearch(open = true) }

    fun closeSearch() {
        searching?.cancel()
        _search.value = ChatSearch()
    }

    fun find(words: String) {
        _search.update { it.copy(words = words, error = null) }
        searching?.cancel()
        if (words.trim().length < 2) {
            _search.update { it.copy(results = emptyList(), searching = false) }
            return
        }
        searching = viewModelScope.launch {
            delay(280)
            _search.update { it.copy(searching = true) }
            when (val found = messages.search(conversationId, words)) {
                is AppResult.Success -> _search.update { it.copy(results = found.value, searching = false) }
                is AppResult.Failure -> _search.update { it.copy(searching = false, error = found.error.toUserMessage()) }
            }
        }
    }

    fun star(message: Message) = viewModelScope.launch {
        val done = messages.star(conversationId, message.id, !message.starred)
        _note.value = when (done) {
            is AppResult.Failure -> done.error.toUserMessage()
            is AppResult.Success -> if (message.starred) "Removed from starred" else "Starred"
        }
    }

    fun pin(id: MessageId?) = viewModelScope.launch {
        val done = messages.pin(conversationId, id)
        if (done is AppResult.Failure) _note.value = done.error.toUserMessage()
    }

    fun setLocked(locked: Boolean) = locks.setChatLocked(conversationId, locked)

    fun noteShown() {
        _note.value = null
    }
}

@Composable
fun ChatSearchBar(search: ChatSearch, onWords: (String) -> Unit, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(onClick = onClose, shape = RoundedCornerShape(20.dp), color = colors.surfaceSubtle, modifier = Modifier.size(40.dp)) {
            Box(contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.Back, contentDescription = "Close search", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Surface(shape = RoundedCornerShape(22.dp), color = colors.surfaceSubtle, modifier = Modifier.weight(1f)) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (search.words.isEmpty()) {
                        Text("Search this chat", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                    BasicTextField(
                        value = search.words,
                        onValueChange = { onWords(it.take(100)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (search.searching) {
                    CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

/** Matches, newest first. A tap goes to the message. */
@Composable
fun ChatSearchResults(search: ChatSearch, myName: String, peerName: String, onPick: (Message) -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Surface(color = colors.background, modifier = modifier.fillMaxSize()) {
        when {
            search.words.trim().length < 2 -> Hint("Type at least two letters.")
            search.error != null -> Hint(search.error)
            search.results.isEmpty() && !search.searching -> Hint("Nothing found.")
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                items(search.results, key = { it.id.value }) { message ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onPick(message) }.padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (message.fromMe) myName else peerName, style = MaterialTheme.typography.labelMedium,
                                color = colors.accent, modifier = Modifier.weight(1f),
                            )
                            Text(message.sentAt.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        }
                        Text(
                            highlighted(message.content.previewSummary(), search.words.trim(), colors.textPrimary),
                            style = MaterialTheme.typography.bodyMedium, maxLines = 3, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) {
    Box(Modifier.fillMaxWidth().padding(28.dp), contentAlignment = Alignment.TopCenter) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = TalkoraTheme.colors.textSecondary)
    }
}

private fun highlighted(text: String, words: String, color: androidx.compose.ui.graphics.Color) = buildAnnotatedString {
    withStyle(SpanStyle(color = color)) {
        var from = 0
        while (words.isNotEmpty()) {
            val at = text.indexOf(words, from, ignoreCase = true)
            if (at < 0) break
            append(text.substring(from, at))
            withStyle(SpanStyle(fontWeight = FontWeight.Bold, background = color.copy(alpha = 0.12f))) { append(text.substring(at, at + words.length)) }
            from = at + words.length
        }
        append(text.substring(from))
    }
}

/** The pinned message, under the chat's name. */
@Composable
fun PinnedBar(text: String?, onOpen: () -> Unit, onUnpin: () -> Unit) {
    val colors = TalkoraTheme.colors
    AnimatedVisibility(text != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Surface(
            onClick = onOpen,
            color = colors.surfaceSubtle,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 6.dp),
        ) {
            Row(Modifier.padding(start = 14.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(TalkoraIcons.PinFilled, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Pinned message", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                    Text(text.orEmpty(), style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Surface(onClick = onUnpin, shape = RoundedCornerShape(16.dp), color = colors.surfaceSubtle, modifier = Modifier.size(36.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Unpin", tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

// --- Starred messages, from every chat -------------------------------------------------------------

@HiltViewModel
class StarredViewModel @Inject constructor(private val messages: MessageRepository) : ViewModel() {
    private val _items = MutableStateFlow<List<StarredMessage>?>(null)
    val items: StateFlow<List<StarredMessage>?> = _items
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    init {
        refresh()
    }

    fun refresh() = viewModelScope.launch {
        when (val found = messages.starred()) {
            is AppResult.Success -> _items.value = found.value
            is AppResult.Failure -> {
                _items.value = _items.value ?: emptyList()
                _error.value = found.error.toUserMessage()
            }
        }
    }

    fun unstar(item: StarredMessage) = viewModelScope.launch {
        if (messages.star(item.conversationId, item.message.id, false) is AppResult.Success) {
            _items.update { list -> list?.filterNot { it.message.id == item.message.id } }
        }
    }
}

@Composable
fun StarredScreen(vm: StarredViewModel, lockedChats: Set<String>, onBack: () -> Unit, onOpen: (ConversationId) -> Unit) {
    val colors = TalkoraTheme.colors
    val items by vm.items.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) { SubScreenTopBar(title = "Starred messages", onBack = onBack) }
        val shown = items?.filterNot { it.conversationId.value in lockedChats }
        when {
            shown == null -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
            }
            shown.isEmpty() -> TalkoraEmptyState(
                icon = TalkoraIcons.PinOutline,
                title = "No starred messages",
                subtitle = error ?: "Hold a message and tap Star to keep it here.",
            )
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                items(shown, key = { it.message.id.value }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(item.conversationId) }.padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    (if (item.message.fromMe) "You → " else "") + item.chatTitle.ifBlank { "Chat" },
                                    style = MaterialTheme.typography.labelMedium, color = colors.accent, modifier = Modifier.weight(1f),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(item.message.sentAt.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                            Text(
                                item.message.content.previewSummary(), style = MaterialTheme.typography.bodyMedium,
                                color = colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Surface(onClick = { vm.unstar(item) }, shape = RoundedCornerShape(18.dp), color = colors.surfaceSubtle, modifier = Modifier.size(36.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("★", color = colors.accent)
                            }
                        }
                    }
                    HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }
    }
}
