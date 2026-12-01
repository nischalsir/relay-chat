package com.talkora.ui.capture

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

/** The person's own photos and videos, newest first; only what they allowed. Nothing is copied until it is sent. */
@HiltViewModel
class RecentMediaViewModel @Inject constructor(@param:ApplicationContext private val context: Context) : ViewModel() {
    private val _items = MutableStateFlow(emptyList<RecentMedia>())
    val items: StateFlow<List<RecentMedia>> = _items

    fun load() {
        if (!MediaAccess.any(context)) return
        viewModelScope.launch { _items.value = withContext(Dispatchers.IO) { runCatching { query() }.getOrDefault(emptyList()) } }
    }

    private fun query(): List<RecentMedia> {
        val columns = arrayOf(
            MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.DURATION,
        ).let { if (Build.VERSION.SDK_INT >= 29) it else it.copyOf(2).requireNoNulls() }
        val type = MediaStore.Files.FileColumns.MEDIA_TYPE
        val image = MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE
        val video = MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
        val found = mutableListOf<RecentMedia>()
        context.contentResolver.query(
            MediaStore.Files.getContentUri("external"), columns, "$type IN ($image, $video)", null,
            MediaStore.Files.FileColumns.DATE_ADDED + " DESC",
        )?.use { rows ->
            while (rows.moveToNext() && found.size < LIMIT) {
                val id = rows.getLong(0)
                val isVideo = rows.getInt(1) == video
                val base = if (isVideo) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                found += RecentMedia(
                    id, ContentUris.withAppendedId(base, id), if (isVideo) MessageKind.VIDEO else MessageKind.IMAGE,
                    if (isVideo && columns.size > 2 && !rows.isNull(2)) rows.getLong(2) else null,
                )
            }
        }
        return found
    }

    private companion object {
        const val LIMIT = 400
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

private val thumbnails = LruCache<Long, Bitmap>(240)

@Composable
fun MediaThumb(item: RecentMedia, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Box(modifier.background(Color.White.copy(alpha = 0.08f))) {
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

/** What the paperclip opens: the choices, then the newest photos to tick. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachSheet(
    choices: @Composable () -> Unit,
    onDismiss: () -> Unit,
    onSend: (List<RecentMedia>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val vm: RecentMediaViewModel = hiltViewModel()
    val items by vm.items.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(MediaAccess.any(context)) }
    var chosen by remember { mutableStateOf(emptyList<RecentMedia>()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = MediaAccess.any(context)
        vm.load()
    }
    LaunchedEffect(Unit) { vm.load() }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(),
        containerColor = colors.surfaceElevated,
    ) {
        Box {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                contentPadding = PaddingValues(bottom = if (chosen.isEmpty()) 24.dp else 104.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 420.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { choices() }
                if (!MediaAccess.full(context)) {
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
                    val place = chosen.indexOf(item)
                    val on = place >= 0
                    Box(
                        Modifier
                            .aspectRatio(1f)
                            .clickable { chosen = if (on) chosen - item else if (chosen.size < MAX) chosen + item else chosen }
                            .semantics { selected = on; contentDescription = if (item.kind == MessageKind.VIDEO) "Video" else "Photo" },
                    ) {
                        MediaThumb(item, Modifier.fillMaxSize().graphicsLayer { scaleX = if (on) 0.88f else 1f; scaleY = scaleX })
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(24.dp)
                                .popOn(on, from = 0.5f, onFirst = false)
                                .clip(CircleShape)
                                .background(if (on) colors.accent else Color.Black.copy(alpha = 0.3f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (on) Text("${place + 1}", color = colors.onAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
            if (chosen.isNotEmpty()) {
                Surface(
                    onClick = { onSend(chosen) },
                    shape = CircleShape, color = colors.accent, shadowElevation = 8.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 22.dp).popOn(chosen.size, from = 0.9f),
                ) {
                    Row(Modifier.padding(horizontal = 26.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Next", color = colors.onAccent, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(10.dp))
                        Text("${chosen.size}", color = colors.onAccent, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
        }
    }
}

/** More than this at once would hold up everything after it. */
private const val MAX = 20
