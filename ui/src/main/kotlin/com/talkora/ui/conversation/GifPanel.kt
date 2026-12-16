package com.talkora.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import coil3.gif.repeatCount
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppWindow
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Gif
import com.talkora.core.contracts.GifKind
import com.talkora.core.contracts.GifPage
import com.talkora.core.contracts.GifSearch
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One tab of GIFs, stickers or memes: what was typed and what came back. */
data class GifShelf(
    val query: String = "",
    val items: List<Gif> = emptyList(),
    val page: Int = 0,
    val hasNext: Boolean = true,
    val loading: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class GifViewModel @Inject constructor(private val gifs: GifSearch) : ViewModel() {
    val available: Boolean get() = gifs.available
    private val _shelves = MutableStateFlow(GifKind.entries.associateWith { GifShelf() })
    val shelves: StateFlow<Map<GifKind, GifShelf>> = _shelves
    private val jobs = mutableMapOf<GifKind, Job>()

    private fun shelf(kind: GifKind) = _shelves.value.getValue(kind)
    private fun edit(kind: GifKind, change: (GifShelf) -> GifShelf) = _shelves.update { it + (kind to change(it.getValue(kind))) }

    /** The first look at a tab shows what is popular. */
    fun open(kind: GifKind) {
        val s = shelf(kind)
        if (s.items.isEmpty() && !s.loading && s.error == null) load(kind, reset = true)
    }

    /** Waits for typing to pause: each search counts against KLIPY's limit. */
    fun type(kind: GifKind, query: String) {
        if (query == shelf(kind).query) return
        edit(kind) { it.copy(query = query) }
        jobs[kind]?.cancel()
        jobs[kind] = viewModelScope.launch {
            delay(TYPING_PAUSE)
            fetch(kind, reset = true)
        }
    }

    fun more(kind: GifKind) {
        val s = shelf(kind)
        if (s.hasNext && !s.loading && s.error == null && s.items.isNotEmpty()) load(kind, reset = false)
    }

    fun retry(kind: GifKind) {
        edit(kind) { it.copy(error = null) }
        load(kind, reset = shelf(kind).items.isEmpty())
    }

    fun sent(gif: Gif) {
        val query = shelf(gif.kind).query.trim().ifEmpty { null }
        viewModelScope.launch { gifs.shared(gif, query) }
    }

    private fun load(kind: GifKind, reset: Boolean) {
        jobs[kind]?.cancel()
        jobs[kind] = viewModelScope.launch { fetch(kind, reset) }
    }

    private suspend fun fetch(kind: GifKind, reset: Boolean) {
        val query = shelf(kind).query.trim()
        val page = if (reset) 1 else shelf(kind).page + 1
        edit(kind) { if (reset) it.copy(loading = true, error = null, items = emptyList(), page = 0, hasNext = true) else it.copy(loading = true, error = null) }
        val key = "${kind.name}|${query.lowercase()}|$page"
        val result = cached(key)?.let { AppResult.Success(it) }
            ?: (if (query.isEmpty()) gifs.trending(kind, page) else gifs.search(kind, query, page)).also {
                if (it is AppResult.Success) remember(key, it.value)
            }
        // A newer search may have started meanwhile.
        if (shelf(kind).query.trim() != query) return
        when (result) {
            is AppResult.Success -> edit(kind) {
                it.copy(items = (if (reset) emptyList() else it.items) + result.value.items, page = page, hasNext = result.value.hasNext, loading = false)
            }
            is AppResult.Failure -> edit(kind) { it.copy(loading = false, error = describe(result.error)) }
        }
    }

    private fun describe(error: AppError) = when (error) {
        is AppError.PermissionMissing -> "GIFs are not set up in this copy of the app yet."
        is AppError.RateLimited -> "Too many searches for now. Try again in a little while."
        AppError.PermissionDenied -> "KLIPY did not accept this app's key."
        AppError.Offline -> "No connection."
        else -> "That did not load."
    }

    private companion object {
        const val TYPING_PAUSE = 450L
        const val KEEP_MS = 10 * 60_000L
        /** Shared by every chat for a while: opening another chat does not ask KLIPY again. */
        val recent = object : LinkedHashMap<String, Pair<Long, GifPage>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, GifPage>>?) = size > 40
        }

        @Synchronized
        fun cached(key: String): GifPage? =
            recent[key]?.takeIf { System.currentTimeMillis() - it.first < KEEP_MS }?.second

        @Synchronized
        fun remember(key: String, page: GifPage) {
            recent[key] = System.currentTimeMillis() to page
        }
    }
}

/** A tab of results from KLIPY. KLIPY asks for its name in the search box. */
@Composable
internal fun GifShelfView(kind: GifKind, vm: GifViewModel, onPick: (Gif) -> Unit) {
    val colors = TalkoraTheme.colors
    val shelves by vm.shelves.collectAsStateWithLifecycle()
    val shelf = shelves.getValue(kind)
    val focus = LocalFocusManager.current
    LaunchedEffect(kind) { vm.open(kind) }
    Column(Modifier.fillMaxSize()) {
        Surface(
            shape = CircleShape, color = colors.surfaceElevated,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(TalkoraIcons.Search, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Box(Modifier.weight(1f)) {
                    if (shelf.query.isEmpty()) Text("Search KLIPY", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    BasicTextField(
                        value = shelf.query,
                        onValueChange = { vm.type(kind, it.take(100)) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.textPrimary),
                        cursorBrush = SolidColor(colors.accent),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search KLIPY" },
                    )
                }
                if (shelf.query.isNotEmpty()) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).combinedClickable(onClick = { vm.type(kind, "") }),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Close, contentDescription = "Clear", tint = colors.textSecondary, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
        Box(Modifier.fillMaxSize()) {
            val grid = rememberLazyStaggeredGridState()
            val nearEnd by remember {
                derivedStateOf {
                    val last = grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    last >= grid.layoutInfo.totalItemsCount - 6
                }
            }
            LaunchedEffect(nearEnd, shelf.items.size) { if (nearEnd) vm.more(kind) }
            LaunchedEffect(shelf.query) { if (shelf.items.isEmpty()) grid.scrollToItem(0) }
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(if (kind == GifKind.STICKER) 4 else 2),
                state = grid,
                contentPadding = PaddingValues(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalItemSpacing = 6.dp,
                modifier = Modifier.fillMaxSize(),
            ) {
                itemsIndexed(shelf.items, key = { i, g -> "$i:${g.url}" }) { _, gif ->
                    GifTile(gif) {
                        focus.clearFocus()
                        vm.sent(gif)
                        onPick(gif)
                    }
                }
                if (shelf.loading && shelf.items.isNotEmpty()) {
                    item(key = "loading_footer", span = StaggeredGridItemSpan.FullLine) {
                        Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                        }
                    }
                }
                // A failed next page says so at the end of the grid, not on top of the GIFs already shown.
                if (shelf.error != null && shelf.items.isNotEmpty()) {
                    item(key = "error_footer", span = StaggeredGridItemSpan.FullLine) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(shelf.error, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                            if (vm.available) TextButton(onClick = { vm.retry(kind) }) { Text("Try again", color = colors.accent, fontWeight = FontWeight.SemiBold) }
                        }
                    }
                }
            }
            when {
                shelf.loading && shelf.items.isEmpty() ->
                    com.talkora.ui.components.MediaGridSkeleton(columns = 2, rows = 3, modifier = Modifier.fillMaxSize())
                shelf.error != null && shelf.items.isEmpty() -> Column(Modifier.align(Alignment.Center).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(shelf.error, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    if (vm.available) TextButton(onClick = { vm.retry(kind) }) { Text("Try again", color = colors.accent, fontWeight = FontWeight.SemiBold) }
                }
                !shelf.loading && shelf.items.isEmpty() && shelf.page > 0 ->
                    Text("Nothing found", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.align(Alignment.Center))
            }
        }
    }
}

@Composable
private fun GifTile(gif: Gif, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val interaction = remember { MutableInteractionSource() }
    val w = gif.previewWidth ?: gif.width
    val h = gif.previewHeight ?: gif.height
    val ratio = if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(0.5f, 2.2f) else 1f
    val request = remember(gif.previewUrl, gif.url) { ImageRequest.Builder(context).data(gif.previewUrl ?: gif.url).build() }
    AsyncImage(
        model = request,
        contentDescription = gif.title ?: "GIF",
        contentScale = if (gif.kind == GifKind.STICKER) ContentScale.Fit else ContentScale.Crop,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(if (gif.kind == GifKind.STICKER) 1f else ratio)
            .pressScale(interaction, 0.92f)
            .clip(RoundedCornerShape(10.dp))
            .background(if (gif.kind == GifKind.STICKER) Color.Transparent else colors.surfaceElevated)
            .combinedClickable(interactionSource = interaction, indication = null, onClick = onClick),
    )
}

/**
 * A GIF, sticker or meme in a chat. It plays a few times and then rests, which saves battery; a tap plays it again.
 * Phones before Android 9 cannot play animated WebP, so they use the GIF copy.
 */
@Composable
internal fun GifMessageView(gif: Gif, onClick: () -> Unit, onLongClick: () -> Unit, playable: Boolean) {
    val context = LocalContext.current
    val colors = TalkoraTheme.colors
    var plays by remember { mutableIntStateOf(0) }
    // A GIF that failed to load (no network) tries again by itself: soon, then less often, and at once when the
    // network comes back. Without this it stays blank until the chat is opened again.
    var retries by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(failed, retries) {
        if (!failed) return@LaunchedEffect
        withTimeoutOrNull(imageRetryDelay(retries)) { AppWindow.online.drop(1).first { it } }
        failed = false
        retries++
    }
    val sticker = gif.kind == GifKind.STICKER
    val url = if (android.os.Build.VERSION.SDK_INT < 28) gif.gifUrl ?: gif.url else gif.url
    val request = remember(url, plays) {
        ImageRequest.Builder(context).data(url)
            // GIFs and stickers keep playing while they are on screen, as people expect.
            .repeatCount(-1)
            // A replay starts from the first frame rather than reusing the finished one.
            .memoryCachePolicy(if (plays == 0) CachePolicy.ENABLED else CachePolicy.WRITE_ONLY)
            .build()
    }
    val ratio = if (gif.width > 0 && gif.height > 0) (gif.width.toFloat() / gif.height).coerceIn(0.45f, 2.4f) else 1f
    Box {
        // A retry is a fresh image view: an equal request would not be loaded again.
        key(retries) {
            AsyncImage(
                model = request,
                contentDescription = gif.title ?: if (sticker) "Sticker" else "GIF",
                contentScale = if (sticker) ContentScale.Fit else ContentScale.Crop,
                onSuccess = { failed = false },
                onError = { failed = true },
                modifier = Modifier
                    .then(if (sticker) Modifier.size(148.dp) else Modifier.width(236.dp).aspectRatio(ratio))
                    .clip(RoundedCornerShape(if (sticker) 0.dp else 11.dp))
                    .background(if (sticker) Color.Transparent else colors.surfaceElevated)
                    .combinedClickable(
                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                        onClick = {
                            if (playable && gif.kind != GifKind.MEME) plays++
                            onClick()
                        },
                        onLongClick = onLongClick,
                    ),
            )
        }
        if (gif.kind == GifKind.GIF) {
            Text(
                "GIF", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                    .clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.45f)).padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

/** How long a picture that failed to load waits before trying again: 2 s, doubling, at most 30 s. */
internal fun imageRetryDelay(attempt: Int): Long = (2_000L shl attempt.coerceIn(0, 4)).coerceAtMost(30_000L)
