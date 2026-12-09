package com.talkora.ui.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppUpdate
import com.talkora.core.contracts.AppUpdates
import com.talkora.core.contracts.UpdateProgress
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UpdateViewModel @Inject constructor(private val updates: AppUpdates) : ViewModel() {
    val available = updates.available
    val progress = updates.progress

    /** False when this update can only be got from its web page. */
    fun get(update: AppUpdate): Boolean = updates.get(update)

    fun check() {
        viewModelScope.launch { updates.check() }
    }

    fun later() = updates.later()
}

/** What the card says under its title: the first line of the release notes, or how to get it. */
internal fun updateSummary(update: AppUpdate): String =
    update.notes.lineSequence().map { it.trim().removePrefix("-").removePrefix("*").trim() }.firstOrNull { it.isNotEmpty() }
        ?: "Tap Update to get it. Your chats stay."

@Composable
fun UpdateCard(
    update: AppUpdate?, onUpdate: (AppUpdate) -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier,
    progress: UpdateProgress = UpdateProgress.Idle,
) {
    val colors = TalkoraTheme.colors
    var last by remember { mutableStateOf(update) }
    if (update != null) last = update
    AnimatedVisibility(update != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val shown = update ?: last ?: return@AnimatedVisibility
        Surface(shape = RoundedCornerShape(20.dp), color = colors.accentSoft, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 8.dp)) {
                Text("Relay ${shown.version} is out", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                val busy = progress is UpdateProgress.Downloading || progress is UpdateProgress.Installing
                Text(
                    when (progress) {
                        is UpdateProgress.Downloading -> progress.fraction?.let { "Downloading… ${(it * 100).toInt()}%" } ?: "Downloading…"
                        UpdateProgress.Installing -> "Downloaded and checked. Tap Install on Android's screen. Your chats stay."
                        is UpdateProgress.Failed -> progress.message
                        UpdateProgress.Idle -> updateSummary(shown)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (progress is UpdateProgress.Failed) colors.destructive else colors.textSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 6.dp),
                )
                if (progress is UpdateProgress.Downloading) {
                    val fraction = progress.fraction
                    val track = colors.accent.copy(alpha = 0.18f)
                    if (fraction == null) {
                        androidx.compose.material3.LinearProgressIndicator(
                            color = colors.accent, trackColor = track,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 6.dp),
                        )
                    } else {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { fraction }, color = colors.accent, trackColor = track,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, end = 6.dp),
                        )
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End)) {
                    if (!busy) TextButton(onClick = onLater) { Text("Later", color = colors.textSecondary) }
                    Button(
                        onClick = { onUpdate(shown) },
                        enabled = progress !is UpdateProgress.Downloading,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    ) {
                        Text(
                            when (progress) {
                                is UpdateProgress.Downloading -> "Downloading"
                                UpdateProgress.Installing -> "Install"
                                is UpdateProgress.Failed -> "Try again"
                                UpdateProgress.Idle -> "Update"
                            },
                        )
                    }
                }
            }
        }
    }
}
