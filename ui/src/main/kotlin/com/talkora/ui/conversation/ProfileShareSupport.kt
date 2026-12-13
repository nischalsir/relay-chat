package com.talkora.ui.conversation

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.ProfileRepository
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.Invite
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Someone's Relay profile, sent inside a chat. It travels as plain (end-to-end encrypted) text, so an
 * older app still shows a readable message with a working link:
 *
 *   👤 Relay profile
 *   Display name
 *   @username
 *   https://relay-chat-1fg.pages.dev/u/username
 */
data class RelayProfileCard(val displayName: String, val username: String) {
    val name: String get() = displayName.ifBlank { username }

    fun encode(): String = "$HEADER\n${name.replace('\n', ' ').trim()}\n@$username\n${Invite.webLink(username)}"

    companion object {
        const val HEADER = "👤 Relay profile"
        private val USERNAME = Regex("^[a-z0-9_]{3,20}$")

        fun of(displayName: String, username: String): RelayProfileCard? {
            val clean = username.trim().removePrefix("@").lowercase()
            return if (USERNAME.matches(clean)) RelayProfileCard(displayName.trim(), clean) else null
        }

        fun parse(text: String?): RelayProfileCard? {
            if (text == null) return null
            val lines = text.trim().lines().map { it.trim() }
            if (lines.size != 4 || lines[0] != HEADER) return null
            val handle = lines[2].takeIf { it.startsWith("@") }?.removePrefix("@")?.lowercase() ?: return null
            if (!USERNAME.matches(handle)) return null
            if (!lines[3].equals(Invite.webLink(handle), ignoreCase = true)) return null
            return RelayProfileCard(lines[1].take(60), handle)
        }
    }
}

/** One person who can be sent: a friend, or someone found by their username. */
data class ShareablePerson(val username: String, val displayName: String, val photo: MediaRef?) {
    val name: String get() = displayName.ifBlank { username }
}

@HiltViewModel
class ProfileShareViewModel @Inject constructor(
    friends: FriendRepository,
    private val profiles: ProfileRepository,
) : ViewModel() {
    val friendList: StateFlow<List<ShareablePerson>> = friends.observe()
        .map { list ->
            list.orEmpty()
                .filter { it.state == FriendState.FRIEND && it.username.isNotBlank() }
                .map { ShareablePerson(it.username, it.displayName, it.photo) }
                .sortedBy { it.name.lowercase() }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Usernames start at 3 characters on the server, so shorter words only filter friends. */
    suspend fun search(words: String): List<ShareablePerson> {
        val q = words.trim().removePrefix("@").lowercase()
        if (q.length < 3) return emptyList()
        return when (val found = profiles.search(q)) {
            is AppResult.Success -> found.value
                .filter { it.username.isNotBlank() }
                .map { ShareablePerson(it.username, it.displayName, it.photo) }
            is AppResult.Failure -> emptyList()
        }
    }
}

/** Pick whose profile to send: friends first, anyone else by username, or a phone contact instead. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShareProfileSheet(
    onDismiss: () -> Unit,
    onPick: (ShareablePerson) -> Unit,
    onPhoneContact: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val vm: ProfileShareViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val friends by vm.friendList.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf<List<ShareablePerson>>(emptyList()) }
    LaunchedEffect(query) {
        delay(300) // wait for the typing to settle
        found = vm.search(query)
    }
    val shown = remember(friends, found, query) {
        val q = query.trim().removePrefix("@")
        val mine = friends.filter {
            q.isEmpty() || it.username.contains(q, ignoreCase = true) || it.displayName.contains(q, ignoreCase = true)
        }
        (mine + found.filter { f -> mine.none { it.username.equals(f.username, ignoreCase = true) } }).distinctBy { it.username.lowercase() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceElevated,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
        ) {
            Text("Send a contact", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                "Share someone's Relay profile. They can be messaged or added from the card.",
                color = colors.textSecondary,
                fontSize = 13.sp,
            )
            Spacer(Modifier.height(12.dp))
            Surface(shape = RoundedCornerShape(22.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(TalkoraIcons.Search, null, tint = colors.textMuted, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text("Search friends or a @username", color = colors.textMuted, fontSize = 15.sp)
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it.take(40) },
                            singleLine = true,
                            textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                            cursorBrush = SolidColor(colors.accent),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            // A phone number from the address book, as before.
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onPhoneContact)
                    .padding(horizontal = 6.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(Color(0xFF16A6D9)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(TalkoraIcons.PersonCircle, null, tint = Color.White, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Phone contact", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                    Text("Send a name and number from your phone", color = colors.textSecondary, fontSize = 13.sp)
                }
            }
            if (shown.isEmpty()) {
                Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                    Text(
                        when {
                            query.trim().removePrefix("@").length in 1..2 -> "Type at least 3 letters to search everyone."
                            query.isNotBlank() -> "Nobody on Relay matches."
                            else -> "Your friends show here. Search a @username for anyone else."
                        },
                        color = colors.textSecondary,
                        fontSize = 14.sp,
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(shown, key = { it.username }) { p ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onPick(p) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = p.name, photo = p.photo, size = 42.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("@${p.username}", color = colors.textSecondary, fontSize = 13.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** The card a shared profile shows in the chat. "Message" opens them, as their link or QR code would. */
@Composable
internal fun ProfileCardBubble(
    card: RelayProfileCard,
    textColor: Color,
    metaColor: Color,
    accent: Color,
    meta: @Composable () -> Unit,
) {
    val context = LocalContext.current
    Column(Modifier.widthIn(min = 210.dp, max = 260.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
            TalkoraAvatar(name = card.name, size = 44.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(card.name, color = textColor, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("@${card.username}", color = metaColor, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(metaColor.copy(alpha = 0.35f)))
        Row(
            Modifier.fillMaxWidth().padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Message",
                color = accent,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(Invite.link(card.username)))
                                    .setPackage(context.packageName)
                                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                            )
                        }
                    }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
            )
            meta()
        }
    }
}
