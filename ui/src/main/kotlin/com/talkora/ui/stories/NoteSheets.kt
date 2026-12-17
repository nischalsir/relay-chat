package com.talkora.ui.stories

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.animation.core.animateFloat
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
import com.talkora.ui.components.formatRequestAge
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
    val maxWidth = if (big) 220.dp else 104.dp
    Column(horizontalAlignment = Alignment.Start) {
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(if (big) 22.dp else 14.dp),
            color = bg,
            shadowElevation = if (hasNote) 2.dp else 0.dp,
            border = if (stroke == Color.Transparent) null else BorderStroke(1.1.dp, stroke),
            modifier = Modifier.widthIn(min = if (big) 56.dp else 44.dp, max = maxWidth),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.padding(horizontal = if (big) 10.dp else 8.dp, vertical = if (big) 10.dp else 4.5.dp),
            ) {
                val showText = shown.isNotBlank() && (songTitle.isNullOrBlank() || !shown.startsWith("🎵 "))
                val small = MaterialTheme.typography.labelSmall.copy(fontSize = if (big) 13.sp else 10.sp, lineHeight = if (big) 16.sp else 12.sp)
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
                    // Song name on top, the singer under it, both centred; each scrolls only when it doesn't fit.
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                        MusicBars(main, Modifier.padding(end = 4.dp))
                        Text(
                            text = songTitle,
                            style = small.copy(fontSize = if (big) 14.sp else 11.sp, lineHeight = if (big) 17.sp else 13.sp),
                            color = main,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1_200),
                        )
                    }
                    if (!songArtist.isNullOrBlank()) {
                        Text(
                            text = songArtist,
                            style = small,
                            color = soft,
                            maxLines = 1,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 1_800),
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
                .padding(start = 12.dp)
                .size(5.dp)
                .clip(CircleShape)
                .background(bg),
        )
    }
}

/** Three little bars, the "music" mark on a note, bouncing like a level meter while the song plays. */
@Composable
private fun MusicBars(tint: Color, modifier: Modifier = Modifier) {
    val beat = androidx.compose.animation.core.rememberInfiniteTransition(label = "bars")
    Row(modifier.height(10.dp), horizontalArrangement = Arrangement.spacedBy(1.5.dp), verticalAlignment = Alignment.Bottom) {
        listOf(520, 380, 450).forEachIndexed { i, period ->
            val f by beat.animateFloat(
                initialValue = 0.35f,
                targetValue = 1f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                    androidx.compose.animation.core.tween(period, delayMillis = i * 90, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                    androidx.compose.animation.core.RepeatMode.Reverse,
                ),
                label = "bar$i",
            )
            Box(Modifier.width(2.dp).fillMaxHeight(f).clip(RoundedCornerShape(1.dp)).background(tint))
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
    var musicStartOnTrimmer by remember { mutableStateOf(false) }
    var editingBubble by remember { mutableStateOf(false) }
    var selectedGif by remember(initialGif) { mutableStateOf(initialGif) }
    var pickingGif by remember { mutableStateOf(false) }
    val green = Color(0xFF22C55E)
    val shareIndigo = Color(0xFF5B65F5)
    val canShare = draft.trim().isNotEmpty() || selectedSong != null || selectedGif != null
    val composerAudio = rememberNoteAudioPlayback(
        song = selectedSong,
        paused = pickingMusic || editingBubble || pickingGif,
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            // Minimal top bar: close on left, optional Delete on right when editing an existing note.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.material3.IconButton(onClick = onDismiss) {
                    Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(26.dp))
                }
                Spacer(Modifier.weight(1f))
                if (hasExistingNote || initialText.isNotEmpty()) {
                    TextButton(onClick = onClear) {
                        Text("Delete", fontSize = 13.sp, color = colors.destructive, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            val tinted = noteColor != NoteColor.PLAIN
            val bubbleColor = if (tinted) noteColor.bg else colors.surfaceElevated
            val bubbleTextColor = if (tinted) noteColor.text else colors.textPrimary
            val bubbleMutedColor = if (tinted) noteColor.text.copy(alpha = 0.68f) else colors.textSecondary
            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
            androidx.compose.runtime.LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Spacer(Modifier.height(12.dp))
                // Thought bubble floating over the avatar with connector circles and bottom-right palette button.
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        Column(
                            horizontalAlignment = Alignment.Start,
                            modifier = Modifier.padding(
                                top = if (selectedSong != null) 7.dp else 0.dp,
                                end = if (selectedSong != null) 7.dp else 0.dp,
                            ),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = bubbleColor,
                                shadowElevation = 4.dp,
                                border = if (closeFriendsOnly) BorderStroke(1.5.dp, green) else null,
                                modifier = Modifier.widthIn(
                                    min = if (selectedSong != null) 168.dp else 134.dp,
                                    max = if (selectedSong != null) 232.dp else 214.dp,
                                ),
                            ) {
                                Column(
                                    modifier = Modifier.padding(
                                        horizontal = 16.dp,
                                        vertical = if (selectedSong != null) 12.dp else 13.dp,
                                    ),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    selectedSong?.let { song ->
                                        // Row 1: Circular progress ring + stop/play square + scrolling bold title
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            NoteAudioCircleButton(
                                                audio = composerAudio,
                                                tint = bubbleTextColor,
                                                trackColor = bubbleTextColor.copy(alpha = 0.24f),
                                                size = 24.dp,
                                            )
                                            Text(
                                                text = song.title,
                                                fontSize = 12.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = bubbleTextColor,
                                                maxLines = 1,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable {
                                                        musicStartOnTrimmer = true
                                                        pickingMusic = true
                                                    }
                                                    .basicMarquee(iterations = Int.MAX_VALUE),
                                            )
                                        }
                                        if (song.artist.isNotBlank()) {
                                            Text(
                                                text = song.artist,
                                                fontSize = 11.sp,
                                                color = bubbleMutedColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                                modifier = Modifier
                                                    .padding(top = 1.dp)
                                                    .clickable {
                                                        musicStartOnTrimmer = true
                                                        pickingMusic = true
                                                    },
                                            )
                                        }
                                        Spacer(Modifier.height(5.dp))
                                    }
                                    Box(contentAlignment = Alignment.Center) {
                                        if (draft.isEmpty()) {
                                            Text(
                                                text = if (selectedSong != null) "This song in emojis..." else "Share a thought...",
                                                fontSize = if (selectedSong != null) 12.sp else 14.sp,
                                                lineHeight = if (selectedSong != null) 16.sp else 18.sp,
                                                color = bubbleMutedColor.copy(alpha = 0.78f),
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                        BasicTextField(
                                            value = draft,
                                            onValueChange = { draft = it.replace('\n', ' ').take(maxNoteChars) },
                                            textStyle = TextStyle(
                                                color = bubbleTextColor,
                                                fontSize = if (selectedSong != null) 12.sp else 14.sp,
                                                lineHeight = if (selectedSong != null) 16.sp else 18.sp,
                                                textAlign = TextAlign.Center,
                                            ),
                                            cursorBrush = SolidColor(if (tinted) noteColor.text else if (closeFriendsOnly) green else shareIndigo),
                                            maxLines = if (selectedSong != null) 3 else 4,
                                            modifier = Modifier
                                                .widthIn(min = 100.dp)
                                                .focusRequester(focus),
                                        )
                                    }
                                }
                            }
                            // Thought bubble connector dots pointing onto the avatar
                            Box(
                                modifier = Modifier
                                    .padding(start = 24.dp, top = 2.dp)
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(bubbleColor),
                            )
                            Box(
                                modifier = Modifier
                                    .padding(start = 34.dp, top = 2.dp)
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(bubbleColor),
                            )
                        }
                        // White circular ✕ badge pinned to top-right corner of the bubble when a song is attached
                        if (selectedSong != null) {
                            Surface(
                                onClick = { selectedSong = null },
                                shape = CircleShape,
                                color = Color.White,
                                shadowElevation = 3.dp,
                                modifier = Modifier
                                    .size(22.dp)
                                    .semantics { contentDescription = "Remove song" },
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = TalkoraIcons.Close,
                                        contentDescription = null,
                                        tint = Color(0xFF16181C),
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }

                    // Avatar with circular Palette badge pinned on its bottom-right edge
                    Box(modifier = Modifier.offset(y = (-4).dp)) {
                        NoteFace(name = myName, photo = myPhoto, gif = selectedGif, size = 98.dp)
                        Surface(
                            onClick = { editingBubble = true },
                            shape = CircleShape,
                            color = colors.surfaceElevated,
                            border = BorderStroke(2.5.dp, colors.background),
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .offset(x = 4.dp, y = 2.dp)
                                .size(32.dp)
                                .semantics { contentDescription = "Open bubble editor" },
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = TalkoraIcons.Palette,
                                    contentDescription = null,
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(17.dp),
                                )
                            }
                        }
                    }
                }

                if (draft.length > maxNoteChars - 20) {
                    Spacer(Modifier.height(6.dp))
                    Text("${draft.length}/$maxNoteChars", fontSize = 11.sp, color = colors.textMuted)
                }

                // Compact rounded-square action buttons directly below the avatar (Music & GIF)
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Surface(
                        onClick = {
                            musicStartOnTrimmer = false
                            pickingMusic = true
                        },
                        shape = RoundedCornerShape(11.dp),
                        color = if (selectedSong != null) colors.surfaceElevated else Color.Transparent,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier
                            .size(width = 44.dp, height = 34.dp)
                            .semantics { contentDescription = if (selectedSong != null) "Change music" else "Add music" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TalkoraIcons.MusicNote,
                                contentDescription = null,
                                tint = Color(0xFFFF3B8B),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Surface(
                        onClick = { if (selectedGif != null) selectedGif = null else pickingGif = true },
                        shape = RoundedCornerShape(11.dp),
                        color = if (selectedGif != null) colors.surfaceElevated else Color.Transparent,
                        border = BorderStroke(1.dp, colors.divider),
                        modifier = Modifier
                            .size(width = 48.dp, height = 34.dp)
                            .semantics { contentDescription = if (selectedGif != null) "Remove GIF" else "Add a GIF" },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (selectedGif != null) {
                                Icon(TalkoraIcons.Close, null, tint = colors.textPrimary, modifier = Modifier.size(15.dp))
                            } else {
                                Text(
                                    text = "GIF",
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color(0xFF4ADE80),
                                )
                            }
                        }
                    }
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
                Spacer(Modifier.height(16.dp))
            }

            if (editingBubble) {
                NoteBubbleEditorDialog(
                    myName = myName,
                    myPhoto = myPhoto,
                    gif = selectedGif,
                    song = selectedSong,
                    draftText = draft,
                    initialColor = noteColor,
                    onDismiss = { editingBubble = false },
                    onApply = { pickedColor ->
                        noteColor = pickedColor
                        val limit = (if (verified.isVerified) 120 else 60) - if (pickedColor == NoteColor.PLAIN) 0 else NoteStyle.TAG_LENGTH
                        draft = draft.take(limit)
                        editingBubble = false
                    },
                )
            }
            if (pickingGif) {
                NoteGifPickerSheet(
                    onDismiss = { pickingGif = false },
                    onPick = { selectedGif = it; pickingGif = false },
                )
            }
            if (pickingMusic) {
                MusicPickerSheet(
                    initialSong = if (musicStartOnTrimmer) selectedSong else null,
                    mode = MusicPickerMode.NOTE,
                    onDismiss = { pickingMusic = false },
                    onPick = { picked ->
                        selectedSong = picked
                        pickingMusic = false
                    },
                )
            }

            // Bottom bar above the keyboard: audience selector on left, vibrant indigo Share pill on right.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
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
                            fontSize = 13.sp,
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
                val shareActiveColor = if (closeFriendsOnly) green else shareIndigo
                val shareDisabledColor = if (closeFriendsOnly) green.copy(alpha = 0.28f) else Color(0xFF282E5E)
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
                    color = if (canShare) shareActiveColor else shareDisabledColor,
                ) {
                    Text(
                        "Share",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canShare) Color.White else Color.White.copy(alpha = 0.48f),
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

/** Circular progress ring + stop-square / play-triangle button used inside the Note bubble. */
@Composable
private fun NoteAudioCircleButton(
    audio: NoteAudioPlayback,
    tint: Color,
    trackColor: Color,
    size: androidx.compose.ui.unit.Dp = 24.dp,
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = audio.toggle)
            .semantics { contentDescription = if (audio.playing) "Pause song" else "Play song" },
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 1.8.dp.toPx()
            drawCircle(
                color = trackColor,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
            )
            if (!audio.resolving && !audio.failed && audio.progress > 0f) {
                drawArc(
                    color = tint,
                    startAngle = -90f,
                    sweepAngle = 360f * audio.progress,
                    useCenter = false,
                    style = androidx.compose.ui.graphics.drawscope.Stroke(
                        width = stroke,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round,
                    ),
                )
            }
        }
        if (audio.resolving) {
            androidx.compose.material3.CircularProgressIndicator(
                color = tint,
                strokeWidth = 1.6.dp,
                modifier = Modifier.size(12.dp),
            )
        } else if (audio.playing) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(tint),
            )
        } else {
            Icon(
                imageVector = TalkoraIcons.Play,
                contentDescription = null,
                tint = tint,
                modifier = Modifier
                    .size(11.dp)
                    .offset(x = 1.dp),
            )
        }
    }
}

/**
 * Full-screen Instagram-style "Bubble editor" dialog:
 * - Top bar: `<` Back button + centered "Bubble editor" title
 * - Center: live preview of avatar + colored thought bubble + connector dot
 * - Bottom swatch pager (2 pages of 6 rounded-square color tiles + page dots)
 * - Full-width indigo-blue "Apply" button + centered "Clear" text action below.
 */
@Composable
private fun NoteBubbleEditorDialog(
    myName: String,
    myPhoto: MediaRef?,
    gif: NoteGif?,
    song: NoteSong?,
    draftText: String,
    initialColor: NoteColor,
    onDismiss: () -> Unit,
    onApply: (NoteColor) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val paletteChoices = remember { NoteColor.entries.filter { it != NoteColor.PLAIN } }
    val pages = remember(paletteChoices) { paletteChoices.chunked(6) }
    var previewColor by remember(initialColor) { mutableStateOf(initialColor) }
    val initialPage = remember(initialColor, pages) {
        pages.indexOfFirst { initialColor in it }.coerceAtLeast(0)
    }
    val pagerState = androidx.compose.foundation.pager.rememberPagerState(
        initialPage = initialPage,
        pageCount = { pages.size },
    )
    val indigo = Color(0xFF5B65F5)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar: Back arrow on left, centered "Bubble editor"
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            ) {
                androidx.compose.material3.IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.align(Alignment.CenterStart),
                ) {
                    Icon(TalkoraIcons.Back, contentDescription = "Back", tint = colors.textPrimary, modifier = Modifier.size(24.dp))
                }
                Text(
                    text = "Bubble editor",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
            }

            val tinted = previewColor != NoteColor.PLAIN
            val bubbleBg = if (tinted) previewColor.bg else colors.surfaceElevated
            val bubbleText = if (tinted) previewColor.text else colors.textPrimary
            val bubbleMuted = if (tinted) previewColor.text.copy(alpha = 0.68f) else colors.textSecondary

            // Center live preview of the colored bubble + avatar
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(horizontalAlignment = Alignment.Start) {
                        Surface(
                            shape = RoundedCornerShape(22.dp),
                            color = bubbleBg,
                            shadowElevation = 4.dp,
                            modifier = Modifier.widthIn(min = 148.dp, max = 230.dp),
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                song?.let { s ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        MusicBars(bubbleText)
                                        Text(
                                            text = s.title,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = bubbleText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (s.artist.isNotBlank()) {
                                        Text(
                                            text = s.artist,
                                            fontSize = 11.sp,
                                            color = bubbleMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    if (draftText.isNotBlank()) Spacer(Modifier.height(5.dp))
                                }
                                if (draftText.isNotBlank() || song == null) {
                                    Text(
                                        text = draftText.ifBlank { "Share a thought..." },
                                        fontSize = 13.5.sp,
                                        lineHeight = 17.sp,
                                        color = if (draftText.isBlank()) bubbleMuted else bubbleText,
                                        textAlign = TextAlign.Center,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        Box(
                            modifier = Modifier
                                .padding(start = 24.dp, top = 2.dp)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(bubbleBg),
                        )
                        Box(
                            modifier = Modifier
                                .padding(start = 34.dp, top = 2.dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(bubbleBg),
                        )
                    }
                    Box(modifier = Modifier.offset(y = (-4).dp)) {
                        NoteFace(name = myName, photo = myPhoto, gif = gif, size = 96.dp)
                    }
                }
            }

            // Paged rounded-square color swatches + dot indicators
            androidx.compose.foundation.pager.HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxWidth(),
            ) { pageIndex ->
                val rowColors = pages[pageIndex]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    rowColors.forEach { option ->
                        val selected = option == previewColor
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(13.dp))
                                .border(
                                    width = if (selected) 2.5.dp else 1.dp,
                                    color = if (selected) colors.textPrimary else colors.divider,
                                    shape = RoundedCornerShape(13.dp),
                                )
                                .padding(3.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(option.bg)
                                .clickable(onClickLabel = option.label) { previewColor = option },
                        )
                    }
                }
            }

            if (pages.size > 1) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    repeat(pages.size) { index ->
                        val active = pagerState.currentPage == index
                        Box(
                            modifier = Modifier
                                .size(if (active) 7.dp else 6.dp)
                                .clip(CircleShape)
                                .background(if (active) colors.textPrimary else colors.textMuted.copy(alpha = 0.45f)),
                        )
                    }
                }
            }

            Spacer(Modifier.height(22.dp))

            // Apply primary CTA + Clear secondary text button
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(
                    onClick = { onApply(previewColor) },
                    shape = RoundedCornerShape(14.dp),
                    color = indigo,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "Apply",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                TextButton(
                    onClick = { onApply(NoteColor.PLAIN) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp),
                ) {
                    Text(
                        text = "Clear",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF7B8BFF),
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
        containerColor = colors.groupedBackground,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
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

private data class NoteAudioPlayback(
    val playing: Boolean,
    val resolving: Boolean,
    val failed: Boolean,
    val progress: Float,
    val toggle: () -> Unit,
)

/** Manages live looping clip playback for a Note's attached song (`[startMs, startMs + clipDurationMs]`). */
@Composable
private fun rememberNoteAudioPlayback(song: NoteSong?, paused: Boolean = false): NoteAudioPlayback {
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipMs = song?.clipDurationMs?.toLong()
        ?.takeIf { it >= MIN_CLIP_MS }
        ?.coerceAtMost(MAX_CLIP_MS)
        ?: NOTE_CLIP_MS
    var playing by remember(song?.previewUrl, song?.startMs, clipMs) { mutableStateOf(song != null) }
    var resolving by remember(song?.previewUrl, song?.startMs, clipMs) { mutableStateOf(song != null) }
    var failed by remember(song?.previewUrl, song?.startMs, clipMs) { mutableStateOf(false) }
    var progress by remember(song?.previewUrl, song?.startMs, clipMs) { androidx.compose.runtime.mutableFloatStateOf(0f) }

    val player = remember(song?.previewUrl, song?.startMs, clipMs) {
        if (song != null) buildMusicExoPlayer(context) else null
    }
    androidx.compose.runtime.DisposableEffect(player) {
        onDispose { player?.release() }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
        player?.pause()
        playing = false
    }
    androidx.compose.runtime.LaunchedEffect(player, song?.previewUrl, song?.startMs, clipMs) {
        if (player == null || song == null) return@LaunchedEffect
        resolving = true
        failed = false
        progress = 0f
        val res = OnlineMusicEngine.prepareSongOnPlayer(
            player = player,
            song = song,
            startMs = song.startMs,
            clipDurationMs = clipMs,
            playWhenReady = false,
        )
        resolving = false
        failed = res.isFailure
        val resumed = lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        val shouldPlay = !failed && playing && !paused && resumed
        if (!shouldPlay) {
            if (failed || !resumed) playing = false
            player.pause()
        } else {
            player.playWhenReady = true
        }
    }
    androidx.compose.runtime.LaunchedEffect(player, playing, paused, resolving, failed) {
        if (player != null && !resolving && !failed) {
            val shouldPlay = playing && !paused
            player.playWhenReady = shouldPlay
            if (!shouldPlay) player.pause()
        }
    }
    androidx.compose.runtime.LaunchedEffect(player, playing, paused, resolving, failed, clipMs) {
        if (player == null) return@LaunchedEffect
        while (true) {
            if (!resolving && !failed && playing && !paused) {
                val dur = player.duration.takeIf { it > 0L } ?: clipMs
                progress = (player.currentPosition.coerceAtLeast(0L).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
            }
            kotlinx.coroutines.delay(60)
        }
    }

    return NoteAudioPlayback(
        playing = playing && !paused,
        resolving = resolving,
        failed = failed,
        progress = progress,
        toggle = { if (!resolving && !failed) playing = !playing },
    )
}

/**
 * Instagram-style Own Note Sheet:
 * - Centered circular avatar (no floating bubble overlap)
 * - Centered song row with animated 3-bar equalizer (`||| Song Title · Artist`, tap to pause/play) and/or note text
 * - Subtitle ("Shared with friends · 5m")
 * - Full-width indigo-blue "Leave a new note" button + centered "Delete note" action below.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun OwnNoteSheet(
    myName: String,
    myPhoto: MediaRef?,
    note: com.talkora.core.contracts.StatusNote,
    onLeaveNew: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val audio = rememberNoteAudioPlayback(note.song)
    val cleanText = remember(note.text) { NoteStyle.text(note.text).trim() }
    val hasCustomText = cleanText.isNotEmpty() &&
        !StatusNoteGifOnly(note) &&
        !(note.song != null && cleanText.startsWith("🎵 "))
    val age = remember(note.updatedAt) { note.updatedAt.formatRequestAge() }
    val audienceText = if (note.isCloseFriends) "Shared with Close Friends" else "Shared with friends"
    val buttonBlue = Color(0xFF5B65F5)

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = if (colors.isDark) Color(0xFF1C1E22) else colors.surfaceElevated,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 10.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(colors.textSecondary.copy(alpha = 0.45f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(top = 6.dp, bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            NoteFace(name = myName, photo = myPhoto, gif = note.gif, size = 76.dp)

            Spacer(Modifier.height(16.dp))

            note.song?.let { song ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = audio.toggle)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AnimatedMusicEqualizer(
                        playing = audio.playing && !audio.resolving && !audio.failed,
                        tint = colors.textPrimary,
                        barWidth = 2.6.dp,
                        maxHeight = 14.dp,
                    )
                    Text(
                        text = buildString {
                            append(song.title)
                            if (song.artist.isNotBlank()) {
                                append(" · ")
                                append(song.artist)
                            }
                        },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE),
                    )
                }
            }

            if (hasCustomText) {
                if (note.song != null) Spacer(Modifier.height(6.dp))
                Text(
                    text = cleanText,
                    fontSize = 14.sp,
                    fontWeight = if (note.song == null) FontWeight.SemiBold else FontWeight.Normal,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }

            Spacer(Modifier.height(6.dp))

            Text(
                text = "$audienceText · $age",
                fontSize = 12.sp,
                color = if (note.isCloseFriends) Color(0xFF22C55E) else colors.textSecondary,
                fontWeight = FontWeight.Normal,
            )

            Spacer(Modifier.height(18.dp))

            Surface(
                onClick = onLeaveNew,
                shape = RoundedCornerShape(14.dp),
                color = buttonBlue,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Leave a new note",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                }
            }

            Spacer(Modifier.height(6.dp))

            TextButton(
                onClick = onDelete,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
            ) {
                Text(
                    text = "Delete note",
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (colors.isDark) Color(0xFF7B8BFF) else colors.accent,
                )
            }
        }
    }
}

/**
 * Instagram-style Friend's Note Sheet:
 * - Centered header: `name · 37m`
 * - Row: circular avatar (`74.dp`) + rounded dark speech pill with circular play/stop progress ring and `Song · Artist`
 * - Optional note text centered cleanly below
 * - Bottom reply row: rounded `"Reply to <name>"` pill with inline quick emojis (`✨`, `😂`, `🔥`) or Send + trailing Heart (`♡`) button.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun FriendNoteSheet(
    ownerName: String,
    ownerPhoto: MediaRef?,
    note: com.talkora.core.contracts.StatusNote,
    onSendReply: (String) -> Unit,
    onDismiss: () -> Unit,
    liked: Boolean = false,
    onToggleLike: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val audio = rememberNoteAudioPlayback(note.song)
    var reply by remember(note.userId) { mutableStateOf("") }
    val cleanText = remember(note.text) { NoteStyle.text(note.text).trim() }
    val hasCustomText = cleanText.isNotEmpty() &&
        !StatusNoteGifOnly(note) &&
        !(note.song != null && cleanText.startsWith("🎵 "))
    val age = remember(note.updatedAt) { note.updatedAt.formatRequestAge() }
    val sheetBg = if (colors.isDark) Color(0xFF1C1E22) else colors.surfaceElevated
    val pillBg = if (colors.isDark) Color(0xFF2B2E34) else colors.surfaceSubtle

    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = sheetBg,
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        dragHandle = {
            Box(
                Modifier
                    .padding(top = 10.dp, bottom = 8.dp)
                    .width(38.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(colors.textSecondary.copy(alpha = 0.45f)),
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Centered "name · 37m" header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = ownerName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "· $age",
                    fontSize = 13.sp,
                    color = colors.textSecondary,
                )
                if (note.isCloseFriends) {
                    Icon(
                        TalkoraIcons.Star,
                        contentDescription = "Close Friends",
                        tint = Color(0xFF22C55E),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }

            Spacer(Modifier.height(18.dp))

            // Horizontal row: Avatar on left + rounded speech/music pill on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(78.dp)) {
                    NoteFace(name = ownerName, photo = ownerPhoto, gif = note.gif, size = 74.dp)
                    // Small thought-bubble dot connecting the avatar to the pill
                    if (note.song != null || hasCustomText) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 18.dp, end = 2.dp)
                                .size(11.dp)
                                .clip(CircleShape)
                                .background(pillBg),
                        )
                    }
                }

                if (note.song != null) {
                    val song = note.song!!
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = audio.toggle,
                        shape = RoundedCornerShape(28.dp),
                        color = pillBg,
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            // Circular progress ring + centered stop/play glyph (Instagram style)
                            Box(
                                modifier = Modifier.size(28.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                                    val stroke = 2.dp.toPx()
                                    drawCircle(
                                        color = colors.textSecondary.copy(alpha = 0.35f),
                                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = stroke),
                                    )
                                    if (!audio.resolving && !audio.failed && audio.progress > 0f) {
                                        drawArc(
                                            color = colors.textPrimary,
                                            startAngle = -90f,
                                            sweepAngle = 360f * audio.progress,
                                            useCenter = false,
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                                width = stroke,
                                                cap = androidx.compose.ui.graphics.StrokeCap.Round,
                                            ),
                                        )
                                    }
                                }
                                if (audio.resolving) {
                                    androidx.compose.material3.CircularProgressIndicator(
                                        color = colors.textPrimary,
                                        strokeWidth = 1.6.dp,
                                        modifier = Modifier.size(13.dp),
                                    )
                                } else if (audio.playing) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(colors.textPrimary),
                                    )
                                } else {
                                    Icon(
                                        TalkoraIcons.Play,
                                        contentDescription = "Play song",
                                        tint = colors.textPrimary,
                                        modifier = Modifier
                                            .size(12.dp)
                                            .offset(x = 1.dp),
                                    )
                                }
                            }

                            // Marquee "Title · Artist"
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .basicMarquee(iterations = Int.MAX_VALUE),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = song.title,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                    maxLines = 1,
                                )
                                if (song.artist.isNotBlank()) {
                                    Text(
                                        text = " · ${song.artist}",
                                        fontSize = 13.5.sp,
                                        color = colors.textSecondary,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                } else if (hasCustomText) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = pillBg,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(
                            text = cleanText,
                            fontSize = 13.5.sp,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 15.dp, vertical = 12.dp),
                        )
                    }
                }
            }

            // Note text centered below avatar + song pill when both song AND text exist
            if (note.song != null && hasCustomText) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = cleanText,
                    fontSize = 14.sp,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                )
            }

            Spacer(Modifier.height(18.dp))

            // Bottom Reply Row: ["Reply to <name>"   ✨ 😂 🔥]  ♡
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(26.dp),
                    color = pillBg,
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 16.dp, end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            if (reply.isEmpty()) {
                                Text(
                                    text = "Reply to $ownerName",
                                    fontSize = 13.5.sp,
                                    color = colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = reply,
                                onValueChange = { reply = it.take(500) },
                                textStyle = TextStyle(color = colors.textPrimary, fontSize = 13.5.sp),
                                cursorBrush = SolidColor(colors.accent),
                                singleLine = true,
                                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                    imeAction = androidx.compose.ui.text.input.ImeAction.Send,
                                ),
                                keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                                    onSend = {
                                        if (reply.isNotBlank()) onSendReply(reply.trim())
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (reply.isBlank()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                listOf("✨", "😂", "🔥").forEach { emoji ->
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .clickable { onSendReply(emoji) }
                                            .semantics { contentDescription = "React $emoji" },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(emoji, fontSize = 18.sp)
                                    }
                                }
                            }
                        } else {
                            Surface(
                                onClick = { onSendReply(reply.trim()) },
                                shape = CircleShape,
                                color = colors.accent,
                                modifier = Modifier.size(34.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(TalkoraIcons.Send, contentDescription = "Send reply", tint = Color.White, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }

                // The heart likes the note (no message is sent); it fills red and pops.
                val pop = remember { androidx.compose.animation.core.Animatable(1f) }
                androidx.compose.runtime.LaunchedEffect(liked) {
                    if (liked) {
                        pop.snapTo(0.7f)
                        pop.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.4f, stiffness = 600f))
                    }
                }
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .clickable { onToggleLike() }
                        .semantics { contentDescription = if (liked) "Unlike note" else "Like note" },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (liked) TalkoraIcons.HeartFilled else TalkoraIcons.Heart,
                        contentDescription = null,
                        tint = if (liked) Color(0xFFFF3B5C) else colors.textPrimary,
                        modifier = Modifier.size(26.dp).graphicsLayer { scaleX = pop.value; scaleY = pop.value },
                    )
                }
            }
        }
    }
}
