package com.talkora.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.ChatStorage
import com.talkora.core.contracts.ChatStorageManager
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.StorageKind
import com.talkora.ui.components.GroupedPage
import com.talkora.ui.components.IosCheck
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class StorageUiState(
    val loading: Boolean = true,
    val chats: List<ChatStorage> = emptyList(),
    val names: Map<ConversationId, ConversationSummary> = emptyMap(),
    val cacheBytes: Long = 0,
    /** What the last clear freed, shown under the total. */
    val note: String? = null,
) {
    val chatBytes: Long get() = chats.sumOf { it.total }
}

@HiltViewModel
class StorageViewModel @Inject constructor(
    private val storage: ChatStorageManager,
    conversations: ConversationRepository,
) : ViewModel() {
    private val usage = MutableStateFlow(StorageUiState())

    val state: StateFlow<StorageUiState> = combine(
        usage,
        conversations.observeInbox(archived = false),
        conversations.observeInbox(archived = true),
    ) { u, inbox, archived -> u.copy(names = (inbox + archived).associateBy { it.id }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StorageUiState())

    init {
        refresh()
    }

    private fun refresh(note: String? = null) {
        viewModelScope.launch {
            val chats = runCatching { storage.chats() }.getOrDefault(emptyList())
            val cache = runCatching { storage.cacheBytes() }.getOrDefault(0L)
            usage.update { it.copy(loading = false, chats = chats, cacheBytes = cache, note = note) }
        }
    }

    fun clear(chat: ConversationId, kinds: Set<StorageKind>) {
        if (kinds.isEmpty()) return
        viewModelScope.launch {
            val freed = runCatching { storage.clear(chat, kinds) }.getOrDefault(0L)
            refresh(if (freed > 0) "Freed ${storageSize(freed)}" else null)
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            val freed = runCatching { storage.clearCache() }.getOrDefault(0L)
            refresh(if (freed > 0) "Freed ${storageSize(freed)}" else null)
        }
    }
}

/** Storage: how much each chat's photos, videos, voice messages and files take up on this phone, and clearing them. */
@Composable
fun StorageScreen(onBack: () -> Unit, viewModel: StorageViewModel = hiltViewModel()) {
    val colors = TalkoraTheme.colors
    val state by viewModel.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<ChatStorage?>(null) }
    var clearingCache by remember { mutableStateOf(false) }

    GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        ) {
            SubScreenTopBar(title = "Storage & data", onBack = onBack)
            Spacer(Modifier.height(18.dp))
            if (state.loading) {
                Row(Modifier.fillMaxWidth().padding(top = 40.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
                return@Column
            }
            Text(
                storageSize(state.chatBytes + state.cacheBytes).ifEmpty { "0 KB" },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Text(
                "Used by Relay on this phone",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            state.note?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.online, modifier = Modifier.padding(horizontal = 4.dp))
            }
            Spacer(Modifier.height(18.dp))

            SettingsSectionCard(
                footer = "Profile photos, copies made for sharing and downloaded updates. Relay fetches them again when needed.",
            ) {
                SettingsRow(
                    icon = TalkoraIcons.Refresh,
                    title = "Clear cache",
                    value = storageSize(state.cacheBytes).ifEmpty { "0 KB" },
                    showChevron = false,
                    onClick = if (state.cacheBytes > 0) ({ clearingCache = true }) else null,
                )
            }
            Spacer(Modifier.height(18.dp))

            SettingsSectionCard(title = "Data and media") {
                DataSaverRow(showDivider = true)
                GallerySaveRow()
            }
            Spacer(Modifier.height(18.dp))

            SettingsSectionCard(
                title = "Chats",
                footer = if (state.chats.isEmpty()) null else "Tap a chat to choose what to clear.",
            ) {
                if (state.chats.isEmpty()) {
                    Text(
                        "No chat files on this phone yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(16.dp),
                    )
                }
                state.chats.forEachIndexed { index, chat ->
                    val summary = state.names[chat.conversationId]
                    StorageChatRow(chat = chat, summary = summary, onClick = { open = chat })
                    if (index < state.chats.lastIndex) HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 72.dp))
                }
            }
        }
    }

    open?.let { chat ->
        ClearChatDialog(
            chat = chat,
            title = state.names[chat.conversationId]?.title ?: "This chat",
            onDismiss = { open = null },
            onClear = { kinds ->
                open = null
                viewModel.clear(chat.conversationId, kinds)
            },
        )
    }

    if (clearingCache) {
        AlertDialog(
            onDismissRequest = { clearingCache = false },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(26.dp),
            title = { Text("Clear cache?", color = colors.textPrimary) },
            text = {
                Text(
                    "Frees ${storageSize(state.cacheBytes)}. Your chats and their files stay.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { clearingCache = false; viewModel.clearCache() }) {
                    Text("Clear", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { clearingCache = false }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }
}

@Composable
private fun StorageChatRow(chat: ChatStorage, summary: ConversationSummary?, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val name = summary?.title ?: "Deleted chat"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        TalkoraAvatar(name = name, photo = summary?.photo, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                breakdown(chat),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Text(storageSize(chat.total), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
    }
}

@Composable
private fun ClearChatDialog(
    chat: ChatStorage,
    title: String,
    onDismiss: () -> Unit,
    onClear: (Set<StorageKind>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val kinds = StorageKind.entries.filter { chat.bytes(it) > 0 }
    // Voice messages are small and hard to replace, so they start unticked.
    var picked by remember(chat) { mutableStateOf(kinds.filter { it != StorageKind.VOICE }.toSet().ifEmpty { kinds.toSet() }) }
    val freeing = picked.sumOf { chat.bytes(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(26.dp),
        title = { Text(title, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                kinds.forEach { kind ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { picked = if (kind in picked) picked - kind else picked + kind }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                    ) {
                        IosCheck(checked = kind in picked)
                        Spacer(Modifier.width(14.dp))
                        Text(kind.label, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
                        Text(storageSize(chat.bytes(kind)), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    "Messages stay in the chat. The files are deleted from this phone, and Relay's server may no longer " +
                        "have them, so some may not download again.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = picked.isNotEmpty(), onClick = { onClear(picked) }) {
                Text(
                    if (freeing > 0) "Clear ${storageSize(freeing)}" else "Clear",
                    color = if (picked.isNotEmpty()) colors.destructive else colors.textMuted,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = colors.textSecondary) }
        },
    )
}

private val StorageKind.label: String
    get() = when (this) {
        StorageKind.PHOTOS -> "Photos"
        StorageKind.VIDEOS -> "Videos"
        StorageKind.VOICE -> "Voice messages"
        StorageKind.FILES -> "Files"
    }

private fun breakdown(chat: ChatStorage): String =
    StorageKind.entries.filter { chat.bytes(it) > 0 }.joinToString(" · ") { "${it.label} ${storageSize(chat.bytes(it))}" }

internal fun storageSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${"%.0f".format(bytes / 1024.0)} KB"
    bytes < 1024L * 1024 * 1024 -> "${"%.1f".format(bytes / (1024.0 * 1024))} MB"
    else -> "${"%.1f".format(bytes / (1024.0 * 1024 * 1024))} GB"
}
