package com.talkora.ui.stories

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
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
import kotlin.math.roundToInt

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

    suspend fun search(query: String): List<NoteSong> = searchResult(query).getOrDefault(emptyList())

    suspend fun searchResult(query: String): Result<List<NoteSong>> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            val encoded = URLEncoder.encode(clean, "UTF-8")
            val url = URL("https://itunes.apple.com/search?term=$encoded&entity=song&limit=25")
            var conn: HttpURLConnection? = null
            try {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "Relay-Android/1.0")
                }
                val code = conn.responseCode
                if (code !in 200..299) error("Music search failed ($code)")
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseItunesJson(body)
            } finally {
                conn?.disconnect()
            }
        }
    }

    internal fun parseItunesJson(raw: String): List<NoteSong> {
        val arr = JSONObject(raw).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<NoteSong>(arr.length())
        val seenUrls = HashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val title = item.optString("trackName").trim()
            val artist = item.optString("artistName").trim()
            val preview = item.optString("previewUrl").trim()
            if (title.isEmpty() || !preview.startsWith("https://") || !seenUrls.add(preview)) continue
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
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(previewUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("User-Agent", "Relay-Android/1.0")
                }
                if (conn.responseCode !in 200..299) return@runCatching null
                conn.inputStream.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            } finally {
                conn?.disconnect()
            }
            target.takeIf { it.exists() && it.length() > 1024L } ?: run {
                target.delete()
                null
            }
        }.getOrNull()
    }
}

internal fun musicClipMediaItem(previewUrl: String, startMs: Int, durationMs: Long = 15_000L): MediaItem {
    val start = startMs.toLong().coerceIn(0L, 15_000L)
    val end = (start + durationMs).coerceAtMost(29_500L)
    return MediaItem.Builder()
        .setUri(previewUrl)
        .setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(start)
                .setEndPositionMs(end)
                .build(),
        )
        .build()
}

internal fun buildMusicExoPlayer(context: Context): ExoPlayer {
    val attrs = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .build()
    return ExoPlayer.Builder(context)
        .setAudioAttributes(attrs, true)
        .build()
        .apply { repeatMode = Player.REPEAT_MODE_ONE }
}

/** Auto-playing 30-second song preview card used in Instagram-style Note sheets & composer. */
@Composable
fun NoteMusicCard(
    song: NoteSong,
    autoPlay: Boolean = true,
    paused: Boolean = false,
    onRemove: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var playing by remember(song.previewUrl, song.startMs) { mutableStateOf(autoPlay) }

    val player = remember(song.previewUrl, song.startMs) {
        buildMusicExoPlayer(context).apply {
            setMediaItem(musicClipMediaItem(song.previewUrl, song.startMs))
            prepare()
            playWhenReady = autoPlay && !paused
        }
    }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        playing = false
    }
    LaunchedEffect(playing, paused) {
        player.playWhenReady = playing && !paused
        if (!playing || paused) player.pause()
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


/**
 * Instagram-style music picker: search, then tap a song to open "choose the part", where a
 * 15-second window is dragged across the 30-second preview's waveform while it plays.
 */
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
    var searchError by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }
    // The song whose part is being chosen; null shows the search list.
    var trimming by remember { mutableStateOf(initialSong) }
    var startMs by remember { mutableIntStateOf((initialSong?.startMs ?: 0).coerceIn(0, MAX_CLIP_START_MS)) }
    // Where playback restarts from; only changes when a drag ends, so dragging doesn't stutter the audio.
    var playFromMs by remember { mutableIntStateOf(startMs) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf(true) }

    val player = remember { buildMusicExoPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        playing = false
    }

    LaunchedEffect(trimming?.previewUrl, playFromMs) {
        val song = trimming
        if (song == null) {
            player.pause()
            player.clearMediaItems()
        } else {
            player.setMediaItem(musicClipMediaItem(song.previewUrl, playFromMs))
            player.prepare()
            playing = true
            player.playWhenReady = true
        }
    }
    LaunchedEffect(playing) { player.playWhenReady = playing && trimming != null }
    LaunchedEffect(trimming?.previewUrl) {
        while (trimming != null) {
            positionMs = player.currentPosition.coerceIn(0L, CLIP_MS)
            delay(80)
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

    LaunchedEffect(activeTerm, retryToken) {
        loading = true
        searchError = null
        MusicSearchApi.searchResult(activeTerm).fold(
            onSuccess = { results = it },
            onFailure = {
                results = emptyList()
                searchError = "Couldn't load songs. Check your connection."
            },
        )
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
    ) {
        val chosen = trimming
        if (chosen != null) {
            SongPartChooser(
                song = chosen,
                startMs = startMs,
                positionMs = positionMs,
                playing = playing,
                onStartChange = { startMs = it },
                onStartSettled = { playFromMs = it },
                onTogglePlay = { playing = !playing },
                onBack = { trimming = null },
                onDone = { onPick(chosen.copy(startMs = startMs)) },
            )
            return@ModalBottomSheet
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text(
                text = "🎵 Choose music",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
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
                items(MusicSearchApi.quickPrompts, key = { it }) { prompt ->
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

            Spacer(Modifier.height(10.dp))
            if (loading) {
                Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = colors.accent)
                }
            } else if (searchError != null) {
                Column(
                    modifier = Modifier.fillMaxWidth().height(180.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(searchError!!, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        onClick = { retryToken++ },
                        shape = CircleShape,
                        color = colors.accent,
                    ) {
                        Text(
                            text = "Retry",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                        )
                    }
                }
            } else if (results.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text("No songs found. Try another title or artist.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                LazyColumn(modifier = Modifier.fillMaxWidth().height(360.dp)) {
                    items(results, key = { it.previewUrl }) { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    startMs = 0
                                    playFromMs = 0
                                    trimming = track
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
                                    color = colors.textPrimary,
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
                            Icon(
                                TalkoraIcons.ChevronRight,
                                contentDescription = "Choose the part",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** "Choose the part": drag the highlighted 15s window across the waveform; it plays as you go. */
@Composable
private fun SongPartChooser(
    song: NoteSong,
    startMs: Int,
    positionMs: Long,
    playing: Boolean,
    onStartChange: (Int) -> Unit,
    onStartSettled: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val bars = remember(song.previewUrl) { songWaveform(song.previewUrl, WAVE_BARS) }
    val latestStart by rememberUpdatedState(startMs)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Surface(onClick = onBack, shape = CircleShape, color = colors.surfaceSubtle, modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Back, contentDescription = "Back to songs", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                }
            }
            Text(
                "Choose the part",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            Surface(onClick = onDone, shape = CircleShape, color = colors.accent) {
                Text(
                    "Done",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Box(
            modifier = Modifier
                .size(150.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(colors.surfaceSubtle)
                .clickable(onClick = onTogglePlay),
            contentAlignment = Alignment.Center,
        ) {
            if (song.artworkUrl != null) {
                AsyncImage(song.artworkUrl, song.title, contentScale = ContentScale.Crop, modifier = Modifier.size(150.dp))
            } else {
                Text("🎵", fontSize = 44.sp)
            }
            Surface(shape = CircleShape, color = Color.Black.copy(alpha = 0.45f), modifier = Modifier.size(46.dp)) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                        contentDescription = if (playing) "Pause" else "Play",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(song.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(song.artist, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(18.dp))
        Text(
            "${clock(startMs.toLong())} – ${clock(startMs + CLIP_MS)}",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(8.dp))

        val accent = colors.accent
        val idle = colors.textSecondary.copy(alpha = 0.35f)
        val windowFill = colors.accent.copy(alpha = 0.14f)
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(72.dp),
        ) {
            val widthPx = constraints.maxWidth.toFloat()
            val windowPx = widthPx * WINDOW_FRACTION
            val travelPx = (widthPx - windowPx).coerceAtLeast(1f)
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(song.previewUrl, widthPx) {
                        var dragX = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { dragX = latestStart / MAX_CLIP_START_MS.toFloat() * travelPx },
                            onDragEnd = { onStartSettled((dragX / travelPx * MAX_CLIP_START_MS).roundToInt().coerceIn(0, MAX_CLIP_START_MS)) },
                            onDragCancel = { onStartSettled((dragX / travelPx * MAX_CLIP_START_MS).roundToInt().coerceIn(0, MAX_CLIP_START_MS)) },
                        ) { change, dx ->
                            change.consume()
                            dragX = (dragX + dx).coerceIn(0f, travelPx)
                            onStartChange((dragX / travelPx * MAX_CLIP_START_MS).roundToInt().coerceIn(0, MAX_CLIP_START_MS))
                        }
                    }
                    .pointerInput(song.previewUrl, widthPx) {
                        detectTapGestures { offset ->
                            // Tap to centre the window on that point.
                            val x = offset.x - windowPx / 2f
                            val ms = (x / travelPx * MAX_CLIP_START_MS).roundToInt().coerceIn(0, MAX_CLIP_START_MS)
                            onStartChange(ms)
                            onStartSettled(ms)
                        }
                    },
            ) {
                val windowLeft = startMs / MAX_CLIP_START_MS.toFloat() * travelPx
                val played = windowLeft + windowPx * (positionMs.toFloat() / CLIP_MS).coerceIn(0f, 1f)
                drawRoundRect(windowFill, Offset(windowLeft, 0f), Size(windowPx, size.height), CornerRadius(14.dp.toPx()))
                val slot = size.width / bars.size
                val barW = slot * 0.55f
                bars.forEachIndexed { i, h ->
                    val x = i * slot + (slot - barW) / 2f
                    val barH = size.height * 0.75f * h
                    val inWindow = x >= windowLeft && x <= windowLeft + windowPx
                    val color = when {
                        !inWindow -> idle
                        x <= played -> accent
                        else -> accent.copy(alpha = 0.5f)
                    }
                    drawRoundRect(color, Offset(x, (size.height - barH) / 2f), Size(barW, barH), CornerRadius(barW / 2f))
                }
                drawRoundRect(accent, Offset(windowLeft, 0f), Size(windowPx, size.height), CornerRadius(14.dp.toPx()), style = Stroke(2.dp.toPx()))
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "Drag the box to pick which 15 seconds play on your story",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

private fun clock(ms: Long): String {
    val s = (ms / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

/**
 * A stable, song-looking waveform for the preview. iTunes gives no amplitude data and decoding
 * the clip just to draw bars isn't worth it, so heights come from the song's URL.
 */
internal fun songWaveform(seed: String, count: Int): List<Float> {
    val random = java.util.Random(seed.hashCode().toLong())
    var level = 0.5f
    return List(count) { i ->
        level = (level + (random.nextFloat() - 0.5f) * 0.5f).coerceIn(0.2f, 1f)
        val beat = if (i % 4 == 0) 0.15f else 0f
        (level + beat).coerceIn(0.18f, 1f)
    }
}

/** iTunes previews are 30 seconds; the story uses 15 of them. */
internal const val CLIP_MS = 15_000L
internal const val MAX_CLIP_START_MS = 15_000
private const val WINDOW_FRACTION = 0.5f
private const val WAVE_BARS = 56
