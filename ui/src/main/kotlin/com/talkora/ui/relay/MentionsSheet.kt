package com.talkora.ui.relay

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Mention
import com.talkora.core.contracts.MessageRepository
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class MentionsViewModel @Inject constructor(
    private val messages: MessageRepository,
) : ViewModel() {
    /** Null while loading. */
    var mentions by mutableStateOf<List<Mention>?>(null)
        private set

    suspend fun load() {
        mentions = (messages.mentionsOfMe() as? AppResult.Success)?.value.orEmpty()
    }
}

/** Verified perk: every message on this phone where a friend wrote my @username, newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MentionsSheet(onDismiss: () -> Unit) {
    val vm: MentionsViewModel = hiltViewModel()
    val colors = TalkoraTheme.colors
    LaunchedEffect(Unit) { vm.load() }
    val list = vm.mentions
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text("Your mentions", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(
                "Messages where friends wrote your @username, including story mentions.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(12.dp))
            when {
                list == null -> com.talkora.ui.components.SearchResultsSkeleton(rows = 4, avatarSize = 42.dp)
                list.isEmpty() -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text("No mentions yet.", color = colors.textSecondary)
                }
                else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(list, key = { it.message.value }) { m ->
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (m.senderName == m.chatTitle) m.senderName else "${m.senderName} · ${m.chatTitle}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(m.sentAt.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            }
                            Text(com.talkora.ui.conversation.StoryReplyCodec.displayBody(m.text), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    }
}
