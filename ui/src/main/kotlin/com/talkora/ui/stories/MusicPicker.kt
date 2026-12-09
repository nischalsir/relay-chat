package com.talkora.ui.stories

import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import kotlinx.coroutines.delay
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/** Whether the Instagram music picker is opened for a Story (15s default, dark UI) or a Note (30s default). */
enum class MusicPickerMode {
    STORY,
    NOTE,
}

internal data class BrowseCategory(
    val title: String,
    val subtitle: String,
    val query: String,
    val section: String,
    val tint: Color,
)

/**
 * Online Music API facade backed by [OnlineMusicEngine].
 */
object MusicSearchApi {
    val quickPrompts = listOf(
        "Trending",
        "Nepali hits",
        "Sajjan Raj Vaidya",
        "Hindi hits",
        "Pop",
        "Chill & Lofi",
        "Hip-Hop",
    )

    internal val browseCategories = listOf(
        BrowseCategory("Nepali Hits", "Popular Nepali pop & indie", "Nepali top hits songs", "Genres", Color(0xFFE1306C)),
        BrowseCategory("Bollywood & Hindi", "Top Hindi & romantic tracks", "Bollywood trending hits Arijit Singh", "Genres", Color(0xFFF56040)),
        BrowseCategory("Pop", "Global chart toppers", "Top global pop hits", "Genres", Color(0xFF0095F6)),
        BrowseCategory("Hip-Hop & Rap", "Beats, rap & trap", "Trending hip hop rap songs", "Genres", Color(0xFF833AB4)),
        BrowseCategory("Indie & Acoustic", "Soft unplugged favorites", "Nepali indie acoustic songs", "Genres", Color(0xFFF77737)),
        BrowseCategory("Chill & Lofi", "Relaxed late-night vibes", "Chill lofi beats", "Moods", Color(0xFF10B981)),
        BrowseCategory("Romantic", "Warm love songs", "Romantic love songs", "Moods", Color(0xFFFD1D1D)),
        BrowseCategory("Party & Dance", "Upbeat dance floor tracks", "Upbeat party dance hits", "Moods", Color(0xFFC13584)),
    )

    suspend fun search(query: String): List<NoteSong> = searchResult(query).getOrDefault(emptyList())

    suspend fun searchResult(query: String): Result<List<NoteSong>> {
        val mapped = if (query.equals("Trending", ignoreCase = true)) "Top trending hit songs" else query
        return OnlineMusicEngine.searchSongsResult(mapped)
    }

    suspend fun suggestions(query: String): List<String> =
        OnlineMusicEngine.getSuggestions(query)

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
                durationMs = 30_000L,
            )
        }
        return out
    }

    /** Downloads the selected song into cache for Story MP4 export. */
    suspend fun downloadPreview(context: Context, song: NoteSong): File? =
        OnlineMusicEngine.downloadAudioForExport(context, song)

    /** Legacy overload kept for callers that only hold a URL. */
    suspend fun downloadPreview(context: Context, previewUrl: String): File? =
        OnlineMusicEngine.downloadAudioForExport(
            context,
            NoteSong(title = "Track", artist = "", previewUrl = previewUrl),
        )
}

internal fun musicClipMediaItem(
    previewUrl: String,
    startMs: Int,
    durationMs: Long = CLIP_MS,
    trackDurationMs: Long = 0L,
): MediaItem {
    val maxEnd = if (trackDurationMs > 0L) trackDurationMs else 29_500L
    val start = startMs.toLong().coerceIn(0L, (maxEnd - durationMs).coerceAtLeast(0L))
    val end = (start + durationMs).coerceAtMost(maxEnd)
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

private val IgPink = Color(0xFFE1306C)
private val IgBlue = Color(0xFF0095F6)
private val IgWaveGradient = Brush.horizontalGradient(
    listOf(Color(0xFFF56040), Color(0xFFE1306C), Color(0xFFC13584)),
)

/** Animated 3-bar equalizer indicator matching Instagram's active audio glyph. */
@Composable
internal fun AnimatedMusicEqualizer(
    playing: Boolean,
    tint: Color,
    modifier: Modifier = Modifier,
    barWidth: Dp = 2.5.dp,
    maxHeight: Dp = 14.dp,
) {
    val transition = rememberInfiniteTransition(label = "eq")
    val b1 by transition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq1",
    )
    val b2 by transition.animateFloat(
        initialValue = 0.95f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(340, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq2",
    )
    val b3 by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(500, easing = LinearEasing), RepeatMode.Reverse),
        label = "eq3",
    )
    val heights = if (playing) listOf(b1, b2, b3) else listOf(0.45f, 0.8f, 0.55f)
    Row(
        modifier = modifier.height(maxHeight),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        heights.forEach { frac ->
            Box(
                Modifier
                    .width(barWidth)
                    .height(maxHeight * frac)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(tint),
            )
        }
    }
}

/** Auto-playing song preview card used in Note sheets & composer. */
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
    var resolving by remember(song.previewUrl, song.startMs) { mutableStateOf(true) }
    var failed by remember(song.previewUrl, song.startMs) { mutableStateOf(false) }

    val player = remember(song.previewUrl, song.startMs) { buildMusicExoPlayer(context) }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        playing = false
    }
    LaunchedEffect(song.previewUrl, song.startMs, song.clipDurationMs) {
        resolving = true
        failed = false
        val clipMs = song.clipDurationMs.toLong()
            .takeIf { it >= MIN_CLIP_MS }
            ?.coerceAtMost(MAX_CLIP_MS)
            ?: NOTE_CLIP_MS
        val res = OnlineMusicEngine.prepareSongOnPlayer(
            player = player,
            song = song,
            startMs = song.startMs,
            clipDurationMs = clipMs,
            playWhenReady = autoPlay && !paused,
        )
        resolving = false
        failed = res.isFailure
    }
    LaunchedEffect(playing, paused, resolving, failed) {
        if (!resolving && !failed) {
            player.playWhenReady = playing && !paused
            if (!playing || paused) player.pause()
        }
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
                    Icon(TalkoraIcons.Waveform, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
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
                    text = when {
                        failed -> "Unavailable"
                        resolving -> "${song.artist.ifBlank { "Music" }} · Loading…"
                        else -> song.artist.ifBlank { "Music" }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Surface(
                onClick = { if (!resolving && !failed) playing = !playing },
                shape = CircleShape,
                color = colors.accent.copy(alpha = 0.16f),
                modifier = Modifier.size(36.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (resolving) {
                        CircularProgressIndicator(
                            color = colors.accent,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                    } else {
                        Icon(
                            imageVector = if (playing && !paused) TalkoraIcons.Pause else TalkoraIcons.Play,
                            contentDescription = if (playing) "Pause song" else "Play song",
                            tint = colors.accent,
                            modifier = Modifier.size(16.dp),
                        )
                    }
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

private enum class PickerTab(val label: String) {
    FOR_YOU("For you"),
    BROWSE("Browse"),
}

/**
 * Instagram-style Music Picker & Full-Song Part Scrubber.
 *
 * Mirrors Instagram's exact minimal sheet structure:
 * - Search bar directly beneath the drag handle (no bloated title chrome)
 * - Clean `For you` | `Browse` underline tabs
 * - Crisp square-artwork rows with circular Play/Pause preview rings
 * - Focused full-song horizontal scrolling waveform scrubber with centered highlight frame
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPickerSheet(
    initialSong: NoteSong? = null,
    mode: MusicPickerMode = MusicPickerMode.STORY,
    onDismiss: () -> Unit,
    onPick: (NoteSong) -> Unit,
) {
    val themeColors = TalkoraTheme.colors
    val context = LocalContext.current
    val darkSheet = mode == MusicPickerMode.STORY || themeColors.isDark

    // Instagram's authentic matte dark sheet (#121316) or clean light sheet (#FFFFFF)
    val sheetBg = if (darkSheet) Color(0xFF141518) else Color(0xFFFFFFFF)
    val inputBg = if (darkSheet) Color(0xFF26272C) else Color(0xFFF1F2F4)
    val surfaceRowBg = if (darkSheet) Color(0xFF1D1E22) else Color(0xFFF7F8FA)
    val primaryText = if (darkSheet) Color(0xFFF5F6F8) else Color(0xFF111214)
    val secondaryText = if (darkSheet) Color(0xFF9A9DA6) else Color(0xFF73767F)
    val hairline = if (darkSheet) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.08f)

    val defaultClipMs = if (mode == MusicPickerMode.NOTE) NOTE_CLIP_MS else CLIP_MS
    var selectedTab by remember { mutableStateOf(PickerTab.FOR_YOU) }
    var activeBrowse by remember { mutableStateOf<BrowseCategory?>(null) }
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeTerm by remember { mutableStateOf(MusicSearchApi.quickPrompts.first()) }
    var results by remember { mutableStateOf<List<NoteSong>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }

    // Inline row preview playback
    var previewingSong by remember { mutableStateOf<NoteSong?>(null) }
    var previewResolving by remember { mutableStateOf(false) }
    var previewPlaying by remember { mutableStateOf(false) }
    var previewProgress by remember { mutableStateOf(0f) }

    // Full-song scrubber stage (non-null shows Instagram's scrubber)
    var trimming by remember { mutableStateOf(initialSong) }
    var clipDurationMs by remember {
        mutableLongStateOf(
            initialSong?.clipDurationMs?.toLong()?.takeIf { it in MIN_CLIP_MS..MAX_CLIP_MS } ?: defaultClipMs,
        )
    }
    var trackDurationMs by remember(initialSong?.previewUrl) {
        mutableLongStateOf(effectiveTrackDurationMs(initialSong, defaultClipMs))
    }
    var startMs by remember { mutableIntStateOf((initialSong?.startMs ?: 0).coerceAtLeast(0)) }
    var playFromMs by remember { mutableIntStateOf(startMs) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var scrubberPlaying by remember { mutableStateOf(true) }
    var scrubberResolving by remember { mutableStateOf(false) }
    var scrubberReady by remember { mutableStateOf(false) }
    var seekTrigger by remember { mutableIntStateOf(0) }
    var scrubberRetryToken by remember { mutableIntStateOf(0) }
    var scrubberError by remember { mutableStateOf<String?>(null) }

    val player = remember { buildMusicExoPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        previewPlaying = false
        scrubberPlaying = false
    }

    // Load full unclipped song ONCE per track so scrubbing seeks instantaneously to any timestamp
    LaunchedEffect(trimming?.previewUrl, scrubberRetryToken) {
        val song = trimming
        if (song != null) {
            previewingSong = null
            previewPlaying = false
            previewResolving = false
            scrubberResolving = true
            scrubberReady = false
            scrubberError = null
            val res = OnlineMusicEngine.prepareFullSongOnPlayer(
                player = player,
                song = song,
                initialStartMs = playFromMs,
                playWhenReady = true,
            )
            scrubberResolving = false
            res.fold(
                onSuccess = { resolvedDur ->
                    if (resolvedDur != null && resolvedDur > 0L) {
                        trackDurationMs = resolvedDur
                        val maxClip = resolvedDur.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                        if (clipDurationMs > maxClip) clipDurationMs = maxClip
                        val maxStart = (resolvedDur - clipDurationMs).coerceAtLeast(0L).toInt()
                        if (startMs > maxStart) {
                            startMs = maxStart
                            playFromMs = maxStart
                        }
                    }
                    scrubberReady = true
                    scrubberPlaying = true
                    player.seekTo(playFromMs.toLong())
                    player.playWhenReady = true
                },
                onFailure = {
                    scrubberReady = false
                    scrubberPlaying = false
                    scrubberError = "Couldn't play this song. Try another."
                },
            )
        } else {
            scrubberReady = false
            if (previewingSong == null) {
                player.pause()
                player.clearMediaItems()
            }
        }
    }

    // Instant seek whenever user drags waveform, taps minimap, or taps replay (e.g. 60s)
    LaunchedEffect(playFromMs, seekTrigger, scrubberReady) {
        if (trimming != null && scrubberReady && scrubberError == null) {
            player.seekTo(playFromMs.toLong())
            positionMs = 0L
            scrubberPlaying = true
            player.playWhenReady = true
        }
    }

    // Load audio for inline list preview
    LaunchedEffect(previewingSong?.previewUrl) {
        val song = previewingSong ?: return@LaunchedEffect
        if (trimming != null) return@LaunchedEffect
        previewResolving = true
        previewPlaying = false
        previewProgress = 0f
        val res = OnlineMusicEngine.prepareSongOnPlayer(
            player = player,
            song = song,
            startMs = 0,
            clipDurationMs = 30_000L,
            playWhenReady = true,
        )
        previewResolving = false
        if (res.isSuccess) {
            previewPlaying = true
        } else {
            previewingSong = null
        }
    }

    LaunchedEffect(scrubberPlaying, scrubberReady, trimming != null) {
        if (trimming != null && scrubberReady && scrubberError == null) {
            player.playWhenReady = scrubberPlaying
            if (!scrubberPlaying) player.pause()
        }
    }
    LaunchedEffect(previewPlaying, previewResolving, previewingSong != null) {
        if (trimming == null && previewingSong != null && !previewResolving) {
            player.playWhenReady = previewPlaying
            if (!previewPlaying) player.pause()
        }
    }

    // Live playback loop: enforces exact [playFromMs, playFromMs + clipDurationMs] looping
    LaunchedEffect(trimming?.previewUrl, scrubberReady, playFromMs, clipDurationMs, previewingSong?.previewUrl) {
        while (trimming != null || previewingSong != null) {
            if (trimming != null && scrubberReady) {
                val playerDur = player.duration
                if (playerDur > 0L && playerDur != trackDurationMs) {
                    trackDurationMs = playerDur
                }
                val pos = player.currentPosition
                val clipStart = playFromMs.toLong()
                val clipEnd = clipStart + clipDurationMs
                if (scrubberPlaying && player.playbackState == Player.STATE_READY) {
                    if (pos >= clipEnd || pos < clipStart - 500L) {
                        player.seekTo(clipStart)
                        positionMs = 0L
                    } else {
                        positionMs = (pos - clipStart).coerceIn(0L, clipDurationMs)
                    }
                } else {
                    positionMs = (pos - clipStart).coerceIn(0L, clipDurationMs)
                }
            } else if (previewingSong != null && previewPlaying) {
                val pos = player.currentPosition.coerceAtLeast(0L)
                previewProgress = (pos.toFloat() / 30_000f).coerceIn(0f, 1f)
            }
            delay(60)
        }
    }

    // Autocomplete + debounced live search
    LaunchedEffect(query) {
        val clean = query.trim()
        if (clean.length >= 2) {
            suggestions = MusicSearchApi.suggestions(clean)
            delay(340)
            activeBrowse = null
            activeTerm = clean
        } else {
            suggestions = emptyList()
            if (clean.isEmpty() && activeBrowse == null) {
                activeTerm = MusicSearchApi.quickPrompts.first()
            }
        }
    }

    LaunchedEffect(activeTerm, retryToken) {
        loading = true
        searchError = null
        MusicSearchApi.searchResult(activeTerm).fold(
            onSuccess = { list ->
                results = list
                list.firstOrNull()?.let { OnlineMusicEngine.prefetchStream(it) }
            },
            onFailure = {
                results = emptyList()
                searchError = "Couldn't load music. Check your connection."
            },
        )
        loading = false
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 10.dp)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(secondaryText.copy(alpha = 0.45f)),
            )
        },
    ) {
        AnimatedContent(
            targetState = trimming,
            transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
            label = "musicPickerStage",
        ) { chosen ->
            if (chosen != null) {
                InstagramSongScrubber(
                    song = chosen,
                    mode = mode,
                    darkSheet = darkSheet,
                    sheetBg = sheetBg,
                    primaryText = primaryText,
                    secondaryText = secondaryText,
                    inputBg = inputBg,
                    hairline = hairline,
                    trackDurationMs = trackDurationMs,
                    clipDurationMs = clipDurationMs,
                    startMs = startMs,
                    positionMs = positionMs,
                    playing = scrubberPlaying,
                    resolving = scrubberResolving,
                    error = scrubberError,
                    onClipDurationChange = { newClipMs ->
                        val maxClip = trackDurationMs.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                        val clampedClip = newClipMs.coerceIn(MIN_CLIP_MS, maxClip)
                        clipDurationMs = clampedClip
                        val maxStart = (trackDurationMs - clampedClip).coerceAtLeast(0L).toInt()
                        if (startMs > maxStart) {
                            startMs = maxStart
                            playFromMs = maxStart
                        }
                    },
                    onStartChange = { startMs = it },
                    onStartSettled = {
                        playFromMs = it
                        seekTrigger++
                    },
                    onTogglePlay = {
                        if (scrubberError != null) {
                            scrubberError = null
                            scrubberRetryToken++
                        } else {
                            scrubberPlaying = !scrubberPlaying
                        }
                    },
                    onBack = {
                        trimming = null
                        scrubberReady = false
                        player.pause()
                    },
                    onDone = {
                        val safeTrack = trackDurationMs.coerceAtLeast(clipDurationMs)
                        val maxStart = (safeTrack - clipDurationMs).coerceAtLeast(0L).toInt()
                        val finalStart = startMs.coerceIn(0, maxStart)
                        onPick(
                            chosen.copy(
                                startMs = finalStart,
                                durationMs = safeTrack,
                                clipDurationMs = clipDurationMs.toInt(),
                            ),
                        )
                    },
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(0.88f)
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    // Instagram edge-to-edge Search Bar right below the drag handle
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(inputBg)
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(
                                    TalkoraIcons.Search,
                                    contentDescription = null,
                                    tint = secondaryText,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(9.dp))
                                Box(Modifier.weight(1f)) {
                                    if (query.isEmpty()) {
                                        Text(
                                            "Search music",
                                            fontSize = 15.sp,
                                            color = secondaryText,
                                            maxLines = 1,
                                        )
                                    }
                                    BasicTextField(
                                        value = query,
                                        onValueChange = { query = it.take(80) },
                                        singleLine = true,
                                        textStyle = TextStyle(color = primaryText, fontSize = 15.sp),
                                        cursorBrush = SolidColor(IgBlue),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            if (query.isNotBlank()) {
                                                suggestions = emptyList()
                                                activeBrowse = null
                                                activeTerm = query.trim()
                                            }
                                        }),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (query.isNotEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(secondaryText.copy(alpha = 0.25f))
                                            .clickable {
                                                query = ""
                                                suggestions = emptyList()
                                            },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            TalkoraIcons.Close,
                                            contentDescription = "Clear search",
                                            tint = primaryText,
                                            modifier = Modifier.size(11.dp),
                                        )
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = query.isNotEmpty()) {
                            Text(
                                text = "Cancel",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                color = primaryText,
                                modifier = Modifier
                                    .padding(start = 12.dp)
                                    .clickable {
                                        query = ""
                                        suggestions = emptyList()
                                    },
                            )
                        }
                    }

                    // Live autocomplete suggestions bar while typing
                    if (suggestions.isNotEmpty() && query.trim().length >= 2) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(suggestions, key = { it }) { suggestion ->
                                Surface(
                                    onClick = {
                                        query = suggestion
                                        suggestions = emptyList()
                                        activeTerm = suggestion
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    color = inputBg,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Icon(TalkoraIcons.Search, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                                        Text(suggestion, fontSize = 13.sp, color = primaryText, maxLines = 1)
                                    }
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                    }

                    // Instagram "For you" | "Browse" tab bar
                    if (query.isBlank()) {
                        Row(modifier = Modifier.fillMaxWidth()) {
                            PickerTab.entries.forEach { tab ->
                                val selected = selectedTab == tab
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable {
                                            selectedTab = tab
                                            if (tab == PickerTab.FOR_YOU) activeBrowse = null
                                        },
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = tab.label,
                                        fontSize = 14.sp,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (selected) primaryText else secondaryText,
                                        modifier = Modifier.padding(vertical = 10.dp),
                                    )
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .height(1.5.dp)
                                            .background(if (selected) primaryText else Color.Transparent),
                                    )
                                }
                            }
                        }
                        HorizontalDivider(color = hairline, thickness = 0.75.dp)
                    }

                    // Body: Browse Categories vs Song Results
                    if (query.isBlank() && selectedTab == PickerTab.BROWSE && activeBrowse == null) {
                        val genres = remember { MusicSearchApi.browseCategories.filter { it.section == "Genres" } }
                        val moods = remember { MusicSearchApi.browseCategories.filter { it.section == "Moods" } }
                        LazyColumn(
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item("hdr_genres") {
                                Text(
                                    "Genres",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = secondaryText,
                                    modifier = Modifier.padding(bottom = 2.dp),
                                )
                            }
                            items(genres, key = { it.title }) { cat ->
                                InstagramBrowseRow(
                                    category = cat,
                                    rowBg = surfaceRowBg,
                                    primaryText = primaryText,
                                    secondaryText = secondaryText,
                                    onClick = {
                                        activeBrowse = cat
                                        activeTerm = cat.query
                                    },
                                )
                            }
                            item("hdr_moods") {
                                Text(
                                    "Moods",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = secondaryText,
                                    modifier = Modifier.padding(top = 10.dp, bottom = 2.dp),
                                )
                            }
                            items(moods, key = { it.title }) { cat ->
                                InstagramBrowseRow(
                                    category = cat,
                                    rowBg = surfaceRowBg,
                                    primaryText = primaryText,
                                    secondaryText = secondaryText,
                                    onClick = {
                                        activeBrowse = cat
                                        activeTerm = cat.query
                                    },
                                )
                            }
                        }
                    } else {
                        // Sub-header: Browse category back bar OR sleek category pills
                        if (activeBrowse != null && query.isBlank()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { activeBrowse = null }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(TalkoraIcons.Back, contentDescription = "Back to Browse", tint = primaryText, modifier = Modifier.size(18.dp))
                                Text(
                                    activeBrowse!!.title,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = primaryText,
                                )
                            }
                            HorizontalDivider(color = hairline, thickness = 0.5.dp)
                        } else if (query.isBlank()) {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(MusicSearchApi.quickPrompts, key = { it }) { prompt ->
                                    val selected = activeTerm == prompt
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(9.dp))
                                            .background(if (selected) primaryText else inputBg)
                                            .clickable { activeTerm = prompt }
                                            .padding(horizontal = 13.dp, vertical = 7.dp),
                                    ) {
                                        Text(
                                            text = prompt,
                                            fontSize = 13.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            color = if (selected) sheetBg else primaryText,
                                        )
                                    }
                                }
                            }
                        }

                        // Song list / states
                        when {
                            loading -> {
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(
                                        color = secondaryText,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(28.dp),
                                    )
                                }
                            }
                            searchError != null -> {
                                Column(
                                    modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Text(searchError!!, fontSize = 14.sp, color = secondaryText, textAlign = TextAlign.Center)
                                    Spacer(Modifier.height(14.dp))
                                    Surface(
                                        onClick = { retryToken++ },
                                        shape = RoundedCornerShape(10.dp),
                                        color = inputBg,
                                    ) {
                                        Text(
                                            "Retry",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = primaryText,
                                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
                                        )
                                    }
                                }
                            }
                            results.isEmpty() -> {
                                Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        "No results found",
                                        fontSize = 14.sp,
                                        color = secondaryText,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            else -> {
                                LazyColumn(
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    contentPadding = PaddingValues(vertical = 4.dp),
                                ) {
                                    items(results, key = { it.previewUrl }) { track ->
                                        val isPreviewing = previewingSong?.previewUrl == track.previewUrl
                                        InstagramSongRow(
                                            track = track,
                                            primaryText = primaryText,
                                            secondaryText = secondaryText,
                                            inputBg = inputBg,
                                            hairline = hairline,
                                            isPreviewing = isPreviewing,
                                            isPlaying = isPreviewing && previewPlaying,
                                            isResolving = isPreviewing && previewResolving,
                                            previewProgress = if (isPreviewing) previewProgress else 0f,
                                            onTogglePreview = {
                                                if (isPreviewing) {
                                                    if (!previewResolving) previewPlaying = !previewPlaying
                                                } else {
                                                    previewingSong = track
                                                }
                                            },
                                            onSelect = {
                                                val dur = effectiveTrackDurationMs(track, clipDurationMs)
                                                trackDurationMs = dur
                                                val smartStart = if (dur >= 90_000L) {
                                                    ((dur * 0.2f).toInt() / 1_000) * 1_000
                                                } else {
                                                    0
                                                }.coerceIn(0, (dur - clipDurationMs).coerceAtLeast(0L).toInt())
                                                startMs = smartStart
                                                playFromMs = smartStart
                                                scrubberReady = false
                                                seekTrigger++
                                                trimming = track
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InstagramBrowseRow(
    category: BrowseCategory,
    rowBg: Color,
    primaryText: Color,
    secondaryText: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(rowBg)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(category.tint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                TalkoraIcons.Waveform,
                contentDescription = null,
                tint = category.tint,
                modifier = Modifier.size(19.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(category.title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = primaryText, maxLines = 1)
            Text(category.subtitle, fontSize = 12.sp, color = secondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = secondaryText, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun InstagramSongRow(
    track: NoteSong,
    primaryText: Color,
    secondaryText: Color,
    inputBg: Color,
    hairline: Color,
    isPreviewing: Boolean,
    isPlaying: Boolean,
    isResolving: Boolean,
    previewProgress: Float,
    onTogglePreview: () -> Unit,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 52dp crisp square artwork with subtle hairline border
        Box(
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(inputBg)
                .border(0.5.dp, hairline, RoundedCornerShape(8.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (track.artworkUrl != null) {
                AsyncImage(
                    model = track.artworkUrl,
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(TalkoraIcons.Waveform, contentDescription = null, tint = secondaryText, modifier = Modifier.size(20.dp))
            }
            if (isPlaying) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.38f)),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedMusicEqualizer(playing = true, tint = Color.White, maxHeight = 14.dp)
                }
            }
        }

        Spacer(Modifier.width(13.dp))

        // Clean title + artist · duration (Instagram typography)
        Column(Modifier.weight(1f)) {
            Text(
                text = track.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val subtitle = buildString {
                append(track.artist.ifBlank { "Unknown artist" })
                if (track.durationMs > 0L) {
                    append(" · ")
                    append(formatClock(track.durationMs))
                }
            }
            Text(
                text = subtitle,
                fontSize = 13.sp,
                color = secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(12.dp))

        // Instagram's signature minimal circular Play/Pause button with progress ring
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .clickable(onClick = onTogglePreview),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val stroke = 1.6.dp.toPx()
                drawCircle(
                    color = if (isPreviewing) primaryText.copy(alpha = 0.25f) else secondaryText.copy(alpha = 0.42f),
                    style = Stroke(width = stroke),
                )
                if (isPreviewing && !isResolving && previewProgress > 0f) {
                    drawArc(
                        color = primaryText,
                        startAngle = -90f,
                        sweepAngle = 360f * previewProgress,
                        useCenter = false,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            if (isResolving) {
                CircularProgressIndicator(
                    color = primaryText,
                    strokeWidth = 1.6.dp,
                    modifier = Modifier.size(14.dp),
                )
            } else {
                Icon(
                    imageVector = if (isPlaying) TalkoraIcons.Pause else TalkoraIcons.Play,
                    contentDescription = if (isPlaying) "Pause preview" else "Play preview",
                    tint = primaryText,
                    modifier = Modifier
                        .size(14.dp)
                        .offset(x = if (isPlaying) 0.dp else 1.dp),
                )
            }
        }
    }
}

/**
 * Focused, authentic Instagram Song Part Scrubber:
 * - Clean top bar: Back arrow · Done button
 * - Centered album artwork + bold title + artist
 * - Edge-faded full-song horizontal scrolling vertical-bar waveform under a fixed glowing frame
 * - Slim full-song minimap jump bar underneath
 * - Symmetrical thumb-friendly bottom row: [15/30s badge] · [Play/Pause] · [Change song]
 */
@Composable
private fun InstagramSongScrubber(
    song: NoteSong,
    mode: MusicPickerMode,
    darkSheet: Boolean,
    sheetBg: Color,
    primaryText: Color,
    secondaryText: Color,
    inputBg: Color,
    hairline: Color,
    trackDurationMs: Long,
    clipDurationMs: Long,
    startMs: Int,
    positionMs: Long,
    playing: Boolean,
    resolving: Boolean,
    error: String?,
    onClipDurationChange: (Long) -> Unit,
    onStartChange: (Int) -> Unit,
    onStartSettled: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val safeTrackMs = trackDurationMs.coerceAtLeast(clipDurationMs)
    val maxStartMs = (safeTrackMs - clipDurationMs).coerceAtLeast(0L).toInt()
    val clampedStart = startMs.coerceIn(0, maxStartMs)
    val bars = remember(song.previewUrl, safeTrackMs) {
        val count = ((safeTrackMs / 1_400L).toInt()).coerceIn(64, 220)
        songWaveform(song.previewUrl, count)
    }
    val latestStart by rememberUpdatedState(clampedStart)
    val latestMaxStart by rememberUpdatedState(maxStartMs)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Minimal Instagram top bar: Back · Done
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.CenterStart,
            ) {
                Icon(
                    TalkoraIcons.Back,
                    contentDescription = "Back to search",
                    tint = primaryText,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.weight(1f))
            Surface(
                onClick = onDone,
                shape = CircleShape,
                color = IgBlue,
            ) {
                Text(
                    "Done",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // Clean centered album cover + title + artist
        Box(
            modifier = Modifier
                .size(84.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(inputBg)
                .border(0.75.dp, hairline, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            if (song.artworkUrl != null) {
                AsyncImage(
                    model = song.artworkUrl,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(TalkoraIcons.Waveform, contentDescription = null, tint = secondaryText, modifier = Modifier.size(28.dp))
            }
        }

        Spacer(Modifier.height(12.dp))

        Text(
            text = song.title,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            color = primaryText,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .basicMarquee(iterations = Int.MAX_VALUE),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = song.artist.ifBlank { "Unknown artist" },
            fontSize = 14.sp,
            color = secondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(20.dp))

        // Live timestamp readout right above the centered selection window
        Text(
            text = "${formatClock(clampedStart.toLong())} – ${formatClock((clampedStart + clipDurationMs).coerceAtMost(safeTrackMs))}",
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = primaryText,
        )
        if (error != null || resolving) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = error ?: "Loading…",
                fontSize = 12.sp,
                color = if (error != null) Color(0xFFFF5A5F) else secondaryText,
            )
        }

        Spacer(Modifier.height(10.dp))

        // Edge-faded Instagram Full-Song Horizontal Scrolling Waveform
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(68.dp),
        ) {
            val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val windowFraction = if (safeTrackMs <= clipDurationMs) 0.88f else 0.44f
            val windowW = viewportW * windowFraction
            val windowLeft = (viewportW - windowW) / 2f
            val pxPerMs = windowW / clipDurationMs.toFloat().coerceAtLeast(1f)
            val totalWaveW = (safeTrackMs * pxPerMs).coerceAtLeast(windowW)

            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(song.previewUrl, safeTrackMs, clipDurationMs, viewportW) {
                        var dragStartMs = 0f
                        var lastHapticSec = -1
                        detectHorizontalDragGestures(
                            onDragStart = {
                                dragStartMs = latestStart.toFloat()
                                lastHapticSec = latestStart / 1_000
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            onDragEnd = {
                                onStartSettled(dragStartMs.roundToInt().coerceIn(0, latestMaxStart))
                            },
                            onDragCancel = {
                                onStartSettled(dragStartMs.roundToInt().coerceIn(0, latestMaxStart))
                            },
                        ) { change, dx ->
                            change.consume()
                            dragStartMs = (dragStartMs - dx / pxPerMs).coerceIn(0f, latestMaxStart.toFloat())
                            val snapped = dragStartMs.roundToInt()
                            val sec = snapped / 1_000
                            if (abs(sec - lastHapticSec) >= 2) {
                                lastHapticSec = sec
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onStartChange(snapped)
                        }
                    },
            ) {
                val frameInsetY = 2.dp.toPx()
                val frameH = size.height - frameInsetY * 2f
                val cornerR = CornerRadius(12.dp.toPx())

                // Subtle backdrop fill inside the centered Instagram frame
                drawRoundRect(
                    color = IgPink.copy(alpha = if (darkSheet) 0.14f else 0.09f),
                    topLeft = Offset(windowLeft, frameInsetY),
                    size = Size(windowW, frameH),
                    cornerRadius = cornerR,
                )

                val waveOriginX = windowLeft - clampedStart * pxPerMs
                val playedX = windowLeft + windowW * (positionMs.toFloat() / clipDurationMs.toFloat()).coerceIn(0f, 1f)
                val slotW = totalWaveW / bars.size
                val barW = (slotW * 0.52f).coerceIn(2.dp.toPx(), 3.6.dp.toPx())
                val idleBar = secondaryText.copy(alpha = 0.30f)
                val unplayedWindowBar = primaryText.copy(alpha = 0.42f)

                bars.forEachIndexed { idx, amp ->
                    val x = waveOriginX + idx * slotW + (slotW - barW) / 2f
                    if (x + barW < 0f || x > size.width) return@forEachIndexed
                    val barH = (size.height * 0.64f * amp).coerceAtLeast(6.dp.toPx())
                    val centerX = x + barW / 2f
                    val inWindow = centerX in windowLeft..(windowLeft + windowW)
                    val top = (size.height - barH) / 2f
                    if (inWindow && centerX <= playedX) {
                        drawRoundRect(
                            brush = IgWaveGradient,
                            topLeft = Offset(x, top),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f),
                        )
                    } else {
                        drawRoundRect(
                            color = if (inWindow) unplayedWindowBar else idleBar,
                            topLeft = Offset(x, top),
                            size = Size(barW, barH),
                            cornerRadius = CornerRadius(barW / 2f),
                        )
                    }
                }

                // Soft edge fade masks so bars vanish smoothly at left & right edges
                val fadeW = 28.dp.toPx()
                drawRect(
                    brush = Brush.horizontalGradient(listOf(sheetBg, Color.Transparent), 0f, fadeW),
                    topLeft = Offset.Zero,
                    size = Size(fadeW, size.height),
                )
                drawRect(
                    brush = Brush.horizontalGradient(listOf(Color.Transparent, sheetBg), size.width - fadeW, size.width),
                    topLeft = Offset(size.width - fadeW, 0f),
                    size = Size(fadeW, size.height),
                )

                // Crisp Instagram gradient selection frame
                drawRoundRect(
                    brush = IgWaveGradient,
                    topLeft = Offset(windowLeft, frameInsetY),
                    size = Size(windowW, frameH),
                    cornerRadius = cornerR,
                    style = Stroke(width = 2.dp.toPx()),
                )
            }
        }

        // Slim full-song overview bar to jump straight to any chorus
        if (maxStartMs > 0) {
            Spacer(Modifier.height(10.dp))
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp),
            ) {
                val trackW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val thumbFrac = (clipDurationMs.toFloat() / safeTrackMs.toFloat()).coerceIn(0.08f, 1f)
                val thumbW = trackW * thumbFrac
                val travel = (trackW - thumbW).coerceAtLeast(1f)

                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(song.previewUrl, maxStartMs, trackW) {
                            detectTapGestures { offset ->
                                val x = (offset.x - thumbW / 2f).coerceIn(0f, travel)
                                val ms = (x / travel * latestMaxStart).roundToInt().coerceIn(0, latestMaxStart)
                                onStartChange(ms)
                                onStartSettled(ms)
                            }
                        }
                        .pointerInput(song.previewUrl, maxStartMs, trackW) {
                            var dragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { dragX = latestStart.toFloat() / latestMaxStart.coerceAtLeast(1) * travel },
                                onDragEnd = {
                                    onStartSettled((dragX / travel * latestMaxStart).roundToInt().coerceIn(0, latestMaxStart))
                                },
                                onDragCancel = {
                                    onStartSettled((dragX / travel * latestMaxStart).roundToInt().coerceIn(0, latestMaxStart))
                                },
                            ) { change, dx ->
                                change.consume()
                                dragX = (dragX + dx).coerceIn(0f, travel)
                                onStartChange((dragX / travel * latestMaxStart).roundToInt().coerceIn(0, latestMaxStart))
                            }
                        },
                ) {
                    val cy = size.height / 2f
                    val railH = 3.dp.toPx()
                    drawRoundRect(
                        color = secondaryText.copy(alpha = 0.24f),
                        topLeft = Offset(0f, cy - railH / 2f),
                        size = Size(size.width, railH),
                        cornerRadius = CornerRadius(railH / 2f),
                    )
                    val left = (clampedStart.toFloat() / maxStartMs.coerceAtLeast(1)) * travel
                    val pillH = 6.dp.toPx()
                    drawRoundRect(
                        brush = IgWaveGradient,
                        topLeft = Offset(left, cy - pillH / 2f),
                        size = Size(thumbW, pillH),
                        cornerRadius = CornerRadius(pillH / 2f),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("0:00", fontSize = 11.sp, color = secondaryText)
                Text(formatClock(safeTrackMs), fontSize = 11.sp, color = secondaryText)
            }
        }

        Spacer(Modifier.height(14.dp))

        // Clip length slider (5s up to 30s)
        val maxClipSec = (safeTrackMs / 1_000L).toInt().coerceIn(5, 30)
        val currentClipSec = (clipDurationMs / 1_000L).toInt().coerceIn(5, maxClipSec)
        if (maxClipSec > 5) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Clip length",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = secondaryText,
                    )
                    Surface(
                        shape = CircleShape,
                        color = inputBg,
                    ) {
                        Text(
                            "${currentClipSec}s",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = primaryText,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
                Slider(
                    value = currentClipSec.toFloat(),
                    onValueChange = { v -> onClipDurationChange(v.roundToInt() * 1_000L) },
                    valueRange = 5f..maxClipSec.toFloat(),
                    steps = (maxClipSec - 5 - 1).coerceAtLeast(0),
                    colors = SliderDefaults.colors(
                        thumbColor = primaryText,
                        activeTrackColor = IgPink,
                        inactiveTrackColor = secondaryText.copy(alpha = 0.25f),
                        activeTickColor = Color.Transparent,
                        inactiveTickColor = Color.Transparent,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("5s", fontSize = 11.sp, color = secondaryText)
                    Text("${maxClipSec}s", fontSize = 11.sp, color = secondaryText)
                }
            }
            Spacer(Modifier.height(10.dp))
        } else {
            Spacer(Modifier.height(14.dp))
        }

        // Symmetrical Instagram thumb controls: [Replay start]  [Play/Pause]  [Change song]
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            // Restart selected clip from its start timestamp
            Surface(
                onClick = { onStartSettled(clampedStart) },
                shape = CircleShape,
                color = inputBg,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        TalkoraIcons.Refresh,
                        contentDescription = "Replay from start of selection",
                        tint = primaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }

            // Primary centered Play / Pause button
            Surface(
                onClick = onTogglePlay,
                shape = CircleShape,
                color = primaryText,
                modifier = Modifier.size(54.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (resolving) {
                        CircularProgressIndicator(
                            color = sheetBg,
                            strokeWidth = 2.2.dp,
                            modifier = Modifier.size(22.dp),
                        )
                    } else {
                        Icon(
                            imageVector = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                            contentDescription = if (playing) "Pause" else "Play",
                            tint = sheetBg,
                            modifier = Modifier
                                .size(22.dp)
                                .offset(x = if (playing) 0.dp else 1.5.dp),
                        )
                    }
                }
            }

            // Change song button
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = inputBg,
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        TalkoraIcons.Search,
                        contentDescription = "Choose a different song",
                        tint = primaryText,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

internal fun effectiveTrackDurationMs(song: NoteSong?, defaultClipMs: Long): Long {
    if (song == null) return 30_000L
    if (song.durationMs > 0L) return song.durationMs.coerceAtLeast(defaultClipMs)
    return if (OnlineMusicEngine.isYouTubeTrackUrl(song.previewUrl)) 180_000L else 30_000L
}

private fun formatClock(ms: Long): String {
    val s = (ms / 1000).toInt().coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}

/** Deterministic waveform profile derived from the track's URL. */
internal fun songWaveform(seed: String, count: Int): List<Float> {
    val random = java.util.Random(seed.hashCode().toLong())
    var level = 0.5f
    return List(count) { i ->
        level = (level + (random.nextFloat() - 0.5f) * 0.48f).coerceIn(0.2f, 1f)
        val beat = if (i % 4 == 0) 0.16f else 0f
        (level + beat).coerceIn(0.18f, 1f)
    }
}

/** Clip length slider range: 5s to 30s. Story defaults to 15s; Note defaults to 30s. */
internal const val MIN_CLIP_MS = 5_000L
internal const val MAX_CLIP_MS = 30_000L
internal const val CLIP_MS = 15_000L
internal const val NOTE_CLIP_MS = 30_000L
internal const val MAX_CLIP_START_MS = 1_800_000
