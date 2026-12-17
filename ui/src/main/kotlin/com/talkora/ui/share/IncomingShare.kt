package com.talkora.ui.share

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.core.contracts.isRelay
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.conversation.PendingMediaDraft
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

/** Photos, videos, files or text that another app shared into Relay. */
data class IncomingShare(
    val media: List<PendingMediaDraft>,
    val text: String?,
) {
    val isEmpty: Boolean get() = media.isEmpty() && text.isNullOrBlank()
}

/** Holds a share from Android's share menu until a chat is picked, then until that chat opens. */
object IncomingShares {
    /** Waiting for the person to pick a chat. */
    val pending = MutableStateFlow<IncomingShare?>(null)
    /** Picked for a chat, until that chat takes it (it may already be open). */
    val picked = MutableStateFlow<Pair<ConversationId, IncomingShare>?>(null)

    fun pick(id: ConversationId) {
        val share = pending.value ?: return
        picked.value = id to share
        pending.value = null
    }

    fun cancel() {
        pending.value = null
    }

    /** For the chat that is open: what to put in its composer. */
    fun take(id: ConversationId): IncomingShare? {
        val now = picked.value?.takeIf { it.first == id } ?: return null
        return if (picked.compareAndSet(now, null)) now.second else null
    }

    fun isShare(intent: Intent?): Boolean =
        intent?.action == Intent.ACTION_SEND || intent?.action == Intent.ACTION_SEND_MULTIPLE

    /**
     * Reads what the other app shared. Files are copied into Relay's own folder first, because the other
     * app's permission to read them can end before the person has picked a chat.
     */
    suspend fun read(context: Context, intent: Intent): IncomingShare? = withContext(Dispatchers.IO) {
        if (!isShare(intent)) return@withContext null
        val uris: List<Uri> = buildList {
            if (intent.action == Intent.ACTION_SEND_MULTIPLE) streams(intent)?.let { addAll(it) }
            else stream(intent)?.let { add(it) }
            if (isEmpty()) intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { add(it) } }
        }.distinct().filter { it.scheme == "content" }.take(MAX_ITEMS)
        val media = uris.mapNotNull { uri -> runCatching { draftFor(context, uri, intent.type) }.getOrNull() }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
        val body = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        val text = when {
            subject.isNotEmpty() && body.isNotEmpty() && !body.contains(subject) -> "$subject\n$body"
            body.isNotEmpty() -> body
            else -> subject
        }.ifBlank { null }?.take(MAX_TEXT)
        IncomingShare(media, text).takeUnless { it.isEmpty }
    }

    @Suppress("DEPRECATION")
    private fun streams(intent: Intent): List<Uri>? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun stream(intent: Intent): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)

    private fun draftFor(context: Context, source: Uri, intentType: String?): PendingMediaDraft {
        val resolver = context.contentResolver
        val type = resolver.getType(source) ?: intentType ?: "application/octet-stream"
        var name: String? = null
        var size = -1L
        resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst()) {
                name = it.getString(0)
                if (!it.isNull(1)) size = it.getLong(1)
            }
        }
        val kind = when {
            type.startsWith("image/") -> MessageKind.IMAGE
            type.startsWith("video/") -> MessageKind.VIDEO
            else -> MessageKind.FILE
        }
        val label = name?.takeIf { it.isNotBlank() } ?: if (kind == MessageKind.FILE) "Document" else ""
        // Very large files stay where they are, so the phone doesn't fill up with a second copy.
        if (size > MAX_COPY_BYTES) return PendingMediaDraft(source, kind, if (kind == MessageKind.FILE) label else "")
        // Prune stale incoming share copies older than 24 hours so cache doesn't grow unbounded.
        val incomingRoot = File(context.cacheDir, "capture/incoming")
        val cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000
        incomingRoot.listFiles()?.forEach { dir ->
            if (dir.lastModified() < cutoff) dir.deleteRecursively()
        }
        val folder = File(incomingRoot, UUID.randomUUID().toString()).apply { mkdirs() }
        val safe = (name ?: "shared")
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim()
            .take(80)
            .takeIf { it.isNotBlank() && it != "." && it != ".." }
            ?: "shared"
        val copy = File(folder, safe)
        resolver.openInputStream(source)?.use { input -> copy.outputStream().use { input.copyTo(it) } }
            ?: error("Couldn't read the shared file")
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", copy)
        return PendingMediaDraft(uri, kind, if (kind == MessageKind.FILE) label else "")
    }

    private const val MAX_ITEMS = 10
    private const val MAX_TEXT = 4_000
    private const val MAX_COPY_BYTES = 300L * 1024 * 1024
}

/** The chats a share can go to: not the Relay chat, not channels I can't post in, not groups I left, not locked chats. */
@HiltViewModel
class ShareTargetsViewModel @Inject constructor(
    conversations: ConversationRepository,
    locks: PrivacyLocks,
) : ViewModel() {
    val targets: StateFlow<List<ConversationSummary>> =
        combine(conversations.observeInbox(archived = false), locks.chats) { inbox, locked ->
            inbox.filter { chat ->
                chat.otherUser?.isRelay != true &&
                    (chat.channel == null || chat.channel?.admin == true) &&
                    chat.group?.left != true &&
                    chat.accepted &&
                    chat.id.value !in locked
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareToRelaySheet(
    share: IncomingShare,
    chats: List<ConversationSummary>,
    onPick: (ConversationId) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var query by remember { mutableStateOf("") }
    val shown = remember(chats, query) {
        val q = query.trim()
        if (q.isEmpty()) chats else chats.filter { it.title.contains(q, ignoreCase = true) }
    }
    val what = when {
        share.media.isEmpty() -> "text"
        share.media.size == 1 -> when (share.media[0].kind) {
            MessageKind.IMAGE -> "photo"
            MessageKind.VIDEO -> "video"
            else -> "file"
        }
        else -> "${share.media.size} items"
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = "Send $what to",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search chats") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (chats.isEmpty()) "No chats yet. Start a chat in Relay first." else "No chat matches that name.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .clip(com.talkora.ui.components.GroupedCardShape)
                        .background(colors.groupedCard),
                ) {
                    items(shown, key = { it.id.value }) { chat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onPick(chat.id) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = chat.title, photo = chat.photo, size = 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = chat.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = colors.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}
