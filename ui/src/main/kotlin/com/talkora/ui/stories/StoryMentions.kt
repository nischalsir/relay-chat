package com.talkora.ui.stories

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.Friend
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons

/** The purple the @mention sticker is drawn in. */
internal const val MENTION_COLOR = 0xFFA78BFA.toInt()

/** `@name` as a whole word, any case (so @sam doesn't also mention @samantha). */
private fun mentionToken(username: String): Regex =
    Regex("(?<![A-Za-z0-9_])@" + Regex.escape(username) + "(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)

/**
 * Friends @mentioned anywhere in the story's words: picked from the mention sheet or typed by hand.
 * A sticker deleted before sharing mentions nobody.
 */
internal fun storyMentions(texts: List<String>, friends: List<Friend>): List<Friend> {
    val words = texts.filter { '@' in it }
    if (words.isEmpty()) return emptyList()
    return friends.filter { f ->
        f.username.isNotBlank() && words.any { mentionToken(f.username).containsMatchIn(it) }
    }.distinctBy { it.user }
}

/** The DM a mentioned friend gets. Its @username puts it in their mentions too. */
internal fun storyMentionMessage(username: String): String = "📸 I mentioned you in my story @$username"

/** Pick a friend to @mention on the story. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MentionFriendSheet(
    friends: List<Friend>,
    onDismiss: () -> Unit,
    onPick: (Friend) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val shown = remember(friends, query) {
        val q = query.trim().removePrefix("@")
        friends.filter {
            it.username.isNotBlank() &&
                (q.isEmpty() || it.username.contains(q, ignoreCase = true) || it.displayName.contains(q, ignoreCase = true))
        }.sortedBy { it.displayName.lowercase() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1B1D22),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text("Mention a friend", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "They'll get a message that you mentioned them.",
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(22.dp), color = Color.White.copy(alpha = 0.1f), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TalkoraIcons.Search, null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text("Search friends", color = Color.White.copy(alpha = 0.5f), fontSize = 15.sp)
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it.take(40) },
                            singleLine = true,
                            textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                            cursorBrush = SolidColor(Color(MENTION_COLOR)),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(140.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (friends.isEmpty()) "Add friends to mention them." else "No friends match.",
                        color = Color.White.copy(alpha = 0.6f),
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(shown, key = { it.user.value }) { f ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPick(f) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = f.displayName.ifBlank { f.username }, photo = f.photo, size = 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    f.displayName.ifBlank { f.username },
                                    color = Color.White,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text("@${f.username}", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}
