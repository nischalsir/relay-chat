package com.talkora.ui.stories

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
    hasExistingNote: Boolean = false,
    initialCloseFriends: Boolean,
    initialColor: NoteColor = NoteColor.PLAIN,
    closeFriendsCount: Int,
    onEditCloseFriends: () -> Unit,
    onDismiss: () -> Unit,
    onClear: () -> Unit,
    onShare: (text: String, closeFriendsOnly: Boolean, song: NoteSong?) -> Unit,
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
    val green = Color(0xFF22C55E)
    val canShare = draft.trim().isNotEmpty() || selectedSong != null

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
            // Top bar: Close · "New note" · Share
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                Text(
                    text = "New note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    onClick = {
                        if (closeFriendsOnly && closeFriendsCount == 0) {
                            onEditCloseFriends()
                        } else if (canShare) {
                            onShare(NoteStyle.encode(draft.trim().take(maxNoteChars), noteColor), closeFriendsOnly, selectedSong)
                        }
                    },
                    enabled = canShare,
                    shape = CircleShape,
                    color = if (canShare) (if (closeFriendsOnly) green else colors.accent) else colors.surfaceSubtle,
                ) {
                    Text(
                        text = "Share",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (canShare) Color.White else colors.textSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            // Center visual stage: live thought-bubble right on top of your large circular avatar
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.TopCenter) {
                        Box(Modifier.padding(top = 62.dp)) {
                            TalkoraAvatar(name = myName, photo = myPhoto, size = 108.dp)
                        }
                        Column(horizontalAlignment = Alignment.Start) {
                            val tinted = noteColor != NoteColor.PLAIN
                            Surface(
                                shape = RoundedCornerShape(22.dp),
                                color = if (tinted) noteColor.bg else colors.surfaceElevated,
                                shadowElevation = 6.dp,
                                border = BorderStroke(
                                    width = if (closeFriendsOnly) 1.5.dp else 1.dp,
                                    color = if (closeFriendsOnly) green else colors.divider,
                                ),
                                modifier = Modifier.width(240.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        selectedSong?.let { song ->
                                            Text(
                                                text = "🎵 ${song.title} · ${song.artist}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (tinted) noteColor.text else colors.accent,
                                                maxLines = 1,
                                                modifier = Modifier.padding(bottom = 4.dp).basicMarquee(iterations = Int.MAX_VALUE),
                                            )
                                        }
                                        Box(contentAlignment = Alignment.Center) {
                                            if (draft.isEmpty()) {
                                                Text(
                                                    text = if (selectedSong != null) "Add a thought (optional)…" else "Share a thought…",
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    color = if (tinted) noteColor.text.copy(alpha = 0.7f) else colors.textSecondary,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                            BasicTextField(
                                                value = draft,
                                                onValueChange = { draft = it.replace('\n', ' ').take(maxNoteChars) },
                                                textStyle = TextStyle(
                                                    color = if (tinted) noteColor.text else colors.textPrimary,
                                                    fontSize = 16.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    textAlign = TextAlign.Center,
                                                ),
                                                cursorBrush = SolidColor(if (tinted) noteColor.text else if (closeFriendsOnly) green else colors.accent),
                                                maxLines = 4,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .padding(start = 42.dp)
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(if (tinted) noteColor.bg else colors.surfaceElevated)
                                    .border(1.dp, if (closeFriendsOnly) green else colors.divider, CircleShape),
                            )
                            Box(
                                modifier = Modifier
                                    .padding(start = 54.dp, top = 2.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (tinted) noteColor.bg else colors.surfaceElevated)
                                    .border(1.dp, if (closeFriendsOnly) green else colors.divider, CircleShape),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))
                    NoteColorRow(noteColor) { noteColor = it; draft = draft.take((if (verified.isVerified) 120 else 60) - if (it == NoteColor.PLAIN) 0 else NoteStyle.TAG_LENGTH) }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "${draft.length}/$maxNoteChars · Disappears in 24h",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    if (!verified.isVerified && draft.length >= 48) {
                        Spacer(Modifier.height(6.dp))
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
                                    text = "Unlock 120-char notes with Verified",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF0095F6),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    val chosen = selectedSong
                    if (chosen != null) {
                        NoteMusicCard(
                            song = chosen,
                            autoPlay = true,
                            paused = pickingMusic,
                            onRemove = { selectedSong = null },
                            onClick = { pickingMusic = true },
                        )
                    } else {
                        Surface(
                            onClick = { pickingMusic = true },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            border = BorderStroke(0.75.dp, colors.divider),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("🎵", fontSize = 15.sp)
                                Text("Add music", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                            }
                        }
                    }
                    if (hasExistingNote || initialText.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        TextButton(onClick = onClear) {
                            Text("Leave empty / Delete note", color = colors.destructive, fontWeight = FontWeight.Medium)
                        }
                    }
                }
            }
            if (pickingMusic) {
                MusicPickerSheet(
                    initialSong = selectedSong,
                    onDismiss = { pickingMusic = false },
                    onPick = { picked ->
                        selectedSong = picked
                        pickingMusic = false
                    },
                )
            }

            // Bottom Instagram-style audience bar: Friends vs Close Friends (+ Edit list)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Surface(
                    onClick = { closeFriendsOnly = false },
                    shape = CircleShape,
                    color = if (!closeFriendsOnly) colors.accentSoft else colors.surfaceSubtle,
                    border = if (!closeFriendsOnly) BorderStroke(1.dp, colors.accent) else null,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(TalkoraIcons.Friends, null, tint = if (!closeFriendsOnly) colors.accent else colors.textSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Friends",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (!closeFriendsOnly) colors.accent else colors.textSecondary,
                        )
                    }
                }
                Surface(
                    onClick = {
                        closeFriendsOnly = true
                        if (closeFriendsCount == 0) onEditCloseFriends()
                    },
                    shape = CircleShape,
                    color = if (closeFriendsOnly) green.copy(alpha = 0.16f) else colors.surfaceSubtle,
                    border = if (closeFriendsOnly) BorderStroke(1.dp, green) else null,
                    modifier = Modifier.weight(1f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(TalkoraIcons.Star, null, tint = if (closeFriendsOnly) green else colors.textSecondary, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text(
                            if (closeFriendsCount > 0) "Close Friends ($closeFriendsCount)" else "Close Friends",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = if (closeFriendsOnly) green else colors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Surface(
                    onClick = onEditCloseFriends,
                    shape = CircleShape,
                    color = colors.surfaceSubtle,
                    modifier = Modifier.size(40.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Edit, contentDescription = "Edit Close Friends", tint = colors.textPrimary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}
