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
    private val _strip = MutableStateFlow(emptyList<RecentMedia>())
    /** Separate recent items for CameraScreen so it never clobbers AttachDock's items or selected album. */
    val strip: StateFlow<List<RecentMedia>> = _strip

    private var loadJob: kotlinx.coroutines.Job? = null
    private var stripJob: kotlinx.coroutines.Job? = null

    fun loadStrip(limit: Int) {
        if (!MediaAccess.any(context)) return
        stripJob?.cancel()
        stripJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { query(bucket = null, maxItems = limit) }.getOrDefault(emptyList<RecentMedia>() to emptyList())
            }
            _strip.value = found.first
        }
    }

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
