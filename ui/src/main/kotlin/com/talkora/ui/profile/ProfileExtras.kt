package com.talkora.ui.profile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.NoteSong
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.relay.VerifiedPerk
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.stories.MusicPickerMode
import com.talkora.ui.stories.MusicPickerSheet
import com.talkora.ui.stories.NoteMusicCard
import com.talkora.ui.theme.TalkoraTheme

/** The Relay Verified name styles, in picker order. Keys match the server. */
internal enum class NameStyle(val key: String, val label: String, val colors: List<Color>) {
    AURORA("aurora", "Aurora", listOf(Color(0xFF22D3EE), Color(0xFF818CF8), Color(0xFFE879F9))),
    SUNSET("sunset", "Sunset", listOf(Color(0xFFF97316), Color(0xFFEC4899))),
    OCEAN("ocean", "Ocean", listOf(Color(0xFF0EA5E9), Color(0xFF10B981))),
    GOLD("gold", "Gold", listOf(Color(0xFFF59E0B), Color(0xFFFDE68A), Color(0xFFD97706))),
    CANDY("candy", "Candy", listOf(Color(0xFFF472B6), Color(0xFFA78BFA), Color(0xFF60A5FA))),
    ;

    val brush: Brush get() = Brush.linearGradient(colors)

    companion object {
        fun of(key: String?): NameStyle? = entries.firstOrNull { it.key == key }
    }
}

/** A display name, drawn in its gradient when the person picked a name style. */
@Composable
internal fun StyledName(
    text: String,
    style: String?,
    textStyle: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    textAlign: TextAlign? = null,
) {
    val named = NameStyle.of(style)
    Text(
        text = text,
        style = if (named != null) textStyle.copy(brush = named.brush) else textStyle,
        fontWeight = FontWeight.Bold,
        color = if (named != null) Color.Unspecified else color,
        textAlign = textAlign,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** Edit profile: the song on your profile. Free for everyone. */
@Composable
internal fun ProfileSongField(song: NoteSong?, busy: Boolean, onSet: (NoteSong?) -> Unit) {
    val colors = TalkoraTheme.colors
    var picking by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Text(
            text = "Profile song",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 6.dp),
        )
        Text(
            text = "A short clip you and your friends can play on your profile.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 10.dp),
        )
        if (song != null) {
            NoteMusicCard(song = song, autoPlay = false, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { picking = true }, enabled = !busy) { Text("Change", color = colors.accent) }
                TextButton(onClick = { onSet(null) }, enabled = !busy) { Text("Remove", color = colors.destructive) }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    drawRoundRect(
                        color = colors.dashedBorder,
                        cornerRadius = CornerRadius(27.dp.toPx(), 27.dp.toPx()),
                        style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)),
                    )
                }
                Surface(
                    onClick = { picking = true },
                    enabled = !busy,
                    shape = CircleShape,
                    color = Color.Transparent,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(TalkoraIcons.MusicNote, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Add a song", color = colors.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
    if (picking) {
        MusicPickerSheet(
            initialSong = song,
            mode = MusicPickerMode.NOTE,
            onDismiss = { picking = false },
            onPick = { picked -> picking = false; onSet(picked) },
        )
    }
}

/** Edit profile: the gradient for your name. Relay Verified. */
@Composable
internal fun NameStyleField(current: String?, name: String, busy: Boolean, onSet: (String?) -> Unit) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 6.dp),
        ) {
            Text("Name style", style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
            Spacer(Modifier.size(6.dp))
            VerifiedMark(size = 14.dp)
        }
        Text(
            text = if (verified.isVerified) "A gradient for your name on your profile and card."
            else "Relay Verified members can give their name a gradient.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.padding(start = 6.dp, top = 2.dp),
        )
        Spacer(Modifier.height(10.dp))
        StyledName(
            text = name.ifBlank { "Your name" }, style = current,
            textStyle = MaterialTheme.typography.titleLarge, color = colors.textPrimary,
            modifier = Modifier.padding(start = 6.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StyleChip("Plain", null, current == null, busy) { onSet(null) }
            NameStyle.entries.forEach { style ->
                StyleChip(style.label, style.brush, current == style.key, busy) {
                    if (verified.isVerified) onSet(style.key) else verified.onRequirePerk(VerifiedPerk.NAME_STYLES)
                }
            }
        }
    }
}

@Composable
private fun StyleChip(label: String, brush: Brush?, chosen: Boolean, busy: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .then(if (brush != null) Modifier.background(brush) else Modifier.background(colors.surfaceSubtle))
                .then(if (chosen) Modifier.border(3.dp, colors.accent, CircleShape) else Modifier)
                .clickable(enabled = !busy && !chosen, onClick = onClick),
        )
        Text(
            label, style = MaterialTheme.typography.labelSmall,
            color = if (chosen) colors.accent else colors.textSecondary,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/**
 * On a profile: a small pill with the song's title. Tapping it brings up a sheet that plays the clip beside the
 * person's photo. On your own profile ([onEdit], [onRemove]) the sheet also lets you change or remove it.
 */
@Composable
internal fun ProfileSongCard(
    song: NoteSong?,
    modifier: Modifier = Modifier,
    name: String = "",
    photo: com.talkora.core.contracts.MediaRef? = null,
    onEdit: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
) {
    if (song == null) return
    val colors = TalkoraTheme.colors
    var open by remember(song) { mutableStateOf(false) }
    Surface(
        onClick = { open = true },
        shape = CircleShape,
        color = colors.surfaceSubtle,
        border = androidx.compose.foundation.BorderStroke(0.75.dp, colors.divider.copy(alpha = 0.65f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Box(
                Modifier.size(22.dp).clip(CircleShape).background(colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(com.talkora.ui.icons.TalkoraIcons.MusicNote, contentDescription = null, tint = colors.accent, modifier = Modifier.size(13.dp))
            }
            Text(
                song.title,
                style = MaterialTheme.typography.labelLarge,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 180.dp),
            )
        }
    }
    if (open) {
        ProfileSongSheet(
            song = song, name = name, photo = photo,
            onEdit = onEdit?.let { edit -> { open = false; edit() } },
            onRemove = onRemove?.let { remove -> { open = false; remove() } },
            onDismiss = { open = false },
        )
    }
}

/** Slides up with the person's photo and a playing pill; the clip goes round until the sheet closes. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSongSheet(
    song: NoteSong,
    name: String,
    photo: com.talkora.core.contracts.MediaRef?,
    onEdit: (() -> Unit)?,
    onRemove: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember(song) { com.talkora.ui.stories.buildMusicExoPlayer(context) }
    var playing by remember(song) { mutableStateOf(true) }
    var loading by remember(song) { mutableStateOf(true) }
    var failed by remember(song) { mutableStateOf(false) }
    var progress by remember(song) { androidx.compose.runtime.mutableFloatStateOf(0f) }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(player) { onDispose { player.release() } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        player.pause()
        playing = false
    }
    androidx.compose.runtime.LaunchedEffect(song) {
        val clipMs = song.clipDurationMs.toLong().takeIf { it > 0L } ?: com.talkora.ui.stories.NOTE_CLIP_MS
        val result = com.talkora.ui.stories.OnlineMusicEngine.prepareSongOnPlayer(
            player = player, song = song, startMs = song.startMs,
            clipDurationMs = clipMs, playWhenReady = false,
        )
        loading = false
        failed = result.isFailure
        val resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        if (!failed && playing && resumed) {
            player.playWhenReady = true
        } else {
            playing = false
            player.pause()
        }
    }
    androidx.compose.runtime.LaunchedEffect(playing, loading, failed) {
        if (!loading && !failed) player.playWhenReady = playing
    }
    // How far through the clip: the ring around the button.
    androidx.compose.runtime.LaunchedEffect(player) {
        while (true) {
            val total = player.duration
            progress = if (total > 0) (player.currentPosition.toFloat() / total).coerceIn(0f, 1f) else 0f
            kotlinx.coroutines.delay(100)
        }
    }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 28.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                com.talkora.ui.components.TalkoraAvatar(name = name.ifBlank { song.title }, photo = photo, size = 72.dp)
                Surface(
                    onClick = { if (!loading && !failed) playing = !playing },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    border = androidx.compose.foundation.BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        Modifier.padding(start = 8.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
                            if (loading) {
                                androidx.compose.material3.CircularProgressIndicator(color = colors.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp))
                            } else {
                                androidx.compose.material3.CircularProgressIndicator(
                                    progress = { progress }, color = colors.accent, trackColor = colors.divider,
                                    strokeWidth = 2.5.dp, modifier = Modifier.size(30.dp),
                                )
                                Icon(
                                    if (playing && !failed) com.talkora.ui.icons.TalkoraIcons.Pause else com.talkora.ui.icons.TalkoraIcons.Play,
                                    contentDescription = if (playing) "Pause" else "Play",
                                    tint = colors.textPrimary, modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                        Text(
                            text = androidx.compose.ui.text.buildAnnotatedString {
                                append(song.title)
                                if (song.artist.isNotBlank()) {
                                    pushStyle(androidx.compose.ui.text.SpanStyle(color = colors.textSecondary, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
                                    append("  ·  " + song.artist)
                                    pop()
                                }
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (failed) {
                Text(
                    "This song can't play right now.", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    modifier = Modifier.padding(top = 12.dp).align(Alignment.CenterHorizontally),
                )
            }
            if (onEdit != null || onRemove != null) {
                Spacer(Modifier.height(24.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    onEdit?.let {
                        Surface(onClick = it, shape = RoundedCornerShape(12.dp), color = colors.surfaceSubtle, modifier = Modifier.weight(1f)) {
                            Text(
                                "Edit", color = colors.textPrimary, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(vertical = 13.dp),
                            )
                        }
                    }
                    onRemove?.let {
                        Surface(onClick = it, shape = RoundedCornerShape(12.dp), color = colors.surfaceSubtle, modifier = Modifier.weight(1f)) {
                            Text(
                                "Remove", color = colors.destructive, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(vertical = 13.dp),
                            )
                        }
                    }
                }
            }
        }
    }
    }
}
