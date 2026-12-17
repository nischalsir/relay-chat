package com.talkora.ui.stories

import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
import kotlinx.coroutines.launch
import org.json.JSONArray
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

/** Local store for bookmarked ("Saved") audio tracks shown in the Saved tab. */
internal object SavedMusicStore {
    private const val PREFS = "relay_saved_music"
    private const val KEY = "tracks"
    private const val MAX_SAVED = 60

    fun load(context: Context): List<NoteSong> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null).orEmpty()
        return decode(raw)
    }

    fun toggle(context: Context, track: NoteSong): List<NoteSong> {
        val current = load(context)
        val next = if (current.any { it.previewUrl == track.previewUrl }) {
            current.filterNot { it.previewUrl == track.previewUrl }
        } else {
            (listOf(track) + current).take(MAX_SAVED)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, encode(next)).apply()
        return next
    }

    internal fun encode(tracks: List<NoteSong>): String {
        val arr = JSONArray()
        tracks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("title", t.title)
                    put("artist", t.artist)
                    if (t.artworkUrl != null) put("artworkUrl", t.artworkUrl)
                    put("previewUrl", t.previewUrl)
                    put("durationMs", t.durationMs)
                },
            )
        }
        return arr.toString()
    }

    internal fun decode(raw: String): List<NoteSong> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val previewUrl = o.optString("previewUrl").trim()
                    if (title.isEmpty() || previewUrl.isEmpty()) continue
                    add(
                        NoteSong(
                            title = title,
                            artist = o.optString("artist").trim(),
                            artworkUrl = o.optString("artworkUrl").trim().ifEmpty { null },
                            previewUrl = previewUrl,
                            durationMs = o.optLong("durationMs", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }
}

/**
 * Online Music API facade backed by [OnlineMusicEngine].
 */
object MusicSearchApi {
    val quickPrompts = listOf(
        "For you",
        "Trending",
        "Saved",
        "Nepali hits",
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
        val mapped = when {
            query.equals("For you", ignoreCase = true) -> "Top trending hit songs"
            query.equals("Trending", ignoreCase = true) -> "Viral trending chart songs"
            else -> query
        }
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
private val IgBlue = Color(0xFF7EB6FF)
private val IgFinishedBlue = Color(0xFF5B65F5)
private val IgWarmSweep = Brush.horizontalGradient(
    listOf(Color(0xFFFAD961), Color(0xFFF6A531), Color(0xFFF07B3F)),
)
private val IgChorusBar = Brush.verticalGradient(
    listOf(Color(0xFFFF8A3D), Color(0xFFE1306C), Color(0xFF9C27B0)),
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
    val clipMs = song.clipDurationMs.toLong()
        .takeIf { it >= MIN_CLIP_MS }
        ?.coerceAtMost(MAX_CLIP_MS)
        ?: NOTE_CLIP_MS
    var playing by remember(song.previewUrl, song.startMs, clipMs) { mutableStateOf(autoPlay) }
    var resolving by remember(song.previewUrl, song.startMs, clipMs) { mutableStateOf(true) }
    var failed by remember(song.previewUrl, song.startMs, clipMs) { mutableStateOf(false) }

    val player = remember(song.previewUrl, song.startMs, clipMs) { buildMusicExoPlayer(context) }
    DisposableEffect(player) {
        onDispose { player.release() }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        playing = false
    }
    LaunchedEffect(song.previewUrl, song.startMs, clipMs) {
        resolving = true
        failed = false
        val res = OnlineMusicEngine.prepareSongOnPlayer(
            player = player,
            song = song,
            startMs = song.startMs,
            clipDurationMs = clipMs,
            playWhenReady = false,
        )
        resolving = false
        failed = res.isFailure
        val resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        val shouldPlay = !failed && autoPlay && playing && !paused && resumed
        player.playWhenReady = shouldPlay
        if (!shouldPlay) player.pause()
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
            .clickable {
                if (onClick != null) {
                    onClick()
                } else if (!resolving && !failed) {
                    playing = !playing
                }
            },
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
                val endMs = song.startMs.toLong() + clipMs
                val rangeLabel = "${formatClock(song.startMs.toLong())}–${formatClock(endMs)} · ${clipMs / 1000}s"
                Text(
                    text = when {
                        failed -> "Unavailable"
                        resolving -> "${song.artist.ifBlank { "Music" }} · Loading…"
                        else -> "${song.artist.ifBlank { "Music" }} · $rangeLabel"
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

/**
 * Instagram-style 3-stage Music Selector:
 * 1. Dark browse sheet with Search, horizontal filter pills (`For you`, `Trending`, `Saved`, ...),
 *    bookmarkable rows with inline equalizer + floating mini-player bar with Play/Pause and `→` next button.
 * 2. Full-screen blurred album-art trimmer with spinning vinyl record (and style picker in Story mode),
 *    slim overview scrubber with chorus dots, circular duration badge, play/stop circle, and centered
 *    white-framed scrolling waveform with animated golden-orange sweep.
 * 3. Snapping "Choose clip duration" wheel bottom sheet (`5 SECONDS`–`30 SECONDS`) + `Finished` CTA.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MusicPickerSheet(
    initialSong: NoteSong? = null,
    mode: MusicPickerMode = MusicPickerMode.STORY,
    initialVariant: MusicStickerVariant = MusicStickerVariant.VINYL,
    onVariantChange: ((MusicStickerVariant) -> Unit)? = null,
    onDismiss: () -> Unit,
    onPick: (NoteSong) -> Unit,
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val sheetBg = Color(0xFF16181C)
    val inputBg = Color(0xFF26292E)
    val activeRowBg = Color(0xFF232730)
    val primaryText = Color(0xFFF5F6F8)
    val secondaryText = Color(0xFF9A9FA8)
    val hairline = Color.White.copy(alpha = 0.08f)

    val defaultClipMs = if (mode == MusicPickerMode.NOTE) NOTE_CLIP_MS else CLIP_MS
    var selectedChip by remember { mutableStateOf("For you") }
    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    var activeTerm by remember { mutableStateOf("For you") }
    var results by remember { mutableStateOf<List<NoteSong>>(emptyList()) }
    var savedTracks by remember { mutableStateOf(SavedMusicStore.load(context)) }
    var loading by remember { mutableStateOf(true) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var retryToken by remember { mutableIntStateOf(0) }

    // Inline preview + floating mini-player state
    var previewingSong by remember { mutableStateOf<NoteSong?>(null) }
    var previewResolving by remember { mutableStateOf(false) }
    var previewPlaying by remember { mutableStateOf(false) }

    // Stage 2 full-screen vinyl trimmer state
    var trimming by remember { mutableStateOf(initialSong) }
    var chosenVariant by remember(initialVariant) { mutableStateOf(initialVariant) }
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
    var choosingDuration by remember { mutableStateOf(false) }

    val player = remember { buildMusicExoPlayer(context) }
    DisposableEffect(Unit) {
        onDispose { player.release() }
    }
    val sheetLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        player.pause()
        previewPlaying = false
        scrubberPlaying = false
    }

    fun openTrimmer(track: NoteSong) {
        val dur = effectiveTrackDurationMs(track, clipDurationMs)
        trackDurationMs = dur
        val smartStart = if (dur >= 90_000L) {
            ((dur * 0.2f).toInt() / 1_000) * 1_000
        } else {
            0
        }.coerceIn(0, (dur - clipDurationMs).coerceAtLeast(0L).toInt())
        startMs = smartStart
        playFromMs = smartStart
        positionMs = 0L
        scrubberReady = false
        seekTrigger++
        trimming = track
    }

    // Load full unclipped song ONCE per track in trimmer so scrubbing seeks instantaneously
    LaunchedEffect(trimming?.previewUrl, scrubberRetryToken) {
        val song = trimming
        if (song != null) {
            previewPlaying = false
            previewResolving = false
            scrubberResolving = true
            scrubberReady = false
            scrubberError = null
            val res = OnlineMusicEngine.prepareFullSongOnPlayer(
                player = player,
                song = song,
                initialStartMs = playFromMs,
                playWhenReady = false,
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
                    val resumed = sheetLifecycle.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                    scrubberReady = true
                    scrubberPlaying = resumed
                    player.seekTo(playFromMs.toLong())
                    player.playWhenReady = resumed
                    if (!resumed) player.pause()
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

    // Instant seek whenever user drags waveform, taps overview bar, or replays
    LaunchedEffect(playFromMs, seekTrigger, scrubberReady) {
        if (trimming != null && scrubberReady && scrubberError == null) {
            player.seekTo(playFromMs.toLong())
            positionMs = 0L
            scrubberPlaying = true
            player.playWhenReady = true
        }
    }

    // Load audio for browse list preview + floating mini-player
    LaunchedEffect(previewingSong?.previewUrl, trimming == null) {
        val song = previewingSong ?: return@LaunchedEffect
        if (trimming != null) return@LaunchedEffect
        previewResolving = true
        previewPlaying = false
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
    LaunchedEffect(previewPlaying, previewResolving, previewingSong != null, trimming == null) {
        if (trimming == null && previewingSong != null && !previewResolving) {
            player.playWhenReady = previewPlaying
            if (!previewPlaying) player.pause()
        }
    }

    // Live playback loop: enforces exact [playFromMs, playFromMs + clipDurationMs] looping
    LaunchedEffect(trimming?.previewUrl, scrubberReady, playFromMs, clipDurationMs) {
        while (trimming != null) {
            if (scrubberReady) {
                val playerDur = player.duration
                if (playerDur > 0L && playerDur != trackDurationMs) {
                    trackDurationMs = playerDur
                    val maxClip = playerDur.coerceAtMost(MAX_CLIP_MS)
                    if (clipDurationMs > maxClip) clipDurationMs = maxClip
                    val maxStart = (playerDur - clipDurationMs).coerceAtLeast(0L).toInt()
                    if (startMs > maxStart) startMs = maxStart
                    if (playFromMs > maxStart) playFromMs = maxStart
                }
                val pos = player.currentPosition
                val effectiveClip = if (playerDur > 0L) clipDurationMs.coerceAtMost(playerDur) else clipDurationMs
                val maxClipStart = if (playerDur > 0L) (playerDur - effectiveClip).coerceAtLeast(0L) else playFromMs.toLong()
                val clipStart = playFromMs.toLong().coerceIn(0L, maxClipStart)
                val clipEnd = clipStart + effectiveClip
                if (scrubberPlaying && player.playbackState == Player.STATE_READY) {
                    if (pos >= clipEnd || pos < clipStart - 500L) {
                        player.seekTo(clipStart)
                        positionMs = 0L
                    } else {
                        positionMs = (pos - clipStart).coerceIn(0L, effectiveClip)
                    }
                } else {
                    positionMs = (pos - clipStart).coerceIn(0L, effectiveClip)
                }
            }
            delay(50)
        }
    }

    // Autocomplete + debounced live search
    LaunchedEffect(query) {
        val clean = query.trim()
        if (clean.length >= 2) {
            suggestions = MusicSearchApi.suggestions(clean)
            delay(340)
            activeTerm = clean
        } else {
            suggestions = emptyList()
            if (clean.isEmpty() && selectedChip != "Saved") {
                activeTerm = selectedChip
            }
        }
    }

    LaunchedEffect(activeTerm, selectedChip, retryToken) {
        if (query.isBlank() && selectedChip == "Saved") {
            loading = false
            searchError = null
            return@LaunchedEffect
        }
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

    val chosenSong = trimming
    if (chosenSong != null) {
        // Stage 2: Full-screen blurred album-art vinyl trimmer (Screenshot 2)
        InstagramVinylTrimmerDialog(
            song = chosenSong,
            mode = mode,
            variant = chosenVariant,
            onSelectVariant = { next ->
                chosenVariant = next
                onVariantChange?.invoke(next)
            },
            trackDurationMs = trackDurationMs,
            clipDurationMs = clipDurationMs,
            startMs = startMs,
            positionMs = positionMs,
            playing = scrubberPlaying,
            resolving = scrubberResolving,
            error = scrubberError,
            onOpenDurationPicker = { choosingDuration = true },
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
            onChangeSong = {
                choosingDuration = false
                previewingSong = chosenSong
                trimming = null
                scrubberReady = false
                player.pause()
            },
            onDismiss = {
                choosingDuration = false
                onDismiss()
            },
            onDone = {
                choosingDuration = false
                val safeTrack = trackDurationMs.coerceAtLeast(clipDurationMs)
                val maxStart = (safeTrack - clipDurationMs).coerceAtLeast(0L).toInt()
                val finalStart = startMs.coerceIn(0, maxStart)
                onVariantChange?.invoke(chosenVariant)
                onPick(
                    chosenSong.copy(
                        startMs = finalStart,
                        durationMs = safeTrack,
                        clipDurationMs = clipDurationMs.toInt(),
                    ),
                )
            },
        )

        // Stage 3: "Choose clip duration" wheel sheet (Screenshot 3)
        if (choosingDuration) {
            val maxSec = (trackDurationMs / 1_000L).toInt().coerceIn(5, 30)
            val currentSec = (clipDurationMs / 1_000L).toInt().coerceIn(5, maxSec)
            ClipDurationPickerSheet(
                currentSeconds = currentSec,
                minSeconds = 5,
                maxSeconds = maxSec,
                onDismiss = { choosingDuration = false },
                onConfirm = { pickedSec ->
                    val newClipMs = (pickedSec * 1_000L).coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                    val maxClip = trackDurationMs.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                    val clampedClip = newClipMs.coerceIn(MIN_CLIP_MS, maxClip)
                    clipDurationMs = clampedClip
                    val maxStart = (trackDurationMs - clampedClip).coerceAtLeast(0L).toInt()
                    if (startMs > maxStart) {
                        startMs = maxStart
                        playFromMs = maxStart
                    }
                    seekTrigger++
                    choosingDuration = false
                },
            )
        }
    } else {
        // Stage 1: Dark Instagram Audio Browser Bottom Sheet (Screenshot 1)
        ModalBottomSheet(
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = sheetBg,
            shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
            dragHandle = {
                Box(
                    Modifier
                        .padding(top = 10.dp, bottom = 10.dp)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f)),
                )
            },
        ) {
            // The sheet keeps itself above the keyboard, so the room it is given shrinks by the keyboard's height.
            // As 88% of that room its top rose and fell with every keyboard; as the room less a gap fixed from the
            // screen height, the top stays put and only the bottom makes way for the keyboard.
            val topGapPx = with(androidx.compose.ui.platform.LocalDensity.current) {
                (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * 0.12f).roundToPx()
            }
            val shownTracks = if (query.isBlank() && selectedChip == "Saved") savedTracks else results
            val savedUrls = remember(savedTracks) { savedTracks.mapTo(HashSet()) { it.previewUrl } }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .layout { measurable, constraints ->
                        val height = (constraints.maxHeight - topGapPx).coerceAtLeast(constraints.minHeight)
                        val placeable = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                    }
                    .navigationBarsPadding()
                    .imePadding(),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    // Search bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(inputBg)
                                .padding(horizontal = 14.dp),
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
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(10.dp))
                                Box(Modifier.weight(1f)) {
                                    if (query.isEmpty()) {
                                        Text(
                                            "Search...",
                                            fontSize = 14.sp,
                                            color = secondaryText,
                                            maxLines = 1,
                                        )
                                    }
                                    BasicTextField(
                                        value = query,
                                        onValueChange = { query = it.take(80) },
                                        singleLine = true,
                                        textStyle = TextStyle(color = primaryText, fontSize = 14.sp),
                                        cursorBrush = SolidColor(IgBlue),
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                        keyboardActions = KeyboardActions(onSearch = {
                                            if (query.isNotBlank()) {
                                                suggestions = emptyList()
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
                                fontSize = 13.sp,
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

                    // Autocomplete suggestions OR horizontal Instagram category pills ("For you", "Trending", "Saved", ...)
                    if (suggestions.isNotEmpty() && query.trim().length >= 2) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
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
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Icon(TalkoraIcons.Search, null, tint = secondaryText, modifier = Modifier.size(12.dp))
                                        Text(suggestion, fontSize = 12.sp, color = primaryText, maxLines = 1)
                                    }
                                }
                            }
                        }
                    } else if (query.isBlank()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(MusicSearchApi.quickPrompts, key = { it }) { chip ->
                                val selected = selectedChip == chip
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (selected) Color.White else inputBg)
                                        .clickable {
                                            selectedChip = chip
                                            if (chip != "Saved") activeTerm = chip
                                        }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = chip,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (selected) Color(0xFF111214) else primaryText,
                                    )
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.height(10.dp))
                    }

                    // Song results / states
                    when {
                        loading -> {
                            com.talkora.ui.components.SearchResultsSkeleton(
                                rows = 7,
                                avatarSize = 52.dp,
                                roundedSquareAvatar = true,
                                darkSurface = true,
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                        searchError != null -> {
                            Column(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(28.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(searchError!!, fontSize = 13.sp, color = secondaryText, textAlign = TextAlign.Center)
                                Spacer(Modifier.height(14.dp))
                                Surface(
                                    onClick = { retryToken++ },
                                    shape = RoundedCornerShape(10.dp),
                                    color = inputBg,
                                ) {
                                    Text(
                                        "Retry",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = primaryText,
                                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp),
                                    )
                                }
                            }
                        }
                        shownTracks.isEmpty() -> {
                            Box(Modifier.weight(1f).fillMaxWidth().padding(28.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (query.isBlank() && selectedChip == "Saved") {
                                        "No saved songs yet.\nTap the bookmark icon on any song to save it here."
                                    } else {
                                        "No results found"
                                    },
                                    fontSize = 13.sp,
                                    color = secondaryText,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                        else -> {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentPadding = PaddingValues(
                                    top = 2.dp,
                                    bottom = if (previewingSong != null) 96.dp else 18.dp,
                                ),
                            ) {
                                items(shownTracks, key = { it.previewUrl }) { track ->
                                    val isSelected = previewingSong?.previewUrl == track.previewUrl
                                    InstagramSongRow(
                                        track = track,
                                        primaryText = primaryText,
                                        secondaryText = secondaryText,
                                        inputBg = inputBg,
                                        activeRowBg = activeRowBg,
                                        hairline = hairline,
                                        isSelected = isSelected,
                                        isPlaying = isSelected && previewPlaying,
                                        isSaved = track.previewUrl in savedUrls,
                                        onToggleSave = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            savedTracks = SavedMusicStore.toggle(context, track)
                                        },
                                        onClick = {
                                            if (isSelected) {
                                                openTrimmer(track)
                                            } else {
                                                previewingSong = track
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // Floating warm-tinted Mini-Player bar at bottom (Screenshot 1)
                androidx.compose.animation.AnimatedVisibility(
                    visible = previewingSong != null,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(tween(180)),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(tween(150)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    previewingSong?.let { active ->
                        FloatingMusicMiniPlayer(
                            song = active,
                            mode = mode,
                            playing = previewPlaying,
                            resolving = previewResolving,
                            onTogglePlay = {
                                if (!previewResolving) previewPlaying = !previewPlaying
                            },
                            onNext = { openTrimmer(active) },
                            onQuickConfirm = {
                                val dur = effectiveTrackDurationMs(active, defaultClipMs)
                                val safeClip = defaultClipMs.coerceIn(MIN_CLIP_MS, dur.coerceIn(MIN_CLIP_MS, MAX_CLIP_MS))
                                val smartStart = if (dur >= 90_000L) {
                                    ((dur * 0.2f).toInt() / 1_000) * 1_000
                                } else {
                                    0
                                }.coerceIn(0, (dur - safeClip).coerceAtLeast(0L).toInt())
                                onPick(
                                    active.copy(
                                        startMs = smartStart,
                                        durationMs = dur,
                                        clipDurationMs = safeClip.toInt(),
                                    ),
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun InstagramSongRow(
    track: NoteSong,
    primaryText: Color,
    secondaryText: Color,
    inputBg: Color,
    activeRowBg: Color,
    hairline: Color,
    isSelected: Boolean,
    isPlaying: Boolean,
    isSaved: Boolean,
    onToggleSave: () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isSelected) activeRowBg else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 52dp rounded square album cover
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
        }

        Spacer(Modifier.width(13.dp))

        // Title (blue with animated equalizer when active) + Artist • duration
        Column(Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (isSelected) {
                    AnimatedMusicEqualizer(
                        playing = isPlaying,
                        tint = IgBlue,
                        barWidth = 2.6.dp,
                        maxHeight = 13.dp,
                    )
                }
                Text(
                    text = track.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) IgBlue else primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
            }
            Spacer(Modifier.height(2.dp))
            val subtitle = buildString {
                append(track.artist.ifBlank { "Unknown artist" })
                if (track.durationMs > 0L) {
                    append(" • ")
                    append(formatClock(track.durationMs))
                }
            }
            Text(
                text = subtitle,
                fontSize = 12.sp,
                color = secondaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Spacer(Modifier.width(6.dp))

        // Bookmark toggle icon (matching Screenshot 1)
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onToggleSave)
                .semantics { contentDescription = if (isSaved) "Remove from Saved" else "Save song" },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isSaved) TalkoraIcons.BookmarkFilled else TalkoraIcons.Bookmark,
                contentDescription = null,
                tint = if (isSaved) Color.White else primaryText.copy(alpha = 0.85f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * Floating mini-player bar at the bottom of Stage 1:
 * - Story mode: warm-tinted bar with Pause/Play + circular white `→` button to open the trimmer.
 * - Note mode: sleek dark bar with Pause/Play overlaid on the album art + Scissors (trim) + Checkmark (attach immediately).
 */
@Composable
private fun FloatingMusicMiniPlayer(
    song: NoteSong,
    mode: MusicPickerMode,
    playing: Boolean,
    resolving: Boolean,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onQuickConfirm: () -> Unit,
) {
    if (mode == MusicPickerMode.NOTE) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .shadow(14.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFF0E1014))
                .border(0.75.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(16.dp))
                .clickable(onClick = onNext)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color(0xFF23262D))
                    .clickable(onClick = onTogglePlay)
                    .semantics { contentDescription = if (playing) "Pause preview" else "Play preview" },
                contentAlignment = Alignment.Center,
            ) {
                if (song.artworkUrl != null) {
                    AsyncImage(
                        model = song.artworkUrl,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.42f)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (resolving) {
                        CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    } else {
                        Icon(
                            imageVector = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = song.title,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                )
                Text(
                    text = song.artist.ifBlank { "Unknown artist" },
                    fontSize = 11.5.sp,
                    color = Color(0xFF9A9FA8),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onNext)
                    .semantics { contentDescription = "Trim clip" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TalkoraIcons.Scissors,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onQuickConfirm)
                    .semantics { contentDescription = "Add song to note" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TalkoraIcons.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        return
    }

    val barBrush = remember(song.previewUrl) {
        Brush.horizontalGradient(
            listOf(Color(0xFF5A491E), Color(0xFF473A18), Color(0xFF3E3316)),
        )
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(12.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(barBrush)
            .border(0.75.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
            .clickable(onClick = onNext)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color.Black.copy(alpha = 0.35f)),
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
                Icon(TalkoraIcons.Waveform, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = song.title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = song.artist.ifBlank { "Unknown artist" },
                fontSize = 11.5.sp,
                color = Color.White.copy(alpha = 0.78f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onTogglePlay)
                .semantics { contentDescription = if (playing) "Pause preview" else "Play preview" },
            contentAlignment = Alignment.Center,
        ) {
            if (resolving) {
                CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
            } else {
                Icon(
                    imageVector = if (playing) TalkoraIcons.Pause else TalkoraIcons.Play,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            onClick = onNext,
            shape = CircleShape,
            color = Color.White,
            modifier = Modifier
                .size(38.dp)
                .semantics { contentDescription = "Trim and continue" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TalkoraIcons.ArrowRight,
                    contentDescription = null,
                    tint = Color(0xFF111214),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/**
 * Full-screen Instagram Blurred Album-Art Trimmer (Screenshot 2):
 * - Top: back arrow, centered album thumbnail (tap to switch song), top-right white checkmark
 * - Center: spinning vinyl record (or selected Story sticker preview) + song title & artist
 * - Story mode: 6 circular style switcher buttons
 * - Bottom dock: [duration circle] — [slim overview rail with pink chorus dots] — [white play/stop circle]
 *   followed by the full-width scrolling waveform with centered bright white box & golden-orange progress sweep.
 */
@Composable
private fun InstagramVinylTrimmerDialog(
    song: NoteSong,
    mode: MusicPickerMode,
    variant: MusicStickerVariant,
    onSelectVariant: (MusicStickerVariant) -> Unit,
    trackDurationMs: Long,
    clipDurationMs: Long,
    startMs: Int,
    positionMs: Long,
    playing: Boolean,
    resolving: Boolean,
    error: String?,
    onOpenDurationPicker: () -> Unit,
    onStartChange: (Int) -> Unit,
    onStartSettled: (Int) -> Unit,
    onTogglePlay: () -> Unit,
    onChangeSong: () -> Unit,
    onDismiss: () -> Unit,
    onDone: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val safeTrackMs = trackDurationMs.coerceAtLeast(clipDurationMs)
    val maxStartMs = (safeTrackMs - clipDurationMs).coerceAtLeast(0L).toInt()
    val clampedStart = startMs.coerceIn(0, maxStartMs)
    val clipSec = (clipDurationMs / 1_000L).toInt().coerceIn(5, 30)
    val bars = remember(song.previewUrl, safeTrackMs) {
        val count = ((safeTrackMs / 1_300L).toInt()).coerceIn(64, 220)
        songWaveform(song.previewUrl, count)
    }
    // Two deterministic chorus/highlight marker positions along the waveform
    val chorusIndices = remember(bars.size, song.previewUrl) {
        val first = (bars.size * 0.22f).toInt().coerceIn(2, bars.lastIndex)
        val second = (bars.size * 0.56f).toInt().coerceIn(first + 2, bars.lastIndex)
        setOf(first, second)
    }
    val latestStart by rememberUpdatedState(clampedStart)
    val latestMaxStart by rememberUpdatedState(maxStartMs)

    Dialog(
        onDismissRequest = onChangeSong,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0E0F12)),
        ) {
            // Full-bleed blurred album artwork backdrop
            if (song.artworkUrl != null) {
                AsyncImage(
                    model = song.artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(54.dp) else Modifier),
                )
            }
            // Dark atmospheric vignette so the vinyl & white controls always pop
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Black.copy(alpha = 0.58f),
                                0.42f to Color.Black.copy(alpha = 0.48f),
                                0.78f to Color.Black.copy(alpha = 0.78f),
                                1.0f to Color.Black.copy(alpha = 0.94f),
                            ),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Top Bar: Back · Centered small album art (tap to change song) · Checkmark
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterStart)
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onChangeSong)
                            .semantics { contentDescription = "Back to song list" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Back, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                    }

                    // Top-center small rounded square album cover (tapping switches song, like Screenshot 2)
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(40.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .border(1.2.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                            .clickable(onClick = onChangeSong)
                            .semantics { contentDescription = "Change song" },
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
                            Icon(TalkoraIcons.Waveform, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        }
                    }

                    // Top-right crisp white checkmark (Screenshot 2)
                    val canConfirm = !resolving && error == null
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .size(44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = canConfirm, onClick = onDone)
                            .semantics { contentDescription = "Confirm song selection" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            TalkoraIcons.Check,
                            contentDescription = null,
                            tint = if (canConfirm) Color.White else Color.White.copy(alpha = 0.35f),
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }

                // Center Preview Stage (Spinning Vinyl by default, or selected Story sticker variant)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    val activePreview = if (mode == MusicPickerMode.STORY) variant else MusicStickerVariant.VINYL
                    TrimmerCenterPreview(
                        song = song,
                        variant = activePreview,
                        spinning = playing && !resolving && error == null,
                    )
                }

                // Story mode: Circular style switcher buttons (Screenshot 2)
                if (mode == MusicPickerMode.STORY) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val styles = listOf(
                            MusicStickerVariant.DARK_CARD to "Dark card",
                            MusicStickerVariant.ALBUM_SQUARE to "Album cover",
                            MusicStickerVariant.VINYL to "Vinyl disc",
                            MusicStickerVariant.LIGHT_CARD to "Light card",
                            MusicStickerVariant.COMPACT_PILL to "Minimal tag",
                            MusicStickerVariant.AUDIO_ONLY to "Audio only",
                        )
                        styles.forEach { (style, desc) ->
                            val selected = variant == style
                            StylePresetCircle(
                                variant = style,
                                selected = selected,
                                contentDescription = desc,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelectVariant(style)
                                },
                            )
                        }
                    }
                }

                if (error != null || resolving) {
                    Text(
                        text = error ?: "Loading audio…",
                        fontSize = 12.sp,
                        color = if (error != null) Color(0xFFFF6B6B) else Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.padding(bottom = 6.dp),
                    )
                }

                // Controls Row: [Duration circle (20)]  —  [Slim full-track overview rail]  —  [White Play/Stop circle]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    // Outlined white circle showing clip duration in seconds (tap opens wheel sheet!)
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .border(1.5.dp, Color.White.copy(alpha = 0.9f), CircleShape)
                            .clickable(onClick = onOpenDurationPicker)
                            .semantics { contentDescription = "Clip duration $clipSec seconds" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = clipSec.toString(),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }

                    // Slim full-track overview scrubber with white active thumb & pink chorus dots
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp),
                    ) {
                        val trackW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                        val thumbFrac = (clipDurationMs.toFloat() / safeTrackMs.toFloat()).coerceIn(0.08f, 1f)
                        val thumbW = (trackW * thumbFrac).coerceAtLeast(18.dp.value)
                        val travel = (trackW - thumbW).coerceAtLeast(1f)

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(song.previewUrl, maxStartMs, trackW) {
                                    if (maxStartMs <= 0) return@pointerInput
                                    detectTapGestures { offset ->
                                        val x = (offset.x - thumbW / 2f).coerceIn(0f, travel)
                                        val ms = (x / travel * latestMaxStart).roundToInt().coerceIn(0, latestMaxStart)
                                        onStartChange(ms)
                                        onStartSettled(ms)
                                    }
                                }
                                .pointerInput(song.previewUrl, maxStartMs, trackW) {
                                    if (maxStartMs <= 0) return@pointerInput
                                    var dragX = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            dragX = latestStart.toFloat() / latestMaxStart.coerceAtLeast(1) * travel
                                        },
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
                            val railH = 2.6.dp.toPx()
                            drawRoundRect(
                                color = Color.White.copy(alpha = 0.26f),
                                topLeft = Offset(0f, cy - railH / 2f),
                                size = Size(size.width, railH),
                                cornerRadius = CornerRadius(railH / 2f),
                            )
                            // Pink chorus highlight dots on the overview rail (Screenshot 2)
                            val dotR = 3.2.dp.toPx()
                            drawCircle(color = IgPink, radius = dotR, center = Offset(size.width * 0.24f, cy))
                            drawCircle(color = IgPink.copy(alpha = 0.85f), radius = dotR * 0.85f, center = Offset(size.width * 0.56f, cy))

                            val left = if (maxStartMs > 0) {
                                (clampedStart.toFloat() / maxStartMs.coerceAtLeast(1)) * travel
                            } else {
                                0f
                            }
                            val pillH = 5.5.dp.toPx()
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(left, cy - pillH / 2f),
                                size = Size(thumbW, pillH),
                                cornerRadius = CornerRadius(pillH / 2f),
                            )
                        }
                    }

                    // Solid white circular Stop/Pause/Play button (Screenshot 2)
                    Surface(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        color = Color.White,
                        modifier = Modifier
                            .size(40.dp)
                            .semantics { contentDescription = if (playing) "Pause" else "Play" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (resolving) {
                                CircularProgressIndicator(
                                    color = Color(0xFF111214),
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(18.dp),
                                )
                            } else if (playing) {
                                // Crisp rounded stop/pause square matching Screenshot 2
                                Box(
                                    modifier = Modifier
                                        .size(13.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color(0xFF111214)),
                                )
                            } else {
                                Icon(
                                    imageVector = TalkoraIcons.Play,
                                    contentDescription = null,
                                    tint = Color(0xFF111214),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .offset(x = 1.dp),
                                )
                            }
                        }
                    }
                }

                // Bottom Scrolling Waveform with Centered White Window Box & Golden-Orange Sweep (Screenshot 2)
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp, bottom = 18.dp)
                        .height(66.dp),
                ) {
                    val viewportW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val windowFraction = if (safeTrackMs <= clipDurationMs) 0.72f else 0.38f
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
                        val frameInsetY = 3.dp.toPx()
                        val frameH = size.height - frameInsetY * 2f
                        val cornerR = CornerRadius(11.dp.toPx())
                        val playedFrac = (positionMs.toFloat() / clipDurationMs.toFloat()).coerceIn(0f, 1f)
                        val playedW = windowW * playedFrac

                        // Bright white pill box for the centered clip window (Screenshot 2)
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(windowLeft, frameInsetY),
                            size = Size(windowW, frameH),
                            cornerRadius = cornerR,
                        )

                        // Golden-orange animated playback sweep inside the white window box
                        if (playedW > 1f) {
                            val clipWindowPath = Path().apply {
                                addRoundRect(
                                    androidx.compose.ui.geometry.RoundRect(
                                        left = windowLeft + 2.dp.toPx(),
                                        top = frameInsetY + 2.dp.toPx(),
                                        right = windowLeft + windowW - 2.dp.toPx(),
                                        bottom = frameInsetY + frameH - 2.dp.toPx(),
                                        cornerRadius = CornerRadius(9.dp.toPx()),
                                    ),
                                )
                            }
                            clipPath(clipWindowPath) {
                                drawRect(
                                    brush = IgWarmSweep,
                                    topLeft = Offset(windowLeft, frameInsetY),
                                    size = Size(playedW, frameH),
                                )
                            }
                        }

                        // Vertical waveform bars scrolling across the viewport
                        val waveOriginX = windowLeft - clampedStart * pxPerMs
                        val playedX = windowLeft + playedW
                        val slotW = totalWaveW / bars.size
                        val barW = (slotW * 0.48f).coerceIn(2.6.dp.toPx(), 4.2.dp.toPx())

                        bars.forEachIndexed { idx, amp ->
                            val x = waveOriginX + idx * slotW + (slotW - barW) / 2f
                            if (x + barW < 0f || x > size.width) return@forEachIndexed
                            val centerX = x + barW / 2f
                            val inWindow = centerX in (windowLeft + 3.dp.toPx())..(windowLeft + windowW - 3.dp.toPx())
                            val barH = (frameH * 0.62f * amp).coerceAtLeast(8.dp.toPx())
                            val top = (size.height - barH) / 2f
                            val isChorus = idx in chorusIndices

                            when {
                                isChorus -> drawRoundRect(
                                    brush = IgChorusBar,
                                    topLeft = Offset(x, top),
                                    size = Size(barW * 1.15f, barH),
                                    cornerRadius = CornerRadius(barW),
                                )
                                inWindow && centerX <= playedX -> drawRoundRect(
                                    color = Color.White.copy(alpha = 0.88f),
                                    topLeft = Offset(x, top),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f),
                                )
                                inWindow -> drawRoundRect(
                                    color = Color(0xFFD0D3DA),
                                    topLeft = Offset(x, top),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f),
                                )
                                else -> drawRoundRect(
                                    color = Color.White.copy(alpha = 0.34f),
                                    topLeft = Offset(x, top),
                                    size = Size(barW, barH),
                                    cornerRadius = CornerRadius(barW / 2f),
                                )
                            }
                        }

                        // Crisp white outer border around the centered window box
                        drawRoundRect(
                            color = Color.White,
                            topLeft = Offset(windowLeft, frameInsetY),
                            size = Size(windowW, frameH),
                            cornerRadius = cornerR,
                            style = Stroke(width = 3.dp.toPx()),
                        )
                    }
                }
            }
        }
    }
}

/** Live visual preview centered inside the Vinyl Trimmer (Screenshot 2). */
@Composable
private fun TrimmerCenterPreview(
    song: NoteSong,
    variant: MusicStickerVariant,
    spinning: Boolean,
) {
    when (variant) {
        MusicStickerVariant.VINYL -> SpinningVinylPreview(song = song, spinning = spinning)
        MusicStickerVariant.DARK_CARD -> MusicCardPreview(song = song, light = false)
        MusicStickerVariant.LIGHT_CARD -> MusicCardPreview(song = song, light = true)
        MusicStickerVariant.ALBUM_SQUARE -> AlbumSquarePreview(song = song)
        MusicStickerVariant.COMPACT_PILL -> {
            Surface(
                shape = CircleShape,
                color = Color.Black.copy(alpha = 0.62f),
                border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.25f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AnimatedMusicEqualizer(playing = spinning, tint = Color.White, maxHeight = 13.dp)
                    Text(
                        text = buildString {
                            append(song.title)
                            if (song.artist.isNotBlank()) {
                                append(" · ")
                                append(song.artist)
                            }
                        },
                        color = Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        MusicStickerVariant.AUDIO_ONLY -> {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Surface(
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.14f),
                    modifier = Modifier.size(64.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        AnimatedMusicEqualizer(playing = spinning, tint = Color.White, barWidth = 3.5.dp, maxHeight = 24.dp)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "Audio only",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "${song.title} · ${song.artist.ifBlank { "Music" }}",
                    fontSize = 12.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Grooved black Vinyl Record Disc with smoothly rotating circular album cover (Screenshot 2). */
@Composable
private fun SpinningVinylPreview(
    song: NoteSong,
    spinning: Boolean,
) {
    var angle by remember(song.previewUrl) { mutableFloatStateOf(0f) }
    LaunchedEffect(spinning, song.previewUrl) {
        if (!spinning) return@LaunchedEffect
        var last = System.nanoTime()
        while (true) {
            delay(16)
            val now = System.nanoTime()
            val dtSec = (now - last) / 1_000_000_000f
            last = now
            angle = (angle + dtSec * 40f) % 360f
        }
    }

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(216.dp)
                .shadow(20.dp, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val r = size.minDimension / 2f
                val center = Offset(size.width / 2f, size.height / 2f)
                // Glossy black vinyl base
                drawCircle(color = Color(0xFF0C0C0E), radius = r, center = center)
                // Diagonal specular sheen across the vinyl grooves
                drawCircle(
                    brush = Brush.sweepGradient(
                        0.0f to Color.Transparent,
                        0.12f to Color.White.copy(alpha = 0.24f),
                        0.28f to Color.White.copy(alpha = 0.04f),
                        0.50f to Color.Transparent,
                        0.64f to Color.White.copy(alpha = 0.18f),
                        0.82f to Color.White.copy(alpha = 0.03f),
                        1.0f to Color.Transparent,
                        center = center,
                    ),
                    radius = r * 0.98f,
                    center = center,
                )
                // Concentric vinyl micro-grooves
                val steps = 16
                for (i in 1..steps) {
                    val frac = 0.47f + (i.toFloat() / steps) * 0.49f
                    drawCircle(
                        color = if (i % 3 == 0) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.09f),
                        radius = r * frac,
                        center = center,
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                }
                // Crisp outer vinyl rim
                drawCircle(
                    color = Color.White.copy(alpha = 0.18f),
                    radius = r - 0.8.dp.toPx(),
                    center = center,
                    style = Stroke(width = 1.4.dp.toPx()),
                )
            }

            // Rotating circular center album label
            Box(
                modifier = Modifier
                    .size(90.dp)
                    .rotate(angle)
                    .clip(CircleShape)
                    .background(Color(0xFF1F2228))
                    .border(1.5.dp, Color.Black.copy(alpha = 0.65f), CircleShape),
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
                    Icon(TalkoraIcons.Waveform, null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Text(
            text = song.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .basicMarquee(iterations = Int.MAX_VALUE),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = song.artist.ifBlank { "Unknown artist" },
            fontSize = 12.sp,
            color = Color.White.copy(alpha = 0.78f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MusicCardPreview(song: NoteSong, light: Boolean) {
    val bg = if (light) Color.White.copy(alpha = 0.96f) else Color(0xDE16171C)
    val titleColor = if (light) Color(0xFF111214) else Color.White
    val artistColor = if (light) Color(0xFF666A73) else Color.White.copy(alpha = 0.72f)
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = bg,
        border = BorderStroke(0.8.dp, if (light) Color.Black.copy(alpha = 0.1f) else Color.White.copy(alpha = 0.18f)),
        shadowElevation = 10.dp,
    ) {
        Row(
            modifier = Modifier
                .width(268.dp)
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Black.copy(alpha = 0.2f)),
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
                    Icon(TalkoraIcons.Waveform, null, tint = titleColor, modifier = Modifier.size(20.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                Text(song.title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist.ifBlank { "Music" }, fontSize = 11.sp, color = artistColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            AnimatedMusicEqualizer(playing = true, tint = if (light) Color(0xFF111214) else IgPink, maxHeight = 15.dp)
        }
    }
}

@Composable
private fun AlbumSquarePreview(song: NoteSong) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xE614151A),
        border = BorderStroke(0.8.dp, Color.White.copy(alpha = 0.16f)),
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .width(184.dp)
                .padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(160.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.1f)),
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
                    Icon(TalkoraIcons.Waveform, null, tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
            Spacer(Modifier.height(9.dp))
            Text(song.title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist.ifBlank { "Music" }, fontSize = 11.sp, color = Color.White.copy(alpha = 0.72f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Circular style preset button matching Screenshot 2's row of 6 style switchers. */
@Composable
private fun StylePresetCircle(
    variant: MusicStickerVariant,
    selected: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val bg = if (selected) Color.White else Color.Black.copy(alpha = 0.48f)
    val fg = if (selected) Color(0xFF111214) else Color.White
    val accent = if (selected) IgPink else Color.White
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        when (variant) {
            MusicStickerVariant.VINYL -> {
                // Iconic pink-accented vinyl glyph when selected (matching Screenshot 2 center button)
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.size(15.dp).clip(CircleShape).background(accent))
                    Box(Modifier.width(10.dp).height(2.5.dp).clip(CircleShape).background(accent))
                }
            }
            MusicStickerVariant.DARK_CARD -> {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
                    Box(Modifier.size(11.dp).clip(RoundedCornerShape(2.5.dp)).background(fg))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Box(Modifier.width(9.dp).height(2.dp).clip(CircleShape).background(fg))
                        Box(Modifier.width(6.dp).height(2.dp).clip(CircleShape).background(fg.copy(alpha = 0.7f)))
                    }
                }
            }
            MusicStickerVariant.ALBUM_SQUARE -> {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.5.dp)) {
                    Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(fg))
                    Box(Modifier.width(11.dp).height(2.dp).clip(CircleShape).background(fg.copy(alpha = 0.8f)))
                }
            }
            MusicStickerVariant.LIGHT_CARD -> {
                Box(
                    Modifier
                        .width(20.dp)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .border(1.8.dp, fg, RoundedCornerShape(4.dp)),
                )
            }
            MusicStickerVariant.COMPACT_PILL -> {
                Text("♫", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = fg)
            }
            MusicStickerVariant.AUDIO_ONLY -> {
                Icon(TalkoraIcons.Waveform, contentDescription = null, tint = fg, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * Stage 3: "Choose clip duration" snapping wheel bottom sheet (Screenshot 3).
 * Displays 3 visible rows centered between two crisp horizontal hairlines + full-width `Finished` button.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClipDurationPickerSheet(
    currentSeconds: Int,
    minSeconds: Int = 5,
    maxSeconds: Int = 30,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val options = remember(minSeconds, maxSeconds) { (minSeconds..maxSeconds).toList() }
    val initialIndex = remember(currentSeconds, options) {
        options.indexOf(currentSeconds.coerceIn(minSeconds, maxSeconds)).coerceAtLeast(0)
    }
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
    val snapFling = rememberSnapFlingBehavior(lazyListState = listState)
    val rowHeight = 56.dp

    // Track whichever option sits in the center slot
    val selectedIndex by remember {
        derivedStateOf {
            val layout = listState.layoutInfo
            val viewportCenter = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
            layout.visibleItemsInfo
                .minByOrNull { abs((it.offset + it.size / 2) - viewportCenter) }
                ?.index
                ?.coerceIn(0, options.lastIndex)
                ?: initialIndex
        }
    }

    var lastTick by remember { mutableIntStateOf(initialIndex) }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex != lastTick) {
            lastTick = selectedIndex
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1C1E22),
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 10.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = "Choose clip duration",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
            )
            HorizontalDivider(color = Color.White.copy(alpha = 0.08f), thickness = 0.75.dp)

            Spacer(Modifier.height(14.dp))

            // 3-row snapping wheel picker with two white framing lines around the centered row
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight * 3),
                contentAlignment = Alignment.Center,
            ) {
                LazyColumn(
                    state = listState,
                    flingBehavior = snapFling,
                    contentPadding = PaddingValues(vertical = rowHeight),
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    items(options.size, key = { options[it] }) { index ->
                        val sec = options[index]
                        val isCenter = index == selectedIndex
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(rowHeight)
                                .clickable {
                                    scope.launch { listState.animateScrollToItem(index) }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$sec SECONDS",
                                fontSize = if (isCenter) 14.5.sp else 12.5.sp,
                                fontWeight = if (isCenter) FontWeight.Medium else FontWeight.Normal,
                                color = if (isCenter) Color.White else Color.White.copy(alpha = 0.42f),
                                letterSpacing = 0.5.sp,
                            )
                        }
                    }
                }

                // Upper and lower crisp framing lines around the center selection (Screenshot 3)
                Column(
                    modifier = Modifier.width(142.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HorizontalDivider(color = Color.White.copy(alpha = 0.85f), thickness = 1.5.dp)
                    Spacer(Modifier.height(rowHeight))
                    HorizontalDivider(color = Color.White.copy(alpha = 0.85f), thickness = 1.5.dp)
                }
            }

            Spacer(Modifier.height(18.dp))

            // Full-width indigo-blue "Finished" button (Screenshot 3)
            Surface(
                onClick = { onConfirm(options[selectedIndex]) },
                shape = RoundedCornerShape(14.dp),
                color = IgFinishedBlue,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .height(46.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Finished",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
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
