package com.talkora.ui.conversation

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/**
 * Signal-encrypted poll payload stored inside ordinary E2E text messages so the server never sees
 * poll questions or options, while votes sync in real time via existing message reactions (1️⃣..6️⃣).
 */
data class RelayPoll(
    val question: String,
    val options: List<String>,
) {
    companion object {
        private const val HEADER = "📊 Poll"
        val OPTION_KEYS = listOf("1️⃣", "2️⃣", "3️⃣", "4️⃣", "5️⃣", "6️⃣")

        fun encode(question: String, options: List<String>): String {
            val cleanQ = question.trim().replace("\n", " ").take(200)
            val cleanOpts = options.map { it.trim().replace("\n", " ").take(80) }.filter { it.isNotEmpty() }.take(OPTION_KEYS.size)
            val lines = buildList {
                add(HEADER)
                add(cleanQ)
                cleanOpts.forEachIndexed { i, opt -> add("${OPTION_KEYS[i]} $opt") }
            }
            return lines.joinToString("\n")
        }

        fun parse(text: String): RelayPoll? {
            if (!text.startsWith("$HEADER\n")) return null
            val lines = text.split('\n')
            if (lines.size < 4) return null
            val question = lines[1].trim()
            if (question.isEmpty()) return null
            val options = mutableListOf<String>()
            for (i in 2 until lines.size) {
                val expectedKey = OPTION_KEYS.getOrNull(options.size) ?: break
                val line = lines[i]
                if (!line.startsWith("$expectedKey ")) return null
                val opt = line.removePrefix("$expectedKey ").trim()
                if (opt.isEmpty()) return null
                options += opt
            }
            return if (options.size >= 2) RelayPoll(question, options) else null
        }

        fun summaryOf(text: String): String? = parse(text)?.let { "📊 Poll: ${it.question}" }
    }
}

@Composable
internal fun PollBubbleCard(
    poll: RelayPoll,
    reactions: Map<String, List<UserId>>,
    myUserId: UserId?,
    darkBubble: Boolean,
    textColor: Color,
    metaColor: Color,
    onVote: (String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val counts = poll.options.indices.map { i -> reactions[RelayPoll.OPTION_KEYS[i]]?.size ?: 0 }
    val totalVotes = counts.sum()
    val myChoice = myUserId?.let { me ->
        poll.options.indices.firstOrNull { i -> me in reactions[RelayPoll.OPTION_KEYS[i]].orEmpty() }
    }
    val barTrack = if (darkBubble) Color.White.copy(alpha = 0.14f) else colors.textPrimary.copy(alpha = 0.08f)
    val barFill = if (darkBubble) Color.White.copy(alpha = 0.34f) else colors.accent.copy(alpha = 0.24f)
    val selectedBorder = if (darkBubble) Color.White.copy(alpha = 0.7f) else colors.accent

    Column(modifier = Modifier.widthIn(min = 216.dp, max = 276.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "POLL",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = metaColor,
            )
            Text(
                text = "· Tap to vote",
                style = MaterialTheme.typography.labelSmall,
                color = metaColor,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = poll.question,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = textColor,
        )
        Spacer(Modifier.height(10.dp))

        poll.options.forEachIndexed { index, option ->
            val votes = counts[index]
            val fraction = if (totalVotes > 0) votes.toFloat() / totalVotes.toFloat() else 0f
            val animated by animateFloatAsState(targetValue = fraction, animationSpec = tween(260), label = "pollBar$index")
            val picked = myChoice == index
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = barTrack,
                border = if (picked) BorderStroke(1.5.dp, selectedBorder) else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onVote(RelayPoll.OPTION_KEYS[index]) },
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(40.dp)) {
                    if (animated > 0f) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animated)
                                .fillMaxHeight()
                                .background(barFill),
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .fillMaxHeight()
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (picked) "✓ $option" else option,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (picked) FontWeight.SemiBold else FontWeight.Normal,
                            color = textColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (totalVotes > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${(fraction * 100).toInt()}% ($votes)",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = metaColor,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Text(
            text = when (totalVotes) {
                0 -> "No votes yet"
                1 -> "1 vote"
                else -> "$totalVotes votes"
            },
            style = MaterialTheme.typography.labelSmall,
            color = metaColor,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CreatePollSheet(
    onDismiss: () -> Unit,
    onCreate: (question: String, options: List<String>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var question by rememberSaveable { mutableStateOf("") }
    val options = remember { mutableStateListOf("", "") }
    val validOptions = options.map { it.trim() }.filter { it.isNotEmpty() }
    val canSend = question.trim().isNotEmpty() && validOptions.size >= 2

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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Text(
                text = "Create a poll",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "End-to-end encrypted. Everyone in this chat can vote right on the bubble.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(16.dp))

            SoftPillTextField(
                value = question,
                onValueChange = { question = it.take(200) },
                label = "Question",
                placeholder = "Ask something…",
            )
            Spacer(Modifier.height(14.dp))

            options.forEachIndexed { idx, opt ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SoftPillTextField(
                            value = opt,
                            onValueChange = { options[idx] = it.take(80) },
                            label = "Option ${idx + 1}",
                            placeholder = "Choice ${idx + 1}",
                        )
                    }
                    if (options.size > 2) {
                        IconButton(onClick = { options.removeAt(idx) }) {
                            Icon(
                                TalkoraIcons.Close,
                                contentDescription = "Remove option",
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            if (options.size < RelayPoll.OPTION_KEYS.size) {
                TextButton(onClick = { options.add("") }) {
                    Icon(TalkoraIcons.Plus, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Add option", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(Modifier.height(14.dp))
            PrimaryPillButton(
                text = "Send poll",
                enabled = canSend,
                onClick = { onCreate(question.trim(), validOptions) },
            )
        }
    }
    }
}

/** Extracts the active `@query` being typed at the end of [draft], or null if not typing a mention. */
internal fun activeMentionQuery(draft: String): String? {
    val match = Regex("""(?:^|\s)@([a-zA-Z0-9_]{0,20})$""").find(draft) ?: return null
    return match.groupValues[1].lowercase()
}

/** Replaces the trailing `@query` in [draft] with `@username `. */
internal fun insertMention(draft: String, username: String): String =
    draft.replace(Regex("""(^|\s)@[a-zA-Z0-9_]{0,20}$"""), "$1@$username ")

@Composable
internal fun MentionPickerBar(
    members: List<Profile>,
    query: String,
    onPick: (Profile) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val matches = remember(members, query) {
        members.filter {
            it.username.isNotBlank() && (
                query.isEmpty() ||
                    it.username.contains(query, ignoreCase = true) ||
                    it.displayName.contains(query, ignoreCase = true)
                )
        }.take(8)
    }
    if (matches.isEmpty()) return
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceElevated,
        shadowElevation = 2.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            items(matches, key = { it.id.value }) { member ->
                Surface(
                    onClick = { onPick(member) },
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(start = 4.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                    ) {
                        TalkoraAvatar(name = member.displayName, photo = member.photo, size = 26.dp)
                        Text(
                            text = "@${member.username}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
