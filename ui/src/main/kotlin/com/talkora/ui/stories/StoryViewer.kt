package com.talkora.ui.stories

import androidx.compose.runtime.collectAsState
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.animation.core.snap
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRing
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.conversation.VideoPlayer
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Full screen: one story at a time, tapping right for the next and left for the one before; photos stay 5 seconds. */
@Composable
internal fun StoryViewer(vm: StoriesViewModel, rings: List<StoryRing>, start: Int, onClose: () -> Unit, onAdd: () -> Unit) {
    // Keep the ring order stable while open so marking a story seen or gaining a regular story never jumps friends.
    val order = remember { rings.map { it.owner } }
    val ringsByOwner = remember(rings) { rings.associateBy { it.owner } }
    var ringAt by remember { mutableIntStateOf(start.coerceIn(0, (order.size - 1).coerceAtLeast(0))) }
    val ring = order.getOrNull(ringAt)?.let { ringsByOwner[it] }
    var startFromEnd by remember { mutableStateOf(false) }
    // Friends start at the first one they haven't seen (or the last one when stepping back).
    var at by remember(ringAt) {
        val initial = if (startFromEnd) {
            ((ring?.stories?.size ?: 1) - 1).coerceAtLeast(0)
        } else {
            ring?.stories?.indexOfFirst { !it.seen }?.takeIf { it >= 0 } ?: 0
        }
        startFromEnd = false
        mutableIntStateOf(initial)
    }
    val safeAt = if (ring != null && ring.stories.isNotEmpty()) at.coerceIn(0, ring.stories.lastIndex) else 0
    val story = ring?.stories?.getOrNull(safeAt)
    var viewers by remember(story?.message?.id) { mutableStateOf<List<Receipt>?>(null) }
    // Viewers are friends: their photos come from the friends list.
    val friendList by vm.allFriends.collectAsState()
    val photos = remember(friendList) { friendList.associate { it.user to it.photo } }
    var paused by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Story?>(null) }
    var highlightFor by remember { mutableStateOf<Story?>(null) }
    var panel by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val opened by animateFloatAsState(
        if (panel) 1f else 0f, spring(dampingRatio = 0.86f, stiffness = 420f), label = "viewers",
    )
    val progress = remember(ring?.owner, story?.message?.id) { Animatable(0f) }

    // Native ad slides between stories (every N stories, controlled by Relay Admin).
    val adsCtx = com.talkora.ui.ads.LocalAds.current
    val storyAdsEnabled = adsCtx.status.nativeEnabled(com.talkora.core.contracts.NativeAdPlacement.STORIES) &&
        adsCtx.engine?.isEnabledInBuild == true
    val storyAdInterval = adsCtx.status.settings.storyAdInterval.coerceAtLeast(1)
    var storiesViewedSinceAd by remember { mutableIntStateOf(0) }
    var adCounter by remember { mutableIntStateOf(0) }
    var showingAdSlot by remember { mutableStateOf<Int?>(null) }
    var pendingAdvance by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(storyAdsEnabled, adCounter) {
        if (storyAdsEnabled) adsCtx.engine.ensureNativeAd(com.talkora.core.contracts.NativeAdPlacement.STORIES, adCounter % 3)
    }

    fun stepWithOptionalAd(advance: () -> Unit) {
        if (!storyAdsEnabled) {
            advance()
            return
        }
        val nextCount = storiesViewedSinceAd + 1
        val slot = adCounter % 3
        val readyAd = adsCtx.engine.nativeAdFor(com.talkora.core.contracts.NativeAdPlacement.STORIES, slot)
        if (nextCount >= storyAdInterval && readyAd != null) {
            storiesViewedSinceAd = 0
            pendingAdvance = advance
            showingAdSlot = slot
            adCounter++
        } else {
            storiesViewedSinceAd = nextCount
            advance()
        }
    }

    fun next() {
        val r = ring ?: return onClose()
        if (safeAt < r.stories.size - 1) {
            val targetAt = safeAt + 1
            stepWithOptionalAd { at = targetAt }
        } else {
            val nextRing = ((ringAt + 1) until order.size).firstOrNull { ringsByOwner[order[it]]?.stories?.isNotEmpty() == true }
            if (nextRing != null) {
                stepWithOptionalAd {
                    startFromEnd = false
                    ringAt = nextRing
                }
            } else {
                onClose()
            }
        }
    }
    // A swipe moves to the next or previous person, as on Instagram.
    fun nextRing() {
        val n = ((ringAt + 1) until order.size).firstOrNull { ringsByOwner[order[it]]?.stories?.isNotEmpty() == true }
        if (n != null) {
            stepWithOptionalAd { startFromEnd = false; ringAt = n }
        } else onClose()
    }
    fun previousRing() {
        val p = (ringAt - 1 downTo 0).firstOrNull { ringsByOwner[order[it]]?.stories?.isNotEmpty() == true }
        if (p != null) { startFromEnd = false; ringAt = p }
    }
    fun previous() {
        if (safeAt > 0) {
            at = safeAt - 1
        } else {
            val prevRing = (ringAt - 1 downTo 0).firstOrNull { ringsByOwner[order[it]]?.stories?.isNotEmpty() == true }
            if (prevRing != null) {
                startFromEnd = true
                ringAt = prevRing
            }
        }
    }

    Dialog(
        onDismissRequest = { if (panel) panel = false else onClose() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val activeAdSlot = showingAdSlot
        if (activeAdSlot != null) {
            val ad = adsCtx.engine?.nativeAdFor(com.talkora.core.contracts.NativeAdPlacement.STORIES, activeAdSlot)
            if (ad != null) {
                com.talkora.ui.ads.StoryNativeAdSlide(
                    nativeAd = ad,
                    onPrevious = {
                        showingAdSlot = null
                        pendingAdvance = null
                    },
                    onNext = {
                        val action = pendingAdvance
                        showingAdSlot = null
                        pendingAdvance = null
                        action?.invoke()
                    },
                    onClose = onClose,
                )
                return@Dialog
            } else {
                LaunchedEffect(activeAdSlot) {
                    val action = pendingAdvance
                    showingAdSlot = null
                    pendingAdvance = null
                    action?.invoke()
                }
            }
        }
        if (ring == null || story == null) { LaunchedEffect(Unit) { onClose() }; return@Dialog }
        LaunchedEffect(ring.owner, story.message.id) { vm.seen(ring, story) }
        val video = story.message.content is MessageContent.Video
        var videoReady by remember(ring.owner, story.message.id) { mutableStateOf(!video) }
        var videoDurationMs by remember(ring.owner, story.message.id) { mutableStateOf<Long?>(null) }
        var advanced by remember(ring.owner, story.message.id) { mutableStateOf(false) }
        fun advanceOnce() {
            if (advanced) return
            advanced = true
            next()
        }
        var replyText by remember(ring.owner, story.message.id) { mutableStateOf("") }
        var replyFocused by remember(ring.owner, story.message.id) { mutableStateOf(false) }
        var sendingReply by remember(ring.owner, story.message.id) { mutableStateOf(false) }
        var replyFeedback by remember(ring.owner, story.message.id) { mutableStateOf<String?>(null) }
        val userPaused = paused || panel || menu || deleting != null || highlightFor != null || replyFocused || replyText.isNotEmpty() || sendingReply
        val hold = userPaused || !videoReady
        LaunchedEffect(ring.owner, story.message.id, hold, videoDurationMs) {
            if (hold) return@LaunchedEffect
            val total = if (video) {
                (videoDurationMs ?: (story.message.content as MessageContent.Video).media.durationMs ?: 15_000L).coerceIn(1_500L, 60_000L)
            } else {
                5_000L
            }
            progress.animateTo(1f, tween(((1f - progress.value) * total).toInt().coerceAtLeast(1), easing = LinearEasing))
            advanceOnce()
        }
        LaunchedEffect(replyFeedback) {
            if (replyFeedback != null) {
                delay(2_400)
                replyFeedback = null
            }
        }
        // Who saw my story, fetched again whenever the list is opened.
        var replays by remember(story.message.id) { mutableStateOf<Map<UserId, Int>>(emptyMap()) }
        val verifiedNow = com.talkora.ui.relay.LocalVerified.current.isVerified
        LaunchedEffect(story.message.id, panel) {
            if (ring.mine) {
                viewers = vm.viewers(story) ?: viewers ?: emptyList()
                if (verifiedNow) replays = vm.replays(story)
            }
        }
        BackHandler(enabled = panel) { panel = false }
        // Finger drag on the story: down pulls it away to close, sideways moves between people.
        var dragX by remember { mutableFloatStateOf(0f) }
        var dragY by remember { mutableFloatStateOf(0f) }
        var dragging by remember { mutableStateOf(false) }
        val shownX by animateFloatAsState(dragX, if (dragging) snap() else spring(dampingRatio = 0.8f, stiffness = 500f), label = "storyDragX")
        val shownY by animateFloatAsState(dragY, if (dragging) snap() else spring(dampingRatio = 0.8f, stiffness = 500f), label = "storyDragY")
        // A double tap on a friend's story likes it; the place is kept for the big heart.
        var doubleTap by remember(story.message.id) { mutableStateOf<Pair<Offset, Int>?>(null) }
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val sheet = maxHeight * 0.6f
            val top = with(density) { WindowInsets.statusBars.getTop(this).toFloat() + 12.dp.toPx() }
            // With the list open the story sits small above it, as a card.
            val small = (((maxHeight - sheet).value - with(density) { top.toDp().value } - 16f) / maxHeight.value).coerceIn(0.2f, 1f)
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val pull = (shownY / size.height).coerceIn(0f, 1f)
                        translationY = shownY
                        translationX = shownX * 0.6f
                        scaleX = 1f - pull * 0.3f
                        scaleY = 1f - pull * 0.3f
                        shape = RoundedCornerShape((pull * 120).coerceAtMost(28f).dp)
                        clip = pull > 0f
                    }
                    .graphicsLayer {
                        val scale = 1f - (1f - small) * opened
                        scaleX = scale
                        scaleY = scale
                        transformOrigin = TransformOrigin(0.5f, 0f)
                        translationY = top * opened
                        // The spring overshoots a little past closed; corners can't go below nothing.
                        shape = RoundedCornerShape((48 * opened.coerceIn(0f, 1f)).dp)
                        clip = opened > 0f
                    }
                    .pointerInput(ring.conversation, story.message.id, panel, replyFocused) {
                        detectTapGestures(
                            onPress = {
                                if (!panel && !replyFocused) {
                                    paused = true
                                    try {
                                        tryAwaitRelease()
                                    } finally {
                                        paused = false
                                    }
                                }
                            },
                            onDoubleTap = if (ring.mine || panel || replyFocused) null else { o ->
                                doubleTap = o to ((doubleTap?.second ?: 0) + 1)
                            },
                            onTap = { o ->
                                when {
                                    replyFocused -> focusManager.clearFocus()
                                    panel -> panel = false
                                    o.x < size.width / 3f -> previous()
                                    else -> next()
                                }
                            },
                        )
                    }
                    .pointerInput(ring.owner, ring.mine, panel, replyFocused) {
                        if (replyFocused) return@pointerInput
                        var dx = 0f
                        var dy = 0f
                        val far = 90.dp.toPx()
                        fun settle() {
                            dragging = false
                            paused = false
                            dragX = 0f
                            dragY = 0f
                        }
                        try {
                            detectDragGestures(
                                onDragStart = { dx = 0f; dy = 0f; dragging = true; paused = true },
                                onDragCancel = { settle() },
                                onDragEnd = {
                                    val vertical = abs(dy) > abs(dx)
                                    when {
                                        panel && vertical && dy > far * 0.7f -> panel = false
                                        panel -> Unit
                                        vertical && dy > far -> onClose()
                                        vertical && dy < -far * 0.7f && ring.mine -> panel = true
                                        !vertical && dx < -far -> nextRing()
                                        !vertical && dx > far -> previousRing()
                                    }
                                    settle()
                                },
                            ) { change, amount ->
                                change.consume()
                                dx += amount.x
                                dy += amount.y
                                if (!panel) {
                                    if (abs(dy) >= abs(dx)) { dragY = dy.coerceAtLeast(0f); dragX = 0f } else { dragX = dx; dragY = 0f }
                                }
                            }
                        } finally {
                            settle()
                        }
                    },
            ) {
                StoryContent(
                    vm = vm,
                    story = story,
                    paused = userPaused,
                    onVideoReady = { videoReady = it },
                    onVideoDuration = { videoDurationMs = it },
                    onVideoEnded = { advanceOnce() },
                )
            }

            Column(
                Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - opened }
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                    .statusBarsPadding().padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    ring.stories.forEachIndexed { i, _ ->
                        Box(Modifier.weight(1f).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(Color.White.copy(alpha = 0.35f))) {
                            val shown = when { i < safeAt -> 1f; i == safeAt -> progress.value; else -> 0f }
                            Box(Modifier.fillMaxWidth(shown).height(2.5.dp).background(Color.White))
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TalkoraAvatar(name = ring.name, photo = ring.photo, size = 34.dp)
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = if (ring.mine) "Your story" else ring.name,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (story.closeFriends) {
                                Surface(shape = CircleShape, color = Color(0xFF22C55E)) {
                                    Row(
                                        Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(TalkoraIcons.Star, null, tint = Color.White, modifier = Modifier.size(10.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("Close Friends", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        val songTag = remember(story.message.id) {
                            when (val c = story.message.content) {
                                is MessageContent.Image -> StorySongTag.parse(c.caption)
                                is MessageContent.Video -> StorySongTag.parse(c.caption)
                                else -> null
                            }
                        }
                        if (songTag?.title != null) {
                            // Instagram style: the song sits right under the name, scrolling if long.
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("♪", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = listOfNotNull(songTag.title, songTag.artist).joinToString(" · "),
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .basicMarquee(iterations = Int.MAX_VALUE),
                                )
                                Text(
                                    " · " + story.message.sentAt.formatChatListTime(),
                                    color = Color.White.copy(alpha = 0.7f),
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                )
                            }
                        } else {
                            Text(story.message.sentAt.formatChatListTime(), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    // 44dp to tap, and not tappable while the viewers list hides it.
                    Box(
                        Modifier.size(44.dp).clip(CircleShape).clickable(enabled = opened < 0.5f, onClick = onClose)
                            .semantics { contentDescription = "Close" },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Close, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
                    }
                }
            }

            val meId by vm.me.collectAsStateWithLifecycle()
            val reactionsByUser = remember(story.message.reactions) {
                buildMap {
                    story.message.reactions.forEach { (emoji, users) ->
                        users.forEach { uid -> put(uid, emoji) }
                    }
                }
            }
            val totalReactions = remember(story.message.reactions) {
                story.message.reactions.values.sumOf { it.size }
            }

            if (ring.mine) {
                replyFeedback?.let { note ->
                    Surface(
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 90.dp),
                    ) {
                        Text(
                            text = note,
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
                Row(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().graphicsLayer { alpha = 1f - opened }
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
                        .navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val seen = viewers.orEmpty()
                    val activityLabel = when {
                        seen.isEmpty() -> "Activity"
                        else -> "${seen.size} viewer${if (seen.size == 1) "" else "s"}"
                    }
                    StoryAction(
                        label = activityLabel,
                        onClick = { if (!panel) panel = true },
                    ) {
                        if (seen.isEmpty()) Icon(TalkoraIcons.Eye, null, tint = Color.White, modifier = Modifier.size(24.dp))
                        else Box(Modifier.width((24 + 14 * (seen.size.coerceAtMost(3) - 1)).dp).height(24.dp)) {
                            seen.take(3).forEachIndexed { i, r ->
                                Box(Modifier.padding(start = (14 * i).dp).clip(CircleShape).border(1.5.dp, Color.Black, CircleShape)) {
                                    TalkoraAvatar(name = r.name, photo = photos[r.user], size = 24.dp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    StoryAction(label = "Create", onClick = onAdd) {
                        Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Box {
                        StoryAction(label = "More", onClick = { menu = true }) {
                            Icon(TalkoraIcons.MoreHorizontal, contentDescription = "More", tint = Color.White, modifier = Modifier.size(24.dp))
                        }
                        DropdownMenu(
                            expanded = menu, onDismissRequest = { menu = false },
                            containerColor = TalkoraTheme.colors.surfaceElevated,
                        ) {
                            DropdownMenuItem(
                                text = { Text("Add to highlight", color = TalkoraTheme.colors.textPrimary) },
                                leadingIcon = { Icon(TalkoraIcons.Star, null, tint = TalkoraTheme.colors.textPrimary) },
                                onClick = { menu = false; highlightFor = story; vm.loadMyHighlights() },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete story", color = TalkoraTheme.colors.destructive) },
                                leadingIcon = { Icon(TalkoraIcons.Trash, null, tint = TalkoraTheme.colors.destructive) },
                                onClick = { menu = false; deleting = story },
                            )
                        }
                    }
                }

                if (opened > 0f) {
                    ViewersPanel(
                        photos = photos,
                        viewers = viewers,
                        replays = replays,
                        reactions = story.message.reactions,
                        reactionsByUser = reactionsByUser,
                        onClose = { panel = false },
                        onDelete = { deleting = story },
                        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(sheet)
                            .graphicsLayer { translationY = (1f - opened) * sheet.toPx() },
                    )
                }
            } else {
                // Each like sends a fountain of hearts up out of the like button.
                var burst by remember(story.message.id) { mutableIntStateOf(0) }
                val effectiveMe = meId ?: rings.firstOrNull { it.mine }?.owner
                val serverLiked = effectiveMe != null && story.message.reactions.any { (emoji, users) ->
                    emoji.isNotBlank() && users.any { it.value.equals(effectiveMe.value, ignoreCase = true) }
                }
                val liked = vm.optimisticLikes[story.message.id] ?: serverLiked
                LaunchedEffect(story.message.id, serverLiked) {
                    if (vm.optimisticLikes[story.message.id] == serverLiked) {
                        vm.optimisticLikes.remove(story.message.id)
                    }
                }
                fun setLiked(on: Boolean) {
                    vm.react(ring, story, if (on) "❤️" else null) { err ->
                        if (err != null) replyFeedback = err
                    }
                    if (on) burst++
                }
                // Double tap: like (never unlike) with a big heart where the finger was.
                val bigHeart = remember(story.message.id) { Animatable(0f) }
                LaunchedEffect(doubleTap) {
                    if (doubleTap == null) return@LaunchedEffect
                    if (!liked) setLiked(true) else burst++
                    bigHeart.snapTo(0f)
                    bigHeart.animateTo(1f, tween(750, easing = LinearEasing))
                }
                doubleTap?.let { (at, _) ->
                    val p = bigHeart.value
                    if (p in 0.001f..0.999f) {
                        val pop = if (p < 0.25f) 0.4f + p / 0.25f * 0.85f else if (p < 0.4f) 1.25f - (p - 0.25f) / 0.15f * 0.25f else 1f
                        Text(
                            "❤️",
                            fontSize = 96.sp,
                            modifier = Modifier.graphicsLayer {
                                translationX = at.x - 60.dp.toPx()
                                translationY = at.y - 70.dp.toPx() - (if (p > 0.6f) (p - 0.6f) * 300f else 0f)
                                scaleX = pop
                                scaleY = pop
                                alpha = if (p > 0.6f) 1f - (p - 0.6f) / 0.4f else 1f
                            },
                        )
                    }
                }
                fun submitReply() {
                    val trimmed = replyText.trim()
                    if (trimmed.isEmpty() || sendingReply) return
                    sendingReply = true
                    focusManager.clearFocus()
                    vm.reply(ring, story, trimmed) { err ->
                        sendingReply = false
                        if (err == null) {
                            replyText = ""
                            replyFeedback = "Reply sent"
                        } else {
                            replyFeedback = err
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f))))
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    replyFeedback?.let { note ->
                        Surface(
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.72f),
                            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f)),
                        ) {
                            Text(
                                text = note,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        StoryReplyBar(
                            value = replyText,
                            placeholder = "Reply to ${ring.name.substringBefore(' ')}…",
                            sending = sendingReply,
                            onValueChange = { replyText = it.take(1_000) },
                            onFocusChanged = { replyFocused = it },
                            onSend = ::submitReply,
                            modifier = Modifier.weight(1f),
                        )
                        val heartPath = remember { Path() }
                        val fillAlpha by animateFloatAsState(
                            targetValue = if (liked) 1f else 0f,
                            animationSpec = tween(durationMillis = 160),
                            label = "storyHeartFill",
                        )
                        val heartScale by animateFloatAsState(
                            targetValue = if (liked) 1.16f else 1f,
                            animationSpec = spring(dampingRatio = 0.42f, stiffness = 520f),
                            label = "storyHeart",
                        )
                        // Clean Instagram-style single Love heart icon (no circle ring, fills solid red instantly on like).
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) {
                                    setLiked(!liked)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Canvas(
                                modifier = Modifier
                                    .size(28.dp)
                                    .graphicsLayer {
                                        scaleX = heartScale
                                        scaleY = heartScale
                                    },
                            ) {
                                val w = size.width
                                val h = size.height
                                heartPath.reset()
                                heartPath.moveTo(w * 0.5f, h * 0.86f)
                                heartPath.cubicTo(w * 0.14f, h * 0.62f, w * 0.04f, h * 0.34f, w * 0.24f, h * 0.18f)
                                heartPath.cubicTo(w * 0.36f, h * 0.09f, w * 0.47f, h * 0.17f, w * 0.5f, h * 0.27f)
                                heartPath.cubicTo(w * 0.53f, h * 0.17f, w * 0.64f, h * 0.09f, w * 0.76f, h * 0.18f)
                                heartPath.cubicTo(w * 0.96f, h * 0.34f, w * 0.86f, h * 0.62f, w * 0.5f, h * 0.86f)
                                heartPath.close()
                                if (fillAlpha > 0.01f) {
                                    drawPath(
                                        path = heartPath,
                                        color = Color(0xFFFF3040).copy(alpha = fillAlpha),
                                        style = Fill,
                                    )
                                }
                                if (fillAlpha < 0.99f) {
                                    drawPath(
                                        path = heartPath,
                                        color = Color.White.copy(alpha = 1f - fillAlpha),
                                        style = Stroke(
                                            width = 2.2.dp.toPx(),
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                HeartFountain(
                    trigger = burst,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(end = 14.dp, bottom = 12.dp)
                        .size(44.dp),
                )
            }
        }
        highlightFor?.let { kept ->
            val context = androidx.compose.ui.platform.LocalContext.current
            val mine by vm.myHighlights.collectAsStateWithLifecycle()
            val busy by vm.highlighting.collectAsStateWithLifecycle()
            fun finish(message: String) {
                android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
                highlightFor = null
            }
            AddToHighlightDialog(
                highlights = mine,
                busy = busy,
                onPick = { h -> vm.addToHighlight(kept, h, null, ::finish) },
                onCreate = { title -> vm.addToHighlight(kept, null, title, ::finish) },
                onDismiss = { highlightFor = null },
            )
        }
        deleting?.let { gone ->
            AlertDialog(
                onDismissRequest = { deleting = null },
                containerColor = TalkoraTheme.colors.surfaceElevated,
                title = { Text("Delete this story?", color = TalkoraTheme.colors.textPrimary) },
                text = { Text("It goes for everyone who can see it.", color = TalkoraTheme.colors.textSecondary) },
                confirmButton = {
                    TextButton(onClick = {
                        deleting = null
                        panel = false
                        vm.delete(gone) { err ->
                            if (err != null) {
                                replyFeedback = err
                            } else if (ring.stories.size <= 1) {
                                onClose()
                            } else if (safeAt >= ring.stories.size - 1) {
                                at = (ring.stories.size - 2).coerceAtLeast(0)
                            }
                        }
                    }) { Text("Delete", color = TalkoraTheme.colors.destructive) }
                },
                dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel", color = TalkoraTheme.colors.textSecondary) } },
            )
        }
    }
}

/** An icon over a word, for the bar under my own story; big enough that neighbours can't be hit by mistake. */
@Composable
private fun StoryAction(label: String, onClick: () -> Unit, icon: @Composable () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        icon()
        Spacer(Modifier.height(4.dp))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelMedium)
    }
}

/** Slides up under my story: who has seen it and reacted, newest first. Pulled down to close. */
@Composable
private fun ViewersPanel(
    photos: Map<com.talkora.core.contracts.UserId, com.talkora.core.contracts.MediaRef?> = emptyMap(),
    viewers: List<Receipt>?,
    replays: Map<UserId, Int>,
    reactions: Map<String, List<UserId>>,
    reactionsByUser: Map<UserId, String>,
    onClose: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier,
) {
    val colors = TalkoraTheme.colors
    val verified = com.talkora.ui.relay.LocalVerified.current
    var query by remember { mutableStateOf("") }
    var reactedOnly by remember { mutableStateOf(false) }
    val filteredViewers = remember(viewers, query, reactedOnly, reactionsByUser) {
        val list = viewers ?: return@remember null
        val q = query.trim().lowercase()
        list.filter { r ->
            (q.isEmpty() || r.name.lowercase().contains(q)) && (!reactedOnly || r.user in reactionsByUser)
        }
    }
    Surface(modifier, color = colors.surfaceElevated, shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)) {
        Column(Modifier.navigationBarsPadding()) {
            Column(
                Modifier.fillMaxWidth().pointerInput(Unit) {
                    var pulled = 0f
                    detectVerticalDragGestures(
                        onDragStart = { pulled = 0f },
                        onDragEnd = { if (pulled > 60f) onClose() },
                    ) { change, amount -> pulled += amount; change.consume() }
                },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.padding(top = 10.dp).size(width = 38.dp, height = 4.dp).clip(CircleShape).background(colors.textSecondary.copy(alpha = 0.4f)))
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TalkoraIcons.Eye, null, tint = colors.textPrimary, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        when {
                            viewers == null -> "Viewers"
                            viewers.isEmpty() -> "No viewers yet"
                            else -> "${viewers.size} viewer${if (viewers.size == 1) "" else "s"}"
                        },
                        color = colors.textPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f),
                    )
                    if (!verified.isVerified && !viewers.isNullOrEmpty()) {
                        Surface(
                            onClick = { verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.STORY_VIEWER_SEARCH) },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            modifier = Modifier.padding(end = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(TalkoraIcons.Search, null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                                com.talkora.ui.relay.VerifiedMark(size = 12.dp)
                            }
                        }
                    }
                    IconButton(onClick = onDelete) {
                        Icon(TalkoraIcons.Trash, contentDescription = "Delete story", tint = colors.textSecondary)
                    }
                }
            }
            if (verified.isVerified && !viewers.isNullOrEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(TalkoraIcons.Search, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                            Box(Modifier.weight(1f)) {
                                if (query.isEmpty()) Text("Search viewers…", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                BasicTextField(
                                    value = query,
                                    onValueChange = { query = it.take(40) },
                                    singleLine = true,
                                    textStyle = TextStyle(color = colors.textPrimary, fontSize = 14.sp),
                                    cursorBrush = SolidColor(colors.accent),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (query.isNotEmpty()) {
                                Icon(TalkoraIcons.Close, "Clear", tint = colors.textSecondary, modifier = Modifier.size(16.dp).clickable { query = "" })
                            }
                        }
                    }
                    if (reactions.isNotEmpty()) {
                        Surface(
                            onClick = { reactedOnly = !reactedOnly },
                            shape = CircleShape,
                            color = if (reactedOnly) colors.accentSoft else colors.surfaceSubtle,
                        ) {
                            Text(
                                text = "❤",
                                fontSize = 15.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = colors.textSecondary.copy(alpha = 0.15f))
            when {
                filteredViewers == null -> com.talkora.ui.components.SearchResultsSkeleton(
                    rows = 4,
                    avatarSize = 48.dp,
                    modifier = Modifier.padding(vertical = 8.dp),
                )
                filteredViewers.isEmpty() -> Text(
                    if (viewers.isNullOrEmpty()) "Friends who open your story show up here. Anyone with read receipts off won't."
                    else "No matching viewers.",
                    color = colors.textSecondary, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 28.dp),
                )
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 6.dp)) {
                    items(filteredViewers, key = { it.user.value }) { r ->
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            TalkoraAvatar(name = r.name, photo = photos[r.user], size = 48.dp, ring = com.talkora.ui.relay.verifiedRing(r.user))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        r.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                                    )
                                    // The blue tick, as next to names everywhere else.
                                    com.talkora.ui.relay.NameBadge(r.user, size = 14.dp, modifier = Modifier.padding(start = 4.dp), name = r.name, photo = photos[r.user])
                                }
                                r.readAt?.let { Text(it.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary) }
                            }
                            replays[r.user]?.takeIf { verified.isVerified && it > 0 }?.let { extra ->
                                Surface(shape = CircleShape, color = colors.accent.copy(alpha = 0.14f)) {
                                    Text(
                                        "↻ Watched ${extra + 1}×",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.accent,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            reactionsByUser[r.user]?.let { emoji ->
                                Surface(shape = CircleShape, color = colors.surfaceSubtle) {
                                    Text(emoji, fontSize = 18.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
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
private fun StoryContent(
    vm: StoriesViewModel,
    story: Story,
    paused: Boolean,
    onVideoReady: (Boolean) -> Unit,
    onVideoDuration: (Long) -> Unit,
    onVideoEnded: () -> Unit,
) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val c = story.message.content) {
            is MessageContent.Image -> {
                AsyncImage(
                    model = c.media.localPreview ?: c.media.ref,
                    contentDescription = StorySongTag.parse(c.caption).caption.ifBlank { "Story photo" },
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
                Caption(StorySongTag.parse(c.caption).caption)
            }
            is MessageContent.Video -> {
                var uri by remember(story.message.id) { mutableStateOf(c.media.localPreview) }
                var failed by remember(story.message.id) { mutableStateOf(false) }
                var attempt by remember(story.message.id) { mutableIntStateOf(0) }
                LaunchedEffect(story.message.id, attempt) {
                    if (uri == null) {
                        failed = false
                        val ref = c.media.ref
                        if (ref == null) {
                            failed = true
                        } else {
                            val loaded = vm.video(ref)
                            if (loaded != null) uri = loaded else failed = true
                        }
                    }
                }
                val shown = uri
                when {
                    shown != null -> VideoPlayer(
                        uri = shown,
                        modifier = Modifier.fillMaxSize(),
                        play = !paused,
                        controls = false,
                        onDuration = onVideoDuration,
                        onReady = onVideoReady,
                        onEnded = onVideoEnded,
                    )
                    failed -> Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Couldn't load video", color = Color.White, style = MaterialTheme.typography.titleSmall)
                        Surface(
                            onClick = { failed = false; attempt++ },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.2f),
                        ) {
                            Text("Try again", color = Color.White, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
                        }
                    }
                    else -> CircularProgressIndicator(color = Color.White)
                }
                Caption(StorySongTag.parse(c.caption).caption)
            }
            is MessageContent.Text -> Box(
                Modifier.fillMaxSize().background(TalkoraTheme.colors.accent).padding(32.dp), contentAlignment = Alignment.Center,
            ) {
                Text(c.text, color = Color.White, fontSize = 26.sp, lineHeight = 34.sp, textAlign = TextAlign.Center, fontWeight = FontWeight.SemiBold)
            }
            else -> Text("Can't show this story", color = Color.White)
        }
    }
}

@Composable
private fun Caption(text: String) {
    if (text.isBlank()) return
    Box(Modifier.fillMaxSize().navigationBarsPadding().imePadding().padding(bottom = 144.dp), contentAlignment = Alignment.BottomCenter) {
        Text(
            text, color = Color.White, textAlign = TextAlign.Center,
            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

/** Frosted reply pill at the bottom of a friend's story; sends into the direct chat. */
@Composable
private fun StoryReplyBar(
    value: String,
    placeholder: String,
    sending: Boolean,
    onValueChange: (String) -> Unit,
    onFocusChanged: (Boolean) -> Unit,
    onSend: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = TalkoraTheme.colors.accent
    val onAccent = TalkoraTheme.colors.onAccent
    val canSend = value.isNotBlank() && !sending
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = Color.Black.copy(alpha = 0.55f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.24f)),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = Color.White.copy(alpha = 0.65f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = !sending,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { onFocusChanged(it.isFocused) },
                )
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (canSend) accent else Color.White.copy(alpha = 0.14f))
                    .clickable(enabled = canSend, onClick = onSend),
                contentAlignment = Alignment.Center,
            ) {
                if (sending) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp),
                    )
                } else {
                    Icon(
                        imageVector = TalkoraIcons.Send,
                        contentDescription = "Send reply",
                        tint = if (canSend) onAccent else Color.White.copy(alpha = 0.45f),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

/** Hearts that float up out of the like button, spreading and fading, one fountain per like. */
@Composable
private fun HeartFountain(trigger: Int, modifier: Modifier = Modifier) {
    if (trigger == 0) return
    Box(modifier, contentAlignment = Alignment.Center) {
        val count = 12
        repeat(count) { i ->
            val p = remember(trigger, i) { Animatable(0f) }
            LaunchedEffect(trigger, i) {
                delay(i * 55L)
                p.animateTo(1f, tween(1_100 + (i % 4) * 120, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            }
            val v = p.value
            if (v > 0f && v < 1f) {
                // Fixed per heart, so each one takes its own path.
                val seed = remember(trigger, i) { kotlin.random.Random(trigger * 31 + i) }
                val drift = remember(trigger, i) { (seed.nextFloat() - 0.5f) * 180f }
                val rise = remember(trigger, i) { 260f + seed.nextFloat() * 260f }
                val wobble = remember(trigger, i) { seed.nextFloat() * 6.28f }
                val tilt = remember(trigger, i) { (seed.nextFloat() - 0.5f) * 50f }
                val big = remember(trigger, i) { 16 + seed.nextInt(20) }
                Text(
                    "❤️",
                    fontSize = big.sp,
                    modifier = Modifier.graphicsLayer {
                        translationX = (drift * v + kotlin.math.sin(wobble + v * 9f) * 18f).dp.toPx() / 2f - 40.dp.toPx() * v
                        translationY = -(rise * v).dp.toPx() / 2f
                        rotationZ = tilt * v
                        val s = if (v < 0.15f) v / 0.15f else 1f
                        scaleX = s
                        scaleY = s
                        alpha = if (v > 0.65f) 1f - (v - 0.65f) / 0.35f else 1f
                    },
                )
            }
        }
    }
}
