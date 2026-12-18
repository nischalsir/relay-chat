package com.talkora.ui.conversation

import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.Color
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
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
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
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), conversationId.value in locks.chats.value)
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

    fun info(message: Message, done: (com.talkora.core.contracts.MessageInfo?) -> Unit) = viewModelScope.launch {
        when (val found = messages.info(conversationId, message.id)) {
            is AppResult.Success -> done(found.value)
            is AppResult.Failure -> { _note.value = found.error.toUserMessage(); done(null) }
        }
    }

    private val _scheduled = MutableStateFlow<List<com.talkora.core.contracts.ScheduledMessage>>(emptyList())
    val scheduled: StateFlow<List<com.talkora.core.contracts.ScheduledMessage>> = _scheduled
    private val _scheduling = MutableStateFlow(false)
    val scheduling: StateFlow<Boolean> = _scheduling

    fun refreshScheduled() = viewModelScope.launch {
        (messages.scheduled(conversationId) as? AppResult.Success)?.let { _scheduled.value = it.value }
    }

    fun schedule(text: String, at: java.time.Instant, done: () -> Unit) {
        if (_scheduling.value) return
        _scheduling.value = true
        viewModelScope.launch {
            try {
                when (val res = messages.schedule(conversationId, text, at)) {
                    is AppResult.Success -> {
                        done()
                        _note.value = "Scheduled for " + at.atZone(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a"))
                        refreshScheduled()
                    }
                    is AppResult.Failure -> _note.value = res.error.toUserMessage()
                }
            } finally {
                _scheduling.value = false
            }
        }
    }

    fun cancelScheduled(id: MessageId) = viewModelScope.launch {
        messages.cancelScheduled(conversationId, id)
        refreshScheduled()
    }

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
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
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
            search.results.isEmpty() && search.searching -> com.talkora.ui.components.SearchResultsSkeleton(rows = 5, modifier = Modifier.padding(top = 8.dp))
            search.results.isEmpty() && !search.searching -> Hint("Nothing found.")
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                items(search.results, key = { it.id.value }) { message ->
                    Column(
                        Modifier.fillMaxWidth().clickable { onPick(message) }.padding(horizontal = 20.dp, vertical = 12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (message.fromMe) myName else message.senderName?.ifBlank { null } ?: peerName,
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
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

internal fun highlighted(text: String, words: String, color: androidx.compose.ui.graphics.Color) = buildAnnotatedString {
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
                Surface(onClick = onUnpin, shape = RoundedCornerShape(20.dp), color = colors.surfaceSubtle, modifier = Modifier.size(40.dp)) {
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
        when (val res = messages.star(item.conversationId, item.message.id, false)) {
            is AppResult.Success -> _items.update { list -> list?.filterNot { it.message.id == item.message.id } }
            is AppResult.Failure -> _error.value = res.error.toUserMessage()
        }
    }
}

@Composable
fun StarredScreen(vm: StarredViewModel, lockedChats: Set<String>, onBack: () -> Unit, onOpen: (ConversationId) -> Unit) {
    val colors = TalkoraTheme.colors
    val items by vm.items.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) { SubScreenTopBar(title = "Starred messages", onBack = onBack) }
        val shown = items?.filterNot { it.conversationId.value in lockedChats }
        when {
            shown == null -> com.talkora.ui.components.SearchResultsSkeleton(rows = 6, modifier = Modifier.padding(top = 8.dp))
            shown.isEmpty() -> TalkoraEmptyState(
                icon = TalkoraIcons.Star,
                title = "No starred messages",
                subtitle = error ?: "Hold a message and tap Star to keep it here.",
            )
            else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                items(shown, key = { it.message.id.value }) { item ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(item.conversationId) }.padding(horizontal = 16.dp, vertical = 10.dp).heightIn(min = 44.dp),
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
                        Surface(
                            onClick = { vm.unstar(item) }, shape = RoundedCornerShape(20.dp), color = colors.surfaceSubtle,
                            modifier = Modifier.size(40.dp).semantics { contentDescription = "Unstar" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text("★", color = colors.accent, modifier = Modifier.clearAndSetSemantics { })
                            }
                        }
                    }
                    HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 20.dp))
                }
            }
        }
    }
}

private val infoFormat = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a")

@Composable
fun MessageInfoDialog(info: com.talkora.core.contracts.MessageInfo, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    fun at(time: java.time.Instant?) = time?.atZone(java.time.ZoneId.systemDefault())?.format(infoFormat) ?: "Not yet"
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text("Message info", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                listOf("Sent" to info.sentAt, "Delivered" to info.deliveredAt, "Read" to info.readAt).forEach { (label, time) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.width(92.dp))
                        Text(at(time), style = MaterialTheme.typography.bodyMedium, color = if (time == null) colors.textSecondary else colors.textPrimary)
                    }
                }
                if (info.readAt == null) {
                    Text("Read shows only if they share read receipts.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) } },
    )
}

/** Picks a day and a time for a message to go out. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ScheduleDialog(
    onDismiss: () -> Unit,
    busy: Boolean = false,
    dateTitle: String = "Send on",
    timeTitle: String = "Send at",
    confirm: String = "Schedule",
    onSchedule: (java.time.Instant) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val zone = java.time.ZoneId.systemDefault()
    val start = remember { java.time.ZonedDateTime.now(zone).plusHours(1).withMinute(0).withSecond(0).withNano(0) }
    var choosingTime by remember { androidx.compose.runtime.mutableStateOf(false) }
    var timeError by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var submitted by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(busy, submitted) {
        if (submitted && !busy) {
            delay(300)
            if (!busy) submitted = false
        }
    }
    val inFlight = busy || submitted
    val dateState = androidx.compose.material3.rememberDatePickerState(
        initialSelectedDateMillis = start.toLocalDate().atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(),
        selectableDates = object : androidx.compose.material3.SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) =
                java.time.Instant.ofEpochMilli(utcTimeMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate() >= java.time.LocalDate.now(zone)
        },
    )
    val timeState = androidx.compose.material3.rememberTimePickerState(start.hour, start.minute, false)
    val pickerColors = androidx.compose.material3.DatePickerDefaults.colors(
        containerColor = colors.surfaceElevated,
        titleContentColor = colors.textPrimary,
        headlineContentColor = colors.textPrimary,
        weekdayContentColor = colors.textSecondary,
        subheadContentColor = colors.textSecondary,
        navigationContentColor = colors.textPrimary,
        yearContentColor = colors.textPrimary,
        currentYearContentColor = colors.accent,
        selectedYearContentColor = colors.onAccent,
        selectedYearContainerColor = colors.accent,
        dayContentColor = colors.textPrimary,
        disabledDayContentColor = colors.textSecondary.copy(alpha = 0.4f),
        selectedDayContentColor = colors.onAccent,
        selectedDayContainerColor = colors.accent,
        todayContentColor = colors.accent,
        todayDateBorderColor = colors.accent,
        dividerColor = colors.divider,
    )
    if (!choosingTime) {
        androidx.compose.material3.DatePickerDialog(
            onDismissRequest = onDismiss,
            colors = pickerColors,
            confirmButton = { androidx.compose.material3.TextButton(onClick = { timeError = null; choosingTime = true }) { Text("Next", color = colors.accent) } },
            dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) } },
        ) {
            androidx.compose.material3.DatePicker(
                state = dateState,
                colors = pickerColors,
                title = { Text(dateTitle, color = colors.textPrimary, modifier = Modifier.padding(start = 24.dp, top = 16.dp)) },
            )
        }
    } else {
        androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = colors.surfaceElevated,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        timeTitle,
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                    )
                    androidx.compose.material3.TimePicker(
                        state = timeState,
                        colors = androidx.compose.material3.TimePickerDefaults.colors(
                            clockDialColor = colors.surfaceSubtle,
                            selectorColor = colors.accent,
                            containerColor = colors.surfaceElevated,
                            periodSelectorBorderColor = colors.surfaceBorder,
                            periodSelectorSelectedContainerColor = colors.accentSoft,
                            periodSelectorUnselectedContainerColor = colors.surfaceSubtle,
                            periodSelectorSelectedContentColor = colors.accent,
                            periodSelectorUnselectedContentColor = colors.textSecondary,
                            timeSelectorSelectedContainerColor = colors.accentSoft,
                            timeSelectorUnselectedContainerColor = colors.surfaceSubtle,
                            timeSelectorSelectedContentColor = colors.accent,
                            timeSelectorUnselectedContentColor = colors.textPrimary,
                            clockDialSelectedContentColor = colors.onAccent,
                            clockDialUnselectedContentColor = colors.textPrimary,
                        ),
                    )
                    timeError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.destructive,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        androidx.compose.material3.TextButton(
                            enabled = !inFlight,
                            onClick = { timeError = null; choosingTime = false },
                        ) {
                            Text("Back", color = colors.textSecondary)
                        }
                        androidx.compose.material3.TextButton(
                            enabled = !inFlight,
                            onClick = {
                                if (inFlight) return@TextButton
                                val day = dateState.selectedDateMillis?.let {
                                    java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                                } ?: start.toLocalDate()
                                val chosen = day.atTime(timeState.hour, timeState.minute).atZone(zone).toInstant()
                                if (!chosen.isAfter(java.time.Instant.now())) {
                                    timeError = "Choose a time in the future."
                                } else {
                                    submitted = true
                                    onSchedule(chosen)
                                }
                            },
                        ) {
                            Text(confirm, color = colors.accent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** Messages waiting for their time, each with a way to stop it. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ScheduledSheet(items: List<com.talkora.core.contracts.ScheduledMessage>, onCancel: (MessageId) -> Unit, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = onDismiss, containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 28.dp)) {
            Text("Scheduled messages", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            if (items.isEmpty()) {
                Text("Nothing waiting.", color = colors.textSecondary, modifier = Modifier.padding(24.dp))
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(items, key = { it.id.value }) { item ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.sendAt.atZone(java.time.ZoneId.systemDefault()).format(infoFormat) + (item.failed?.let { "  \u00B7 could not send" } ?: ""),
                                    style = MaterialTheme.typography.labelMedium, color = if (item.failed != null) colors.destructive else colors.accent,
                                )
                                Text(item.text, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                            androidx.compose.material3.TextButton(onClick = { onCancel(item.id) }) { Text("Cancel", color = colors.destructive) }
                        }
                    }
                }
            }
        }
    }
    }
}

/** The preview that will go with the message being typed. */
@Composable
fun LinkPreviewDraft(preview: com.talkora.core.contracts.LinkPreview, onRemove: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceSubtle,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            (preview.localImage ?: preview.image)?.let {
                coil3.compose.AsyncImage(
                    model = it,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
                Spacer(Modifier.width(10.dp))
            }
            Column(Modifier.weight(1f)) {
                preview.site?.takeIf { it.isNotBlank() }?.let { site ->
                    Text(
                        text = site,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = preview.title ?: preview.site ?: preview.url,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                preview.description?.takeIf { it.isNotBlank() }?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(onClick = onRemove, shape = RoundedCornerShape(20.dp), color = Color.Transparent, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Close, contentDescription = "Remove preview", tint = colors.textSecondary, modifier = Modifier.size(16.dp)) }
            }
        }
    }
}

/** Shimmer skeleton shown briefly in the composer while fetching Open Graph / oEmbed metadata for a typed link. */
@Composable
fun LinkPreviewLoadingBar(onCancel: () -> Unit) {
    val colors = TalkoraTheme.colors
    val brush = com.talkora.ui.components.rememberShimmerBrush()
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceSubtle,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.talkora.ui.components.SkeletonBox(
                modifier = Modifier.size(48.dp),
                shape = RoundedCornerShape(10.dp),
                brush = brush,
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                com.talkora.ui.components.SkeletonBox(
                    modifier = Modifier.fillMaxWidth(0.35f).height(10.dp),
                    shape = RoundedCornerShape(5.dp),
                    brush = brush,
                )
                Spacer(Modifier.height(6.dp))
                com.talkora.ui.components.SkeletonBox(
                    modifier = Modifier.fillMaxWidth(0.72f).height(13.dp),
                    shape = RoundedCornerShape(6.dp),
                    brush = brush,
                )
            }
            Surface(onClick = onCancel, shape = RoundedCornerShape(20.dp), color = Color.Transparent, modifier = Modifier.size(40.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Close, contentDescription = "Cancel preview", tint = colors.textSecondary, modifier = Modifier.size(15.dp)) }
            }
        }
    }
}
