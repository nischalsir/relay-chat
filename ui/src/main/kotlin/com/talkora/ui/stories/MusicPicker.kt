package com.talkora.ui.stories

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import coil3.compose.AsyncImage
import com.talkora.core.contracts.NoteSong
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** Free, keyless iTunes Search API client for 30-second AAC song previews & album artwork. */
object MusicSearchApi {
    val quickPrompts = listOf(
        "Nepali hits",
        "Sajjan Raj Vaidya",
        "Arijit Singh",
        "The Weeknd",
        "Taylor Swift",
        "Lofi chill",
    )

    suspend fun search(query: String): List<NoteSong> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = URL("https://itunes.apple.com/search?term=$encoded&entity=song&limit=25")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "Relay-Android/1.0")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            parseItunesJson(body)
        }.getOrDefault(emptyList())
    }

    internal fun parseItunesJson(raw: String): List<NoteSong> {
        val arr = JSONObject(raw).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<NoteSong>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("trackName").trim()
            val artist = item.optString("artistName").trim()
            val preview = item.optString("previewUrl").trim()
            if (title.isEmpty() || !preview.startsWith("https://")) continue
            val art = item.optString("artworkUrl100").trim()
                .takeIf { it.startsWith("https://") }
                ?.replace("100x100bb", "300x300bb")
            out += NoteSong(
                title = title.take(120),
                artist = artist.take(120),
                artworkUrl = art,
                previewUrl = preview,
                startMs = 0,
            )
        }
        return out
    }

    /** Downloads a 30s preview clip into cache so Media3 Transformer can mux it into a story MP4. */
    suspend fun downloadPreview(context: Context, previewUrl: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.cacheDir, "music").apply { mkdirs() }
            dir.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 6 * 3_600_000L }?.forEach { it.delete() }
            val target = File(dir, "clip_${UUID.randomUUID()}.m4a")
            val conn = (URL(previewUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "Relay-Android/1.0")
            }
            conn.inputStream.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            conn.disconnect()
            target.takeIf { it.exists() && it.length() > 1024L }
        }.getOrNull()
    }
}

/** Auto-playing 30-second song preview card used in Instagram-style Note sheets & composer. */
@Composable
fun NoteMusicCard(
    song: NoteSong,
    autoPlay: Boolean = true,
    onRemove: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var playing by remember(song.previewUrl) { mutableStateOf(autoPlay) }

    val player = remember(song.previewUrl) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(song.previewUrl))
            repeatMode = Player.REPEAT_MODE_ONE
            prepare()
            if (song.startMs > 0) seekTo(song.startMs.toLong())
            playWhenReady = autoPlay
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    LaunchedEffect(playing) {
        player.playWhenReady = playing
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surfaceSubtle,
        border = BorderStroke(0.75.dp, colors.divider),
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                if (song.artworkUrl != null) {
                    AsyncImage(
                        model = song.artworkUrl,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp),
                    )
                } else {
                    Text("🎵", fontSize = 20.sp)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = song.artist.ifBlank { "Music preview" },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = { playing = !playing },
                shape = CircleShape,
                color = colors.accent.copy(alpha = 0.16f),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                        contentDescription = if (playing) "Pause song" else "Play song",
                        tint = colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            if (onRemove != null) {
                Surface(
                    onClick = onRemove,
                    shape = CircleShape,
                    color = colors.surfaceElevated,
                    modifier = Modifier.size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Remove song", tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
    }
}

/** Instagram-style live song search, preview, and 15-second clip picker bottom sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPickerSheet(
    initialSong: NoteSong? = null,
    onDismiss: () -> Unit,
    onPick: (NoteSong) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var activeTerm by remember { mutableStateOf(MusicSearchApi.quickPrompts.first()) }
    var results by remember { mutableStateOf<List<NoteSong>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var previewing by remember { mutableStateOf<NoteSong?>(initialSong) }
    var startSec by remember(previewing?.previewUrl) {
        mutableIntStateOf(((previewing?.startMs ?: 0) / 1000).coerceIn(0, 15))
    }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            repeatMode = Player.REPEAT_MODE_ONE
        }
    }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }

    LaunchedEffect(previewing?.previewUrl) {
        val song = previewing
        if (song == null) {
            player.pause()
            player.clearMediaItems()
        } else {
            player.setMediaItem(MediaItem.fromUri(song.previewUrl))
            player.prepare()
            player.seekTo(startSec * 1000L)
            player.playWhenReady = true
        }
    }

    LaunchedEffect(query) {
        if (query.trim().length >= 2) {
            delay(320)
            activeTerm = query.trim()
        } else if (query.isBlank()) {
            activeTerm = MusicSearchApi.quickPrompts.first()
        }
    }

    LaunchedEffect(activeTerm) {
        loading = true
        results = MusicSearchApi.search(activeTerm)
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "🎵 Choose music",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                previewing?.let { chosen ->
                    Surface(
                        onClick = { onPick(chosen.copy(startMs = startSec * 1000)) },
                        shape = CircleShape,
                        color = colors.accent,
                    ) {
                        Text(
                            text = "Use song",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            // Search pill
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceSubtle,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) {
                            Text("Search songs, artists, Nepali, Hindi…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it.take(80) },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(colors.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                if (query.isNotBlank()) activeTerm = query.trim()
                            }),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (query.isNotEmpty()) {
                        Icon(
                            TalkoraIcons.Close,
                            contentDescription = "Clear search",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(16.dp).clickable { query = "" },
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(MusicSearchApi.quickPrompts) { prompt ->
                    val selected = activeTerm == prompt && query.isBlank()
                    Surface(
                        onClick = { query = ""; activeTerm = prompt },
                        shape = CircleShape,
                        color = if (selected) colors.accent else colors.surfaceSubtle,
                    ) {
                        Text(
                            text = prompt,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) Color.White else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            // Clip start scrubber when previewing a track
            previewing?.let { chosen ->
                Spacer(Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.accentSoft,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Clip start: ${startSec}s – ${startSec + 15}s",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.accent,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = chosen.title,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Slider(
                            value = startSec.toFloat(),
                            onValueChange = { startSec = it.toInt().coerceIn(0, 15) },
                            onValueChangeFinished = { player.seekTo(startSec * 1000L) },
                            valueRange = 0f..15f,
                            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            if (loading) {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
            } else if (results.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text("No songs found. Try another title or artist.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                    items(results, key = { it.previewUrl }) { track ->
                        val isPlaying = previewing?.previewUrl == track.previewUrl
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isPlaying) colors.accentSoft else Color.Transparent)
                                .clickable {
                                    previewing = if (isPlaying) null else track
                                }
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.surfaceSubtle),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (track.artworkUrl != null) {
                                    AsyncImage(
                                        model = track.artworkUrl,
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.size(46.dp),
                                    )
                                } else {
                                    Text("🎵", fontSize = 18.sp)
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPlaying) colors.accent else colors.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Surface(
                                onClick = {
                                    onPick(track.copy(startMs = if (isPlaying) startSec * 1000 else 0))
                                },
                                shape = CircleShape,
                                color = if (isPlaying) colors.accent else colors.surfaceSubtle,
                            ) {
                                Text(
                                    text = if (isPlaying) "Use" else "Pick",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isPlaying) Color.White else colors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
