package com.talkora.ui.chats

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import com.talkora.ui.components.findActivity
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UpdateViewModel @Inject constructor(private val updates: AppUpdates) : ViewModel() {
    val available = updates.available
    val progress = updates.progress
    val pendingInstallIntent = updates.pendingInstallIntent

    /** False when this update can only be got from its web page. */
    fun get(update: AppUpdate): Boolean = updates.get(update)

    fun consumeInstallIntent() = updates.consumeInstallIntent()

    fun onInstallPermissionResult() = updates.onInstallPermissionResult()

    fun check() {
        viewModelScope.launch { updates.check() }
    }

    /** Null before the first "Check now"; then whether GitHub answered. */
    private val _checked = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    val checked = _checked
    private val _checking = kotlinx.coroutines.flow.MutableStateFlow(false)
    val checking = _checking

    fun checkNow() {
        if (_checking.value) return
        viewModelScope.launch {
            _checking.value = true
            _checked.value = updates.check(force = true)
            _checking.value = false
        }
    }

    fun later() = updates.later()
}

/** Launches Android's install or permission screen from the foreground Activity, and resumes install on return. */
@Composable
fun HandleInAppInstall(vm: UpdateViewModel) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val pendingIntent by vm.pendingInstallIntent.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(pendingIntent) {
        val intent = pendingIntent ?: return@LaunchedEffect
        vm.consumeInstallIntent()
        val activity = context.findActivity()
        runCatching {
            if (activity != null) {
                activity.startActivity(intent)
            } else {
                context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        vm.onInstallPermissionResult()
        onPauseOrDispose { }
    }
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
                        UpdateProgress.NeedsPermission -> "Allow Relay to install updates in Android settings, then come back here."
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
                                UpdateProgress.NeedsPermission -> "Allow"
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


/** Profile → App updates: this version, a "Check now" button, and the update with its download progress. */
@Composable
fun AppUpdatesScreen(vm: UpdateViewModel, onBack: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    val update by vm.available.collectAsStateWithLifecycle()
    val progress by vm.progress.collectAsStateWithLifecycle()
    val checked by vm.checked.collectAsStateWithLifecycle()
    val checking by vm.checking.collectAsStateWithLifecycle()
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    HandleInAppInstall(vm)
    androidx.compose.runtime.LaunchedEffect(Unit) { if (update == null) vm.checkNow() }
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding()) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
            androidx.compose.material3.IconButton(onClick = onBack) {
                androidx.compose.material3.Icon(com.talkora.ui.icons.TalkoraIcons.Back, contentDescription = "Back", tint = colors.textPrimary)
            }
            Text("App updates", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
        }
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceElevated, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("You have Relay $version", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                    Text(
                        when {
                            checking -> "Checking for a newer version…"
                            update != null -> "A newer version is ready below."
                            checked == false -> "Couldn't reach GitHub. Check your connection and try again."
                            checked == true -> "This is the newest Relay."
                            else -> "Relay looks for updates by itself every few hours."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (checked == false && !checking) colors.destructive else colors.textSecondary,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                        androidx.compose.material3.OutlinedButton(onClick = vm::checkNow, enabled = !checking, shape = CircleShape) {
                            Text(if (checking) "Checking…" else "Check now")
                        }
                    }
                }
            }
            UpdateCard(
                update = update,
                onUpdate = { if (!vm.get(it)) runCatching { uriHandler.openUri(it.downloadUrl) } },
                onLater = vm::later,
                progress = progress,
            )
            Text(
                "Updates download inside Relay from Relay's GitHub page. Relay checks that the file is Relay, newer, and signed with the same key before Android's install screen opens. Your chats stay.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}
