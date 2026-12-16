package com.talkora.ui.stories

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Attachment
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ExtrasRepository
import com.talkora.core.contracts.Friend
import com.talkora.core.contracts.FriendRepository
import com.talkora.core.contracts.FriendState
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.NoteSong
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.StatusNote
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRepository
import com.talkora.core.contracts.StoryRing
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.conversation.StoryReplyCodec
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject

@HiltViewModel
class StoriesViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val stories: StoryRepository,
    private val media: MediaRepository,
    private val messages: MessageRepository,
    private val conversations: ConversationRepository,
    private val extras: ExtrasRepository,
    private val friendsRepo: FriendRepository,
    auth: AuthRepository,
    private val profiles: com.talkora.core.contracts.ProfileRepository,
) : ViewModel() {
    private val _myHighlights = MutableStateFlow<List<com.talkora.core.contracts.Highlight>?>(null)
    val myHighlights: StateFlow<List<com.talkora.core.contracts.Highlight>?> = _myHighlights
    private val _highlighting = MutableStateFlow(false)
    val highlighting: StateFlow<Boolean> = _highlighting

    fun loadMyHighlights() {
        val me = me.value ?: return
        viewModelScope.launch {
            (profiles.highlights(me) as? AppResult.Success)?.let { _myHighlights.value = it.value }
        }
    }

    /**
     * Keeps [story] in a highlight: [into] an existing one, or a new one called [newTitle]. A photo or video is
     * copied from this phone. [done] gets what to tell the person.
     */
    fun addToHighlight(story: com.talkora.core.contracts.Story, into: com.talkora.core.contracts.Highlight?, newTitle: String?, done: (String) -> Unit) {
        if (_highlighting.value) return
        _highlighting.value = true
        viewModelScope.launch {
            var createdId: String? = null
            var errorMessage: String? = null
            var succeeded = false
            try {
                val content = story.message.content
                val (kind, attachment, caption) = when (content) {
                    is com.talkora.core.contracts.MessageContent.Image -> Triple(com.talkora.core.contracts.HighlightKind.PHOTO, content.media, StorySongTag.parse(content.caption).caption)
                    is com.talkora.core.contracts.MessageContent.Video -> Triple(com.talkora.core.contracts.HighlightKind.VIDEO, content.media, StorySongTag.parse(content.caption).caption)
                    is com.talkora.core.contracts.MessageContent.Text -> Triple(com.talkora.core.contracts.HighlightKind.TEXT, null, content.text)
                    else -> error("kind")
                }
                var bytes: ByteArray? = null
                var mime: String? = null
                if (attachment != null) {
                    val uri = attachment.localPreview ?: attachment.ref?.let { (media.download(it) as? AppResult.Success)?.value } ?: error("file")
                    bytes = withContext(Dispatchers.IO) { readHighlightBytes(uri) } ?: run {
                        errorMessage = "This story is too large to add to a highlight."
                        error("too_large")
                    }
                    mime = attachment.mimeType
                }
                val id = into?.id ?: when (val made = profiles.createHighlight(newTitle.orEmpty())) {
                    is AppResult.Success -> made.value.also { createdId = it }
                    is AppResult.Failure -> error("create")
                }
                when (profiles.addToHighlight(id, kind, bytes, mime, caption, attachment?.durationMs?.toInt())) {
                    is AppResult.Success -> succeeded = true
                    is AppResult.Failure -> error("add")
                }
            } catch (e: CancellationException) {
                createdId?.let { id ->
                    withContext(NonCancellable) {
                        runCatching { profiles.deleteHighlight(id) }
                    }
                }
                throw e
            } catch (_: Throwable) {
                createdId?.let { id -> runCatching { profiles.deleteHighlight(id) } }
            } finally {
                _highlighting.value = false
            }
            if (succeeded) {
                loadMyHighlights()
                done("Added to your highlight.")
            } else {
                done(errorMessage ?: "That didn't add. Try again.")
            }
        }
    }

    /** Reads [uri] up to [MAX_HIGHLIGHT_MEDIA_BYTES], returning null if it exceeds the safe memory cap. */
    private fun readHighlightBytes(uri: Uri): ByteArray? {
        val declaredSize = runCatching {
            appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length }
        }.getOrNull() ?: -1L
        if (declaredSize > MAX_HIGHLIGHT_MEDIA_BYTES) return null
        val input = appContext.contentResolver.openInputStream(uri) ?: error("file")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > MAX_HIGHLIGHT_MEDIA_BYTES) return null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    val rings: StateFlow<List<StoryRing>> = stories.observe()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val me: StateFlow<UserId?> = auth.session.map { (it as? SessionState.Ready)?.userId }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val notes: StateFlow<Map<UserId, StatusNote>> = extras.notes
    private val pendingCloseFriends = MutableStateFlow<Map<UserId, Pair<Long, Boolean>>>(emptyMap())
    private val closeFriendRevision = AtomicLong(0L)
    val closeFriends: StateFlow<Set<UserId>> = combine(extras.closeFriends, pendingCloseFriends) { server, pending ->
        buildSet {
            addAll(server)
            pending.forEach { (id, entry) -> if (entry.second) add(id) else remove(id) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    val friendsLoaded: StateFlow<Boolean> = friendsRepo.observe()
        .map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val allFriends: StateFlow<List<Friend>> = friendsRepo.observe()
        .map { list -> list.orEmpty().filter { it.state == FriendState.FRIEND } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var posting by mutableStateOf(false)
        private set
    var message by mutableStateOf<String?>(null)

    /** Optimistic local heart state so tapping Like on a story fills solid red on frame 1 without waiting on network. */
    val optimisticLikes = mutableStateMapOf<MessageId, Boolean>()

    init {
        viewModelScope.launch {
            auth.session.map { (it as? SessionState.Ready)?.userId }.distinctUntilChanged().collect {
                optimisticLikes.clear()
                pendingCloseFriends.value = emptyMap()
                message = null
            }
        }
    }

    /**
     * Runs each time the notes strip appears (every tab switch), so it asks only for notes, which change as friends
     * post them. The friends list loads once per start and again when the server says it changed; close friends
     * once per app run for each account, and again when their editor opens.
     */
    fun refreshExtras() {
        viewModelScope.launch { extras.refreshNotes() }
        val user = me.value?.value ?: return
        if (closeFriendsAsked.claim(user)) {
            viewModelScope.launch {
                if (extras.refreshCloseFriends() !is AppResult.Success) closeFriendsAsked.release(user)
            }
        }
    }

    fun refreshCloseFriendsList() {
        viewModelScope.launch { friendsRepo.refresh() }
        viewModelScope.launch { extras.refreshCloseFriends() }
    }

    fun saveNote(text: String?, closeFriendsOnly: Boolean = false, song: NoteSong? = null, gif: com.talkora.core.contracts.NoteGif? = null) {
        viewModelScope.launch {
            // Done quietly: the note itself shows on the strip. Only a problem is said.
            val res = extras.setStatusNote(text, closeFriendsOnly, song, gif)
            if (res is AppResult.Failure) message = res.error.toUserMessage()
        }
    }

    fun toggleCloseFriend(friendId: UserId, close: Boolean) {
        val token = closeFriendRevision.incrementAndGet()
        pendingCloseFriends.update { it + (friendId to (token to close)) }
        viewModelScope.launch {
            val res = extras.setCloseFriend(friendId, close)
            pendingCloseFriends.update { map ->
                if (map[friendId]?.first == token) map - friendId else map
            }
            if (res is AppResult.Failure) {
                message = res.error.toUserMessage()
            }
        }
    }

    /** A heart on a friend's note: a like, never a message. */
    fun toggleNoteLike(owner: UserId) {
        val liked = extras.notes.value[owner]?.likedByMe == true
        viewModelScope.launch {
            val res = extras.setNoteLike(owner, !liked)
            if (res is AppResult.Failure) message = res.error.toUserMessage()
        }
    }

    fun replyToNote(owner: UserId, note: StatusNote, reply: String, onDone: (String?) -> Unit) {
        val clean = reply.trim()
        if (clean.isEmpty()) return onDone(null)
        viewModelScope.launch {
            val dm = when (val opened = conversations.openDirect(owner)) {
                is AppResult.Success -> opened.value
                is AppResult.Failure -> {
                    val err = opened.error.toUserMessage()
                    message = err
                    return@launch onDone(err)
                }
            }
            // The note itself (its words and song) shows above the reply, like a story reply.
            val noteText = NoteStyle.text(note.text).takeUnless { note.song != null && it.startsWith("🎵 ") }.orEmpty()
            val body = StoryReplyCodec.encodeNoteReply(noteText, note.song?.title, note.song?.artist, clean)
            when (val sent = messages.sendText(dm, body)) {
                is AppResult.Success -> onDone(null)
                is AppResult.Failure -> {
                    val err = sent.error.toUserMessage()
                    message = err
                    onDone(err)
                }
            }
        }
    }

    /** The upload goes on in the background, and the notification tells how it goes; only a failure to start is said here. */
    private fun posted(r: AppResult<Unit>) {
        if (r is AppResult.Failure) message = r.error.toUserMessage()
        posting = false
    }

    fun newFile(kind: MessageKind): Uri = media.createCaptureUri(kind)

    fun post(
        uri: Uri,
        video: Boolean,
        closeFriends: Boolean = false,
        song: com.talkora.core.contracts.NoteSong? = null,
        mentions: List<Friend> = emptyList(),
    ) {
        if (posting) return
        posting = true
        // The song's name rides in the caption so friends see it under my name (the audio is in the video).
        val caption = song?.let { StorySongTag.encode("", it.title, it.artist) }.orEmpty()
        viewModelScope.launch {
            val result = stories.post(OutgoingMedia(uri, if (video) MessageKind.VIDEO else MessageKind.IMAGE, caption = caption), closeFriends)
            posted(result)
            if (result is AppResult.Success) tellMentioned(mentions, closeFriends, uri, video)
        }
    }

    /** Each friend @mentioned on the story gets a message, like Instagram. Only people who can see the story. */
    private suspend fun tellMentioned(mentions: List<Friend>, closeFriends: Boolean, story: Uri, video: Boolean) {
        val audience = if (closeFriends) this.closeFriends.value else null
        val told = mentions.filter { audience == null || it.user in audience }
        if (told.isEmpty()) return
        // The story's own picture goes with the message, so they see what they were tagged in.
        val thumb = thumbFrom(listOf(story), video)
        try {
            for (friend in told) {
                val chat = (conversations.openDirect(friend.user) as? AppResult.Success)?.value ?: continue
                val sent = thumb?.let {
                    messages.sendMedia(
                        chat,
                        listOf(OutgoingMedia(Uri.fromFile(it), MessageKind.IMAGE, caption = StoryReplyCodec.encodeMention(video, friend.username))),
                    )
                }
                if (sent !is AppResult.Success) messages.sendText(chat, storyMentionMessage(friend.username))
            }
        } finally {
            thumb?.delete()
        }
    }

    fun seen(ring: StoryRing, story: Story) {
        if (ring.mine) return
        viewModelScope.launch {
            if (!story.seen) stories.markSeen(ring, story.message.id) else stories.markReplay(story.message.id)
        }
    }

    fun react(ring: StoryRing, story: Story, emoji: String?, onResult: (String?) -> Unit = {}) {
        val conv = story.conversation ?: ring.conversation
        optimisticLikes[story.message.id] = emoji != null
        viewModelScope.launch {
            when (val res = messages.react(conv, story.message.id, emoji)) {
                is AppResult.Success -> onResult(null)
                is AppResult.Failure -> {
                    optimisticLikes.remove(story.message.id)
                    val err = res.error.toUserMessage()
                    message = err
                    onResult(err)
                }
            }
        }
    }

    private suspend fun prepareStoryReplyThumb(att: Attachment, isVideo: Boolean): File? {
        if (isVideo) {
            // Preview first; if it is only black, open the video itself for a real frame.
            val quick = buildList {
                att.localPreview?.let(::add)
                att.thumbnail?.let { (media.download(it) as? AppResult.Success)?.value?.let(::add) }
            }
            thumbFrom(quick, isVideo = true, allowBlack = false)?.let { return it }
            val full = att.ref?.let { (media.download(it) as? AppResult.Success)?.value }
            return thumbFrom(listOfNotNull(full), isVideo = true) ?: thumbFrom(quick, isVideo = true)
        }
        val candidates = buildList {
            if (!isVideo && att.localPreview != null) add(att.localPreview!!)
            att.thumbnail?.let { (media.download(it) as? AppResult.Success)?.value?.let(::add) }
            // For videos, avoid downloading up to 50 MB of video if a thumbnail or local preview already exists.
            if (!isVideo || isEmpty()) {
                att.ref?.let { (media.download(it) as? AppResult.Success)?.value?.let(::add) }
            }
            if (isVideo && att.localPreview != null) add(att.localPreview!!)
        }
        return thumbFrom(candidates, isVideo)
    }

    /** True when a picture is almost all black (a blank first video frame). */
    private fun nearlyBlack(bmp: Bitmap): Boolean {
        val stepX = maxOf(1, bmp.width / 12)
        val stepY = maxOf(1, bmp.height / 12)
        var total = 0L
        var count = 0
        var y = stepY / 2
        while (y < bmp.height) {
            var x = stepX / 2
            while (x < bmp.width) {
                val c = bmp.getPixel(x, y)
                total += ((c shr 16 and 0xFF) + (c shr 8 and 0xFF) + (c and 0xFF)) / 3
                count++
                x += stepX
            }
            y += stepY
        }
        return count > 0 && total / count < 12
    }

    /** A small JPEG of the first picture (or video frame) that opens, for a story reply or mention. */
    private suspend fun thumbFrom(candidates: List<Uri>, isVideo: Boolean, allowBlack: Boolean = true): File? {
        if (candidates.isEmpty()) return null
        return withContext(Dispatchers.IO) {
            for ((index, src) in candidates.withIndex()) {
                val bmp = runCatching {
                    appContext.contentResolver.openInputStream(src)?.use {
                        BitmapFactory.decodeStream(it)
                    }
                }.getOrNull() ?: if (isVideo) {
                    runCatching {
                        val retriever = MediaMetadataRetriever()
                        try {
                            retriever.setDataSource(appContext, src)
                            // The first frame is often black: take one about a second in.
                            retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                ?: retriever.getFrameAtTime(0)
                        } finally {
                            retriever.release()
                        }
                    }.getOrNull()
                } else null
                if (bmp != null && (index < candidates.lastIndex || !allowBlack) && nearlyBlack(bmp)) {
                    bmp.recycle()
                    continue
                }
                if (bmp != null) {
                    val maxSide = 480
                    val scaled = if (bmp.width > maxSide || bmp.height > maxSide) {
                        val s = maxSide.toFloat() / maxOf(bmp.width, bmp.height).toFloat()
                        Bitmap.createScaledBitmap(
                            bmp,
                            (bmp.width * s).toInt().coerceAtLeast(1),
                            (bmp.height * s).toInt().coerceAtLeast(1),
                            true,
                        ).also { if (it !== bmp) bmp.recycle() }
                    } else bmp
                    val dir = File(appContext.cacheDir, "story_reply_tmp").apply { mkdirs() }
                    val outFile = File(dir, "story_reply_${UUID.randomUUID()}.jpg")
                    val ok = runCatching {
                        outFile.outputStream().use { out ->
                            scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
                        }
                    }.getOrDefault(false)
                    scaled.recycle()
                    if (ok && outFile.length() > 0L) return@withContext outFile
                    outFile.delete()
                }
            }
            null
        }
    }

    fun reply(ring: StoryRing, story: Story, text: String, onResult: (String?) -> Unit) {
        val clean = text.trim()
        if (clean.isEmpty()) return onResult(null)
        viewModelScope.launch {
            val dm = when (val opened = conversations.openDirect(ring.owner)) {
                is AppResult.Success -> opened.value
                is AppResult.Failure -> {
                    val err = opened.error.toUserMessage()
                    message = err
                    return@launch onResult(err)
                }
            }
            val content = story.message.content
            val mediaAttach = when (content) {
                is MessageContent.Image -> content.media to false
                is MessageContent.Video -> content.media to true
                else -> null
            }
            if (mediaAttach != null) {
                val (att, isVideo) = mediaAttach
                val thumbFile = prepareStoryReplyThumb(att, isVideo)
                if (thumbFile != null) {
                    val caption = StoryReplyCodec.encodeMediaReply(isVideo, clean)
                    val sent = try {
                        messages.sendMedia(dm, listOf(OutgoingMedia(Uri.fromFile(thumbFile), MessageKind.IMAGE, caption = caption)))
                    } finally {
                        thumbFile.delete()
                    }
                    return@launch when (sent) {
                        is AppResult.Success -> onResult(null)
                        is AppResult.Failure -> {
                            val err = sent.error.toUserMessage()
                            message = err
                            onResult(err)
                        }
                    }
                }
            }
            val snippet = (content as? MessageContent.Text)?.text?.takeIf { it.isNotBlank() }
                ?: if (content is MessageContent.Video) "Video story" else "Photo story"
            val body = StoryReplyCodec.encodeTextReply(snippet, clean)
            when (val sent = messages.sendText(dm, body)) {
                is AppResult.Success -> onResult(null)
                is AppResult.Failure -> {
                    val err = sent.error.toUserMessage()
                    message = err
                    onResult(err)
                }
            }
        }
    }

    fun delete(story: Story, onResult: (String?) -> Unit = {}) = viewModelScope.launch {
        when (val res = stories.delete(story.message.id)) {
            is AppResult.Success -> onResult(null)
            is AppResult.Failure -> {
                val err = res.error.toUserMessage()
                message = err
                onResult(err)
            }
        }
    }

    suspend fun viewers(story: Story): List<Receipt>? = (stories.viewers(story.message.id) as? AppResult.Success)?.value

    /** Verified only: friends who rewatched this story of mine, and how many extra times. */
    suspend fun replays(story: Story): Map<UserId, Int> =
        (stories.replays(story.message.id) as? AppResult.Success)?.value.orEmpty()

    suspend fun video(ref: MediaRef): Uri? = (media.download(ref) as? AppResult.Success)?.value

    private companion object {
        const val MAX_HIGHLIGHT_MEDIA_BYTES = 25 * 1024 * 1024L
    }
}

/** Who won't see a story, and what they need to do. */
internal fun notShownText(names: List<String>): String {
    val who = when (names.size) {
        1 -> names[0]
        2 -> "${names[0]} and ${names[1]}"
        else -> "${names[0]}, ${names[1]} and ${names.size - 2} more"
    }
    return "$who can't see it until they update Relay and sign in."
}

/** Close friends are asked for once per app run for each account, not every time the notes strip appears. */
private val closeFriendsAsked = OncePerAccount()

/** Lets one ask per account through; a failed ask is released so the next one tries again. */
internal class OncePerAccount {
    private val asked = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    fun claim(user: String): Boolean = asked.add(user)
    fun release(user: String) { asked.remove(user) }
}
