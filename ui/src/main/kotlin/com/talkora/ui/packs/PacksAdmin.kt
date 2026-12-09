package com.talkora.ui.packs

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ContentPack
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.PackFile
import com.talkora.core.contracts.PackKind
import com.talkora.core.contracts.PackTheme
import com.talkora.core.contracts.RelayAdmin
import com.talkora.ui.R
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** A pack being made or changed. [saved] is what the server has (null for a new one). */
data class PackDraft(
    val id: String,
    val kind: PackKind,
    val name: String = "",
    val description: String = "",
    val verifiedOnly: Boolean = false,
    val files: List<PackFile> = emptyList(),
    val themes: List<PackTheme> = emptyList(),
    val saved: ContentPack? = null,
) {
    val ready: Boolean get() = name.isNotBlank() && (if (kind == PackKind.THEMES) themes.isNotEmpty() else files.isNotEmpty())
}

data class PacksAdminState(
    val packs: List<ContentPack>? = null,
    val occasions: List<com.talkora.core.contracts.Occasion>? = null,
    val eventIcon: String? = null,
    val failed: Boolean = false,
    val busy: String? = null,
    val error: String? = null,
    val notice: String? = null,
    val editing: PackDraft? = null,
)

/** The event icons the app has built in; ids match the server and the launcher aliases. */
internal data class EventIconChoice(val id: String?, val label: String, val from: Color, val to: Color, val mark: Color = Color.White)

internal val eventIconChoices = listOf(
    EventIconChoice(null, "Normal", Color(0xFF5B63F8), Color(0xFF3A3FC4)),
    EventIconChoice("christmas", "Christmas", Color(0xFF23965A), Color(0xFF0A4A2A)),
    EventIconChoice("newyear", "New Year", Color(0xFF2B1F6E), Color(0xFF0B0A26), mark = Color(0xFFFFD45C)),
    EventIconChoice("festival", "Dashain & Tihar", Color(0xFFFF9F1C), Color(0xFFC2185B)),
)

/** Colours offered for a pack's chat themes. */
internal val themePalette = listOf(
    0xFFE53935, 0xFFC2185B, 0xFF8E24AA, 0xFF5E35B1, 0xFF3949AB, 0xFF1E88E5, 0xFF0097A7, 0xFF00897B,
    0xFF2E7D32, 0xFF7CB342, 0xFFFDD835, 0xFFFFB300, 0xFFFB8C00, 0xFFF4511E, 0xFF6D4C41, 0xFF546E7A,
    0xFF263238, 0xFFFFCDD2, 0xFFF8BBD0, 0xFFD1C4E9, 0xFFBBDEFB, 0xFFB2EBF2, 0xFFC8E6C9, 0xFFFFF9C4,
)

@HiltViewModel
class PacksAdminViewModel @Inject constructor(private val admin: RelayAdmin) : ViewModel() {
    private val _state = MutableStateFlow(PacksAdminState())
    val state = _state.asStateFlow()

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(failed = false) }
            when (val packs = admin.packs()) {
                is AppResult.Success -> _state.update { it.copy(packs = packs.value) }
                is AppResult.Failure -> _state.update { it.copy(failed = true) }
            }
            (admin.eventIcon() as? AppResult.Success)?.let { r -> _state.update { it.copy(eventIcon = r.value) } }
            (admin.occasions() as? AppResult.Success)?.let { r -> _state.update { it.copy(occasions = r.value) } }
        }
    }

    /** Publishes or hides a festival's packs; switching on also sends its greeting once a year. */
    fun setOccasion(occasion: com.talkora.core.contracts.Occasion, live: Boolean) {
        if (_state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = if (live) "Switching on ${occasion.name}…" else "Switching off ${occasion.name}…") }
            when (val r = admin.setOccasion(occasion.id, live)) {
                is AppResult.Success -> {
                    _state.update {
                        it.copy(notice = when {
                            !live -> "${occasion.name} packs are hidden again."
                            r.value -> "${occasion.name} is on. The greeting went to everyone in the Relay chat."
                            else -> "${occasion.name} is on. The greeting already went out this year, so it wasn't sent again."
                        })
                    }
                    load()
                }
                is AppResult.Failure -> _state.update { it.copy(error = "${occasion.name} didn't switch. Try again.") }
            }
            _state.update { it.copy(busy = null) }
        }
    }

    fun saveGreeting(occasion: com.talkora.core.contracts.Occasion, title: String, body: String) {
        if (_state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "Saving the greeting…") }
            when (admin.saveOccasion(occasion.id, title, body)) {
                is AppResult.Success -> { _state.update { it.copy(notice = "Greeting saved.") }; load() }
                is AppResult.Failure -> _state.update { it.copy(error = "The greeting didn't save. Try again.") }
            }
            _state.update { it.copy(busy = null) }
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    fun setEventIcon(icon: String?) {
        if (_state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "Changing the app icon…") }
            when (admin.setEventIcon(icon)) {
                is AppResult.Success -> _state.update {
                    it.copy(
                        eventIcon = icon,
                        notice = if (icon == null) "Phones go back to the normal icon next time Relay opens."
                        else "Phones switch to this icon next time Relay opens.",
                    )
                }
                is AppResult.Failure -> _state.update { it.copy(error = "The app icon didn't change. Try again.") }
            }
            _state.update { it.copy(busy = null) }
        }
    }

    fun newPack(kind: PackKind) = _state.update { it.copy(editing = PackDraft(UUID.randomUUID().toString(), kind)) }

    fun edit(pack: ContentPack) = _state.update {
        it.copy(editing = PackDraft(pack.id, pack.kind, pack.name, pack.description, pack.verifiedOnly, pack.files, pack.themes, saved = pack))
    }

    fun change(transform: (PackDraft) -> PackDraft) = _state.update { s -> s.copy(editing = s.editing?.let(transform)) }

    fun addPictures(uris: List<Uri>) {
        val draft = _state.value.editing ?: return
        if (uris.isEmpty() || _state.value.busy != null) return
        val room = 60 - draft.files.size
        viewModelScope.launch {
            var failed = 0
            uris.take(room).forEachIndexed { i, uri ->
                _state.update { it.copy(busy = "Uploading ${i + 1} of ${minOf(uris.size, room)}…") }
                when (val up = admin.uploadPackFile(draft.id, draft.kind, uri)) {
                    is AppResult.Success -> change { it.copy(files = it.files + up.value) }
                    is AppResult.Failure -> failed++
                }
            }
            _state.update {
                it.copy(
                    busy = null,
                    error = when {
                        failed > 0 -> "$failed picture${if (failed == 1) "" else "s"} didn't upload. Use JPG, PNG, WebP or a GIF under 2 MB."
                        uris.size > room -> "A pack holds up to 60 pictures."
                        else -> null
                    },
                )
            }
        }
    }

    fun addTheme(name: String, from: Long, to: Long) {
        val top = Color(from)
        val text = if (top.luminance() > 0.5f) 0xFF14130FL else 0xFFFFFFFFL
        change { d ->
            val base = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(18).ifEmpty { "theme" }
            var id = base
            var n = 2
            while (d.themes.any { it.id == id }) id = "$base-${n++}"
            d.copy(themes = d.themes + PackTheme(id, name.trim().take(24), from, to, text))
        }
    }

    /** Leaves without saving: pictures uploaded for it go again. */
    fun cancel() {
        val draft = _state.value.editing ?: return
        _state.update { it.copy(editing = null) }
        if (draft.kind != PackKind.THEMES) {
            viewModelScope.launch { admin.tidyPackFiles(draft.id, draft.saved?.files.orEmpty().map { it.path }) }
        }
    }

    fun save(publish: Boolean) {
        val draft = _state.value.editing ?: return
        if (!draft.ready || _state.value.busy != null) return
        viewModelScope.launch {
            _state.update { it.copy(busy = "Saving…") }
            val pack = ContentPack(
                id = draft.id, kind = draft.kind, name = draft.name.trim(), description = draft.description.trim(),
                verifiedOnly = draft.verifiedOnly, version = draft.saved?.version ?: 1, size = draft.files.sumOf { it.size },
                files = draft.files, themes = draft.themes,
            )
            val saved = admin.savePack(pack)
            val published = if (saved is AppResult.Success && publish) admin.publishPack(draft.id, true) else saved
            if (saved is AppResult.Success) {
                if (draft.kind != PackKind.THEMES) admin.tidyPackFiles(draft.id, draft.files.map { it.path })
                _state.update {
                    it.copy(
                        editing = null,
                        notice = if (publish && published is AppResult.Success) "Published. Phones see it next time they check."
                        else if (draft.saved?.published == true) "Saved. Phones that have it update by themselves." else "Saved, not published yet.",
                    )
                }
                load()
            } else {
                _state.update { it.copy(error = "The pack didn't save. Check the name and try again.") }
            }
            _state.update { it.copy(busy = null) }
        }
    }

    fun publish(pack: ContentPack, publish: Boolean) {
        viewModelScope.launch {
            when (admin.publishPack(pack.id, publish)) {
                is AppResult.Success -> {
                    _state.update { it.copy(notice = if (publish) "Published." else "Hidden. Phones that have it remove it at their next check.") }
                    load()
                }
                is AppResult.Failure -> _state.update { it.copy(error = "That didn't change. Try again.") }
            }
        }
    }

    fun delete(pack: ContentPack) {
        viewModelScope.launch {
            _state.update { it.copy(busy = "Deleting…") }
            when (admin.deletePack(pack.id)) {
                is AppResult.Success -> {
                    _state.update { it.copy(notice = "Deleted. Phones that have it remove it at their next check.") }
                    load()
                }
                is AppResult.Failure -> _state.update { it.copy(error = "The pack wasn't deleted. Try again.") }
            }
            _state.update { it.copy(busy = null) }
        }
    }
}

@Composable
fun PacksAdminTab(vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    val state by vm.state.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(state.notice) {
        state.notice?.let { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show(); vm.dismiss() }
    }
    state.editing?.let { draft ->
        PackEditor(draft, state, vm)
        return
    }
    var deleting by remember { mutableStateOf<ContentPack?>(null) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        state.error?.let { e -> item(key = "error") { ErrorLine(e, vm::dismiss) } }
        state.occasions?.takeIf { it.isNotEmpty() }?.let { list -> item(key = "festivals") { FestivalsCard(list, state, vm) } }
        item(key = "event") { EventIconCard(state, vm) }
        item(key = "new") {
            Column {
                Text("Packs", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.padding(top = 8.dp))
                Text(
                    "Stickers, wallpapers and chat themes people download inside Relay. Edits reach phones that have the pack by themselves.",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                )
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PackKind.entries.forEach { kind ->
                        OutlinedButton(onClick = { vm.newPack(kind) }, shape = CircleShape) { Text("New ${kind.label.lowercase()} pack") }
                    }
                }
            }
        }
        val packs = state.packs
        when {
            packs == null && state.failed -> item(key = "failed") {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                    Text("This didn't load.", color = colors.textSecondary)
                    OutlinedButton(onClick = vm::load, modifier = Modifier.padding(top = 8.dp)) { Text("Try again") }
                }
            }
            packs == null -> item(key = "loading") {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(24.dp))
                }
            }
            packs.isEmpty() -> item(key = "none") {
                Text("No packs yet. Make one above.", color = colors.textSecondary, modifier = Modifier.padding(vertical = 16.dp))
            }
            else -> items(packs, key = { it.id }) { pack ->
                AdminPackCard(pack, onEdit = { vm.edit(pack) }, onPublish = { vm.publish(pack, !pack.published) }, onDelete = { deleting = pack })
            }
        }
    }
    deleting?.let { pack ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete ${pack.name}?", color = colors.textPrimary) },
            text = { Text("It goes from Relay and from every phone that downloaded it. Stickers already sent stay in their chats.", color = colors.textSecondary) },
            confirmButton = { TextButton(onClick = { vm.delete(pack); deleting = null }) { Text("Delete", color = colors.destructive, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun ErrorLine(text: String, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(color = colors.destructive.copy(alpha = 0.1f), shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().clickable(onClick = onDismiss)) {
        Text(text, color = colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
    }
}

@Composable
private fun FestivalsCard(list: List<com.talkora.core.contracts.Occasion>, state: PacksAdminState, vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    var editing by remember { mutableStateOf<com.talkora.core.contracts.Occasion?>(null) }
    var confirming by remember { mutableStateOf<com.talkora.core.contracts.Occasion?>(null) }
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceElevated, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Festivals", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                "Switch a festival on to publish its stickers, wallpapers and chat themes and send its greeting to everyone in the Relay chat. The greeting goes out once a year. Off hides its packs.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(top = 2.dp),
            )
            list.forEach { o ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(o.name, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOf(
                                if (o.packs == 1) "1 pack" else "${o.packs} packs",
                                when {
                                    o.greetedAt == null -> "greeting not sent yet"
                                    else -> "greeting sent " + java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(o.greetedAt!!))
                                },
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                        )
                        TextButton(onClick = { editing = o }, enabled = state.busy == null, contentPadding = PaddingValues(0.dp)) {
                            Text("Edit greeting", color = colors.accent, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                    Switch(
                        checked = o.live,
                        onCheckedChange = { on -> if (on) confirming = o else vm.setOccasion(o, false) },
                        enabled = state.busy == null && o.packs > 0,
                    )
                }
            }
        }
    }
    confirming?.let { o ->
        val alreadySent = o.greetedAt != null && System.currentTimeMillis() - o.greetedAt!! < 180L * 24 * 60 * 60 * 1000
        AlertDialog(
            onDismissRequest = { confirming = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Switch on ${o.name}?", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        if (alreadySent) "Its packs go live for everyone. The greeting already went out this year, so it won't be sent again."
                        else "Its packs go live for everyone, and this greeting goes to everyone in the Relay chat right away:",
                        color = colors.textSecondary,
                    )
                    if (!alreadySent) {
                        Surface(shape = RoundedCornerShape(12.dp), color = colors.background, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) {
                            Column(Modifier.padding(12.dp)) {
                                Text(o.title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                Text(o.body, color = colors.textSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.setOccasion(o, true); confirming = null }) { Text(if (alreadySent) "Switch on" else "Switch on and send", color = colors.accent, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton(onClick = { confirming = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
    editing?.let { o ->
        var title by remember(o.id) { mutableStateOf(o.title) }
        var body by remember(o.id) { mutableStateOf(o.body) }
        AlertDialog(
            onDismissRequest = { editing = null },
            containerColor = colors.surfaceElevated,
            title = { Text("${o.name} greeting", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(title, { title = it.take(120) }, label = { Text("Title") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(body, { body = it.take(1500) }, label = { Text("Message") }, minLines = 4, maxLines = 8, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.saveGreeting(o, title, body); editing = null }, enabled = title.isNotBlank() && body.isNotBlank()) {
                    Text("Save", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel", color = colors.textSecondary) } },
        )
    }
}

@Composable
private fun EventIconCard(state: PacksAdminState, vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceElevated, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("App icon for an event", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                "Every phone switches to this icon the next time Relay opens, and back when you choose Normal. People who picked their own icon keep it.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                eventIconChoices.forEach { choice ->
                    val chosen = state.eventIcon == choice.id
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(enabled = state.busy == null && !chosen) { vm.setEventIcon(choice.id) }.padding(vertical = 4.dp),
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp))
                                .background(Brush.linearGradient(listOf(choice.from, choice.to)))
                                .then(if (chosen) Modifier.border(BorderStroke(3.dp, colors.accent), RoundedCornerShape(16.dp)) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(painterResource(R.drawable.ic_talkora_mark), contentDescription = null, tint = choice.mark, modifier = Modifier.size(28.dp))
                        }
                        Text(
                            choice.label, style = MaterialTheme.typography.labelSmall, maxLines = 2,
                            color = if (chosen) colors.accent else colors.textSecondary,
                            fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
            }
            if (state.busy != null) {
                Text(state.busy, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun AdminPackCard(pack: ContentPack, onEdit: () -> Unit, onPublish: () -> Unit, onDelete: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceElevated, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            PackPreview(pack, null)
            Spacer(Modifier.height(10.dp))
            Text(pack.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
            Text(
                listOf(pack.kind.label, packCount(pack), packSize(pack.size), "version ${pack.version}", if (pack.verifiedOnly) "Verified only" else "")
                    .filter { it.isNotEmpty() }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            )
            Text(
                if (pack.published) "Published" else "Not published",
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                color = if (pack.published) colors.accent else colors.textMuted, modifier = Modifier.padding(top = 4.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
                TextButton(onClick = onEdit) { Text("Edit", color = colors.accent) }
                TextButton(onClick = onPublish) { Text(if (pack.published) "Hide" else "Publish", color = colors.accent) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDelete) { Text("Delete", color = colors.destructive) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackEditor(draft: PackDraft, state: PacksAdminState, vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    val busy = state.busy != null
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { vm.addPictures(it) }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxSize()) {
        item(key = "title") {
            Text(
                (if (draft.saved == null) "New " else "Edit ") + draft.kind.label.lowercase() + " pack",
                style = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
            )
        }
        state.error?.let { e -> item(key = "error") { ErrorLine(e, vm::dismiss) } }
        item(key = "fields") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    draft.name, { v -> vm.change { it.copy(name = v.take(40)) } }, label = { Text("Name, like Christmas 2026") },
                    singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    draft.description, { v -> vm.change { it.copy(description = v.take(160)) } }, label = { Text("Short description (optional)") },
                    enabled = !busy, modifier = Modifier.fillMaxWidth(),
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Verified only", style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary)
                        Text("Only Relay Verified people can download it.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    Switch(draft.verifiedOnly, { v -> vm.change { it.copy(verifiedOnly = v) } }, enabled = !busy)
                }
            }
        }
        if (draft.kind == PackKind.THEMES) {
            item(key = "themes") { ThemeMaker(draft, busy, vm) }
        } else {
            item(key = "files") {
                Column {
                    Text(
                        "${draft.files.size} of 60 pictures" + if (draft.kind == PackKind.STICKERS) " · shrunk to 512 px WebP; a GIF stays animated" else " · shrunk to 1600 px",
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    val columns = if (draft.kind == PackKind.STICKERS) 4 else 3
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), maxItemsInEachRow = columns) {
                        draft.files.forEach { file ->
                            Box(Modifier.weight(1f).aspectRatio(if (draft.kind == PackKind.STICKERS) 1f else 0.62f)) {
                                AsyncImage(
                                    model = MediaRef("relay-files/${file.path}"), contentDescription = null,
                                    contentScale = if (draft.kind == PackKind.STICKERS) ContentScale.Fit else ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(colors.surfaceSubtle),
                                )
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(24.dp).clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.55f))
                                        .clickable(enabled = !busy) { vm.change { d -> d.copy(files = d.files - file) } },
                                    contentAlignment = Alignment.Center,
                                ) { Icon(TalkoraIcons.Close, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(14.dp)) }
                            }
                        }
                        // Keeps the last row's pictures the same size as the others.
                        repeat((columns - draft.files.size % columns) % columns) { Spacer(Modifier.weight(1f)) }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        enabled = !busy && draft.files.size < 60, shape = CircleShape,
                    ) { Text("Add pictures") }
                }
            }
        }
        item(key = "actions") {
            Column {
                state.busy?.let {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = vm::cancel, enabled = !busy) { Text("Cancel", color = colors.textSecondary) }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(onClick = { vm.save(publish = false) }, enabled = !busy && draft.ready, shape = CircleShape) { Text("Save") }
                    if (draft.saved?.published != true) {
                        Button(
                            onClick = { vm.save(publish = true) }, enabled = !busy && draft.ready, shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        ) { Text("Save & publish") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ThemeMaker(draft: PackDraft, busy: Boolean, vm: PacksAdminViewModel) {
    val colors = TalkoraTheme.colors
    var name by remember { mutableStateOf("") }
    var top by remember { mutableStateOf(themePalette[0]) }
    var bottom by remember { mutableStateOf(themePalette[1]) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        draft.themes.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(Brush.verticalGradient(listOf(Color(t.to), Color(t.from)))))
                Spacer(Modifier.width(10.dp))
                Text(t.name, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.change { d -> d.copy(themes = d.themes - t) } }, enabled = !busy) { Text("Remove", color = colors.destructive) }
            }
        }
        Surface(shape = RoundedCornerShape(16.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // What a bubble in this theme looks like.
                    val text = if (Color(top).luminance() > 0.5f) Color(0xFF14130F) else Color.White
                    Box(
                        Modifier.clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(top), Color(bottom))))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                    ) { Text(name.ifBlank { "Happy holidays!" }, color = text) }
                }
                OutlinedTextField(name, { name = it.take(24) }, label = { Text("Theme name") }, singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
                Text("Top colour", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Swatches(top) { top = it }
                Text("Bottom colour", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Swatches(bottom) { bottom = it }
                OutlinedButton(
                    onClick = { vm.addTheme(name, top, bottom); name = "" },
                    enabled = !busy && name.isNotBlank() && draft.themes.size < 60, shape = CircleShape,
                ) { Text("Add theme") }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Swatches(chosen: Long, onPick: (Long) -> Unit) {
    val colors = TalkoraTheme.colors
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        themePalette.forEach { c ->
            Box(
                Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                    .then(if (c == chosen) Modifier.border(BorderStroke(3.dp, colors.textPrimary), CircleShape) else Modifier)
                    .clickable { onPick(c) },
            )
        }
    }
}
