package com.talkora.ui.calls

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.CallOutcome
import com.talkora.core.contracts.CallRecord
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.TalkoraFilterPill
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.formatDurationSeconds
import com.talkora.ui.components.label
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

@Composable
fun CallHistoryScreen(
    uiState: CallHistoryUiState,
    onSelectFilter: (CallHistoryFilter) -> Unit,
    onCallUser: (UserId, video: Boolean) -> Unit,
    onNewCallClick: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Calls",
                style = MaterialTheme.typography.headlineLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Plus,
                contentDescription = "New call",
                onClick = onNewCallClick,
            )
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
        ) {
            items(CallHistoryFilter.entries, key = { it.name }) { f ->
                TalkoraFilterPill(
                    label = f.label,
                    selected = uiState.filter == f,
                    badgeCount = if (f == CallHistoryFilter.MISSED) uiState.missedCount else 0,
                    onClick = { onSelectFilter(f) },
                )
            }
        }

        if (uiState.error != null) {
            TalkoraErrorBanner(
                message = uiState.error,
                onDismiss = onDismissError,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (uiState.records.isEmpty()) {
            TalkoraEmptyState(
                icon = TalkoraIcons.Phone,
                title = if (uiState.filter == CallHistoryFilter.MISSED) "No missed calls" else "No recent calls",
                subtitle = if (uiState.filter == CallHistoryFilter.MISSED) {
                    "You haven't missed any calls."
                } else {
                    "Start an audio or video call from any conversation."
                },
                actionLabel = if (uiState.filter == CallHistoryFilter.ALL) "Start a call" else null,
                onAction = if (uiState.filter == CallHistoryFilter.ALL) onNewCallClick else null,
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp),
            ) {
                items(uiState.records, key = { it.id.value }) { record ->
                    CallHistoryRow(
                        record = record,
                        onAudioCall = { onCallUser(record.peer.id, false) },
                        onVideoCall = { onCallUser(record.peer.id, true) },
                    )
                }
            }
        }
    }
}

@Composable
private fun CallHistoryRow(
    record: CallRecord,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val missed = record.outcome == CallOutcome.MISSED || record.outcome == CallOutcome.DECLINED

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TalkoraAvatar(
            name = record.peer.displayName,
            photo = record.peer.photo,
            size = 52.dp,
        )
        Spacer(Modifier.width(13.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = record.peer.displayName,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (missed) colors.destructive else colors.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = if (record.outgoing) TalkoraIcons.CallOutgoing else TalkoraIcons.CallIncoming,
                    contentDescription = null,
                    tint = if (missed) colors.destructive else colors.online,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = buildString {
                        append(record.outcome.label(record.outgoing))
                        if (record.durationSeconds > 0) {
                            append(" · ")
                            append(formatDurationSeconds(record.durationSeconds))
                        }
                        append(" · ")
                        append(record.startedAt.formatChatListTime())
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SoftCircleIconButton(
                icon = TalkoraIcons.Phone,
                contentDescription = "Audio call ${record.peer.displayName}",
                onClick = onAudioCall,
                size = 38.dp,
                iconSize = 18.dp,
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Video,
                contentDescription = "Video call ${record.peer.displayName}",
                onClick = onVideoCall,
                size = 38.dp,
                iconSize = 18.dp,
            )
        }
    }
}
