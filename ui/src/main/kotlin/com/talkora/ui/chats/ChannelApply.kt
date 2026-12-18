package com.talkora.ui.chats

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ChannelForm
import com.talkora.core.contracts.ChannelKind
import com.talkora.core.contracts.ChannelRepository
import com.talkora.core.contracts.ChannelRequestStatus
import com.talkora.core.contracts.IdType
import com.talkora.core.contracts.channelFormProblem
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Applying for a channel in three steps: the channel, the ID, then check and send. After Relay asked for more, the
 * form opens filled in; photos sent before are kept unless new ones are picked.
 */
@HiltViewModel
class ChannelApplyViewModel @Inject constructor(private val channels: ChannelRepository) : ViewModel() {
    var form by mutableStateOf(ChannelForm())
        private set
    var step by mutableIntStateOf(0)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    /** Set when Relay asked for more: the application to send again, and what they asked for. */
    var resubmitting by mutableStateOf<String?>(null)
        private set
    var askedFor by mutableStateOf<String?>(null)
        private set

    private val hasFront get() = form.idFront != null || resubmitting != null

    fun update(next: ChannelForm) {
        form = next
        problem = null
    }

    fun load() {
        viewModelScope.launch {
            val r = channels.myRequest()
            val request = (r as? AppResult.Success)?.value ?: return@launch
            if (request.status != ChannelRequestStatus.NEEDS_MORE) return@launch
            resubmitting = request.id
            askedFor = request.reason
            form = ChannelForm(
                name = request.name, kind = request.kind, about = request.about.orEmpty(), why = request.why.orEmpty(),
                link = request.link.orEmpty(), idName = request.idName.orEmpty(), idType = request.idType,
            )
        }
    }

    /** The first problem on [upTo] and the steps before it. */
    private fun problemUpTo(upTo: Int): String? = when (upTo) {
        0 -> channelFormProblem(form.copy(idName = "OK", idType = IdType.PASSPORT, consent = true), hasFront = true)
        1 -> channelFormProblem(form.copy(consent = true), hasFront)
        else -> channelFormProblem(form, hasFront)
    }

    fun next() {
        problem = problemUpTo(step)
        if (problem == null && step < 2) step++
    }

    fun back() {
        problem = null
        if (step > 0) step--
    }

    fun send(done: () -> Unit) {
        if (busy) return
        problem = problemUpTo(2)
        if (problem != null) return
        busy = true
        viewModelScope.launch {
            val again = resubmitting
            val r = if (again != null) channels.resubmit(again, form) else channels.apply(form)
            busy = false
            when (r) {
                is AppResult.Success -> done()
                is AppResult.Failure -> error = r.error.toUserMessage()
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChannelApplyScreen(vm: ChannelApplyViewModel, onBack: () -> Unit, onSent: () -> Unit) {
    val colors = TalkoraTheme.colors
    LaunchedEffect(Unit) { vm.load() }
    val form = vm.form
    val imageOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
    val pickFront = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.update(vm.form.copy(idFront = it)) }
    }
    val pickBack = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let { vm.update(vm.form.copy(idBack = it)) }
    }
    val titles = listOf("Your channel", "Your ID", "Check and send")

    com.talkora.ui.components.GroupedPage {
        LazyColumn(
            Modifier.fillMaxSize().background(colors.groupedBackground).statusBarsPadding().navigationBarsPadding().imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item { SubScreenTopBar(if (vm.resubmitting != null) "Send again" else "Apply for a channel", { if (vm.step > 0) vm.back() else onBack() }) }
            item {
                Text(
                    "Step ${vm.step + 1} of 3 · ${titles[vm.step]}",
                    style = MaterialTheme.typography.labelLarge, color = colors.textSecondary,
                )
            }
            vm.askedFor?.let { reason ->
                item {
                    Text(
                        "Relay asked for more: $reason",
                        style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.accentSoft).padding(12.dp),
                    )
                }
            }
            vm.error?.let { item { TalkoraErrorBanner(it, onDismiss = { vm.error = null }) } }
            when (vm.step) {
                0 -> item {
                    SettingsSectionCard(footer = "Relay reviews every channel. Tell us enough to decide.") {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SoftPillTextField(
                                form.name, { vm.update(vm.form.copy(name = it.take(ChannelForm.NAME_MAX))) },
                                placeholder = "Channel name, like your shop or school",
                            )
                            Text("What kind of channel?", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                ChannelKind.entries.forEach { k ->
                                    Choice(k.label, form.kind == k) { vm.update(vm.form.copy(kind = k)) }
                                }
                            }
                            SoftPillTextField(
                                form.about, { vm.update(vm.form.copy(about = it.take(ChannelForm.TEXT_MAX))) },
                                placeholder = "What will you post?", singleLine = false,
                            )
                            SoftPillTextField(
                                form.why, { vm.update(vm.form.copy(why = it.take(ChannelForm.TEXT_MAX))) },
                                placeholder = "Why do you want a channel?", singleLine = false,
                            )
                            SoftPillTextField(
                                form.link, { vm.update(vm.form.copy(link = it.take(ChannelForm.LINK_MAX))) },
                                placeholder = "Website or page link (optional)",
                            )
                        }
                    }
                }
                1 -> item {
                    SettingsSectionCard(
                        footer = "Only the Relay team members who review channels can see your ID. It is deleted once your application is decided.",
                    ) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            SoftPillTextField(
                                form.idName, { vm.update(vm.form.copy(idName = it.take(ChannelForm.ID_NAME_MAX))) },
                                placeholder = "Your full name, as on your ID",
                            )
                            Text("ID type", style = MaterialTheme.typography.labelLarge, color = colors.textSecondary)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                IdType.entries.forEach { t ->
                                    Choice(t.label, form.idType == t) { vm.update(vm.form.copy(idType = t)) }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                IdPhoto("Front", form.idFront, sentBefore = vm.resubmitting != null, Modifier.weight(1f)) { pickFront.launch(imageOnly) }
                                IdPhoto("Back (optional)", form.idBack, sentBefore = false, Modifier.weight(1f)) { pickBack.launch(imageOnly) }
                            }
                        }
                    }
                }
                else -> item {
                    SettingsSectionCard {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Summary("Channel", form.name.trim())
                            Summary("Kind", form.kind?.label.orEmpty())
                            Summary("What you'll post", form.about.trim())
                            Summary("Why", form.why.trim())
                            if (form.link.isNotBlank()) Summary("Link", form.link.trim())
                            Summary("Name on ID", form.idName.trim())
                            Summary("ID", form.idType?.label.orEmpty())
                            Row(
                                Modifier.fillMaxWidth().clickable { vm.update(vm.form.copy(consent = !vm.form.consent)) },
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = form.consent, onCheckedChange = { vm.update(vm.form.copy(consent = it)) },
                                    colors = CheckboxDefaults.colors(checkedColor = colors.accent),
                                )
                                Text(
                                    "This is my real ID. Relay uses it only to review this application and deletes it once decided.",
                                    style = MaterialTheme.typography.bodySmall, color = colors.textPrimary,
                                )
                            }
                        }
                    }
                }
            }
            vm.problem?.let { item { Text(it, color = colors.destructive, style = MaterialTheme.typography.bodySmall) } }
            item {
                if (vm.step < 2) PrimaryPillButton("Next", onClick = vm::next, modifier = Modifier.fillMaxWidth())
                else PrimaryPillButton("Send", onClick = { vm.send(onSent) }, loading = vm.busy, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Text(
        label,
        color = if (selected) colors.accent else colors.textPrimary,
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.clip(RoundedCornerShape(50))
            .background(if (selected) colors.accentSoft else colors.surfaceSubtle)
            .border(1.dp, if (selected) colors.accent else colors.surfaceBorder, RoundedCornerShape(50))
            .clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp),
    )
}

@Composable
private fun IdPhoto(label: String, picked: Uri?, sentBefore: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1.6f).clip(RoundedCornerShape(14.dp)).background(colors.surfaceSubtle)
                .border(1.dp, colors.surfaceBorder, RoundedCornerShape(14.dp)).clickable(onClick = onPick),
            contentAlignment = Alignment.Center,
        ) {
            if (picked != null) {
                AsyncImage(model = picked, contentDescription = label, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(if (sentBefore) "Sent · tap to change" else "Tap to add", color = colors.textSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
    }
}

@Composable
private fun Summary(label: String, value: String) {
    val colors = TalkoraTheme.colors
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
    }
}
