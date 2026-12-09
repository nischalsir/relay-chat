package com.talkora.ui.stories

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.UserId
import com.talkora.ui.capture.CameraScreen
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.delay

/** Which strip to draw: notes over the chat list, or story circles on the Friends page. */
enum class StripMode { NOTES, STORIES }

/**
 * NOTES (Chats page): my note first, then friends' notes; no story rings here, those are on the chat rows.
 * STORIES (Friends page): my story first, then friends with a story.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StoriesRow(vm: StoriesViewModel, mode: StripMode = StripMode.NOTES) {
    val notesMode = mode == StripMode.NOTES
    val colors = TalkoraTheme.colors
    val rings by vm.rings.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val closeFriends by vm.closeFriends.collectAsStateWithLifecycle()
    val allFriends by vm.allFriends.collectAsStateWithLifecycle()
    val friendsLoaded by vm.friendsLoaded.collectAsStateWithLifecycle()
    val meId by vm.me.collectAsStateWithLifecycle()
    var open by remember(meId) { mutableStateOf<Int?>(null) }
    var camera by remember(meId) { mutableStateOf(false) }
    var editing by remember(meId) { mutableStateOf<StoryStart?>(null) }
    var editingNote by remember(meId) { mutableStateOf(false) }
    var viewingOwnNote by remember(meId) { mutableStateOf(false) }
    var viewingNote by remember(meId) { mutableStateOf<Triple<UserId, String, Pair<MediaRef?, StatusNote>>?>(null) }
    var manageCloseFriends by remember(meId) { mutableStateOf(false) }
    LaunchedEffect(meId) { if (meId != null) vm.refreshExtras() }
    if (rings.isEmpty()) return

    val stripRings = remember(rings, mode) {
        if (notesMode) rings.filter { it.mine } else rings.filter { it.mine || it.stories.isNotEmpty() }
    }
    val noteOnlyFriends = remember(allFriends, notes, mode) {
        if (notesMode) allFriends.filter { it.user in notes } else emptyList()
    }

    val myRing = rings.firstOrNull { it.mine }

    Column(modifier = Modifier.fillMaxWidth()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            items(stripRings, key = { it.owner.value.ifEmpty { "mine" } }) { ring ->
                val note = if (notesMode) notes[ring.owner] else null
                val ringCloseGreen = !ring.mine && ring.hasUnseenCloseFriends
                val showCloseStar = (!ring.mine && ring.hasCloseFriends) || (ring.mine && ring.hasCloseFriends)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(if (notesMode) 88.dp else 76.dp),
                ) {
                    // Instagram-style merged Note thought-bubble overlapping the top edge of the circular profile picture.
                    Box(
                        modifier = Modifier.width(if (notesMode) 88.dp else 76.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        // Circular story ring + avatar sits beneath the overlapping thought bubble.
                        Box(
                            modifier = Modifier
                                .padding(top = if (notesMode) 30.dp else 0.dp)
                                .clickable {
                                    when {
                                        notesMode -> if (note != null) viewingOwnNote = true else editingNote = true
                                        ring.stories.isEmpty() && note?.gif != null ->
                                            if (ring.mine) viewingOwnNote = true else viewingNote = Triple(ring.owner, ring.name, ring.photo to note)
                                        ring.mine && ring.stories.isEmpty() -> camera = true
                                        else -> open = rings.indexOf(ring)
                                    }
                                },
                        ) {
                            val ringShape = if (note?.gif != null) RoundedCornerShape(20.dp) else CircleShape
                            Box(
                                Modifier
                                    .size(68.dp)
                                    .border(
                                        width = 2.5.dp,
                                        color = when {
                                            notesMode || ring.stories.isEmpty() -> Color.Transparent
                                            ringCloseGreen -> Color(0xFF22C55E)
                                            ring.unseen -> colors.accent
                                            ring.mine && ring.hasCloseFriends -> Color(0xFF22C55E).copy(alpha = 0.7f)
                                            else -> colors.textSecondary.copy(alpha = 0.35f)
                                        },
                                        shape = ringShape,
                                    )
                                    .padding(4.dp),
                            ) {
                                NoteFace(name = ring.name, photo = ring.photo, gif = note?.gif, size = 60.dp)
                            }
                            if (ring.mine && !notesMode) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(colors.accent),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (vm.posting) CircularProgressIndicator(color = Color.White, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp))
                                    else Icon(TalkoraIcons.Plus, contentDescription = "Add to your story", tint = Color.White, modifier = Modifier.size(14.dp))
                                }
                            } else if (showCloseStar && !notesMode) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(TalkoraIcons.Star, contentDescription = "Close Friends story", tint = Color.White, modifier = Modifier.size(11.dp))
                                }
                            }
                        }

                        val badges = com.talkora.ui.relay.LocalBadges.current.all
                        // Thought-bubble pill merged onto the top edge of the profile avatar (Instagram style).
                        val bubbleLabel = note?.text ?: if (ring.mine) "Note…" else null
                        if (notesMode && bubbleLabel != null && !StatusNoteGifOnly(note)) {
                            InstagramThoughtPill(
                                text = bubbleLabel,
                                hasNote = note != null,
                                closeFriends = note?.isCloseFriends == true,
                                verifiedGlow = badges[ring.owner]?.verified == true,
                                songTitle = note?.song?.title,
                                songArtist = note?.song?.artist,
                                onClick = {
                                    if (ring.mine) {
                                        if (note != null) viewingOwnNote = true else editingNote = true
                                    } else if (note != null) {
                                        viewingNote = Triple(ring.owner, ring.name, ring.photo to note)
                                    }
                                },
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = when {
                            ring.mine -> if (notesMode) "Your note" else "Your story"
                            else -> ring.name.substringBefore(' ')
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (ring.unseen || note != null) colors.textPrimary else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            items(noteOnlyFriends, key = { "note_${it.user.value}" }) { friend ->
                val note = notes[friend.user] ?: return@items
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .width(88.dp)
                        .clickable { viewingNote = Triple(friend.user, friend.name, friend.photo to note) },
                ) {
                    Box(modifier = Modifier.width(88.dp), contentAlignment = Alignment.TopCenter) {
                        Box(modifier = Modifier.padding(top = 30.dp)) {
                            Box(Modifier.size(68.dp).padding(4.dp)) {
                                NoteFace(name = friend.name, photo = friend.photo, gif = note.gif, size = 60.dp)
                            }
                            if (note.isCloseFriends) {
                                Box(
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(colors.background)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF22C55E)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(TalkoraIcons.Star, contentDescription = "Close Friends note", tint = Color.White, modifier = Modifier.size(11.dp))
                                }
                            }
                        }
                        val badges = com.talkora.ui.relay.LocalBadges.current.all
                        if (!StatusNoteGifOnly(note)) InstagramThoughtPill(
                            text = note.text,
                            hasNote = true,
                            closeFriends = note.isCloseFriends,
                            verifiedGlow = badges[friend.user]?.verified == true,
                            songTitle = note.song?.title,
                        songArtist = note.song?.artist,
                            onClick = { viewingNote = Triple(friend.user, friend.name, friend.photo to note) },
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = friend.name.substringBefore(' '),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        vm.message?.let { text ->
            LaunchedEffect(text) { delay(if (text.length > 60) 7_000 else 3_500); vm.message = null }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }

    if (viewingOwnNote) {
        val myOwnerId = myRing?.owner ?: meId
        val existingNote = myOwnerId?.let { notes[it] }
        if (existingNote == null) {
            viewingOwnNote = false
        } else {
            ModalBottomSheet(
                onDismissRequest = { viewingOwnNote = false },
                containerColor = colors.surfaceElevated,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.padding(top = 46.dp)) {
                            NoteFace(name = myRing?.name ?: "You", photo = myRing?.photo, gif = existingNote.gif, size = 84.dp)
                        }
                        if (!StatusNoteGifOnly(existingNote)) InstagramThoughtPill(
                            text = existingNote.text,
                            hasNote = true,
                            closeFriends = existingNote.isCloseFriends,
                            songTitle = existingNote.song?.title,
                            songArtist = existingNote.song?.artist,
                            maxLines = 3,
                            onClick = {},
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = if (existingNote.isCloseFriends) "Shared with Close Friends" else "Shared with Friends",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (existingNote.isCloseFriends) Color(0xFF22C55E) else colors.textSecondary,
                        fontWeight = FontWeight.Medium,
                    )
                    existingNote.song?.let { song ->
                        Spacer(Modifier.height(14.dp))
                        NoteMusicCard(song = song, autoPlay = true)
                    }
                    Spacer(Modifier.height(18.dp))
                    Button(
                        onClick = {
                            viewingOwnNote = false
                            editingNote = true
                        },
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.accent,
                            contentColor = Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Leave a new note", fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(
                        onClick = {
                            viewingOwnNote = false
                            vm.saveNote(null, false)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Delete note", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (editingNote) {
        val myOwnerId = myRing?.owner ?: meId
        val existingNote = myOwnerId?.let { notes[it] }
        InstagramNoteComposerDialog(
            myName = myRing?.name ?: "You",
            myPhoto = myRing?.photo,
            initialText = existingNote?.text?.let(NoteStyle::text)
                ?.takeUnless { (existingNote.song != null && it.startsWith("🎵 ")) || StatusNoteGifOnly(existingNote) }.orEmpty(),
            initialGif = existingNote?.gif,
            initialColor = existingNote?.text?.let(NoteStyle::color) ?: NoteColor.PLAIN,
            initialSong = existingNote?.song,
            hasExistingNote = existingNote != null,
            initialCloseFriends = existingNote?.isCloseFriends == true,
            closeFriendsCount = closeFriends.size,
            onEditCloseFriends = {
                vm.refreshCloseFriendsList()
                manageCloseFriends = true
            },
            onDismiss = { editingNote = false },
            onClear = {
                editingNote = false
                vm.saveNote(null, false)
            },
            onShare = { text, cfOnly, song, gif ->
                editingNote = false
                vm.saveNote(text, cfOnly, song, gif)
            },
        )
    }

    viewingNote?.let { (ownerId, ownerName, photoAndNote) ->
        val (ownerPhoto, note) = photoAndNote
        var reply by remember(note.userId) { mutableStateOf("") }
        ModalBottomSheet(
            onDismissRequest = { viewingNote = null },
            containerColor = colors.surfaceElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.padding(top = 46.dp)) {
                        NoteFace(name = ownerName, photo = ownerPhoto, gif = note.gif, size = 84.dp)
                    }
                    if (!StatusNoteGifOnly(note)) InstagramThoughtPill(
                        text = note.text,
                        hasNote = true,
                        closeFriends = note.isCloseFriends,
                        songTitle = note.song?.title,
                        songArtist = note.song?.artist,
                        maxLines = 3,
                        onClick = {},
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ownerName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                    if (note.isCloseFriends) {
                        Surface(shape = CircleShape, color = Color(0xFF22C55E).copy(alpha = 0.16f)) {
                            Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(TalkoraIcons.Star, null, tint = Color(0xFF22C55E), modifier = Modifier.size(11.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("Close Friends", style = MaterialTheme.typography.labelSmall, color = Color(0xFF22C55E), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                note.song?.let { song ->
                    Spacer(Modifier.height(12.dp))
                    NoteMusicCard(song = song, autoPlay = true)
                }
                Spacer(Modifier.height(14.dp))
                // Quick emoji reactions that send straight to DM
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("❤️", "😂", "🔥", "😮", "👏").forEach { emoji ->
                        Surface(
                            onClick = {
                                viewingNote = null
                                vm.replyToNote(ownerId, note, emoji) {}
                            },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 20.sp) }
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier.weight(1f),
                    ) {
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            if (reply.isEmpty()) {
                                Text("Reply to ${ownerName.substringBefore(' ')}…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                            }
                            BasicTextField(
                                value = reply,
                                onValueChange = { reply = it.take(500) },
                                textStyle = TextStyle(color = colors.textPrimary, fontSize = 15.sp),
                                cursorBrush = SolidColor(colors.accent),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                keyboardActions = KeyboardActions(onSend = {
                                    if (reply.isNotBlank()) {
                                        val txt = reply
                                        viewingNote = null
                                        vm.replyToNote(ownerId, note, txt) {}
                                    }
                                }),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    Surface(
                        onClick = {
                            if (reply.isNotBlank()) {
                                val txt = reply
                                viewingNote = null
                                vm.replyToNote(ownerId, note, txt) {}
                            }
                        },
                        enabled = reply.isNotBlank(),
                        shape = CircleShape,
                        color = if (reply.isNotBlank()) colors.accent else colors.surfaceSubtle,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Send, contentDescription = "Send reply", tint = if (reply.isNotBlank()) Color.White else colors.textSecondary, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    if (camera) {
        CameraScreen(
            newFile = vm::newFile,
            onClose = { camera = false },
            onWords = { camera = false; editing = StoryStart.Words },
            onCaptured = { uri, kind -> camera = false; editing = StoryStart.Media(uri, video = kind == MessageKind.VIDEO) },
        )
    }

    val storyFriends by vm.allFriends.collectAsStateWithLifecycle()
    editing?.let { start ->
        StoryEditor(
            start = start,
            closeFriendsCount = closeFriends.size,
            onEditCloseFriends = {
                vm.refreshCloseFriendsList()
                manageCloseFriends = true
            },
            myName = myRing?.name ?: "You",
            myPhoto = myRing?.photo,
            onCancel = { editing = null },
            friends = storyFriends,
            onShare = { uri, video, cf, song, mentions ->
                editing = null
                vm.post(uri, video, closeFriends = cf, song = song, mentions = mentions)
            },
        )
    }

    if (manageCloseFriends) {
        ModalBottomSheet(
            onDismissRequest = { manageCloseFriends = false },
            containerColor = colors.surfaceElevated,
        ) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(
                        Modifier.size(28.dp).clip(CircleShape).background(Color(0xFF22C55E)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(TalkoraIcons.Star, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Text("Close Friends", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Choose who sees your Close Friends stories and notes. Nobody is notified when you edit this list.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                vm.message?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(err, style = MaterialTheme.typography.bodySmall, color = colors.accent)
                }
                Spacer(Modifier.height(14.dp))
                if (!friendsLoaded && allFriends.isEmpty()) {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = colors.accent)
                    }
                } else if (allFriends.isEmpty()) {
                    Text("Add friends first to build your Close Friends list.", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(300.dp)) {
                        items(allFriends, key = { it.user.value }) { f ->
                            val isClose = f.user in closeFriends
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { vm.toggleCloseFriend(f.user, !isClose) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                TalkoraAvatar(name = f.name, photo = f.photo, size = 40.dp)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(f.name, color = colors.textPrimary, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("@${f.username}", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                                Checkbox(
                                    checked = isClose,
                                    onCheckedChange = { vm.toggleCloseFriend(f.user, it) },
                                    colors = CheckboxDefaults.colors(checkedColor = Color(0xFF22C55E)),
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { manageCloseFriends = false },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF22C55E), contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Done (${closeFriends.size})", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    open?.let { start ->
        StoryViewer(vm, rings, start, onClose = { open = null }, onAdd = { open = null; camera = true })
    }
}

/** One friend's story, opened from their photo in the chat list. */
@Composable
fun FriendStoryViewer(vm: StoriesViewModel, owner: UserId, onClose: () -> Unit) {
    val rings by vm.rings.collectAsStateWithLifecycle()
    val theirs = remember(owner) { rings.filter { it.owner == owner && it.stories.isNotEmpty() } }
    if (theirs.isEmpty()) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    StoryViewer(vm, theirs, 0, onClose = onClose, onAdd = onClose)
}
