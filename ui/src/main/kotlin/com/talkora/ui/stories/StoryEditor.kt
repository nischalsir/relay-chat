package com.talkora.ui.stories

import androidx.compose.foundation.combinedClickable
import android.graphics.Bitmap
import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.talkora.ui.capture.CropText
import com.talkora.ui.capture.EditorButton
import com.talkora.ui.capture.Label
import com.talkora.ui.capture.LabelEntry
import com.talkora.ui.capture.SceneArt
import com.talkora.ui.capture.Stroke
import com.talkora.ui.capture.Swatch
import com.talkora.ui.capture.editorEmoji
import com.talkora.ui.capture.palette
import com.talkora.ui.capture.written
import com.talkora.ui.icons.TalkoraIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min

/**
 * Making a story before it is shared: a 9:16 picture with the photo or video on it (pinch the photo to move and size
 * it), or a colour to write on. Words, emoji and drawing go on top; a video can be trimmed and muted. Tap anywhere to
 * write. [onShare] gets the finished photo or video.
 */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoryEditor(
    start: StoryStart,
    closeFriendsCount: Int = 0,
    onEditCloseFriends: () -> Unit = {},
    /** Shown on the "Your story" button, as on Instagram. */
    myName: String = "You",
    myPhoto: com.talkora.core.contracts.MediaRef? = null,
    onCancel: () -> Unit,
    /** Friends who can be @mentioned. */
    friends: List<com.talkora.core.contracts.Friend> = emptyList(),
    onShare: (
        uri: Uri,
        video: Boolean,
        closeFriends: Boolean,
        song: com.talkora.core.contracts.NoteSong?,
        mentions: List<com.talkora.core.contracts.Friend>,
    ) -> Unit,
) {
    val context = LocalContext.current
    val verified = com.talkora.ui.relay.LocalVerified.current
    val maxVideoMs = if (verified.isVerified) StoryArt.MAX_VIDEO_MS else StoryArt.FREE_MAX_VIDEO_MS
    val scope = rememberCoroutineScope()
    val isVideo = start is StoryStart.Media && start.video
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var photoColors by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var video by remember { mutableStateOf<StoryVideo?>(null) }
    var loaded by remember { mutableStateOf(start is StoryStart.Words) }
    var draft by remember { mutableStateOf(StoryDraft(background = if (start is StoryStart.Media) -1 else 0)) }
    val undo = remember { mutableStateListOf<StoryDraft>() }
    var drawing by remember { mutableStateOf(false) }
    var color by remember { mutableIntStateOf(palette[0]) }
    var pen by remember { mutableFloatStateOf(0.012f) }
    var lastFont by remember { mutableIntStateOf(0) }
    var lastBoxed by remember { mutableIntStateOf(0) }
    fun newLabel() = Label(-1, "", false, color, x = 0.5f, y = 0.42f, scale = 1.25f, font = lastFont, boxed = lastBoxed)
    var writing by remember { mutableStateOf(if (start is StoryStart.Words) newLabel() else null) }
    var choosingEmoji by remember { mutableStateOf(false) }
    var pickingMention by remember { mutableStateOf(false) }
    var part by remember { mutableStateOf(0L..0L) }
    var muted by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<Float?>(null) }
    var exportJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun cancelAndClose() {
        exportJob?.cancel()
        exportJob = null
        sharing = null
        onCancel()
    }

    LaunchedEffect(start) {
        if (start !is StoryStart.Media) return@LaunchedEffect
        if (start.video) {
            val v = withContext(Dispatchers.IO) { StoryArt.loadVideo(context, start.uri) }
            if (v == null) return@LaunchedEffect onCancel()
            video = v
            part = 0L..min(v.durationMs, maxVideoMs)
        } else {
            val p = withContext(Dispatchers.IO) { SceneArt.load(context, start.uri) } ?: return@LaunchedEffect onCancel()
            photoColors = withContext(Dispatchers.Default) { StoryArt.colorsOf(p) }
            photo = p
        }
        loaded = true
    }

    fun change(next: StoryDraft) {
        undo.add(draft)
        if (undo.size > 30) undo.removeAt(0)
        draft = next
    }

    var sharingCloseFriends by remember { mutableStateOf(false) }
    var selectedSong by remember { mutableStateOf<com.talkora.core.contracts.NoteSong?>(null) }
    var musicArt by remember { mutableStateOf<Bitmap?>(null) }
    var musicVariant by remember { mutableStateOf(MusicStickerVariant.VINYL) }
    var pickingMusic by remember { mutableStateOf(false) }

    LaunchedEffect(selectedSong?.artworkUrl) {
        val url = selectedSong?.artworkUrl
        musicArt = if (url.isNullOrBlank()) null else OnlineMusicEngine.loadArtworkBitmap(url)
    }

    // Live audio preview while editing when a song is attached to the story.
    var previewPlayer by remember { mutableStateOf<ExoPlayer?>(null) }
    DisposableEffect(Unit) {
        onDispose { previewPlayer?.release() }
    }
    val musicPreviewActive by rememberUpdatedState(selectedSong != null && !pickingMusic && sharing == null)
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) {
        previewPlayer?.pause()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (musicPreviewActive) previewPlayer?.play()
    }
    LaunchedEffect(selectedSong?.previewUrl, selectedSong?.startMs, selectedSong?.clipDurationMs, pickingMusic, sharing) {
        val song = selectedSong
        if (song == null || pickingMusic || sharing != null) {
            previewPlayer?.pause()
        } else {
            val player = previewPlayer ?: buildMusicExoPlayer(context).also { previewPlayer = it }
            OnlineMusicEngine.prepareSongOnPlayer(
                player = player,
                song = song,
                startMs = song.startMs,
                clipDurationMs = song.clipDurationMs.toLong().coerceIn(MIN_CLIP_MS, MAX_CLIP_MS),
                playWhenReady = true,
            )
        }
    }
    LaunchedEffect(draft.musicSticker?.variant) {
        draft.musicSticker?.variant?.let { musicVariant = it }
    }

    val empty = draft.labels.isEmpty() && draft.strokes.isEmpty() && draft.musicSticker == null && selectedSong == null
    fun share(closeFriends: Boolean) {
        if (sharing != null || !loaded || (start is StoryStart.Words && empty)) return
        if (closeFriends && closeFriendsCount == 0) {
            onEditCloseFriends()
            return
        }
        problem = null
        sharingCloseFriends = closeFriends
        sharing = 0f
        exportJob = scope.launch {
            val v = video
            val song = selectedSong
            val resolvedArt = musicArt ?: draft.musicSticker?.artworkUrl?.let { OnlineMusicEngine.loadArtworkBitmap(it) }
            val musicFile = if (song != null) {
                MusicSearchApi.downloadPreview(context, song) ?: run {
                    sharing = null
                    exportJob = null
                    problem = "Couldn't download the selected song. Check your connection and try again."
                    return@launch
                }
            } else null
            var resultIsVideo = v != null
            val made: Uri? = if (v != null) {
                StoryArt.exportVideo(context, v, draft, part, muted, musicFile, song?.startMs ?: 0, resolvedArt) { sharing = it }
            } else {
                val activeSticker = draft.musicSticker
                val hasAnimatedSticker = musicFile != null && song != null &&
                    activeSticker != null && activeSticker.variant != MusicStickerVariant.AUDIO_ONLY
                val stillDraft = if (hasAnimatedSticker) draft.copy(musicSticker = null) else draft
                val stillFile = withContext(Dispatchers.IO) {
                    runCatching {
                        val out = StoryArt.picture(stillDraft, photo, StoryArt.colors(draft, photoColors), resolvedArt)
                        try {
                            StoryArt.newFile(context, "jpg").also { f ->
                                f.outputStream().use { out.compress(Bitmap.CompressFormat.JPEG, 95, it) }
                            }
                        } finally {
                            out.recycle()
                        }
                    }.getOrNull()
                }
                if (stillFile == null) {
                    null
                } else if (musicFile != null && song != null) {
                    val clipMs = song.clipDurationMs.toLong().coerceIn(MIN_CLIP_MS, MAX_CLIP_MS)
                    val muxed = StoryArt.exportPhotoWithMusic(
                        context = context,
                        stillJpg = stillFile,
                        musicFile = musicFile,
                        musicStartMs = song.startMs,
                        clipDurationMs = clipMs,
                        animatedDraft = if (hasAnimatedSticker) draft else null,
                        musicArt = resolvedArt,
                    ) { sharing = it }
                    stillFile.delete()
                    if (muxed != null) {
                        resultIsVideo = true
                        muxed
                    } else {
                        null
                    }
                } else {
                    Uri.fromFile(stillFile)
                }
            }
            sharing = null
            exportJob = null
            if (made == null) {
                problem = if (song != null) "Couldn't attach music to your story. Try again." else "Couldn't make your story. Try again."
            } else {
                onShare(made, resultIsVideo, closeFriends, song, storyMentions(draft.labels.map { it.text }, friends))
            }
        }
    }

    Dialog(
        // Back leaves drawing first, so a stray Back doesn't throw the whole story away.
        onDismissRequest = { if (drawing) drawing = false else if (writing == null && !choosingEmoji && !pickingMusic) cancelAndClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                EditorButton(TalkoraIcons.Close, "Discard", false) { cancelAndClose() }
                Spacer(Modifier.weight(1f))
                if (!drawing) {
                    // Instagram's order: text, stickers, music, draw; then this editor's extras.
                    if (undo.isNotEmpty()) EditorButton(TalkoraIcons.Undo, "Undo", false) { draft = undo.removeAt(undo.lastIndex) }
                    EditorButton(null, "Add text", false, glyph = "Aa") { writing = newLabel() }
                    EditorButton(TalkoraIcons.Sticker, "Add emoji", false) { choosingEmoji = true }
                    if (selectedSong?.artworkUrl != null) {
                        Surface(
                            onClick = { pickingMusic = true },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.22f),
                            modifier = Modifier
                                .padding(horizontal = 3.dp)
                                .size(42.dp)
                                .semantics { contentDescription = "Edit music" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                coil3.compose.AsyncImage(
                                    model = selectedSong!!.artworkUrl,
                                    contentDescription = selectedSong!!.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .border(1.dp, Color.White, RoundedCornerShape(6.dp)),
                                )
                            }
                        }
                    } else {
                        EditorButton(null, "Add music", selectedSong != null, glyph = "♫") { pickingMusic = true }
                    }
                    EditorButton(TalkoraIcons.Edit, "Draw", false) { drawing = true }
                    if (isVideo) {
                        EditorButton(if (muted) TalkoraIcons.SpeakerOff else TalkoraIcons.Speaker, if (muted) "Sound is off" else "Turn sound off", muted) { muted = !muted }
                    } else {
                        BackgroundButton(StoryArt.colors(draft, photoColors)) {
                            val first = when {
                                photo != null -> -1
                                musicArt != null -> -2
                                else -> 0
                            }
                            val next = if (draft.background == -2) 0 else draft.background + 1
                            change(draft.copy(background = if (next >= StoryArt.backgrounds.size) first else next))
                        }
                    }
                } else {
                    // A wrong stroke can be taken back without leaving drawing.
                    if (undo.isNotEmpty()) EditorButton(TalkoraIcons.Undo, "Undo", false) { draft = undo.removeAt(undo.lastIndex) }
                    CropText("Done", bold = true) { drawing = false }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                if (!loaded) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(30.dp))
                } else {
                    StoryCanvas(
                        draft = draft, photo = photo, colors = StoryArt.colors(draft, photoColors), video = video,
                        part = part, muted = muted, drawing = drawing, color = color, pen = pen,
                        hint = start is StoryStart.Words && empty,
                        paused = sharing != null || pickingMusic,
                        musicArt = musicArt,
                        onChange = { next ->
                            next.musicSticker?.variant?.let { musicVariant = it }
                            change(next)
                        },
                        onLive = { draft = it }, onEditLabel = { writing = it },
                        onTapEmpty = { if (!drawing) writing = newLabel() },
                    )
                }
            }
            when {
                drawing -> Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    androidx.compose.foundation.lazy.LazyRow(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(palette.size, key = { palette[it] }) { i ->
                            val c = palette[i]
                            Swatch(c, c == color) { color = c }
                        }
                    }
                    val sizes = listOf(0.006f, 0.012f, 0.024f)
                    Surface(
                        onClick = { pen = sizes[(sizes.indexOf(pen) + 1) % sizes.size] },
                        shape = CircleShape,
                        color = Color.White.copy(alpha = 0.14f),
                        modifier = Modifier.size(40.dp).semantics { contentDescription = "Pen size" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier
                                    .size((6 + sizes.indexOf(pen) * 6).dp)
                                    .clip(CircleShape)
                                    .background(Color(color))
                                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                            )
                        }
                    }
                }
                else -> Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                    selectedSong?.let { song ->
                        Surface(
                            onClick = { pickingMusic = true },
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("🎵", fontSize = 14.sp)
                                Column(Modifier.weight(1f)) {
                                    val clipMs = song.clipDurationMs.coerceIn(MIN_CLIP_MS.toInt(), MAX_CLIP_MS.toInt())
                                    val endMs = song.startMs + clipMs
                                    Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, maxLines = 1)
                                    Text(
                                        "${song.artist} · %d:%02d–%d:%02d · tap to change".format(
                                            song.startMs / 60_000,
                                            song.startMs / 1000 % 60,
                                            endMs / 60_000,
                                            endMs / 1000 % 60,
                                        ),
                                        color = Color.White.copy(alpha = 0.72f),
                                        fontSize = 10.5.sp,
                                        maxLines = 1,
                                    )
                                }
                                Icon(
                                    TalkoraIcons.Close,
                                    contentDescription = "Remove music",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp).clickable {
                                        selectedSong = null
                                        musicArt = null
                                        val cleaned = draft.labels.filterNot { it.text.startsWith("🎵 ") }
                                        if (cleaned.size != draft.labels.size || draft.musicSticker != null || draft.background == -2) {
                                            change(draft.copy(background = if (draft.background == -2) 0 else draft.background, labels = cleaned, musicSticker = null))
                                        }
                                    },
                                )
                            }
                        }
                    }
                    video?.let { v ->
                        if (!verified.isVerified && v.durationMs > StoryArt.FREE_MAX_VIDEO_MS) {
                            Surface(
                                onClick = { verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.LONGER_STORIES) },
                                shape = CircleShape,
                                color = Color(0xFF0095F6).copy(alpha = 0.24f),
                                modifier = Modifier.padding(bottom = 8.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    com.talkora.ui.relay.VerifiedMark(size = 14.dp)
                                    Text("30s max · Unlock 60s with Verified", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                        TrimBar(v, part) { s, e -> part = StoryArt.trim(part, s, e, v.durationMs, maxVideoMs) }
                    }
                    problem?.let {
                        Text(it, color = Color(0xFFFF8A80), fontSize = 14.sp, modifier = Modifier.padding(bottom = 8.dp))
                    }
                    // Instagram's share bar: "Your story" with my photo, "Close Friends" with the green star, and a white arrow.
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val ready = loaded && !(start is StoryStart.Words && empty)
                        val progress = sharing
                        val pill = Color.White.copy(alpha = 0.14f)
                        fun busyText(p: Float) = if ((isVideo || selectedSong != null) && p > 0f) "${(p * 100).toInt()}%" else "Preparing…"
                        Surface(
                            onClick = { share(closeFriends = false) },
                            enabled = ready && sharing == null,
                            shape = CircleShape,
                            color = pill,
                            modifier = Modifier.weight(1f).height(48.dp).semantics { contentDescription = "Share to your story" },
                        ) {
                            Row(
                                Modifier.padding(start = 8.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.size(30.dp).clip(CircleShape).border(1.5.dp, Color.White, CircleShape).padding(2.dp)) {
                                    com.talkora.ui.components.TalkoraAvatar(name = myName, photo = myPhoto, size = 26.dp)
                                }
                                Spacer(Modifier.width(8.dp))
                                if (progress != null && !sharingCloseFriends) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(busyText(progress), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                } else {
                                    Text(
                                        "Your story", color = if (ready) Color.White else Color.White.copy(alpha = 0.4f),
                                        fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1,
                                    )
                                }
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = pill,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .clip(CircleShape)
                                .combinedClickable(
                                    enabled = ready && sharing == null,
                                    onClick = { share(closeFriends = true) },
                                    // A long press edits who is on the list.
                                    onLongClick = onEditCloseFriends,
                                )
                                .semantics { contentDescription = "Share to Close Friends" },
                        ) {
                            Row(
                                Modifier.padding(start = 8.dp, end = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(
                                    Modifier.size(30.dp).clip(CircleShape).background(Color(0xFF22C55E)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(TalkoraIcons.Star, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                                }
                                Spacer(Modifier.width(8.dp))
                                if (progress != null && sharingCloseFriends) {
                                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(busyText(progress), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                } else {
                                    Text(
                                        "Close Friends",
                                        color = if (ready) Color.White else Color.White.copy(alpha = 0.4f),
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = { share(closeFriends = false) },
                            enabled = ready && sharing == null,
                            shape = CircleShape,
                            color = if (ready) Color.White else Color.White.copy(alpha = 0.3f),
                            modifier = Modifier.size(48.dp).semantics { contentDescription = "Share" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(TalkoraIcons.ChevronRight, contentDescription = null, tint = Color.Black, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
        }
        writing?.let { label ->
            LabelEntry(start = label) { edited ->
                draft.labels.written(label.takeIf { it.id >= 0 }, edited)?.let { change(draft.copy(labels = it)) }
                color = edited.color
                lastFont = edited.font
                lastBoxed = edited.boxed
                writing = null
            }
        }
        if (pickingMention) {
            MentionFriendSheet(
                friends = friends,
                onDismiss = { pickingMention = false },
                onPick = { friend ->
                    pickingMention = false
                    change(
                        draft.copy(
                            labels = draft.labels + Label(
                                id = System.nanoTime(),
                                text = "@${friend.username}",
                                emoji = false,
                                color = MENTION_COLOR,
                                y = 0.35f,
                                scale = 1.1f,
                                boxed = 2,
                            ),
                        ),
                    )
                },
            )
        }
        if (choosingEmoji) {
            val timeTag = remember {
                "🕒 " + java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("h:mm a"))
            }
            val quickTags = listOf(
                timeTag to android.graphics.Color.WHITE,
                "📍 Location" to 0xFF60A5FA.toInt(),
                "@mention" to MENTION_COLOR,
                "🎵 Music" to 0xFFF472B6.toInt(),
            )
            ModalBottomSheet(onDismissRequest = { choosingEmoji = false }, containerColor = Color(0xFF1B1D22), shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        quickTags.forEach { (tagText, tagColor) ->
                            Surface(
                                onClick = {
                                    choosingEmoji = false
                                    if (tagText == "🎵 Music") {
                                        pickingMusic = true
                                    } else if (tagText == "@mention") {
                                        pickingMention = true
                                    } else {
                                        change(
                                            draft.copy(
                                                labels = draft.labels + Label(
                                                    id = System.nanoTime(),
                                                    text = tagText,
                                                    emoji = false,
                                                    color = tagColor,
                                                    y = 0.35f,
                                                    scale = 1.0f,
                                                ),
                                            ),
                                        )
                                    }
                                },
                                shape = RoundedCornerShape(50),
                                color = Color.White.copy(alpha = 0.12f),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = tagText,
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                    LazyVerticalGrid(GridCells.Fixed(7), Modifier.fillMaxWidth().height(300.dp)) {
                        items(editorEmoji, key = { it }) { e ->
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable {
                                    choosingEmoji = false
                                    change(draft.copy(labels = draft.labels + Label(System.nanoTime(), e, true, android.graphics.Color.WHITE, y = 0.4f, scale = 1.3f)))
                                },
                                contentAlignment = Alignment.Center,
                            ) { Text(e, fontSize = 28.sp) }
                        }
                    }
                }
            }
        }
        if (pickingMusic) {
            MusicPickerSheet(
                initialSong = selectedSong,
                mode = MusicPickerMode.STORY,
                initialVariant = draft.musicSticker?.variant ?: musicVariant,
                onVariantChange = { musicVariant = it },
                onDismiss = { pickingMusic = false },
                onPick = { picked ->
                    pickingMusic = false
                    selectedSong = picked
                    val existing = draft.musicSticker
                    val defaultY = if (musicVariant == MusicStickerVariant.VINYL) 0.46f else 0.72f
                    val sticker = MusicSticker(
                        title = picked.title,
                        artist = picked.artist,
                        artworkUrl = picked.artworkUrl,
                        x = existing?.x ?: 0.5f,
                        y = existing?.y ?: defaultY,
                        scale = existing?.scale ?: 1f,
                        rotation = existing?.rotation ?: 0f,
                        variant = musicVariant,
                    )
                    val cleanedLabels = draft.labels.filterNot { it.text.startsWith("🎵 ") }
                    val nextBg = if (photo == null && video == null && picked.artworkUrl != null && draft.background == 0) {
                        -2
                    } else {
                        draft.background
                    }
                    change(draft.copy(background = nextBg, labels = cleanedLabels, musicSticker = sticker))
                },
            )
        }
    }
}

@Composable
private fun BackgroundButton(colors: Pair<Int, Int>, onClick: () -> Unit) {
    Surface(
        onClick = onClick, shape = CircleShape, color = Color.White.copy(alpha = 0.12f),
        modifier = Modifier.padding(horizontal = 3.dp).size(42.dp).semantics { contentDescription = "Change the background colour" },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(22.dp).clip(CircleShape)
                    .background(Brush.verticalGradient(listOf(Color(colors.first), Color(colors.second))))
                    .padding(1.dp),
            )
        }
    }
}

@Composable
private fun StoryCanvas(
    draft: StoryDraft,
    photo: Bitmap?,
    colors: Pair<Int, Int>,
    video: StoryVideo?,
    part: LongRange,
    muted: Boolean,
    drawing: Boolean,
    color: Int,
    pen: Float,
    hint: Boolean,
    musicArt: Bitmap?,
    /** The video holds still while the story is being made or a song picked. */
    paused: Boolean = false,
    onChange: (StoryDraft) -> Unit,
    onLive: (StoryDraft) -> Unit,
    onEditLabel: (Label) -> Unit,
    onTapEmpty: () -> Unit,
) {
    val latest by rememberUpdatedState(draft)
    val live = remember { mutableStateListOf<Offset>() }
    var overTrash by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    val animateMusicSticker = draft.musicSticker?.let { it.variant != MusicStickerVariant.AUDIO_ONLY } == true
    var musicAnimSec by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
    LaunchedEffect(animateMusicSticker) {
        if (!animateMusicSticker) {
            musicAnimSec = 0f
            return@LaunchedEffect
        }
        val startNanos = androidx.compose.runtime.withFrameNanos { it }
        while (true) {
            androidx.compose.runtime.withFrameNanos { frameNanos ->
                musicAnimSec = (frameNanos - startNanos) / 1_000_000_000f
            }
        }
    }
    val density = LocalDensity.current
    val trashZone = with(density) { 96.dp.toPx() }
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        // The biggest 9:16 box that fits.
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val w = min(boxW, boxH * 9f / 16f)
        val h = w * 16f / 9f
        Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() }).clip(RoundedCornerShape(16.dp)).background(Color.Black)) {
            video?.let { VideoPreview(it, part, muted, draft, w, h, paused) }
            androidx.compose.foundation.Canvas(
                Modifier.fillMaxSize().pointerInput(drawing, color, pen, w, h, photo) {
                    val slop = viewConfiguration.touchSlop
                    fun norm(p: Offset) = Offset(p.x / w, p.y / h)
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        if (drawing) {
                            live.clear()
                            live.add(norm(down.position))
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                live.add(norm(change.position))
                                change.consume()
                            }
                            if (live.isNotEmpty()) onChange(latest.copy(strokes = latest.strokes + Stroke(color, pen, live.toList())))
                            live.clear()
                            return@awaitEachGesture
                        }
                        val start = latest
                        val hitMusic = start.musicSticker?.takeIf { StoryArt.hitMusicSticker(it, down.position, w, h) }
                        if (hitMusic != null) {
                            var sticker: MusicSticker = hitMusic
                            var moved = false
                            moving = true
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.none { it.pressed }) break
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                val turn = event.calculateRotation()
                                if (pan.getDistance() > 0.5f || abs(zoom - 1f) > 0.002f || abs(turn) > 0.1f) {
                                    moved = true
                                    sticker = sticker.copy(
                                        x = sticker.x + pan.x / w,
                                        y = sticker.y + pan.y / h,
                                        scale = (sticker.scale * zoom).coerceIn(0.45f, 3.0f),
                                        rotation = sticker.rotation + turn,
                                    )
                                    onLive(latest.copy(musicSticker = sticker))
                                }
                                overTrash = moved && (event.changes.firstOrNull()?.position?.y ?: 0f) > size.height - trashZone
                                event.changes.forEach { it.consume() }
                            }
                            moving = false
                            val dropped = overTrash
                            overTrash = false
                            when {
                                !moved -> {
                                    // Tap the Instagram song card sticker to cycle its visual card style.
                                    onLive(start)
                                    onChange(start.copy(musicSticker = sticker.copy(variant = sticker.nextVariant())))
                                }
                                dropped -> {
                                    onLive(start)
                                    onChange(start.copy(musicSticker = null))
                                }
                                else -> {
                                    val end = latest
                                    onLive(start)
                                    onChange(end)
                                }
                            }
                            return@awaitEachGesture
                        }
                        val hit = start.labels.lastOrNull { SceneArt.hit(it, down.position, w, h) }
                        if (hit == null) {
                            // The photo moves and sizes with one or two fingers; a tap starts writing.
                            var travelled = 0f
                            var d = start
                            while (true) {
                                val event = awaitPointerEvent()
                                if (event.changes.none { it.pressed }) break
                                val pan = event.calculatePan()
                                val zoom = event.calculateZoom()
                                travelled += pan.getDistance() + abs(zoom - 1f) * 200f
                                if ((photo != null || video != null) && travelled > slop) {
                                    d = d.copy(
                                        photoX = (d.photoX + pan.x / w).coerceIn(-0.5f, 1.5f),
                                        photoY = (d.photoY + pan.y / h).coerceIn(-0.5f, 1.5f),
                                        photoScale = (d.photoScale * zoom).coerceIn(0.3f, 6f),
                                    )
                                    onLive(d)
                                }
                                event.changes.forEach { it.consume() }
                            }
                            when {
                                travelled <= slop -> onTapEmpty()
                                photo != null || video != null -> { onLive(start); onChange(d) }
                            }
                            return@awaitEachGesture
                        }
                        var label: Label = hit
                        var moved = false
                        moving = true
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) break
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            val turn = event.calculateRotation()
                            if (pan.getDistance() > 0.5f || abs(zoom - 1f) > 0.002f || abs(turn) > 0.1f) {
                                moved = true
                                label = label.copy(
                                    x = label.x + pan.x / w,
                                    y = label.y + pan.y / h,
                                    scale = (label.scale * zoom).coerceIn(0.3f, 8f),
                                    rotation = label.rotation + turn,
                                )
                                onLive(latest.copy(labels = latest.labels.map { if (it.id == label.id) label else it }))
                            }
                            overTrash = moved && (event.changes.firstOrNull()?.position?.y ?: 0f) > size.height - trashZone
                            event.changes.forEach { it.consume() }
                        }
                        moving = false
                        val dropped = overTrash
                        overTrash = false
                        when {
                            !moved -> {
                                onLive(start)
                                if (!label.emoji) onEditLabel(label)
                            }
                            dropped -> {
                                onLive(start)
                                onChange(start.copy(labels = start.labels.filterNot { it.id == label.id }))
                            }
                            else -> {
                                val end = latest
                                onLive(start)
                                onChange(end)
                            }
                        }
                    }
                },
            ) {
                drawIntoCanvas { c ->
                    val inProgress = if (live.isNotEmpty()) listOf(Stroke(color, pen, live.toList())) else emptyList()
                    StoryArt.draw(
                        canvas = c.nativeCanvas,
                        draft = draft,
                        picture = photo,
                        colors = if (video == null) colors else null,
                        live = inProgress,
                        w = size.width,
                        h = size.height,
                        musicArt = musicArt,
                        animTimeSec = musicAnimSec,
                    )
                }
            }
            if (hint) {
                Text(
                    "Tap to type", color = Color.White.copy(alpha = 0.75f), fontSize = 28.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            if (moving) {
                Surface(
                    shape = CircleShape, color = if (overTrash) Color(0xFFF2554A) else Color.Black.copy(alpha = 0.55f),
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp).size(if (overTrash) 60.dp else 50.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Trash, contentDescription = "Remove", tint = Color.White, modifier = Modifier.size(22.dp)) }
                }
            }
        }
    }
}

/** Plays the chosen part of the video over and over, fitted inside the story like the shared one will be. */
@Composable
private fun VideoPreview(video: StoryVideo, part: LongRange, muted: Boolean, draft: StoryDraft, w: Float, h: Float, paused: Boolean = false) {
    val context = LocalContext.current
    val player = remember(video.uri) {
        ExoPlayer.Builder(context).build().apply {
            setMediaItem(MediaItem.fromUri(video.uri))
            repeatMode = Player.REPEAT_MODE_ALL
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) { player.pause() }
    val stillPaused by rememberUpdatedState(paused)
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { if (!stillPaused) player.play() }
    LaunchedEffect(paused) { if (paused) player.pause() else player.play() }
    LaunchedEffect(muted) { player.volume = if (muted) 0f else 1f }
    LaunchedEffect(part.first) { player.seekTo(part.first) }
    LaunchedEffect(part, paused) {
        if (paused) return@LaunchedEffect
        while (true) {
            val at = player.currentPosition
            if (at >= part.last || at < part.first - 250) player.seekTo(part.first)
            delay(80)
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { TextureView(it).also { view -> player.setVideoTextureView(view) } },
            onRelease = { player.clearVideoTextureView(it) },
            // Moved and sized with the fingers, as it will be in the shared video.
            modifier = Modifier.aspectRatio(video.width.toFloat() / video.height).graphicsLayer {
                scaleX = draft.photoScale
                scaleY = draft.photoScale
                translationX = (draft.photoX - 0.5f) * w
                translationY = (draft.photoY - 0.5f) * h
            },
        )
    }
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrimBar(video: StoryVideo, part: LongRange, onChange: (Long, Long) -> Unit) {
    fun time(ms: Long) = "%d:%02d".format(ms / 60_000, ms / 1000 % 60)
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Box(Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
            Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 10.dp).clip(RoundedCornerShape(8.dp))) {
                video.frames.forEach { f ->
                    Image(f.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
            RangeSlider(
                value = part.first.toFloat()..part.last.toFloat(),
                onValueChange = { r -> onChange(r.start.toLong(), r.endInclusive.toLong()) },
                valueRange = 0f..video.durationMs.toFloat(),
                colors = SliderDefaults.colors(
                    thumbColor = Color.White, activeTrackColor = Color.White.copy(alpha = 0.35f), inactiveTrackColor = Color.Black.copy(alpha = 0.55f),
                ),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Choose the part of the video to share" },
            )
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
            Text(time(part.first), color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("${(part.last - part.first + 500) / 1000}s", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text(time(part.last), color = Color.White, fontSize = 13.sp)
        }
        Spacer(Modifier.width(1.dp))
    }
}
