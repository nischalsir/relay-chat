package com.talkora.ui.capture

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popOn
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The last keyboard height seen, so the paperclip panel opens exactly where the keyboard was. */
object KeyboardHeight {
    var px by mutableIntStateOf(0)
}

/**
 * Where the paperclip panel is. [reveal] runs from hidden (0) to sitting in the keyboard's place (1); [expand] from
 * there (0) to filling the screen under the chat's header (1); [pull] is how far it has been dragged down to close.
 */
@Stable
class AttachDockState {
    var reveal by mutableFloatStateOf(0f)
    var expand by mutableFloatStateOf(0f)
    var pull by mutableFloatStateOf(0f)

    /** Opens without a slide when the keyboard was already there: the keyboard slides away and uncovers it. */
    suspend fun show(keyboardUp: Boolean) {
        expand = 0f
        pull = 0f
        if (keyboardUp) reveal = 1f
        else animate(reveal, 1f, animationSpec = tween(280, easing = FastOutSlowInEasing)) { v, _ -> reveal = v }
    }

    suspend fun hide() {
        animate(reveal, 0f, animationSpec = tween(240, easing = FastOutSlowInEasing)) { v, _ -> reveal = v }
        expand = 0f
        pull = 0f
    }

    /** The keyboard has risen over it: it goes at once. */
    fun drop() {
        reveal = 0f
        expand = 0f
        pull = 0f
    }
}

/** A picked photo or video; [uri] is the edited copy when it was edited. */
data class PickedMedia(val uri: Uri, val kind: MessageKind)

/**
 * What the paperclip opens, in the keyboard's place: the choices, then the newest photos. Pulled up (or scrolled),
 * it grows to fill the screen under the header, the choices giving way to a folder chooser. Ticked photos are
 * numbered in order, and a bar below takes a caption (what was being typed) and sends them.
 *
 * [restPx] is the keyboard's height and [fullPx] the room under the header, both from the bottom of the screen.
 */
@Composable
fun AttachDock(
    state: AttachDockState,
    restPx: Float,
    fullPx: Float,
    draft: String,
    choices: @Composable () -> Unit,
    onClose: () -> Unit,
    onSend: (items: List<PickedMedia>, caption: String, hd: Boolean, once: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val vm: RecentMediaViewModel = hiltViewModel()
    val items by vm.items.collectAsStateWithLifecycle()
    val albums by vm.albums.collectAsStateWithLifecycle()
    val album by vm.album.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(MediaAccess.any(context)) }
    var fullAccess by remember { mutableStateOf(MediaAccess.full(context)) }
    var chosen by remember { mutableStateOf(emptyList<RecentMedia>()) }
    // Edited copies, by the photo they came from.
    var edited by remember { mutableStateOf(emptyMap<Long, Uri>()) }
    var editing by remember { mutableStateOf<RecentMedia?>(null) }
    var caption by remember { mutableStateOf(draft) }
    val verified = com.talkora.ui.relay.LocalVerified.current
    var hd by remember { mutableStateOf(verified.isVerified && com.talkora.ui.relay.VerifiedPrefs.hdDefault.value) }
    var once by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = MediaAccess.any(context)
        fullAccess = MediaAccess.full(context)
        vm.load()
    }
    LaunchedEffect(Unit) { vm.reset() }
    DisposableEffect(Unit) { onDispose { vm.choose(null) } }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        val nowAny = MediaAccess.any(context)
        val nowFull = MediaAccess.full(context)
        if (nowAny != access || nowFull != fullAccess) {
            access = nowAny
            fullAccess = nowFull
            vm.load()
        }
        onPauseOrDispose { }
    }

    val range = (fullPx - restPx).coerceAtLeast(1f)
    val closeAt = with(density) { 96.dp.toPx() }
    val flingAt = with(density) { 900.dp.toPx() }

    /** Up grows it, down shrinks it, and past its resting height it follows the finger down to close. */
    fun dragBy(dy: Float): Float {
        if (dy < 0f && state.pull > 0f) {
            val back = minOf(-dy, state.pull)
            state.pull -= back
            return -back
        }
        val before = state.expand
        state.expand = (before - dy / range).coerceIn(0f, 1f)
        val used = (before - state.expand) * range
        val left = dy - used
        if (left > 0f && state.expand == 0f) {
            state.pull += left
            return dy
        }
        return used
    }

    suspend fun settle(velocity: Float) {
        if (state.pull > 0f) {
            if (state.pull > closeAt || velocity > flingAt) {
                onClose()
            } else {
                animate(state.pull, 0f, animationSpec = spring(stiffness = 600f)) { v, _ -> state.pull = v }
            }
            return
        }
        val target = when {
            velocity < -flingAt -> 1f
            velocity > flingAt -> 0f
            else -> if (state.expand > 0.5f) 1f else 0f
        }
        animate(state.expand, target, initialVelocity = -velocity / range, animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)) { v, _ ->
            state.expand = v
        }
    }

    // Scrolling the photos up grows the panel first; at the top of the photos, scrolling down shrinks it.
    val scrolling = remember(range) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                return if (available.y < 0f && (state.expand < 1f || state.pull > 0f)) Offset(0f, dragBy(available.y)) else Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                return Offset(0f, dragBy(available.y))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val between = state.pull > 0f || (state.expand > 0f && state.expand < 1f)
                if (!between) return Velocity.Zero
                settle(available.y)
                return available
            }
        }
    }
    val handleDrag = rememberDraggableState { dragBy(it) }

    // The first pick pulls it all the way up, so the caption and send button sit under the photos.
    LaunchedEffect(chosen.isNotEmpty()) {
        if (chosen.isNotEmpty() && state.expand < 1f) {
            animate(state.expand, 1f, animationSpec = spring(dampingRatio = 0.86f, stiffness = 420f)) { v, _ -> state.expand = v }
        }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
        color = colors.surfaceElevated,
        shadowElevation = 10.dp,
        modifier = modifier
            .fillMaxWidth()
            .layout { measurable, constraints ->
                val h = (restPx + (fullPx - restPx) * state.expand).roundToInt().coerceIn(0, constraints.maxHeight)
                val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, h))
                layout(constraints.maxWidth, h) { placeable.place(0, 0) }
            }
            .graphicsLayer { translationY = (1f - state.reveal) * size.height + state.pull },
    ) {
        Column(Modifier.fillMaxSize()) {
            // The grab bar and the top part move the panel.
            Column(
                Modifier
                    .fillMaxWidth()
                    .draggable(handleDrag, Orientation.Vertical, onDragStopped = { v -> settle(v) }),
            ) {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(colors.textMuted.copy(alpha = 0.5f)))
                }
                // The choices give way to the folder bar as it grows.
                Box(
                    Modifier
                        .fillMaxWidth()
                        .layout { measurable, constraints ->
                            val tall = 190.dp.roundToPx()
                            val short = 52.dp.roundToPx()
                            val h = (tall + (short - tall) * state.expand).roundToInt()
                            val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                            layout(constraints.maxWidth, h) { placeable.place(0, 0) }
                        },
                ) {
                    Box(
                        Modifier.graphicsLayer {
                            val e = state.expand
                            alpha = (1f - e * 2.2f).coerceIn(0f, 1f)
                            translationY = -e * 40.dp.toPx()
                        },
                    ) { choices() }
                    if (state.expand > 0.3f) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(52.dp)
                                .graphicsLayer { alpha = ((state.expand - 0.35f) / 0.5f).coerceIn(0f, 1f) }
                                .padding(horizontal = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(onClick = onClose, shape = CircleShape, color = Color.Transparent, modifier = Modifier.size(44.dp)) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(22.dp))
                                }
                            }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                                Row(
                                    Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = albums.isNotEmpty()) { folders = true }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        album?.name ?: "Recents", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                                        color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (albums.isNotEmpty()) {
                                        Icon(
                                            TalkoraIcons.ChevronDown, contentDescription = null, tint = colors.textSecondary,
                                            modifier = Modifier.padding(start = 4.dp).size(18.dp),
                                        )
                                    }
                                }
                                DropdownMenu(expanded = folders, onDismissRequest = { folders = false }, containerColor = colors.surfaceElevated) {
                                    DropdownMenuItem(text = { Text("Recents", color = colors.textPrimary) }, onClick = { folders = false; vm.choose(null) })
                                    albums.forEach { a ->
                                        DropdownMenuItem(
                                            text = { Text("${a.name}  ·  ${a.count}", color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            onClick = { folders = false; vm.choose(a) },
                                        )
                                    }
                                }
                            }
                            Surface(
                                onClick = { hd = !hd }, shape = RoundedCornerShape(8.dp),
                                color = if (hd) colors.accent else Color.Transparent,
                                border = androidx.compose.foundation.BorderStroke(1.5.dp, if (hd) colors.accent else colors.textSecondary),
                                modifier = Modifier.padding(end = 10.dp).semantics { contentDescription = if (hd) "HD quality on" else "HD quality off" },
                            ) {
                                Text(
                                    "HD", color = if (hd) colors.onAccent else colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(bottom = if (chosen.isEmpty()) 56.dp else 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize().nestedScroll(scrolling),
                ) {
                    if (!fullAccess) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "access") {
                            Surface(
                                onClick = { ask.launch(MediaAccess.wanted()) },
                                shape = RoundedCornerShape(18.dp), color = colors.surfaceSubtle,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Icon(TalkoraIcons.Image, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
                                    Spacer(Modifier.width(12.dp))
                                    Text(
                                        if (access) "Allow all photos to see more here" else "Allow photos to pick them right here",
                                        style = MaterialTheme.typography.titleSmall, color = colors.textPrimary,
                                    )
                                }
                            }
                        }
                    }
                    items(items, key = { it.id }) { item ->
                        val place = chosen.indexOfFirst { it.id == item.id }
                        val on = place >= 0
                        Box(
                            Modifier
                                .aspectRatio(1f)
                                .clickable { chosen = if (on) chosen.filterNot { it.id == item.id } else if (chosen.size < MAX) chosen + item else chosen }
                                .semantics { selected = on; contentDescription = if (item.kind == MessageKind.VIDEO) "Video" else "Photo" },
                        ) {
                            val shown = edited[item.id]
                            if (shown != null) {
                                AsyncImage(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                MediaThumb(item, Modifier.fillMaxSize())
                            }
                            if (on) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                            Box(
                                Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(24.dp)
                                    .popOn(on, from = 0.5f, onFirst = false)
                                    .clip(CircleShape)
                                    .background(if (on) colors.accent else Color.Black.copy(alpha = 0.3f))
                                    .then(if (on) Modifier else Modifier.border(1.5.dp, Color.White, CircleShape)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (on) Text("${place + 1}", color = colors.onAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = chosen.isNotEmpty(),
                    enter = slideInVertically(spring(dampingRatio = 0.8f, stiffness = 500f)) { it } + fadeIn(tween(120)),
                    exit = slideOutVertically(tween(180)) { it } + fadeOut(tween(120)),
                    modifier = Modifier.align(Alignment.BottomCenter),
                ) {
                    CaptionBar(
                        chosen = chosen,
                        edited = edited,
                        caption = caption,
                        onCaption = { caption = it.take(1000) },
                        once = once,
                        onOnce = { once = !once },
                        sending = sending,
                        onEdit = { editing = it },
                        onSend = {
                            if (sending || chosen.isEmpty()) return@CaptionBar
                            sending = true
                            val picked = chosen.map { PickedMedia(edited[it.id] ?: it.uri, it.kind) }
                            chosen = emptyList()
                            scope.launch {
                                try {
                                    onSend(picked, caption, hd, once)
                                } finally {
                                    sending = false
                                }
                            }
                        },
                    )
                }
                if (chosen.isEmpty()) {
                    Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().windowInsetsBottomHeight(WindowInsets.navigationBars))
                }
            }
        }
    }
    editing?.let { item ->
        PhotoEditor(
            source = edited[item.id] ?: item.uri,
            onDone = { uri ->
                edited = edited + (item.id to uri)
                editing = null
            },
            onCancel = { editing = null },
        )
    }
}

/** The newest pick to edit, the caption with view once, and send with how many are going. */
@Composable
private fun CaptionBar(
    chosen: List<RecentMedia>,
    edited: Map<Long, Uri>,
    caption: String,
    onCaption: (String) -> Unit,
    once: Boolean,
    onOnce: () -> Unit,
    sending: Boolean,
    onEdit: (RecentMedia) -> Unit,
    onSend: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val lastPhoto = chosen.lastOrNull { it.kind == MessageKind.IMAGE }
    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceElevated)
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceSubtle)
                .clickable(enabled = lastPhoto != null) { lastPhoto?.let(onEdit) }
                .semantics { contentDescription = "Edit photo" },
            contentAlignment = Alignment.Center,
        ) {
            lastPhoto?.let { photo ->
                val shown = edited[photo.id]
                if (shown != null) AsyncImage(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else MediaThumb(photo, Modifier.fillMaxSize())
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)))
            }
            Icon(
                TalkoraIcons.Edit, contentDescription = null,
                tint = if (lastPhoto != null) Color.White else colors.textPrimary.copy(alpha = 0.35f), modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(colors.surfaceSubtle).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
                if (caption.isEmpty()) Text("Add a caption…", style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
                BasicTextField(
                    value = caption,
                    onValueChange = onCaption,
                    maxLines = 4,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                    cursorBrush = SolidColor(colors.accent),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Caption" },
                )
            }
            Surface(
                onClick = onOnce, shape = CircleShape,
                color = if (once) colors.accent else Color.Transparent,
                modifier = Modifier.size(36.dp).semantics { contentDescription = if (once) "View once on" else "View once off" },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Once, contentDescription = null, tint = if (once) colors.onAccent else colors.textSecondary, modifier = Modifier.size(22.dp))
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Box {
            Surface(
                onClick = onSend, enabled = !sending, shape = CircleShape, color = colors.accent,
                modifier = Modifier.size(52.dp).semantics { contentDescription = "Send ${chosen.size}" },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(TalkoraIcons.Send, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(22.dp))
                }
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .size(20.dp)
                    .popOn(chosen.size, from = 0.6f, onFirst = false)
                    .clip(CircleShape)
                    .background(colors.onAccent)
                    .border(1.5.dp, colors.accent, CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text("${chosen.size}", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

/** More than this at once would hold up everything after it. */
private const val MAX = 30

/** For the composer: how far the keyboard's place is taken. */
internal fun dockLift(restPx: Float, reveal: Float, keyboardPx: Int, navPx: Int): Int =
    (restPx * reveal - maxOf(keyboardPx, navPx)).roundToInt().coerceAtLeast(0)
