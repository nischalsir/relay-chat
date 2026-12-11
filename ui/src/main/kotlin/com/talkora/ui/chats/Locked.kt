package com.talkora.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppLockSetting
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.ui.components.LockedCover
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.UnreadCountBadge
import com.talkora.ui.components.formatLastMessagePreview
import com.talkora.ui.components.unlockWithPhone
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class LocksViewModel @Inject constructor(private val locks: PrivacyLocks) : ViewModel() {
    val app: StateFlow<AppLockSetting> = locks.app
    val lockedChats: StateFlow<Set<String>> = locks.chats
    fun setApp(setting: AppLockSetting) = locks.setApp(setting)
}

@HiltViewModel
class LockedChatsViewModel @Inject constructor(conversations: ConversationRepository, locks: PrivacyLocks) : ViewModel() {
    val chats: StateFlow<List<ConversationSummary>> = combine(
        conversations.observeInbox(archived = false),
        conversations.observeInbox(archived = true),
        locks.chats,
    ) { active, archived, locked ->
        (active + archived)
            .filter { it.id.value in locked }
            .sortedByDescending { it.lastMessage?.sentAt ?: java.time.Instant.EPOCH }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@Composable
fun LockedBanner(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        interactionSource = interaction,
        shape = RoundedCornerShape(22.dp),
        color = colors.surfaceSubtle,
        modifier = modifier.fillMaxWidth().pressScale(interaction, 0.97f),
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Text("Locked chats", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text("$count", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        }
    }
}

@Composable
fun LockedChatsScreen(vm: LockedChatsViewModel, onBack: () -> Unit, onOpen: (ConversationId) -> Unit) {
    val colors = TalkoraTheme.colors
    val chats by vm.chats.collectAsStateWithLifecycle()
    val chatsOpen by AppLockState.chatsOpen.collectAsStateWithLifecycle()
    if (!chatsOpen) {
        LockedCover("Locked chats", "Unlock to see your locked chats.", onUnlocked = { AppLockState.chatsOpen.value = true })
        return
    }
    com.talkora.ui.components.GroupedPage {
        Column(Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding()) {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) { SubScreenTopBar(title = "Locked chats", onBack = onBack) }
            if (chats.isEmpty()) {
                TalkoraEmptyState(
                    icon = TalkoraIcons.Lock,
                    title = "No locked chats",
                    subtitle = "Open a chat, tap ⋯ and choose Lock chat.",
                )
                return@Column
            }
            Text(
                "Their notifications only say “New message”.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
            )
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                items(chats, key = { it.id.value }) { chat ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(chat.id) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TalkoraAvatar(name = chat.title, photo = chat.photo, size = 52.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chat.title, style = MaterialTheme.typography.bodyLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            chat.lastMessage?.let {
                                Text(
                                    formatLastMessagePreview(it.kind, it.text), style = MaterialTheme.typography.bodyMedium,
                                    color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (chat.unreadCount > 0) UnreadCountBadge(chat.unreadCount)
                    }
                }
            }
        }
    }
}

/** In Privacy: a fingerprint to open Talkora. */
@Composable
fun AppLockSection(vm: LocksViewModel) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val setting by vm.app.collectAsStateWithLifecycle()
    SettingsSectionCard(title = "App lock") {
        SettingsToggleRow(
            icon = TalkoraIcons.Lock,
            title = "Fingerprint lock",
            subtitle = "Ask for your fingerprint, face or PIN to open Relay",
            checked = setting.enabled,
            onCheckedChange = { on ->
                unlockWithPhone(context, if (on) "Turn on app lock" else "Turn off app lock") { why ->
                    if (why == null) vm.setApp(setting.copy(enabled = on))
                    else if (why.isNotBlank()) android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
                }
            },
            showDivider = setting.enabled,
        )
        if (setting.enabled) {
            listOf(0L to "Immediately", 60_000L to "After 1 minute", 30 * 60_000L to "After 30 minutes").forEachIndexed { i, (ms, label) ->
                SettingsRow(
                    icon = if (setting.afterMs == ms) TalkoraIcons.Check else TalkoraIcons.Clock,
                    title = label,
                    subtitle = if (setting.afterMs == ms) "Chosen" else null,
                    showChevron = false,
                    showDivider = i < 2,
                    onClick = { vm.setApp(setting.copy(afterMs = ms)) },
                )
            }
        }
    }
    Text(
        "Calls still ring and can be answered while Relay is locked.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.textSecondary,
        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    )
}
