package com.talkora.ui.stories

import androidx.compose.foundation.layout.offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.NoteGif
import com.talkora.core.contracts.NoteSong
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/** A note bubble over the photo: a rounded box, song name on top with the singer below, or the note's words. */
@Composable
internal fun InstagramThoughtPill(
    text: String,
    hasNote: Boolean,
    closeFriends: Boolean,
    verifiedGlow: Boolean = false,
    songTitle: String? = null,
    songArtist: String? = null,
    maxLines: Int = 2,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val green = Color(0xFF22C55E)
    val verifiedBlue = Color(0xFF0095F6)
    val noteColor = if (hasNote) NoteStyle.color(text) else NoteColor.PLAIN
    val shown = NoteStyle.text(text)
    val tinted = noteColor != NoteColor.PLAIN
    val bg = when {
        tinted -> noteColor.bg
        hasNote -> colors.surfaceElevated
        else -> colors.surfaceSubtle
    }
    val stroke = when {
        closeFriends -> green.copy(alpha = 0.75f)
        verifiedGlow && hasNote -> verifiedBlue.copy(alpha = 0.75f)
        else -> Color.Transparent
    }
    val main = when {
        tinted -> noteColor.text
        hasNote -> colors.textPrimary
        else -> colors.textSecondary
    }
    val soft = if (tinted) noteColor.text.copy(alpha = 0.78f) else colors.textSecondary
    val big = maxLines > 2
    val maxWidth = if (big) 220.dp else 84.dp
    Column(horizontalAlignment = Alignment.Start) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(if (big) 22.dp else 18.dp),
            color = bg,
            shadowElevation = if (hasNote) 2.dp else 0.dp,
            border = if (stroke == Color.Transparent) null else BorderStroke(1.1.dp, stroke),
            modifier = Modifier.widthIn(min = 56.dp, max = maxWidth),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = if (big) 10.dp else 7.dp),
            ) {
                val showText = shown.isNotBlank() && (songTitle.isNullOrBlank() || !shown.startsWith("🎵 "))
                val small = MaterialTheme.typography.labelSmall.copy(fontSize = if (big) 13.sp else 11.sp, lineHeight = if (big) 16.sp else 13.sp)
                if (showText) {
                    Text(
                        text = shown,
                        style = small,
                        color = if (songTitle.isNullOrBlank()) main else soft,
                        maxLines = if (songTitle.isNullOrBlank()) maxLines else 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
                if (!songTitle.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        MusicBars(main, Modifier.padding(end = 4.dp))
                        // Song name scrolls when it doesn't fit.
                        Text(
                            text = songTitle,
                            style = small,
                            color = main,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                        )
                    }
                    if (!songArtist.isNullOrBlank()) {
                        Text(
                            text = songArtist,
                            style = small,
                            color = soft,
                            maxLines = 1,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                        )
                    }
                }
                if (closeFriends) {
                    Icon(TalkoraIcons.Star, contentDescription = "Close Friends note", tint = green, modifier = Modifier.padding(top = 2.dp).size(9.dp))
                }
            }
        }
        // The small dot that joins the bubble to the photo.
        Box(
            modifier = Modifier
                .padding(start = 14.dp)
                .size(7.dp)
                .clip(CircleShape)
                .background(bg),
        )
    }
}

/** Three little bars, the "music" mark on a note. */
@Composable
private fun MusicBars(tint: Color, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.CenterVertically) {
        listOf(6.dp, 10.dp, 7.dp).forEach { h ->
            Box(Modifier.width(2.dp).height(h).clip(RoundedCornerShape(1.dp)).background(tint))
        }
    }
}

/** A row of round colour choices for the note bubble. */
@Composable
private fun NoteColorRow(selected: NoteColor, onPick: (NoteColor) -> Unit) {
    val colors = TalkoraTheme.colors
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(NoteColor.entries.size) { i ->
            val c = NoteColor.entries[i]
            val on = c == selected
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(if (c == NoteColor.PLAIN) colors.surfaceElevated else c.bg)
                    .border(if (on) 2.5.dp else 1.dp, if (on) colors.textPrimary else colors.divider, CircleShape)
                    .clickable(onClickLabel = c.label) { onPick(c) },
                contentAlignment = Alignment.Center,
            ) {
                if (on) Icon(TalkoraIcons.Check, contentDescription = null, tint = if (c == NoteColor.PLAIN) colors.textPrimary else c.text, modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** Instagram-style full-screen visual Note composer: type directly inside the thought bubble floating over your avatar. */
@Composable
internal fun InstagramNoteComposerDialog(
    myName: String,
    myPhoto: MediaRef?,
    initialText: String,
    initialSong: NoteSong? = null,
    initialGif: NoteGif? = null,
    hasExistingNote: Boolean = false,
    initialCloseFriends: Boolean,
    initialColor: NoteColor = NoteColor.PLAIN,
    closeFriendsCount: Int,
    onEditCloseFriends: () -> Unit,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onShare: (text: String, closeFriendsOnly: Boolean, song: NoteSong?, gif: NoteGif?) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val verified = com.talkora.ui.relay.LocalVerified.current
    var noteColor by remember(initialColor) { mutableStateOf(initialColor) }
    // The colour takes two characters of the server's limit.
    val maxNoteChars = (if (verified.isVerified) 120 else 60) - if (noteColor == NoteColor.PLAIN) 0 else NoteStyle.TAG_LENGTH
    var draft by remember(initialText) { mutableStateOf(initialText) }
    var closeFriendsOnly by remember(initialCloseFriends) { mutableStateOf(initialCloseFriends) }
    var selectedSong by remember(initialSong) { mutableStateOf(initialSong) }
    var pickingMusic by remember { mutableStateOf(false) }
    var selectedGif by remember(initialGif) { mutableStateOf(initialGif) }
    var pickingGif by remember { mutableStateOf(false) }
    val green = Color(0xFF22C55E)
    val canShare = draft.trim().isNotEmpty() || selectedSong != null || selectedGif != null

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Only a close button on top, as on Instagram.
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
                androidx.compose.material3.IconButton(onClick = onDismiss) {
                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(26.dp))
                }
            }

            val tinted = noteColor != NoteColor.PLAIN
            val bubbleColor = if (tinted) noteColor.bg else colors.surfaceElevated
            var showColors by remember { mutableStateOf(tinted) }
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(60.dp))
                // The bubble rests on the photo; a palette button sits on the photo's edge.
                Box(contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.padding(top = 54.dp)) {
                        NoteFace(name = myName, photo = myPhoto, gif = selectedGif, size = 96.dp)
                        Surface(
                            onClick = { showColors = !showColors },
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(2.dp, colors.background),
                            modifier = Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 2.dp).size(28.dp).semantics { contentDescription = "Note colour" },
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text("🎨", fontSize = 12.sp) }
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = bubbleColor,
                        shadowElevation = 3.dp,
                        border = if (closeFriendsOnly) BorderStroke(1.5.dp, green) else null,
                        modifier = Modifier.widthIn(min = 110.dp, max = 190.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            selectedSong?.let { song ->
                                Text(
                                    text = "♫  ${song.title} · ${song.artist}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (tinted) noteColor.text else colors.textSecondary,
                                    maxLines = 1,
                                    modifier = Modifier.padding(bottom = 4.dp).basicMarquee(iterations = Int.MAX_VALUE),
                                )
                            }
                            Box(contentAlignment = Alignment.Center) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Today's vibe…",
                                        fontSize = 17.sp,
                                        lineHeight = 21.sp,
                                        color = if (tinted) noteColor.text.copy(alpha = 0.6f) else colors.textMuted,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    onValueChange = { draft = it.replace('\n', ' ').take(maxNoteChars) },
                                    textStyle = TextStyle(
                                        color = if (tinted) noteColor.text else colors.textPrimary,
                                        fontSize = 17.sp,
                                        lineHeight = 21.sp,
                                        textAlign = TextAlign.Center,
                                    ),
                                    cursorBrush = SolidColor(if (tinted) noteColor.text else if (closeFriendsOnly) green else colors.accent),
                                    maxLines = 4,
                                    modifier = Modifier.widthIn(min = 90.dp).focusRequester(focus),
                                )
                            }
                        }
                    }
                }
                if (draft.length > maxNoteChars - 20) {
                    Spacer(Modifier.height(8.dp))
                    Text("${draft.length}/$maxNoteChars", fontSize = 12.sp, color = colors.textMuted)
                }

                // Small outlined buttons right under the photo.
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                    Surface(
                        onClick = { pickingMusic = true },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectedSong != null) colors.surfaceSubtle else Color.Transparent,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.size(width = 40.dp, height = 30.dp).semantics { contentDescription = "Add music" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("♫", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color(0xFFFF3B7F))
                        }
                    }
                    Surface(
                        onClick = { if (selectedGif != null) selectedGif = null else pickingGif = true },
                        shape = RoundedCornerShape(14.dp),
                        color = if (selectedGif != null) colors.surfaceSubtle else Color.Transparent,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier.size(width = 46.dp, height = 30.dp)
                            .semantics { contentDescription = if (selectedGif != null) "Remove GIF" else "Add a GIF" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selectedGif != null) Icon(TalkoraIcons.Close, null, tint = colors.textPrimary, modifier = Modifier.size(15.dp))
                            else Text("GIF", fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, color = colors.textPrimary)
                        }
                    }
                }
                if (showColors) {
                    Spacer(Modifier.height(16.dp))
                    NoteColorRow(noteColor) { noteColor = it; draft = draft.take((if (verified.isVerified) 120 else 60) - if (it == NoteColor.PLAIN) 0 else NoteStyle.TAG_LENGTH) }
                }
                selectedSong?.let { chosen ->
                    Spacer(Modifier.height(14.dp))
                    NoteMusicCard(
                        song = chosen,
                        autoPlay = true,
                        paused = pickingMusic,
                        onRemove = { selectedSong = null },
                        onClick = { pickingMusic = true },
                    )
                }
                if (!verified.isVerified && draft.length >= 48) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        onClick = { verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.EXTENDED_NOTES) },
                        shape = CircleShape,
                        color = Color(0xFF0095F6).copy(alpha = 0.14f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            com.talkora.ui.relay.VerifiedMark(size = 13.dp)
                            Text(
                                text = "Unlock 120-character notes with Verified",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF0095F6),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                if (hasExistingNote || initialText.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = onClear) {
                        Text("Delete note", fontSize = 14.sp, color = colors.destructive, fontWeight = FontWeight.SemiBold)
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            if (pickingGif) {
                NoteGifPickerSheet(
                    onDismiss = { pickingGif = false },
                    onPick = { selectedGif = it; pickingGif = false },
                )
            }
            if (pickingMusic) {
                MusicPickerSheet(
                    initialSong = selectedSong,
                    mode = MusicPickerMode.NOTE,
                    onDismiss = { pickingMusic = false },
                    onPick = { picked ->
                        selectedSong = picked
                        pickingMusic = false
                    },
                )
            }

            // Bottom, just above the keyboard: who sees it on the left, Share on the right.
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                var audienceMenu by remember { mutableStateOf(false) }
                Box(Modifier.weight(1f)) {
                    TextButton(onClick = { audienceMenu = true }) {
                        if (closeFriendsOnly) Icon(TalkoraIcons.Star, null, tint = green, modifier = Modifier.size(17.dp))
                        else Icon(TalkoraIcons.Friends, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (closeFriendsOnly) "Share with Close Friends" else "Share with friends",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (closeFriendsOnly) green else colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(4.dp))
                        Icon(TalkoraIcons.ChevronRight, null, tint = colors.textPrimary, modifier = Modifier.size(16.dp))
                    }
                    androidx.compose.material3.DropdownMenu(
                        expanded = audienceMenu,
                        onDismissRequest = { audienceMenu = false },
                        containerColor = colors.surfaceElevated,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Friends", color = colors.textPrimary) },
                            leadingIcon = { Icon(TalkoraIcons.Friends, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                            trailingIcon = { if (!closeFriendsOnly) Icon(TalkoraIcons.Check, null, tint = colors.accent, modifier = Modifier.size(18.dp)) },
                            onClick = { closeFriendsOnly = false; audienceMenu = false },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(if (closeFriendsCount > 0) "Close Friends ($closeFriendsCount)" else "Close Friends", color = colors.textPrimary) },
                            leadingIcon = { Icon(TalkoraIcons.Star, null, tint = green, modifier = Modifier.size(18.dp)) },
                            trailingIcon = { if (closeFriendsOnly) Icon(TalkoraIcons.Check, null, tint = green, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                closeFriendsOnly = true
                                audienceMenu = false
                                if (closeFriendsCount == 0) onEditCloseFriends()
                            },
                        )
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text("Edit Close Friends", color = colors.textPrimary) },
                            leadingIcon = { Icon(TalkoraIcons.Edit, null, tint = colors.textPrimary, modifier = Modifier.size(18.dp)) },
                            onClick = { audienceMenu = false; onEditCloseFriends() },
                        )
                    }
                }
                val shareColor = if (closeFriendsOnly) green else colors.accent
                Surface(
                    onClick = {
                        if (closeFriendsOnly && closeFriendsCount == 0) {
                            onEditCloseFriends()
                        } else if (canShare) {
                            onShare(NoteStyle.encode(draft.trim().take(maxNoteChars), noteColor), closeFriendsOnly, selectedSong, selectedGif)
                        }
                    },
                    enabled = canShare,
                    shape = CircleShape,
                    color = if (canShare) shareColor else shareColor.copy(alpha = 0.3f),
                ) {
                    Text(
                        "Share",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canShare) Color.White else Color.White.copy(alpha = 0.5f),
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
                    )
                }
            }
        }
    }
}

/** True when the note is only a GIF: no words and no song, so no bubble is drawn over it. */
internal fun StatusNoteGifOnly(note: com.talkora.core.contracts.StatusNote?): Boolean =
    note?.gif != null && note.song == null && NoteStyle.text(note.text).let { it.isBlank() || it == "GIF" }

/**
 * The face under a note: the profile photo, or, when the note has a GIF, the GIF in a rounded
 * square of the same size (Instagram-style). The name under it never changes.
 */
@Composable
internal fun NoteFace(name: String, photo: MediaRef?, gif: NoteGif?, size: androidx.compose.ui.unit.Dp) {
    if (gif == null) {
        TalkoraAvatar(name = name, photo = photo, size = size)
        return
    }
    val context = androidx.compose.ui.platform.LocalContext.current
    val request = remember(gif.url) {
        coil3.request.ImageRequest.Builder(context).data(gif.url).build()
    }
    coil3.compose.AsyncImage(
        model = request,
        contentDescription = "$name's GIF note",
        contentScale = androidx.compose.ui.layout.ContentScale.Crop,
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f))
            .background(TalkoraTheme.colors.surfaceElevated),
    )
}

/** KLIPY GIF search for a note, the same search the chat's GIF panel uses. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun NoteGifPickerSheet(onDismiss: () -> Unit, onPick: (NoteGif) -> Unit) {
    val colors = TalkoraTheme.colors
    val gifVm: com.talkora.ui.conversation.GifViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    var problem by remember { mutableStateOf<String?>(null) }
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.fillMaxWidth().height(520.dp)) {
            Text(
                "Add a GIF",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 8.dp),
            )
            problem?.let {
                Text(it, fontSize = 13.sp, color = colors.destructive, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 6.dp))
            }
            if (!gifVm.available) {
                Text(
                    "GIFs are not set up in this copy of the app yet.",
                    fontSize = 14.sp,
                    color = colors.textSecondary,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(24.dp),
                )
            } else {
                com.talkora.ui.conversation.GifShelfView(com.talkora.core.contracts.GifKind.GIF, gifVm) { gif ->
                    if (gif.url.startsWith("https://static.klipy.com/") && gif.width > 0 && gif.height > 0) {
                        gifVm.sent(gif)
                        onPick(NoteGif(gif.url, gif.width.coerceAtMost(4000), gif.height.coerceAtMost(4000)))
                    } else {
                        problem = "That GIF can't go on a note. Pick another one."
                    }
                }
            }
        }
    }
}
