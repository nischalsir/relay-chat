package com.talkora.ui.packs

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ContentPack
import com.talkora.core.contracts.ContentPacks
import com.talkora.core.contracts.InstalledPack
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.PackKind
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.theme.ChatTheme
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Opens the Packs page from anywhere: the sticker panel, the theme picker. */
val LocalOpenPacks = staticCompositionLocalOf<(() -> Unit)?> { null }

@HiltViewModel
class PacksViewModel @Inject constructor(private val packs: ContentPacks) : ViewModel() {
    val catalog = packs.catalog
    val installed = packs.installed
    val downloading = packs.downloading
    val eventIcon = packs.eventIcon
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    fun refresh(force: Boolean = false) {
        viewModelScope.launch {
            if (force) _loading.value = true
            val result = packs.refresh(force)
            _loading.value = false
            if (force && result is AppResult.Failure) _error.value = "Packs didn't load. Check your connection and try again."
        }
    }

    fun download(id: String) {
        viewModelScope.launch {
            if (packs.download(id) is AppResult.Failure) _error.value = "That pack didn't download. Try again."
        }
    }

    fun remove(id: String) {
        viewModelScope.launch { packs.remove(id) }
    }

    fun dismissError() {
        _error.value = null
    }
}

/** A downloaded pack's chat themes, ready for the theme picker. Ids look like pack:<pack>:<theme>. */
fun packThemes(installed: List<InstalledPack>): List<ChatTheme> = installed
    .filter { it.pack.kind == PackKind.THEMES }
    .flatMap { have ->
        have.pack.themes.map { t ->
            ChatTheme(
                id = "pack:${have.pack.id}:${t.id}", name = t.name, from = Color(t.from), to = Color(t.to), text = Color(t.text),
                verifiedOnly = have.pack.verifiedOnly,
            )
        }
    }

internal fun packSize(bytes: Long): String = when {
    bytes <= 0 -> ""
    bytes < 1024 * 1024 -> "${(bytes / 1024).coerceAtLeast(1)} KB"
    else -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
}

internal fun packCount(pack: ContentPack): String = when (pack.kind) {
    PackKind.STICKERS -> "${pack.files.size} sticker${if (pack.files.size == 1) "" else "s"}"
    PackKind.WALLPAPERS -> "${pack.files.size} wallpaper${if (pack.files.size == 1) "" else "s"}"
    PackKind.THEMES -> "${pack.themes.size} chat theme${if (pack.themes.size == 1) "" else "s"}"
}

@Composable
fun PacksScreen(vm: PacksViewModel, onBack: () -> Unit) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val catalog by vm.catalog.collectAsStateWithLifecycle()
    val installed by vm.installed.collectAsStateWithLifecycle()
    val downloading by vm.downloading.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh(force = true) }
    val have = installed.associateBy { it.pack.id }
    Column(Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()) {
        Box(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) { SubScreenTopBar(title = "Packs", onBack = onBack) }
        error?.let { TalkoraErrorBanner(message = it, onDismiss = vm::dismissError, modifier = Modifier.padding(horizontal = 16.dp)) }
        LazyColumn(contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item(key = "intro") {
                Text(
                    "New stickers, wallpapers and chat themes from the Relay team. They download inside Relay, with no app update, and keep themselves up to date.",
                    style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
            }
            if (catalog.isEmpty()) {
                item(key = "empty") {
                    Box(Modifier.fillMaxWidth().padding(vertical = 40.dp), contentAlignment = Alignment.Center) {
                        if (loading) CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(24.dp))
                        else Text("No packs yet. New ones come for festivals and events.", color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            PackKind.entries.forEach { kind ->
                val packs = catalog.filter { it.kind == kind }
                if (packs.isEmpty()) return@forEach
                item(key = "head_${kind.name}") {
                    Text(
                        kind.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary,
                        modifier = Modifier.padding(start = 4.dp, top = 10.dp),
                    )
                }
                items(packs, key = { it.id }) { pack ->
                    val mine = have[pack.id]
                    PackCard(
                        pack = pack,
                        installed = mine,
                        progress = downloading[pack.id],
                        locked = pack.verifiedOnly && !verified.isVerified,
                        onDownload = { vm.download(pack.id) },
                        onRemove = { vm.remove(pack.id) },
                        onLocked = verified.onOpenVerifiedPage,
                    )
                }
            }
        }
    }
}

@Composable
private fun PackCard(
    pack: ContentPack,
    installed: InstalledPack?,
    progress: Float?,
    locked: Boolean,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
    onLocked: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceElevated, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            PackPreview(pack, installed)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(pack.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (pack.verifiedOnly) {
                            Spacer(Modifier.width(6.dp))
                            com.talkora.ui.relay.VerifiedMark(size = 15.dp)
                        }
                    }
                    Text(
                        listOf(packCount(pack), packSize(pack.size)).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    )
                }
                Spacer(Modifier.width(10.dp))
                val updating = installed != null && installed.pack.version < pack.version
                when {
                    progress != null -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(progress = { progress }, strokeWidth = 3.dp, color = colors.accent, modifier = Modifier.size(28.dp))
                    }
                    installed != null && !updating -> OutlinedButton(onClick = onRemove, shape = CircleShape) { Text("Remove", color = colors.textSecondary) }
                    else -> Button(
                        onClick = if (locked) onLocked else onDownload,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    ) { Text(if (locked) "Verified" else if (updating) "Update" else "Download") }
                }
            }
            if (pack.description.isNotBlank()) {
                Text(pack.description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}

/** The first few pictures, from the phone once downloaded, else from Relay's storage; or the themes' colours. */
@Composable
internal fun PackPreview(pack: ContentPack, installed: InstalledPack?) {
    val colors = TalkoraTheme.colors
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        if (pack.kind == PackKind.THEMES) {
            pack.themes.take(5).forEach { t ->
                Box(
                    Modifier.weight(1f).aspectRatio(1f).clip(CircleShape)
                        .background(Brush.verticalGradient(listOf(Color(t.to), Color(t.from)))),
                )
            }
            repeat((5 - pack.themes.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
        } else {
            val count = if (pack.kind == PackKind.STICKERS) 4 else 3
            val ratio = if (pack.kind == PackKind.STICKERS) 1f else 0.62f
            pack.files.take(count).forEachIndexed { i, file ->
                val model: Any = installed?.files?.getOrNull(i) ?: MediaRef("relay-files/${file.path}")
                AsyncImage(
                    model = model, contentDescription = null,
                    contentScale = if (pack.kind == PackKind.STICKERS) ContentScale.Fit else ContentScale.Crop,
                    modifier = Modifier.weight(1f).aspectRatio(ratio).clip(RoundedCornerShape(12.dp))
                        .background(if (pack.kind == PackKind.STICKERS) Color.Transparent else colors.surfaceSubtle),
                )
            }
            repeat((count - pack.files.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
        }
    }
}
