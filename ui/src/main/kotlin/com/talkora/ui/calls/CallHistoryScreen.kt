package com.talkora.ui.calls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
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
    onOpenChat: (UserId) -> Unit = {},
    onNewCallClick: () -> Unit,
    onDismissError: () -> Unit,
    onDelete: (Set<com.talkora.core.contracts.CallId>?) -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    // Long-press picks a call; taps then add or remove more.
    var selected by remember { mutableStateOf(emptySet<com.talkora.core.contracts.CallId>()) }
    var asking by remember { mutableStateOf<Set<com.talkora.core.contracts.CallId>?>(null) }
    var askingAll by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    // Calls that have gone (deleted, or a new list) are no longer picked.
    LaunchedEffect(uiState.records) { selected = selected.filterTo(mutableSetOf()) { id -> uiState.records.any { it.id == id } } }
    androidx.activity.compose.BackHandler(enabled = selected.isNotEmpty()) { selected = emptySet() }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding(),
    ) {
        if (selected.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 16.dp, top = 14.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SoftCircleIconButton(icon = TalkoraIcons.Close, contentDescription = "Cancel selection", onClick = { selected = emptySet() })
                Spacer(Modifier.width(12.dp))
                Text(
                    text = "${selected.size} selected",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { selected = uiState.records.map { it.id }.toSet() }) {
                    Text("All", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
                SoftCircleIconButton(icon = TalkoraIcons.Trash, contentDescription = "Delete selected calls", onClick = { asking = selected })
            }
        } else androidx.compose.foundation.layout.Box(
            // The kit's bar: a glass button either side, the title in the middle.
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)
                .height(44.dp),
        ) {
            if (uiState.records.isNotEmpty()) {
                androidx.compose.foundation.layout.Box(Modifier.align(Alignment.CenterStart)) {
                    SoftCircleIconButton(icon = TalkoraIcons.MoreHorizontal, contentDescription = "More options", onClick = { menu = true })
                    DropdownMenu(
                        expanded = menu, onDismissRequest = { menu = false }, containerColor = colors.surfaceElevated,
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
                    ) {
                        DropdownMenuItem(
                            text = { Text("Select calls", color = colors.textPrimary) },
                            onClick = { menu = false; uiState.records.firstOrNull()?.let { selected = setOf(it.id) } },
                        )
                        DropdownMenuItem(
                            text = { Text("Clear call history", color = colors.destructive) },
                            onClick = { menu = false; askingAll = true },
                        )
                    }
                }
            }
            Text(
                text = "Calls",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.align(Alignment.Center),
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Plus,
                contentDescription = "New call",
                onClick = onNewCallClick,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }

        com.talkora.ui.components.GlassFolderTabs(
            tabs = CallHistoryFilter.entries.map {
                com.talkora.ui.components.FolderTab(it.name, it.label, if (it == CallHistoryFilter.MISSED) uiState.missedCount else 0)
            },
            selectedKey = uiState.filter.name,
            onSelect = { onSelectFilter(CallHistoryFilter.valueOf(it.key)) },
            equalWidth = true,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp),
        )

        if (uiState.error != null) {
            TalkoraErrorBanner(
                message = uiState.error,
                onDismiss = onDismissError,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        if (uiState.loading && uiState.records.isEmpty()) {
            com.talkora.ui.components.TalkoraLoadingListSkeleton(rows = 7, trailingIcon = true)
        } else if (uiState.records.isEmpty()) {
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
                contentPadding = PaddingValues(
                    top = 4.dp,
                    bottom = 132.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
            ) {
                items(uiState.records, key = { it.id.value }) { record ->
                    val on = record.id in selected
                    CallHistoryRow(
                        record = record,
                        selected = on,
                        selecting = selected.isNotEmpty(),
                        onClick = {
                            if (selected.isNotEmpty()) selected = if (on) selected - record.id else selected + record.id
                            else onOpenChat(record.peer.id)
                        },
                        onLongClick = { selected = if (on) selected - record.id else selected + record.id },
                        onAudioCall = { onCallUser(record.peer.id, false) },
                        onVideoCall = { onCallUser(record.peer.id, true) },
                    )
                }
            }
        }
    }
    asking?.let { ids ->
        AlertDialog(
            onDismissRequest = { asking = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (ids.size == 1) "Delete this call?" else "Delete ${ids.size} calls?", color = colors.textPrimary) },
            text = { Text("They leave your call history only. The calls shown in your chats stay.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { onDelete(ids); asking = null; selected = emptySet() }) {
                    Text("Delete", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { asking = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    if (askingAll) {
        AlertDialog(
            onDismissRequest = { askingAll = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Clear call history?", color = colors.textPrimary) },
            text = { Text("Every call leaves your call history. The calls shown in your chats stay, and so does the other person\u2019s history.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { onDelete(null); askingAll = false }) {
                    Text("Clear", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { askingAll = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun CallHistoryRow(
    record: CallRecord,
    selected: Boolean,
    selecting: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAudioCall: () -> Unit,
    onVideoCall: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val missed = !record.outgoing && (record.outcome == CallOutcome.MISSED || record.outcome == CallOutcome.DECLINED)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.accent.copy(alpha = 0.12f) else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onLongClickLabel = "Select")
            .semantics { this.selected = selected }
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.foundation.layout.Box {
            TalkoraAvatar(
                name = record.peer.displayName,
                photo = record.peer.photo,
                size = 52.dp,
            )
            if (selected) {
                androidx.compose.foundation.layout.Box(
                    Modifier.align(Alignment.BottomEnd).size(22.dp).clip(CircleShape).background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) { Icon(TalkoraIcons.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(14.dp)) }
            }
        }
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
        if (!selecting) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
