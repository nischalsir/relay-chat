package com.talkora.ui.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.BackupOffer
import com.talkora.core.contracts.BackupStatus
import com.talkora.core.contracts.ChatBackups
import com.talkora.core.contracts.RestoreOutcome
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.formatFileSize
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject

@HiltViewModel
class BackupViewModel @Inject constructor(private val backups: ChatBackups) : ViewModel() {
    val status = backups.status
    val offer = backups.offer
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    /** A line to show once: what happened, or what went wrong. */
    private val _note = MutableStateFlow<String?>(null)
    val note = _note.asStateFlow()

    fun refresh() {
        viewModelScope.launch { backups.refresh() }
    }

    private fun run(done: String?, block: suspend () -> AppResult<*>) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            _note.value = when (val result = block()) {
                is AppResult.Success -> done
                is AppResult.Failure -> result.error.toUserMessage()
            }
            _busy.value = false
        }
    }

    fun turnOn(pin: String) = run("Backup is on.") { backups.turnOn(pin) }
    fun changePin(pin: String) = run("PIN changed.") { backups.changePin(pin) }
    fun backUpNow() = run("Backed up.") { backups.backUpNow() }
    fun turnOff() = run("Backup is off, and deleted.") { backups.turnOff() }
    fun notNow() = backups.notNow()
    fun clearNote() {
        _note.value = null
    }

    /** Restores, then says how it went in [onDone]: null when it worked. */
    fun restore(pin: String, onDone: (RestoreOutcome?) -> Unit) {
        if (_busy.value) return
        viewModelScope.launch {
            _busy.value = true
            when (val result = backups.restore(pin)) {
                is AppResult.Success -> {
                    val outcome = result.value
                    if (outcome is RestoreOutcome.Restored) _note.value = restoredNote(outcome.messages)
                    onDone(outcome)
                }
                is AppResult.Failure -> {
                    _note.value = result.error.toUserMessage()
                    onDone(null)
                }
            }
            _busy.value = false
        }
    }
}

internal fun restoredNote(messages: Int) = when (messages) {
    0 -> "Backup restored."
    1 -> "Restored 1 message."
    else -> "Restored $messages messages."
}

/** PINs people guess first: one digit six times, or a run like 123456. */
internal fun weakPin(pin: String): Boolean {
    if (pin.toSet().size == 1) return true
    val steps = pin.zipWithNext { a, b -> b - a }.toSet()
    return steps == setOf(1) || steps == setOf(-1)
}

/** "Today, 14:02", "Yesterday, 09:30" or "3 Dec, 09:30". */
internal fun backupTime(at: Instant, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val day = at.atZone(zone).toLocalDate()
    val today = now.atZone(zone).toLocalDate()
    val time = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).format(at.atZone(zone))
    return when (ChronoUnit.DAYS.between(day, today)) {
        0L -> "Today, $time"
        1L -> "Yesterday, $time"
        else -> DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.getDefault()).format(at.atZone(zone))
    }
}

internal fun backupSummary(status: BackupStatus, now: Instant = Instant.now()): String = when {
    status.running -> "Backing up…"
    status.lastMadeAt == null -> "Not backed up yet"
    else -> backupTime(status.lastMadeAt!!, now) + (status.sizeBytes?.let { " · ${formatFileSize(it)}" } ?: "")
}

@Composable
fun BackupScreen(
    status: BackupStatus,
    busy: Boolean,
    note: String?,
    onBack: () -> Unit,
    onTurnOn: (String) -> Unit,
    onChangePin: (String) -> Unit,
    onBackUpNow: () -> Unit,
    onTurnOff: () -> Unit,
    onClearNote: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var asking by remember { mutableStateOf<PinPurpose?>(null) }
    var confirmOff by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Chat backup", onBack = onBack)
        Spacer(Modifier.height(18.dp))
        Text(
            "Your messages are end-to-end encrypted, so a new phone can't read old ones. A backup lets it: " +
                "Relay saves your messages, locked with a 6-digit PIN, and a new phone restores them after you sign in.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(18.dp))

        if (!status.on) {
            PrimaryPillButton(text = "Turn on backup", onClick = { asking = PinPurpose.TurnOn }, loading = busy, enabled = !busy)
        } else {
            SettingsSectionCard(title = "Backup") {
                SettingsRow(
                    icon = TalkoraIcons.Refresh,
                    title = if (status.running) "Backing up…" else "Back up now",
                    subtitle = "Last: " + backupSummary(status),
                    onClick = { if (!busy && !status.running) onBackUpNow() },
                    showChevron = false,
                    showDivider = true,
                )
                SettingsRow(
                    icon = TalkoraIcons.Lock,
                    title = "Change PIN",
                    subtitle = "The backup stays; only the PIN changes",
                    onClick = { if (!busy) asking = PinPurpose.Change },
                    showDivider = true,
                )
                SettingsRow(
                    icon = TalkoraIcons.Trash,
                    title = "Turn off and delete backup",
                    destructive = true,
                    showChevron = false,
                    onClick = { if (!busy) confirmOff = true },
                )
            }
        }

        AnimatedVisibility(note != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Text(
                note.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textPrimary,
                modifier = Modifier.padding(top = 14.dp),
            )
        }

        Spacer(Modifier.height(22.dp))
        SettingsSectionCard(title = "Good to know") {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "Backs up once a day on Wi-Fi while your phone charges, and when you tap Back up now.",
                    "Messages only. Photos, videos and files aren't in the backup.",
                    "Disappearing and view-once messages are never backed up.",
                    "If you forget the PIN, the backup can't be opened. After 10 wrong PINs in a row it is deleted.",
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
            }
        }
    }

    asking?.let { purpose ->
        NewPinDialog(
            title = if (purpose == PinPurpose.TurnOn) "Choose a backup PIN" else "Choose a new PIN",
            onDone = { pin ->
                asking = null
                onClearNote()
                if (purpose == PinPurpose.TurnOn) onTurnOn(pin) else onChangePin(pin)
            },
            onCancel = { asking = null },
        )
    }

    if (confirmOff) {
        AlertDialog(
            onDismissRequest = { confirmOff = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Turn off backup?", color = colors.textPrimary) },
            text = {
                Text(
                    "Your backup is deleted from Relay. Messages on this phone stay, but a new phone won't be able to read old ones.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmOff = false; onClearNote(); onTurnOff() }) {
                    Text("Turn off", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmOff = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

private enum class PinPurpose { TurnOn, Change }

/** Asks for a PIN twice. */
@Composable
private fun NewPinDialog(title: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    val colors = TalkoraTheme.colors
    var first by remember { mutableStateOf<String?>(null) }
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }

    fun next() {
        val chosen = first
        when {
            !ChatBackups.isPin(pin) -> problem = "Enter 6 digits."
            chosen == null && weakPin(pin) -> problem = "That PIN is easy to guess. Try another."
            chosen == null -> { first = pin; pin = ""; problem = null }
            chosen != pin -> { first = null; pin = ""; problem = "The PINs didn't match. Start again." }
            else -> onDone(pin)
        }
    }

    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = colors.surfaceElevated,
        title = { Text(if (first == null) title else "Enter it again", color = colors.textPrimary) },
        text = {
            Column {
                Text(
                    if (first == null) "You'll need it to restore your messages on a new phone. Relay can't recover it."
                    else "To be sure it's right.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(14.dp))
                PinField(pin, { pin = it; problem = null }, problem)
            }
        },
        confirmButton = {
            TextButton(onClick = ::next, enabled = pin.length == ChatBackups.PIN_LENGTH) {
                Text(if (first == null) "Next" else "Done", color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = colors.textSecondary) } },
    )
}

@Composable
private fun PinField(pin: String, onChange: (String) -> Unit, problem: String?) {
    SoftPillTextField(
        value = pin,
        onValueChange = { typed -> onChange(typed.filter(Char::isDigit).take(ChatBackups.PIN_LENGTH)) },
        placeholder = "6-digit PIN",
        isError = problem != null,
        supportingText = problem,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
}

/** On the chat list after signing in on a phone that doesn't make the backups: offers to restore. */
@Composable
fun RestoreCard(offer: BackupOffer?, busy: Boolean, onRestore: (String, (RestoreOutcome?) -> Unit) -> Unit, onNotNow: () -> Unit, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    var entering by remember { mutableStateOf(false) }
    // The dialog outlives the card: after the last wrong PIN the offer is gone, but the dialog still says why.
    var last by remember { mutableStateOf(offer) }
    if (offer != null) last = offer
    AnimatedVisibility(offer != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val shown = offer ?: return@AnimatedVisibility
        Surface(shape = RoundedCornerShape(20.dp), color = colors.accentSoft, modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = 8.dp)) {
                Text("Restore your messages", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(
                    "You have a backup" + (shown.madeAt?.let { " from " + backupTime(it).replaceFirstChar(Char::lowercase) } ?: "") +
                        ". Enter its PIN to read your old messages here.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.padding(end = 6.dp),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, androidx.compose.ui.Alignment.End)) {
                    TextButton(onClick = onNotNow) { Text("Not now", color = colors.textSecondary) }
                    Button(
                        onClick = { entering = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    ) { Text("Restore") }
                }
            }
        }
    }
    if (entering) last?.let { RestoreDialog(it, busy, onRestore, onClose = { entering = false }) }
}

@Composable
private fun RestoreDialog(offer: BackupOffer, busy: Boolean, onRestore: (String, (RestoreOutcome?) -> Unit) -> Unit, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    var pin by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        containerColor = colors.surfaceElevated,
        title = { Text(if (gone) "Backup deleted" else "Enter backup PIN", color = colors.textPrimary) },
        text = {
            if (gone) {
                Text("Too many wrong PINs, so the backup was deleted. Your new messages still work.", color = colors.textSecondary)
            } else {
                Column {
                    Text(
                        "${offer.triesLeft} ${if (offer.triesLeft == 1) "try" else "tries"} left before the backup is deleted.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (offer.triesLeft <= 3) colors.destructive else colors.textSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    PinField(pin, { pin = it; problem = null }, problem)
                    if (busy) {
                        Text("Checking… this takes a few seconds.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            if (gone) {
                TextButton(onClick = onClose) { Text("OK", color = colors.accent) }
            } else {
                TextButton(
                    enabled = !busy && pin.length == ChatBackups.PIN_LENGTH,
                    onClick = {
                        onRestore(pin) { outcome ->
                            when (outcome) {
                                is RestoreOutcome.Restored -> onClose()
                                is RestoreOutcome.WrongPin -> { pin = ""; problem = "Wrong PIN." }
                                RestoreOutcome.Deleted -> gone = true
                                null -> problem = "Couldn't restore. Check your connection and try again."
                            }
                        }
                    },
                ) { Text("Restore", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            }
        },
        dismissButton = { if (!gone) TextButton(onClick = onClose, enabled = !busy) { Text("Cancel", color = colors.textSecondary) } },
    )
}
