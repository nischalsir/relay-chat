package com.talkora.ui.capture

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.material3.SheetValue
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MessageKind
import com.talkora.ui.components.formatDurationMs
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.popOn
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class RecentMedia(val id: Long, val uri: Uri, val kind: MessageKind, val durationMs: Long?)

/** A folder of pictures on the phone, such as Camera or Screenshots. */
data class MediaAlbum(val id: String, val name: String, val count: Int)

/** The person's own photos and videos, newest first; only what they allowed. Nothing is copied until it is sent. */
@HiltViewModel
class RecentMediaViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _items = MutableStateFlow(emptyList<RecentMedia>())
    val items: StateFlow<List<RecentMedia>> = _items
    private val _albums = MutableStateFlow(emptyList<MediaAlbum>())
    val albums: StateFlow<List<MediaAlbum>> = _albums
    private val _album = MutableStateFlow<MediaAlbum?>(null)
    /** Null means every recent one. */
    val album: StateFlow<MediaAlbum?> = _album

    private var loadJob: kotlinx.coroutines.Job? = null

    fun load(limit: Int? = null) {
        if (!MediaAccess.any(context)) return
        val chosen = _album.value
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { query(chosen?.id, limit) }.getOrDefault(emptyList<RecentMedia>() to emptyList())
            }
            _items.value = found.first
            if (chosen == null && limit == null) _albums.value = found.second
        }
    }

    fun choose(album: MediaAlbum?) {
        if (album == _album.value) return
        _album.value = album
        load()
    }

    /** Each opening starts from Recents: a folder picked last time doesn't carry over (or into the camera). */
    fun reset(limit: Int? = null) {
        _album.value = null
        load(limit)
    }

    private fun query(bucket: String?, maxItems: Int? = null): Pair<List<RecentMedia>, List<MediaAlbum>> {
        val q = Build.VERSION.SDK_INT >= 29
        val collectAlbums = q && bucket == null && maxItems == null
        val cap = maxItems ?: LIMIT
        val columns = buildList {
            add(MediaStore.Files.FileColumns._ID)
            add(MediaStore.Files.FileColumns.MEDIA_TYPE)
            if (q) {
                add(MediaStore.Files.FileColumns.DURATION)
                add(MediaStore.Files.FileColumns.BUCKET_ID)
                add(MediaStore.Files.FileColumns.BUCKET_DISPLAY_NAME)
            }
        }.toTypedArray()
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        var where = "$type IN ($image, $video)"
        val args = if (bucket != null && q) {
            where += " AND ${MediaStore.Files.FileColumns.BUCKET_ID} = ?"
            arrayOf(bucket)
        } else null
        val found = mutableListOf<RecentMedia>()
        val folders = LinkedHashMap<String, Pair<String, Int>>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"), columns, where, args,
            MediaStore.Files.FileColumns.DATE_ADDED + " DESC",
        )?.use { rows ->
            while (rows.moveToNext()) {
                val id = rows.getLong(0)
                val isVideo = rows.getInt(1) == video
                if (collectAlbums) {
                    val key = rows.getString(3)
                    if (key != null) {
                        val name = rows.getString(4) ?: "Other"
                        folders[key] = name to ((folders[key]?.second ?: 0) + 1)
                    }
                }
                if (found.size >= cap) {
                    if (!collectAlbums) break else continue
                }
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                found += RecentMedia(
                    id, ContentUris.withAppendedId(base, id), if (isVideo) MessageKind.VIDEO else MessageKind.IMAGE,
                    if (isVideo && q && !rows.isNull(2)) rows.getLong(2) else null,
                )
            }
        }
        return found to folders.map { (id, v) -> MediaAlbum(id, v.first, v.second) }
    }

    private companion object {
        const val LIMIT = 600
    }
}

internal object MediaAccess {
    fun wanted(): Array<String> = when {
        Build.VERSION.SDK_INT >= 34 -> arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
        )
        Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO)
        else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }

    /** All of it, or what was picked on Android 14 and later. */
    fun any(context: Context): Boolean = wanted().any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun full(context: Context): Boolean =
        wanted().take(if (Build.VERSION.SDK_INT >= 33) 2 else 1).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
}

// Cap thumbnail memory to 16 MB so large galleries don't pin ~60+ MB of static RAM.
private val thumbnails = object : LruCache<Long, Bitmap>(16 * 1024) {
    override fun sizeOf(key: Long, value: Bitmap): Int = (value.allocationByteCount / 1024).coerceAtLeast(1)
}

@Composable
fun MediaThumb(item: RecentMedia, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    // Grey shows on both the dark camera and the light sheet while the thumbnail loads.
    Box(modifier.background(Color.Gray.copy(alpha = 0.18f))) {
        if (Build.VERSION.SDK_INT >= 29) {
            val picture by produceState(thumbnails.get(item.id), item.id) {
                if (value == null) {
                    value = withContext(Dispatchers.IO) {
                        runCatching { context.contentResolver.loadThumbnail(item.uri, Size(256, 256), null) }.getOrNull()
                    }?.also { thumbnails.put(item.id, it) }
                }
            }
            picture?.let { Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        } else {
            AsyncImage(item.uri, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
        item.durationMs?.let {
            Text(
                formatDurationMs(it), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

/** A picked photo or video; [uri] is the edited copy when it was edited. */
data class PickedMedia(val uri: Uri, val kind: MessageKind)

/**
 * What the paperclip opens: the choices, then the newest photos to tick. Pulled up, it fills the screen with a folder
 * chooser. Ticked ones are numbered in order, and a bar below takes a caption and sends them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(
    choices: @Composable () -> Unit,
    onDismiss: () -> Unit,
    onSend: (items: List<PickedMedia>, caption: String, hd: Boolean, once: Boolean) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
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
    var caption by remember { mutableStateOf("") }
    var hd by remember { mutableStateOf(false) }
    var once by remember { mutableStateOf(false) }
    var folders by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = MediaAccess.any(context)
        fullAccess = MediaAccess.full(context)
        vm.load()
    }
    LaunchedEffect(Unit) { vm.reset() }
    DisposableEffect(Unit) { onDispose { vm.choose(null) } }
    // Access changed in Settings (or "Allow all photos" granted) shows as soon as they come back.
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
    val sheet = rememberModalBottomSheetState()
    // Picking the first one pulls the sheet up, so the caption and send button are in view.
    LaunchedEffect(chosen.isNotEmpty()) { if (chosen.isNotEmpty() && sheet.currentValue != SheetValue.Expanded) runCatching { sheet.expand() } }
    val full = sheet.targetValue == SheetValue.Expanded

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheet,
        containerColor = colors.surfaceElevated,
        dragHandle = if (full) null else ({ androidx.compose.material3.BottomSheetDefaults.DragHandle() }),
    ) {
        // Always as tall as the screen, so it opens half way and can be pulled up.
        Column(Modifier.fillMaxWidth().fillMaxHeight().then(if (full) Modifier.statusBarsPadding() else Modifier)) {
            if (full) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(onClick = onDismiss, shape = CircleShape, color = Color.Transparent, modifier = Modifier.size(44.dp)) {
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
                                album?.name ?: "Recents", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                            )
                            if (albums.isNotEmpty()) Text("  ▾", color = colors.textSecondary, fontSize = 14.sp)
                        }
                        androidx.compose.material3.DropdownMenu(expanded = folders, onDismissRequest = { folders = false }, containerColor = colors.surfaceElevated) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { Text("Recents", color = colors.textPrimary) },
                                onClick = { folders = false; vm.choose(null) },
                            )
                            albums.forEach { a ->
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("${a.name}  ·  ${a.count}", color = colors.textPrimary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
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
            Box(Modifier.weight(1f)) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    contentPadding = PaddingValues(bottom = if (chosen.isEmpty()) 24.dp else 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (!full) item(span = { GridItemSpan(maxLineSpan) }) { choices() }
                    if (!fullAccess) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Surface(
                                onClick = { ask.launch(MediaAccess.wanted()) },
                                shape = RoundedCornerShape(18.dp), color = colors.surfaceSubtle,
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            ) {
                                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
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
                if (chosen.isNotEmpty()) {
                    val lastPhoto = chosen.lastOrNull { it.kind == MessageKind.IMAGE }
                    Row(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .background(colors.surfaceElevated)
                            .navigationBarsPadding()
                            .imePadding()
                            .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Surface(
                            onClick = { lastPhoto?.let { editing = it } }, enabled = lastPhoto != null,
                            shape = RoundedCornerShape(12.dp), color = colors.surfaceSubtle,
                            modifier = Modifier.size(46.dp).semantics { contentDescription = "Edit photo" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(TalkoraIcons.Edit, contentDescription = null, tint = colors.textPrimary.copy(alpha = if (lastPhoto != null) 1f else 0.35f), modifier = Modifier.size(20.dp))
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Row(
                            Modifier.weight(1f).clip(CircleShape).background(colors.surfaceSubtle).padding(start = 16.dp, end = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.weight(1f).padding(vertical = 13.dp)) {
                                if (caption.isEmpty()) Text("Add a caption…", style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
                                androidx.compose.foundation.text.BasicTextField(
                                    value = caption,
                                    onValueChange = { caption = it.take(1000) },
                                    maxLines = 4,
                                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
                                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Caption" },
                                )
                            }
                            Surface(
                                onClick = { once = !once }, shape = CircleShape,
                                color = if (once) colors.accent else Color.Transparent,
                                modifier = Modifier.size(34.dp).semantics { contentDescription = if (once) "View once on" else "View once off" },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Once, contentDescription = null, tint = if (once) colors.onAccent else colors.textSecondary, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Box {
                            Surface(
                                onClick = { onSend(chosen.map { PickedMedia(edited[it.id] ?: it.uri, it.kind) }, caption, hd, once) },
                                shape = CircleShape, color = colors.accent,
                                modifier = Modifier.size(52.dp).semantics { contentDescription = "Send ${chosen.size}" },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Send, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(22.dp))
                                }
                            }
                            Box(
                                Modifier.align(Alignment.TopEnd).size(20.dp).clip(CircleShape).background(colors.onAccent).border(1.5.dp, colors.accent, CircleShape),
                                contentAlignment = Alignment.Center,
                            ) { Text("${chosen.size}", color = colors.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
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

/** More than this at once would hold up everything after it. */
private const val MAX = 30
