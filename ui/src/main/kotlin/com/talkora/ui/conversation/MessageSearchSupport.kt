package com.talkora.ui.conversation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageEdit
import com.talkora.core.contracts.StarredMessage
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.previewSummary
import com.talkora.ui.theme.TalkoraTheme

/** A message to go to when a chat opens, picked in search across all chats. */
object PendingJump {
    private var target: Pair<String, String>? = null

    fun set(conversationId: String, messageId: String) {
        target = conversationId to messageId
    }

    /** The message to go to in [conversationId], once. */
    fun take(conversationId: String): String? {
        val now = target ?: return null
        if (now.first != conversationId) return null
        target = null
        return now.second
    }
}

/** Tapping "Edited" on a bubble: set by the chat screen. */
val LocalEditHistory = staticCompositionLocalOf<((Message) -> Unit)?> { null }

/** The part of [text] around the first match, so the words show even in a long message. */
internal fun snippetAround(text: String, words: String): String {
    val flat = text.replace('\n', ' ')
    val at = flat.indexOf(words, ignoreCase = true)
    if (at <= 40) return flat
    val start = flat.lastIndexOf(' ', at - 30).takeIf { it in 0 until at }?.plus(1) ?: (at - 30)
    return "…" + flat.substring(start)
}

/** One message found in search across all chats. */
@Composable
internal fun MessageSearchRow(item: StarredMessage, words: String, photo: com.talkora.core.contracts.MediaRef?, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TalkoraAvatar(name = item.chatTitle.ifBlank { "Chat" }, photo = photo, size = 40.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.chatTitle.ifBlank { "Chat" }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium,
                    color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Text(item.message.sentAt.formatChatListTime(), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
            val body = (item.message.content as? MessageContent.Text)?.text ?: item.message.content.previewSummary()
            val who = if (item.message.fromMe) "You: " else ""
            Text(
                highlighted(who + snippetAround(body, words.trim()), words.trim(), colors.textSecondary),
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val editTime = java.time.format.DateTimeFormatter.ofPattern("d MMM, h:mm a")

/** What an edited message said before, oldest first, then what it says now. */
@Composable
fun EditHistoryDialog(now: String, edits: List<MessageEdit>?, onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text("Edit history", color = colors.textPrimary) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                when {
                    edits == null -> Text("Loading…", color = colors.textSecondary)
                    edits.isEmpty() -> Text(
                        "This message was edited before this phone kept edit history, so the earlier words aren't here.",
                        style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary,
                    )
                    else -> edits.forEach { edit ->
                        EditVersion(
                            "Replaced " + edit.replacedAt.atZone(java.time.ZoneId.systemDefault()).format(editTime),
                            edit.text,
                        )
                    }
                }
                EditVersion("Now", now)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close", color = colors.accent) } },
    )
}

@Composable
private fun EditVersion(label: String, text: String) {
    val colors = TalkoraTheme.colors
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceSubtle, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
    }
}
