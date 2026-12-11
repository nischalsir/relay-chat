package com.talkora.ui.packs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.Occasion
import com.talkora.ui.relay.AdminEmpty
import com.talkora.ui.relay.AdminGroup
import com.talkora.ui.relay.AdminRow
import com.talkora.ui.relay.AdminSectionTitle
import com.talkora.ui.relay.StatusPill
import com.talkora.ui.relay.Tone
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private val dayFormat = DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a")
private val shortDayFormat = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a")
private val monthFormat = DateTimeFormatter.ofPattern("MMM")

/** "{name}" as the reader sees it, for the preview. */
internal fun greetingPreview(text: String) = text.replace("{name}", "Aarav")

/** When a festival's next greeting goes out, in words, or null if it has no day ahead. */
internal fun festivalWhen(o: Occasion, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String? {
    val at = o.nextAt?.let(Instant::ofEpochMilli) ?: return null
    if (o.greetedAt != null && !o.yearly && at.isBefore(now)) return null
    val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), at.atZone(zone).toLocalDate())
    val left = when {
        days < 0 -> return null
        days == 0L -> "today"
        days == 1L -> "tomorrow"
        else -> "in $days days"
    }
    val local = at.atZone(zone)
    // The year only when it isn't this one.
    val day = (if (local.year == now.atZone(zone).year) shortDayFormat else dayFormat).format(local)
    return "$day · $left"
}

/**
 * Festivals: each greets everyone in their Relay chat by name on its day, by itself. Ones that follow the moon
 * need this year's day; the rest move on a year by themselves.
 */
@Composable
fun FestivalsAdminTab(vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    val state by vm.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(state.notice) {
        state.notice?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show(); vm.dismiss() }
    }
    var open by remember { mutableStateOf<String?>(null) }
    val list = state.occasions
    LazyColumn(contentPadding = PaddingValues(bottom = 28.dp), modifier = Modifier.fillMaxSize()) {
        state.error?.let { e -> item(key = "error") { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { ErrorLine(e, vm::dismiss) } } }
        item(key = "intro") {
            Surface(color = colors.accentSoft, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    "On each festival's day Relay greets everyone in their Relay chat by their first name, by itself. " +
                        "Christmas and New Year come round on their own; the others follow the moon, so set this year's day when the calendar is out.",
                    style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.padding(14.dp),
                )
            }
        }
        when {
            list == null && state.failed -> item(key = "failed") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                    Text("This didn't load.", color = colors.textSecondary)
                    OutlinedButton(onClick = vm::load, modifier = Modifier.padding(top = 8.dp)) { Text("Try again") }
                }
            }
            list == null -> item(key = "loading") { com.talkora.ui.components.TalkoraLoadingListSkeleton(rows = 5) }
            list.isEmpty() -> item(key = "none") { AdminEmpty("No festivals yet.") }
            else -> {
                val now = Instant.now()
                val coming = list.filter { festivalWhen(it, now) != null }.sortedBy { it.nextAt }
                val undated = list.filter { festivalWhen(it, now) == null }
                if (coming.isNotEmpty()) {
                    item(key = "coming-title") { AdminSectionTitle("Coming up") }
                    item(key = "coming") {
                        AdminGroup { coming.forEachIndexed { i, o -> FestivalRow(o, i < coming.lastIndex) { open = o.id } } }
                    }
                }
                if (undated.isNotEmpty()) {
                    item(key = "undated-title") { AdminSectionTitle("Needs this year's day") }
                    item(key = "undated") {
                        AdminGroup { undated.forEachIndexed { i, o -> FestivalRow(o, i < undated.lastIndex) { open = o.id } } }
                    }
                }
            }
        }
        item(key = "icon-title") { AdminSectionTitle("App icon") }
        item(key = "icon") { Box(Modifier.padding(horizontal = 16.dp)) { EventIconCard(state, vm) } }
    }
    open?.let { id -> state.occasions?.firstOrNull { it.id == id }?.let { o -> FestivalSheet(o, state, vm) { open = null } } }
}

@Composable
private fun FestivalRow(o: Occasion, divider: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val zone = ZoneId.systemDefault()
    val at = o.nextAt?.let { Instant.ofEpochMilli(it).atZone(zone) }
    val whenText = festivalWhen(o)
    AdminRow(
        title = o.name,
        subtitle = listOfNotNull(
            whenText ?: "Set this year's day to greet everyone",
            if (o.yearly) "every year" else null,
            if (o.packs > 0) (if (o.packs == 1) "1 pack" else "${o.packs} packs") else null,
        ).joinToString(" · "),
        leading = {
            // The day, like a page torn off a calendar.
            Column(
                Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(if (whenText != null) colors.accentSoft else colors.surfaceSubtle),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                if (at != null && whenText != null) {
                    Text(monthFormat.format(at).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold, color = colors.accent)
                    Text(at.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                } else {
                    Text("—", style = MaterialTheme.typography.titleMedium, color = colors.textMuted)
                }
            }
        },
        trailing = {
            when {
                !o.auto -> StatusPill("Off", Tone.MUTED)
                o.live -> StatusPill("Live", Tone.GOOD)
                whenText != null -> StatusPill("Auto", Tone.ACCENT)
                else -> StatusPill("Set day", Tone.WARN)
            }
        },
        divider = divider, subtitleLines = 2, onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FestivalSheet(o: Occasion, state: PacksAdminState, vm: PacksAdminViewModel, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    val busy = state.busy != null
    var title by remember(o.id) { mutableStateOf(o.title) }
    var body by remember(o.id) { mutableStateOf(o.body) }
    var nextAt by remember(o.id) { mutableStateOf(o.nextAt) }
    var yearly by remember(o.id) { mutableStateOf(o.yearly) }
    var auto by remember(o.id) { mutableStateOf(o.auto) }
    var picking by remember { mutableStateOf(false) }
    var confirmLive by remember { mutableStateOf(false) }
    val changed = title != o.title || body != o.body || nextAt != o.nextAt || yearly != o.yearly || auto != o.auto
    val ready = title.isNotBlank() && body.isNotBlank() && !busy
    ModalBottomSheet(onDismissRequest = { if (!busy) onClose() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding().imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(o.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary, modifier = Modifier.weight(1f))
                if (o.live) StatusPill("Packs live", Tone.GOOD)
            }
            state.error?.let { ErrorLine(it, vm::dismiss) }

            // How it reads in someone's Relay chat.
            Surface(color = colors.background, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("Preview", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
                    Surface(color = colors.bubbleIncoming, shape = RoundedCornerShape(18.dp, 18.dp, 18.dp, 6.dp), modifier = Modifier.padding(top = 6.dp)) {
                        Column(Modifier.padding(12.dp)) {
                            Text(greetingPreview(title), color = colors.bubbleIncomingText, fontWeight = FontWeight.SemiBold)
                            Text(greetingPreview(body), color = colors.bubbleIncomingText, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                    Text("{name} becomes each person's first name (Aarav here).", style = MaterialTheme.typography.labelSmall, color = colors.textMuted, modifier = Modifier.padding(top = 6.dp))
                }
            }

            OutlinedTextField(title, { title = it.take(120) }, label = { Text("Title") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it.take(1500) }, label = { Text("Message") }, minLines = 3, maxLines = 8, enabled = !busy, modifier = Modifier.fillMaxWidth())
            if ("{name}" !in title && "{name}" !in body) {
                TextButton(onClick = { title = title.trimEnd().removeSuffix("!") + ", {name}!" }, enabled = !busy, contentPadding = PaddingValues(0.dp)) {
                    Text("Add their name to the title", color = colors.accent)
                }
            }

            Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                Column {
                    Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Goes out", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                            Text(
                                nextAt?.let { dayFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) } ?: "No day set",
                                style = MaterialTheme.typography.bodyLarge, color = if (nextAt == null) colors.warning else colors.textPrimary,
                            )
                        }
                        if (nextAt != null) TextButton(onClick = { nextAt = null }, enabled = !busy) { Text("Clear", color = colors.textSecondary) }
                        TextButton(onClick = { picking = true }, enabled = !busy) { Text(if (nextAt == null) "Set day" else "Change", color = colors.accent) }
                    }
                    SwitchLine("Send by itself on the day", "Greets everyone in the Relay chat at that time.", auto, !busy) { auto = it }
                    SwitchLine("Same date every year", "Moves on a year after it's sent, like Christmas.", yearly, !busy) { yearly = it }
                    if (o.packs > 0) {
                        SwitchLine(
                            "Packs live now", "Its ${if (o.packs == 1) "pack" else "${o.packs} packs"} in Packs. They go live by themselves on the day.",
                            o.live, !busy,
                        ) { on -> if (on) confirmLive = true else vm.setOccasion(o, false) }
                    }
                }
            }
            o.greetedAt?.let {
                Text(
                    "Last sent ${java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it))}.",
                    style = MaterialTheme.typography.labelSmall, color = colors.textMuted,
                )
            }
            state.busy?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                OutlinedButton(
                    onClick = { vm.saveFestival(o, title, body, nextAt, yearly, auto, test = true) },
                    enabled = ready, shape = CircleShape, modifier = Modifier.weight(1f),
                ) { Text("Send me a test") }
                Button(
                    onClick = { vm.saveFestival(o, title, body, nextAt, yearly, auto, test = false, done = onClose) },
                    enabled = ready && changed, shape = CircleShape, modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                ) { Text("Save") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
    }
    if (picking) com.talkora.ui.conversation.ScheduleDialog(onDismiss = { picking = false }, onSchedule = { nextAt = it.toEpochMilli(); picking = false })
    if (confirmLive) {
        val alreadySent = o.greetedAt != null && System.currentTimeMillis() - o.greetedAt!! < 180L * 24 * 60 * 60 * 1000
        AlertDialog(
            onDismissRequest = { confirmLive = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Put ${o.name} packs live now?", color = colors.textPrimary) },
            text = {
                Text(
                    if (alreadySent) "Its packs go live for everyone. The greeting already went out this year, so it isn't sent again now."
                    else "Its packs go live for everyone, and the greeting goes to everyone in the Relay chat right away.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.setOccasion(o, true); confirmLive = false }) {
                    Text(if (alreadySent) "Go live" else "Go live and send", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirmLive = false }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun SwitchLine(title: String, detail: String, checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = TalkoraTheme.colors
    Row(Modifier.padding(start = 14.dp, end = 10.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(Modifier.width(8.dp))
        com.talkora.ui.components.IosSwitch(checked, onChange, enabled = enabled)
    }
}
