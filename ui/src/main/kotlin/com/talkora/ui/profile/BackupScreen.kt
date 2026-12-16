package com.talkora.ui.profile

import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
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
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
    val waiting = backups.waiting
    val auto = backups.auto
    fun setAuto(next: com.talkora.core.contracts.AutoBackup) = backups.setAuto(next)
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    /** A line to show once: what happened, or what went wrong. */
    private val _note = MutableStateFlow<String?>(null)
    val note = _note.asStateFlow()

    /** [force]: ask the server now, not at most once a day. */
    fun refresh(force: Boolean = false) {
        viewModelScope.launch { backups.refresh(force) }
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
    auto: com.talkora.core.contracts.AutoBackup = com.talkora.core.contracts.AutoBackup(),
    onSetAuto: (com.talkora.core.contracts.AutoBackup) -> Unit = {},
    /** A backup on the server this phone hasn't restored: offered first, and turning on warns it will be replaced. */
    waiting: BackupOffer? = null,
    onRestore: (String, (RestoreOutcome?) -> Unit) -> Unit = { _, _ -> },
) {
    val colors = TalkoraTheme.colors
    var asking by remember { mutableStateOf<PinPurpose?>(null) }
    var confirmReplace by remember { mutableStateOf(false) }
    var choosingFrequency by remember { mutableStateOf(false) }
    var confirmOff by remember { mutableStateOf(false) }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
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
                if (waiting != null) {
                    RestoreCard(offer = waiting, busy = busy, onRestore = onRestore, onNotNow = null,
                        // The card brings its own 16dp side margin; this page has one already.
                        modifier = Modifier.layout { measurable, constraints ->
                            val extra = 32.dp.roundToPx()
                            val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
                            layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
                        },
                    )
                    Spacer(Modifier.height(12.dp))
                }
                PrimaryPillButton(
                    text = if (waiting != null) "Start a new backup" else "Turn on backup",
                    onClick = { if (waiting != null) confirmReplace = true else asking = PinPurpose.TurnOn },
                    loading = busy, enabled = !busy,
                )
                if (confirmReplace) {
                    AlertDialog(
                        onDismissRequest = { confirmReplace = false },
                        containerColor = colors.surfaceElevated,
                        title = { Text("Replace your old backup?", color = colors.textPrimary) },
                        text = {
                            Text(
                                "A new backup deletes the one from " +
                                    (waiting?.madeAt?.let { backupTime(it).replaceFirstChar(Char::lowercase) } ?: "before") +
                                    ", and its messages can't be restored after that. Restore it first if you want them.",
                                color = colors.textSecondary,
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = { confirmReplace = false; asking = PinPurpose.TurnOn }) {
                                Text("Replace", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                            }
                        },
                        dismissButton = { TextButton(onClick = { confirmReplace = false }) { Text("Cancel", color = colors.textSecondary) } },
                    )
                }
            } else {
                SettingsSectionCard(title = "Backup") {
                    SettingsRow(
                        icon = TalkoraIcons.Refresh,
                        title = if (status.running) "Backing up…" else "Back up now",
                        subtitle = if (status.running) "This can take a minute" else "Last: " + backupSummary(status),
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
                Spacer(Modifier.height(22.dp))
                // Auto backup: how often, and on which connection; the rules show only while it is on.
                SettingsSectionCard(
                    title = "Auto backup",
                    footer = autoBackupFooter(auto),
                ) {
                    SettingsRow(
                        icon = TalkoraIcons.Clock,
                        title = "Back up automatically",
                        value = auto.frequency.label,
                        onClick = { choosingFrequency = true },
                        showDivider = auto.frequency != com.talkora.core.contracts.BackupFrequency.OFF,
                    )
                    AnimatedVisibility(
                        auto.frequency != com.talkora.core.contracts.BackupFrequency.OFF,
                        enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut(),
                    ) {
                        Column {
                            com.talkora.ui.components.SettingsToggleRow(
                                icon = TalkoraIcons.Wifi,
                                title = "Use mobile data",
                                subtitle = if (auto.mobileData) "Wi-Fi or mobile data" else "Wi-Fi only",
                                checked = auto.mobileData,
                                onCheckedChange = { onSetAuto(auto.copy(mobileData = it)) },
                                showDivider = true,
                            )
                            com.talkora.ui.components.SettingsToggleRow(
                                icon = TalkoraIcons.FlashOn,
                                title = "Only while charging",
                                checked = auto.onlyWhileCharging,
                                onCheckedChange = { onSetAuto(auto.copy(onlyWhileCharging = it)) },
                            )
                        }
                    }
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
                        "Backs up by itself as Auto backup says, and whenever you tap Back up now.",
                        "Messages only. Photos, videos and files aren't in the backup.",
                        "Disappearing and view-once messages are never backed up.",
                        "If you forget the PIN, the backup can't be opened. After 10 wrong PINs in a row it is deleted.",
                    ).forEach { Text("•  $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
                }
            }
        }
    }

    if (choosingFrequency) {
        AlertDialog(
            onDismissRequest = { choosingFrequency = false },
            containerColor = colors.surfaceElevated,
            shape = RoundedCornerShape(26.dp),
            title = { Text("Back up automatically", color = colors.textPrimary) },
            text = {
                Column {
                    com.talkora.core.contracts.BackupFrequency.entries.forEach { f ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { choosingFrequency = false; onSetAuto(auto.copy(frequency = f)) }
                                .padding(vertical = 12.dp, horizontal = 4.dp),
                        ) {
                            com.talkora.ui.components.IosCheck(checked = auto.frequency == f)
                            Spacer(Modifier.width(14.dp))
                            Text(f.label, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingFrequency = false }) { Text("Done", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
        )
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

/** Says in words when the next automatic backup may happen. */
internal fun autoBackupFooter(auto: com.talkora.core.contracts.AutoBackup): String = when (auto.frequency) {
    com.talkora.core.contracts.BackupFrequency.OFF -> "Relay backs up only when you tap Back up now."
    else -> buildString {
        append(
            when (auto.frequency) {
                com.talkora.core.contracts.BackupFrequency.DAILY -> "Once a day"
                com.talkora.core.contracts.BackupFrequency.WEEKLY -> "Once a week"
                else -> "Once a month"
            },
        )
        append(if (auto.mobileData) ", on Wi-Fi or mobile data" else ", on Wi-Fi")
        if (auto.onlyWhileCharging) append(", while your phone charges")
        append(". Big backups on mobile data use your data plan.".takeIf { auto.mobileData } ?: ".")
    }
}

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
                PinField(pin, { pin = it; problem = null }, problem, onDone = ::next)
            }
        },
        confirmButton = {
            TextButton(onClick = ::next, enabled = pin.length == ChatBackups.PIN_LENGTH) {
                Text(
                    if (first == null) "Next" else "Done", fontWeight = FontWeight.SemiBold,
                    color = if (pin.length == ChatBackups.PIN_LENGTH) colors.accent else colors.textMuted,
                )
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", color = colors.textSecondary) } },
    )
}

/** Six boxes, one per digit, filled with a dot as each is typed. The keyboard opens straight away. */
@Composable
private fun PinField(pin: String, onChange: (String) -> Unit, problem: String?, onDone: () -> Unit = {}) {
    val colors = TalkoraTheme.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // The sixth digit goes on by itself, a beat after its dot shows: no need to press Done.
    val latestDone by androidx.compose.runtime.rememberUpdatedState(onDone)
    LaunchedEffect(pin) {
        if (pin.length == ChatBackups.PIN_LENGTH) {
            kotlinx.coroutines.delay(150)
            latestDone()
        }
    }
    Column {
        BasicTextField(
            value = pin,
            onValueChange = { typed -> onChange(typed.filter(Char::isDigit).take(ChatBackups.PIN_LENGTH)) },
            singleLine = true,
            // A plain number pad: a password field brings up the password manager's saved passwords over the PIN.
            // The digits still only ever show as dots.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (pin.length == ChatBackups.PIN_LENGTH) onDone() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .semantics { contentDescription = "6-digit PIN, ${pin.length} entered" },
            decorationBox = { _ ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(ChatBackups.PIN_LENGTH) { i ->
                        val next = i == pin.length
                        val edge = when {
                            problem != null -> colors.destructive
                            next -> colors.accent
                            else -> colors.surfaceBorder
                        }
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(0.82f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(colors.background)
                                .border(if (next) 2.dp else 1.dp, edge, RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (i < pin.length) Box(Modifier.size(10.dp).clip(CircleShape).background(colors.textPrimary))
                        }
                    }
                }
            },
        )
        if (problem != null) {
            Text(problem, style = MaterialTheme.typography.bodySmall, color = colors.destructive, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

/** On the chat list after signing in on a phone that doesn't make the backups: offers to restore. */
@Composable
fun RestoreCard(offer: BackupOffer?, busy: Boolean, onRestore: (String, (RestoreOutcome?) -> Unit) -> Unit, onNotNow: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    var entering by remember { mutableStateOf(false) }
    // Said in the dialog when it opens again: a wrong PIN, or no connection.
    var problem by remember { mutableStateOf<String?>(null) }
    var gone by remember { mutableStateOf(false) }
    // The dialog outlives the card: after the last wrong PIN the offer is gone, but the dialog still says why.
    var last by remember { mutableStateOf(offer) }
    LaunchedEffect(offer) { if (offer != null) last = offer }

    // The dialog closes at once and the restore carries on here; only a problem brings it back.
    fun restore(pin: String) {
        entering = false
        problem = null
        onRestore(pin) { outcome ->
            when (outcome) {
                is RestoreOutcome.Restored -> Unit
                is RestoreOutcome.WrongPin -> { problem = "Wrong PIN. Try again."; entering = true }
                RestoreOutcome.Deleted -> gone = true
                null -> { problem = "Couldn't restore. Check your connection and try again."; entering = true }
            }
        }
    }

    AnimatedVisibility(offer != null, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        val shown = offer ?: return@AnimatedVisibility
        Surface(shape = RoundedCornerShape(20.dp), color = colors.accentSoft, modifier = modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth()) {
            Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 10.dp, bottom = if (busy) 14.dp else 8.dp)) {
                Text(if (busy) "Restoring your messages…" else "Restore your messages", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp, end = 6.dp)) {
                        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("You can keep using Relay. Old messages appear when it's done.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                } else {
                    Text(
                        "You have a backup" + (shown.madeAt?.let { " from " + backupTime(it).replaceFirstChar(Char::lowercase) } ?: "") +
                            ". Enter its PIN to read your old messages here.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End)) {
                        if (onNotNow != null) TextButton(onClick = onNotNow) { Text("Not now", color = colors.textSecondary) }
                        Button(
                            onClick = { problem = null; entering = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        ) { Text("Restore") }
                    }
                }
            }
        }
    }
    if (entering && !busy) last?.let { RestoreDialog(it, problem, ::restore, onClose = { entering = false }) }
    if (gone) {
        AlertDialog(
            onDismissRequest = { gone = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Backup deleted", color = colors.textPrimary) },
            text = { Text("Too many wrong PINs, so the backup was deleted. Your new messages still work.", color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { gone = false }) { Text("OK", color = colors.accent) } },
        )
    }
}

@Composable
private fun RestoreDialog(offer: BackupOffer, problem: String?, onRestore: (String) -> Unit, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    var pin by remember { mutableStateOf("") }
    var shownProblem by remember(problem) { mutableStateOf(problem) }

    AlertDialog(
        onDismissRequest = onClose,
        containerColor = colors.surfaceElevated,
        title = { Text("Enter backup PIN", color = colors.textPrimary) },
        text = {
            Column {
                Text(
                    "${offer.triesLeft} ${if (offer.triesLeft == 1) "try" else "tries"} left before the backup is deleted.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (offer.triesLeft <= 3) colors.destructive else colors.textSecondary,
                )
                Spacer(Modifier.height(16.dp))
                PinField(pin, { pin = it; shownProblem = null }, shownProblem, onDone = { onRestore(pin) })
            }
        },
        confirmButton = {
            TextButton(enabled = pin.length == ChatBackups.PIN_LENGTH, onClick = { onRestore(pin) }) {
                Text("Restore", color = if (pin.length == ChatBackups.PIN_LENGTH) colors.accent else colors.textMuted, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel", color = colors.textSecondary) } },
    )
}
