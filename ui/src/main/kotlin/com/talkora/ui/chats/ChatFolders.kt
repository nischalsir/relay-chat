package com.talkora.ui.chats

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.ConversationSummary
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.theme.TalkoraTheme
import java.util.UUID

data class ChatFolder(
    val id: String,
    val name: String,
    val chatIds: Set<String>,
)

/** Stores custom chat folders per signed-in account in local SharedPreferences. */
object ChatFoldersStore {
    private const val MAX_FOLDERS = 6

    private fun prefs(context: Context, userScope: String) =
        context.getSharedPreferences("chat_folders_${userScope.ifBlank { "default" }}", Context.MODE_PRIVATE)

    fun load(context: Context, userScope: String): List<ChatFolder> {
        val raw = prefs(context, userScope).getString("folders", null) ?: return emptyList()
        return raw.split('\n').mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2) return@mapNotNull null
            val id = parts[0].trim()
            val name = parts[1].trim()
            if (id.isEmpty() || name.isEmpty()) return@mapNotNull null
            val chats = parts.getOrNull(2).orEmpty().split(',').filter { it.isNotBlank() }.toSet()
            ChatFolder(id, name, chats)
        }.take(MAX_FOLDERS)
    }

    fun save(context: Context, userScope: String, folders: List<ChatFolder>) {
        val serialized = folders.take(MAX_FOLDERS).joinToString("\n") { f ->
            val safeName = f.name.trim().replace('\t', ' ').replace('\n', ' ').take(24)
            "${f.id}\t$safeName\t${f.chatIds.joinToString(",")}"
        }
        prefs(context, userScope).edit().putString("folders", serialized).apply()
    }

    fun upsert(context: Context, userScope: String, existingId: String?, name: String, chatIds: Set<String>): List<ChatFolder> {
        val current = load(context, userScope).toMutableList()
        val cleanName = name.trim().take(24)
        if (cleanName.isEmpty()) return current
        val id = existingId ?: UUID.randomUUID().toString().take(8)
        val idx = current.indexOfFirst { it.id == id }
        val updated = ChatFolder(id, cleanName, chatIds)
        if (idx >= 0) current[idx] = updated else if (current.size < MAX_FOLDERS) current += updated
        save(context, userScope, current)
        return current
    }

    fun delete(context: Context, userScope: String, folderId: String): List<ChatFolder> {
        val next = load(context, userScope).filterNot { it.id == folderId }
        save(context, userScope, next)
        return next
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderEditorSheet(
    editing: ChatFolder?,
    conversations: List<ConversationSummary>,
    onSave: (name: String, chatIds: Set<String>) -> Unit,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var name by rememberSaveable(editing?.id) { mutableStateOf(editing?.name.orEmpty()) }
    var selected by remember(editing?.id) { mutableStateOf(editing?.chatIds.orEmpty()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (editing == null) "New chat folder" else "Edit folder",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            SoftPillTextField(
                value = name,
                onValueChange = { name = it.take(24) },
                label = "Folder name",
                placeholder = "e.g. College, Work, Family",
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Included chats (${selected.size})",
                style = MaterialTheme.typography.labelLarge,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(8.dp))
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
            ) {
                items(conversations, key = { it.id.value }) { chat ->
                    val checked = chat.id.value in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                selected = if (checked) selected - chat.id.value else selected + chat.id.value
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TalkoraAvatar(name = chat.title, photo = chat.photo, size = 38.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = chat.title,
                            style = MaterialTheme.typography.bodyLarge,
                            color = colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                selected = if (it) selected + chat.id.value else selected - chat.id.value
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            PrimaryPillButton(
                text = if (editing == null) "Create folder" else "Save folder",
                enabled = name.trim().isNotEmpty(),
                onClick = { onSave(name.trim(), selected) },
            )
        }
    }
    }
}
