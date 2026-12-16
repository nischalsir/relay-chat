package com.talkora.ui.conversation

import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.ActiveConversation
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AuthRepository
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MediaRepository
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.MessagePage
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.OpenedOnce
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.Presence
import com.talkora.core.contracts.PresenceRepository
import com.talkora.core.contracts.Profile
import com.talkora.core.contracts.ProfileRepository
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VoicePlayer
import com.talkora.core.contracts.VoiceRecorder
import com.talkora.ui.components.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject

/** Carries a photo from the camera on the chat list into the chat chosen for it. */
/** For places without a store (tests). */
object NoDrafts : com.talkora.core.contracts.Drafts {
    override val all = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<ConversationId, com.talkora.core.contracts.Draft>())
    override fun setText(id: ConversationId, text: String) {}
    override fun setVoice(id: ConversationId, voice: com.talkora.core.contracts.VoiceRecording?) {}
}

object NoPrivacyLocks : com.talkora.core.contracts.PrivacyLocks {
    override val app = MutableStateFlow(com.talkora.core.contracts.AppLockSetting(false, 0))
    override val chats = MutableStateFlow(emptySet<String>())
    override fun setApp(setting: com.talkora.core.contracts.AppLockSetting) {}
    override fun setChatLocked(id: ConversationId, locked: Boolean) {}
}

object SharedPhoto {
    private var waiting: Triple<ConversationId, Uri, MessageKind>? = null

    fun give(id: ConversationId, media: Uri, kind: MessageKind) {
        waiting = Triple(id, media, kind)
    }

    fun take(id: ConversationId): Pair<Uri, MessageKind>? =
        waiting?.takeIf { it.first == id }?.let { it.second to it.third }?.also { waiting = null }
}

data class PendingMediaDraft(
    val uri: Uri,
    val kind: MessageKind,
    val label: String,
)

data class ConversationUiState(
    val conversationId: ConversationId,
    /** False until the chat has been read from the phone. */
    val loaded: Boolean = false,
    val myUserId: UserId? = null,
    val myProfile: Profile? = null,
    val summary: ConversationSummary? = null,
    val peerProfile: Profile? = null,
    val groupMembers: List<Profile> = emptyList(),
    val peerPresence: Presence = Presence.Hidden,
    val typingUsers: List<UserId> = emptyList(),
    val page: MessagePage = MessagePage(emptyList(), hasMore = false, loadingMore = false, error = null),
    val allConversations: List<ConversationSummary> = emptyList(),
    val gallery: List<Message> = emptyList(),
    /** Text messages with a web address, newest first, for the details page. */
    val sharedLinks: List<Message> = emptyList(),
    /** Documents shared in the chat, newest first. */
    val sharedFiles: List<Message> = emptyList(),
    val isBlocked: Boolean = false,
    val recorderState: RecorderState = RecorderState.Idle,
    val playbackState: PlaybackState = PlaybackState(null, false, false, 0, 0, 1f, null),
    val draftText: String = "",
    val replyingTo: Message? = null,
    val editingMessage: Message? = null,
    val selectedMessageIds: Set<MessageId> = emptySet(),
    val pendingMedia: List<PendingMediaDraft> = emptyList(),
    /** Being fetched to be looked at once. */
    val openingOnce: Boolean = false,
    val viewingMessage: Message? = null,
    val openedOnce: OpenedOnce? = null,
    /** The once-only voice message playing in its bubble. */
    val onceVoiceId: MessageId? = null,
    val forwardingMessage: Message? = null,
    val showAttachmentBar: Boolean = true,
    val snackbarMessage: String? = null,
    val error: String? = null,
    val linkPreview: com.talkora.core.contracts.LinkPreview? = null,
    val linkPreviewLoading: Boolean = false,
    val locating: Boolean = false,
    val pendingPlace: com.talkora.core.contracts.Place? = null,
    val translations: Map<MessageId, TranslationResult> = emptyMap(),
    val translatingIds: Set<MessageId> = emptySet(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ConversationViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val authRepository: AuthRepository,
    private val conversationRepository: ConversationRepository,
    private val messageRepository: MessageRepository,
    private val profileRepository: ProfileRepository,
    private val presenceRepository: PresenceRepository,
    private val activeConversation: ActiveConversation,
    private val mediaRepository: MediaRepository,
    private val voiceRecorder: VoiceRecorder,
    private val voicePlayer: VoicePlayer,
    private val callManager: CallManager,
    private val linkPreviews: com.talkora.core.contracts.LinkPreviews,
    private val deviceLocation: com.talkora.core.contracts.DeviceLocation,
    private val drafts: com.talkora.core.contracts.Drafts = NoDrafts,
    private val locks: com.talkora.core.contracts.PrivacyLocks = NoPrivacyLocks,
    private val groupCalls: com.talkora.core.contracts.GroupCallManager = com.talkora.core.contracts.GroupCallManager.None,
    private val liveLocations: com.talkora.core.contracts.LiveLocations = NoLiveLocations,
) : ViewModel() {

    private val instanceToken = Any()
    private val reactionSeq = java.util.concurrent.atomic.AtomicLong(0L)

    val conversationId: ConversationId = ConversationId(
        checkNotNull(savedStateHandle.get<String>("conversationId")) { "conversationId required" },
    )

    private val localState = MutableStateFlow(LocalConversationState())

    private data class OptimisticReaction(
        val token: Long,
        val reactions: Map<String, List<UserId>>,
    )

    private data class LocalConversationState(
        val linkPreview: com.talkora.core.contracts.LinkPreview? = null,
        val linkPreviewSourceUrl: String? = null,
        val linkPreviewLoading: Boolean = false,
        val dismissedLink: String? = null,
        val resolvedPreviews: Map<String, com.talkora.core.contracts.LinkPreview> = emptyMap(),
        val locating: Boolean = false,
        val pendingPlace: com.talkora.core.contracts.Place? = null,
        val draftText: String = "",
        val replyingTo: Message? = null,
        val editingMessage: Message? = null,
        val selectedIds: Set<MessageId> = emptySet(),
        val pendingMedia: List<PendingMediaDraft> = emptyList(),
        val openingOnce: Boolean = false,
        val viewingMessage: Message? = null,
        val openedOnce: OpenedOnce? = null,
        val onceVoiceId: MessageId? = null,
        val forwardingMessage: Message? = null,
        val showAttachmentBar: Boolean = true,
        val snackbar: String? = null,
        val error: String? = null,
        val optimisticReactions: Map<MessageId, OptimisticReaction> = emptyMap(),
        val translations: Map<MessageId, TranslationResult> = emptyMap(),
        val translatingIds: Set<MessageId> = emptySet(),
    )

    private val summaryFlow = conversationRepository.observe(conversationId)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    private val peerProfileFlow = summaryFlow
        .map { it?.otherUser }
        .distinctUntilChanged()
        .flatMapLatest { peerId ->
            if (peerId != null) profileRepository.observe(peerId) else flowOf(null)
        }

    private val peerPresenceFlow = summaryFlow
        .map { it?.otherUser }
        .distinctUntilChanged()
        .flatMapLatest { peerId ->
            if (peerId != null) presenceRepository.observe(peerId) else flowOf(Presence.Hidden)
        }

    private val groupMembersFlow = summaryFlow
        .map { it?.group?.members.orEmpty().distinct().sortedBy { u -> u.value } }
        .distinctUntilChanged()
        .flatMapLatest { ids ->
            if (ids.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(ids.map { uid -> profileRepository.observe(uid) }) { arr ->
                    arr.filterNotNull()
                }
            }
        }

    // Lazily observe inbox only while the Forward sheet is open so messages in other chats never recompose this screen.
    private val forwardInboxFlow = localState
        .map { it.forwardingMessage != null }
        .distinctUntilChanged()
        .flatMapLatest { open ->
            if (open) {
                combine(
                    conversationRepository.observeInbox(archived = false),
                    locks.chats,
                    com.talkora.core.contracts.AppLockState.chatsOpen,
                ) { inbox, locked, chatsOpen ->
                    if (chatsOpen) inbox else inbox.filterNot { it.id.value in locked }
                }
            } else {
                flowOf(emptyList())
            }
        }

    init {
        activeOwner.set(instanceToken)
        activeConversation.set(conversationId)
        // A photo taken from the chat list, on its way to this chat.
        SharedPhoto.take(conversationId)?.let { (uri, kind) -> stageMedia(uri, kind, "") }
        // What was left unsent here last time.
        drafts.all.value[conversationId]?.let { draft ->
            if (draft.text.isNotBlank()) localState.update { it.copy(draftText = draft.text) }
            draft.voice?.let {
                if (voiceRecorder.state.value is RecorderState.Idle) {
                    voiceRecorderOwner.set(instanceToken)
                    voiceRecorder.restore(it)
                }
            }
        }
        // Something shared into Relay from another app (Files, Gallery and others), picked for this chat.
        viewModelScope.launch {
            com.talkora.ui.share.IncomingShares.picked.collect {
                val share = com.talkora.ui.share.IncomingShares.take(conversationId) ?: return@collect
                if (share.media.isNotEmpty()) stageAll(share.media)
                share.text?.let { text -> localState.update { it.copy(draftText = text) } }
            }
        }
        viewModelScope.launch {
            localState.map { it.draftText }.distinctUntilChanged().collect { drafts.setText(conversationId, it) }
        }
        // Voice messages in a row: when one played to its end, the next one in the chat plays by itself.
        viewModelScope.launch {
            voicePlayer.state.collect { s ->
                val done = s.messageId ?: return@collect
                if (!s.finished || done == lastFinishedVoice) return@collect
                if (voicePlayerOwner.get() !== instanceToken || done == localState.value.onceVoiceId) return@collect
                lastFinishedVoice = done
                nextVoiceAfter(done)?.let { (id, ref) -> voicePlayer.play(id, ref) }
            }
        }
        // A once-only voice message is gone when it has played through, or when something else plays.
        viewModelScope.launch {
            voicePlayer.state.collect { s ->
                val id = localState.value.onceVoiceId ?: return@collect
                if ((s.messageId == id && s.finished) || (s.messageId != null && s.messageId != id)) closeOnce()
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        localState.value.openedOnce?.let(messageRepository::closeOnce)
        if (activeOwner.compareAndSet(instanceToken, null)) {
            activeConversation.set(null)
        }
        presenceRepository.setTyping(conversationId, false)
        if (voicePlayerOwner.compareAndSet(instanceToken, null)) {
            voicePlayer.stop()
        }
        drafts.setText(conversationId, localState.value.draftText)
        // A voice message being recorded is kept as a draft without blocking the main thread onCleared().
        if (voiceRecorderOwner.compareAndSet(instanceToken, null)) {
            if (voiceRecorder.state.value is RecorderState.Recording) {
                val convId = conversationId
                val rec = voiceRecorder
                val draftStore = drafts
                cleanupScope.launch {
                    val stopped = rec.stop()
                    val recorded = (stopped as? AppResult.Success)?.value
                        ?: (rec.state.value as? RecorderState.Recorded)?.recording
                    if (recorded != null) {
                        draftStore.setVoice(convId, recorded)
                        rec.handOff()
                    }
                }
            } else {
                (voiceRecorder.state.value as? RecorderState.Recorded)?.let {
                    drafts.setVoice(conversationId, it.recording)
                    voiceRecorder.handOff()
                }
            }
        }
    }

    private val coreDataFlow = combine(
        authRepository.session,
        profileRepository.observeMe(),
        summaryFlow,
        peerProfileFlow,
        peerPresenceFlow,
        groupMembersFlow,
    ) { values ->
        val session = values[0] as SessionState
        val me = values[1] as Profile?
        val summary = values[2] as ConversationSummary?
        val peer = values[3] as Profile?
        val presence = values[4] as Presence
        @Suppress("UNCHECKED_CAST")
        val members = values[5] as List<Profile>
        CoreBundle(
            myUserId = (session as? SessionState.Ready)?.userId ?: me?.id,
            myProfile = me,
            summary = summary,
            peerProfile = peer,
            groupMembers = members,
            peerPresence = presence,
        )
    }

    private val threadDataFlow = combine(
        messageRepository.observe(conversationId),
        presenceRepository.observeTyping(conversationId),
        forwardInboxFlow,
        combine(
            messageRepository.observeGallery(conversationId),
            messageRepository.observeSharedLinks(conversationId),
            messageRepository.observeSharedFiles(conversationId),
        ) { gallery, links, files -> SharedBundle(gallery, links, files) },
        profileRepository.observeBlocked(),
    ) { page, typing, inbox, shared, blocked ->
        ThreadBundle(page, typing, inbox, shared.gallery, shared.links, shared.files, blocked.map { it.id }.toSet())
    }

    val uiState: StateFlow<ConversationUiState> = combine(
        coreDataFlow,
        threadDataFlow,
        voiceRecorder.state,
        voicePlayer.state,
        localState,
    ) { core, thread, recorder, playback, local ->
        val peerId = core.summary?.otherUser
        val mergedPage = if (local.optimisticReactions.isEmpty() && local.resolvedPreviews.isEmpty()) {
            thread.page
        } else {
            thread.page.copy(
                messages = thread.page.messages.map { m ->
                    val reactionOverride = local.optimisticReactions[m.id]?.reactions
                    val fallbackPreview = if (m.preview == null && m.content is MessageContent.Text) {
                        extractPreviewUrl(MessageEffect.strip((m.content as MessageContent.Text).text))
                            ?.let { url -> local.resolvedPreviews[url] }
                    } else {
                        null
                    }
                    when {
                        reactionOverride != null && fallbackPreview != null ->
                            m.copy(reactions = reactionOverride, preview = fallbackPreview)
                        reactionOverride != null -> m.copy(reactions = reactionOverride)
                        fallbackPreview != null -> m.copy(preview = fallbackPreview)
                        else -> m
                    }
                },
            )
        }
        ConversationUiState(
            conversationId = conversationId,
            loaded = true,
            myUserId = core.myUserId,
            myProfile = core.myProfile,
            summary = core.summary,
            peerProfile = core.peerProfile,
            groupMembers = core.groupMembers.filterNot { it.id == core.myUserId },
            peerPresence = core.peerPresence,
            typingUsers = thread.typing,
            page = mergedPage,
            allConversations = thread.inbox,
            gallery = thread.gallery,
            sharedLinks = thread.sharedLinks,
            sharedFiles = thread.sharedFiles,
            isBlocked = peerId != null && peerId in thread.blockedIds,
            recorderState = recorder,
            playbackState = playback,
            draftText = local.draftText,
            linkPreview = local.linkPreview,
            linkPreviewLoading = local.linkPreviewLoading,
            locating = local.locating,
            pendingPlace = local.pendingPlace,
            replyingTo = local.replyingTo,
            editingMessage = local.editingMessage,
            selectedMessageIds = local.selectedIds,
            pendingMedia = local.pendingMedia,
            viewingMessage = local.viewingMessage,
            openedOnce = local.openedOnce,
            onceVoiceId = local.onceVoiceId,
            openingOnce = local.openingOnce,
            forwardingMessage = local.forwardingMessage,
            showAttachmentBar = local.showAttachmentBar,
            snackbarMessage = local.snackbar,
            error = local.error ?: thread.page.error?.toUserMessage(),
            translations = local.translations,
            translatingIds = local.translatingIds,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConversationUiState(conversationId = conversationId),
    )

    private data class CoreBundle(
        val myUserId: UserId?,
        val myProfile: Profile?,
        val summary: ConversationSummary?,
        val peerProfile: Profile?,
        val groupMembers: List<Profile>,
        val peerPresence: Presence,
    )

    private data class ThreadBundle(
        val page: MessagePage,
        val typing: List<UserId>,
        val inbox: List<ConversationSummary>,
        val gallery: List<Message>,
        val sharedLinks: List<Message>,
        val sharedFiles: List<Message>,
        val blockedIds: Set<UserId>,
    )

    private data class SharedBundle(
        val gallery: List<Message>,
        val links: List<Message>,
        val files: List<Message>,
    )

    fun onDraftChange(text: String) {
        localState.update { it.copy(draftText = text) }
        presenceRepository.setTyping(conversationId, text.isNotBlank())
        lookForLink(text)
    }

    private var previewJob: kotlinx.coroutines.Job? = null
    private val requestedFallbackUrls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    init {
        // Lazily resolve link previews for existing/received text messages that arrived without one.
        viewModelScope.launch {
            messageRepository.observe(conversationId).collect { page ->
                val urlsToFetch = page.messages
                    .asReversed()
                    .asSequence()
                    .filter { it.preview == null && it.content is MessageContent.Text }
                    .mapNotNull { m -> extractPreviewUrl(MessageEffect.strip((m.content as MessageContent.Text).text)) }
                    .distinct()
                    .filter { requestedFallbackUrls.add(it) }
                    .take(12)
                    .toList()
                urlsToFetch.forEach { url ->
                    launch {
                        val found = runCatching { linkPreviews.fetch(url) }.getOrNull() ?: return@launch
                        localState.update { cur ->
                            cur.copy(resolvedPreviews = cur.resolvedPreviews + (url to found))
                        }
                    }
                }
            }
        }
    }

    /** The first web address in what is being typed gets a preview, after a short pause. */
    private fun lookForLink(text: String) {
        val url = extractDraftHttpsUrl(text)
        val shown = localState.value.linkPreview
        if (url == null) {
            previewJob?.cancel()
            if (shown != null || localState.value.linkPreviewLoading) {
                localState.update { it.copy(linkPreview = null, linkPreviewSourceUrl = null, linkPreviewLoading = false) }
            }
            return
        }
        if (url == localState.value.linkPreviewSourceUrl || url == shown?.url || url == localState.value.dismissedLink) return
        previewJob?.cancel()
        localState.update { it.copy(linkPreviewLoading = true) }
        previewJob = viewModelScope.launch {
            kotlinx.coroutines.delay(300)
            val found = runCatching { linkPreviews.fetch(url) }.getOrNull()
            if (extractDraftHttpsUrl(localState.value.draftText) == url) {
                localState.update {
                    it.copy(
                        linkPreview = found,
                        linkPreviewSourceUrl = if (found != null) url else null,
                        linkPreviewLoading = false,
                    )
                }
            } else {
                localState.update { it.copy(linkPreviewLoading = false) }
            }
        }
    }

    fun dismissLinkPreview() {
        previewJob?.cancel()
        val activeUrl = localState.value.linkPreviewSourceUrl
            ?: extractDraftHttpsUrl(localState.value.draftText)
            ?: localState.value.linkPreview?.url
        localState.update {
            it.copy(dismissedLink = activeUrl, linkPreview = null, linkPreviewSourceUrl = null, linkPreviewLoading = false)
        }
    }

    private var locateJob: kotlinx.coroutines.Job? = null

    fun locate() {
        if (localState.value.locating) return
        localState.update { it.copy(locating = true) }
        locateJob = viewModelScope.launch {
            try {
                when (val found = deviceLocation.current()) {
                    is AppResult.Success -> localState.update { it.copy(locating = false, pendingPlace = found.value, error = null) }
                    is AppResult.Failure -> localState.update {
                        it.copy(
                            locating = false,
                            error = if ((found.error as? com.talkora.core.contracts.AppError.InvalidInput)?.field == "locationOff") "Turn on location in your phone's settings first."
                            else if (found.error is com.talkora.core.contracts.AppError.Offline) "Your phone could not find where you are. Try near a window or outside."
                            else found.error.toUserMessage(),
                        )
                    }
                }
            } finally {
                locateJob = null
            }
        }
    }

    fun cancelLocate() {
        locateJob?.cancel()
        locateJob = null
        localState.update { it.copy(locating = false) }
    }

    fun cancelPlace() = localState.update { it.copy(pendingPlace = null) }

    fun sendPoll(question: String, options: List<String>) {
        val encoded = RelayPoll.encode(question, options)
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(replyingTo = null) }
        viewModelScope.launch {
            val res = messageRepository.sendText(conversationId, encoded, replyTo = replyId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun sendPlace() {
        val place = localState.value.pendingPlace ?: return
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(pendingPlace = null, replyingTo = null) }
        viewModelScope.launch {
            val res = messageRepository.sendLocation(conversationId, place, replyId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    /** Where each live location in this chat is now. */
    val livePositions: StateFlow<Map<MessageId, com.talkora.core.contracts.LivePosition>> by lazy {
        liveLocations.positions(conversationId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    }

    /** The live locations this phone is sending. */
    val liveSharing: StateFlow<Set<MessageId>> get() = liveLocations.sharing

    fun sendLivePlace(minutes: Int) {
        val place = localState.value.pendingPlace ?: return
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(pendingPlace = null, replyingTo = null) }
        viewModelScope.launch {
            val res = liveLocations.start(conversationId, place, minutes, replyId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun stopLive(message: MessageId) {
        viewModelScope.launch {
            val res = liveLocations.stop(message)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun clearChat(remove: Boolean, done: () -> Unit) {
        viewModelScope.launch {
            when (val res = conversationRepository.clear(conversationId, remove)) {
                is AppResult.Success -> done()
                is AppResult.Failure -> localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    fun toggleAttachmentBar() {
        localState.update { it.copy(showAttachmentBar = !it.showAttachmentBar) }
    }

    fun clearFeedback() {
        localState.update { it.copy(snackbar = null, error = null) }
    }

    fun markLatestRead(messageId: MessageId) {
        viewModelScope.launch {
            messageRepository.markRead(conversationId, messageId)
        }
    }

    fun loadOlder() {
        if (uiState.value.page.loadingMore || !uiState.value.page.hasMore) return
        viewModelScope.launch {
            val res = messageRepository.loadOlder(conversationId)
            if (res is AppResult.Failure) {
                localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    /** Verified: sends the draft with a full-screen effect (never for an edit). */
    fun sendWithEffect(effect: MessageEffect) {
        val state = localState.value
        if (state.editingMessage != null || state.draftText.isBlank()) return
        localState.update { it.copy(draftText = MessageEffect.encode(MessageEffect.strip(it.draftText), effect)) }
        sendCurrentDraft()
    }

    fun sendCurrentDraft() {
        val state = localState.value
        val trimmed = state.draftText.trim()
        if (trimmed.isEmpty()) return
        val editing = state.editingMessage
        val replyId = state.replyingTo?.id
        val detectedUrl = extractDraftHttpsUrl(trimmed)
        val readyPreview = if (editing == null && detectedUrl != null && detectedUrl != state.dismissedLink) {
            state.linkPreview?.takeIf {
                state.linkPreviewSourceUrl == detectedUrl || trimmed.contains(it.url)
            }
        } else {
            null
        }
        val pendingUrl = if (editing == null && readyPreview == null) {
            detectedUrl?.takeIf { it != state.dismissedLink }
        } else {
            null
        }
        previewJob?.cancel()
        localState.update {
            it.copy(
                draftText = "",
                replyingTo = null,
                editingMessage = null,
                linkPreview = null,
                linkPreviewSourceUrl = null,
                linkPreviewLoading = false,
                dismissedLink = null,
            )
        }
        presenceRepository.setTyping(conversationId, false)

        viewModelScope.launch {
            val preview = readyPreview ?: if (pendingUrl != null && com.talkora.core.contracts.AppWindow.online.value) {
                // If user pasted a link and tapped Send quickly, fetch the preview briefly before queuing.
                // With no network it goes at once, without a preview.
                kotlinx.coroutines.withTimeoutOrNull(2_500L) {
                    runCatching { linkPreviews.fetch(pendingUrl) }.getOrNull()
                }
            } else {
                null
            }
            val res = if (editing != null) {
                val originalEffect = MessageEffect.of(editing)
                val editedText = if (originalEffect != null) {
                    MessageEffect.encode(MessageEffect.strip(trimmed), originalEffect)
                } else {
                    trimmed
                }
                messageRepository.edit(conversationId, editing.id, editedText)
            } else {
                messageRepository.sendText(conversationId, trimmed, replyId, preview)
            }
            if (res is AppResult.Failure) {
                localState.update { cur ->
                    // Restore draft if edit failed and user hasn't started typing something else.
                    if (editing != null && cur.draftText.isEmpty() && cur.editingMessage == null) {
                        cur.copy(draftText = trimmed, editingMessage = editing, error = res.error.toUserMessage())
                    } else {
                        cur.copy(error = res.error.toUserMessage())
                    }
                }
            }
        }
    }

    private fun extractDraftHttpsUrl(text: String): String? =
        HTTPS_URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?', ';', ':')

    private fun extractPreviewUrl(text: String): String? {
        val match = ANY_URL_REGEX.find(text)?.value?.trimEnd('.', ',', ')', ']', '!', '?', ';', ':') ?: return null
        return when {
            match.startsWith("https://", ignoreCase = true) -> match
            match.startsWith("http://", ignoreCase = true) -> match
            match.startsWith("www.", ignoreCase = true) -> "https://$match"
            else -> null
        }
    }

    /** A quick reply: sends these words, leaving whatever is being typed alone. */
    fun sendQuick(text: String) {
        val words = text.trim().take(4000)
        if (words.isEmpty()) return
        viewModelScope.launch {
            val res = messageRepository.sendText(conversationId, words, null, null)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun startReply(message: Message) {
        localState.update { it.copy(replyingTo = message, editingMessage = null, selectedIds = emptySet()) }
    }

    fun startEdit(message: Message) {
        val raw = (message.content as? com.talkora.core.contracts.MessageContent.Text)?.text ?: return
        val clean = MessageEffect.strip(raw)
        if (
            StoryReplyCodec.parse(clean) != null ||
            RelayPoll.parse(clean) != null ||
            com.talkora.ui.wallet.RelayGiftMessage.parse(clean) != null ||
            com.talkora.ui.wallet.RelayStarSticker.parse(clean) != null ||
            RelayProfileCard.parse(clean) != null
        ) return
        localState.update {
            it.copy(
                editingMessage = message,
                replyingTo = null,
                draftText = clean,
                selectedIds = emptySet(),
            )
        }
    }

    fun cancelReplyOrEdit() {
        val wasEditing = localState.value.editingMessage != null
        localState.update {
            it.copy(
                replyingTo = null,
                editingMessage = null,
                draftText = if (wasEditing) "" else it.draftText,
            )
        }
    }

    fun toggleMessageSelection(messageId: MessageId) {
        localState.update { state ->
            val next = if (messageId in state.selectedIds) {
                state.selectedIds - messageId
            } else {
                state.selectedIds + messageId
            }
            state.copy(selectedIds = next)
        }
    }

    fun clearSelection() {
        localState.update { it.copy(selectedIds = emptySet()) }
    }

    fun react(message: Message, emoji: String) {
        val myId = uiState.value.myUserId
        val isPoll = (message.content as? MessageContent.Text)?.text?.let { RelayPoll.parse(it) != null } == true
        val isPollVote = isPoll && emoji in RelayPoll.OPTION_KEYS
        val baseReactions = localState.value.optimisticReactions[message.id]?.reactions ?: message.reactions
        val alreadyReacted = myId != null && baseReactions[emoji]?.contains(myId) == true
        val token = reactionSeq.incrementAndGet()
        if (myId != null) {
            val updated = buildMap<String, List<UserId>> {
                baseReactions.forEach { (k, users) ->
                    val shouldStrip = if (isPoll) {
                        if (isPollVote) k in RelayPoll.OPTION_KEYS else k !in RelayPoll.OPTION_KEYS
                    } else {
                        true
                    }
                    val cleaned = if (shouldStrip) users.filterNot { it == myId } else users
                    if (cleaned.isNotEmpty()) put(k, cleaned)
                }
                if (!alreadyReacted) {
                    put(emoji, get(emoji).orEmpty() + myId)
                }
            }
            localState.update {
                it.copy(optimisticReactions = it.optimisticReactions + (message.id to OptimisticReaction(token, updated)))
            }
        }
        viewModelScope.launch {
            val res = messageRepository.react(
                conversationId,
                message.id,
                if (alreadyReacted) null else emoji,
            )
            localState.update { state ->
                if (state.optimisticReactions[message.id]?.token == token) {
                    state.copy(optimisticReactions = state.optimisticReactions - message.id)
                } else {
                    state
                }
            }
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun retryMessage(messageId: MessageId) {
        viewModelScope.launch {
            val res = messageRepository.retry(conversationId, messageId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun cancelSending(messageId: MessageId) {
        viewModelScope.launch {
            val res = messageRepository.cancelSending(conversationId, messageId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun deleteForMe(messageIds: Collection<MessageId>) {
        clearSelection()
        viewModelScope.launch {
            val failures = coroutineScope {
                messageIds.map { id -> async { messageRepository.deleteForMe(conversationId, id) } }.awaitAll()
            }.filterIsInstance<AppResult.Failure>()
            failures.firstOrNull()?.let { f ->
                localState.update { it.copy(error = f.error.toUserMessage()) }
            }
        }
    }

    fun deleteForEveryone(messageId: MessageId) {
        clearSelection()
        viewModelScope.launch {
            val res = messageRepository.deleteForEveryone(conversationId, messageId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun openForwardSheet(message: Message) {
        localState.update { it.copy(forwardingMessage = message, selectedIds = emptySet()) }
    }

    fun dismissForwardSheet() {
        localState.update { it.copy(forwardingMessage = null) }
    }

    fun forwardTo(targets: List<ConversationId>) {
        val msg = localState.value.forwardingMessage ?: return
        if (targets.isEmpty()) return
        localState.update { it.copy(forwardingMessage = null) }
        viewModelScope.launch {
            when (val res = messageRepository.forward(conversationId, msg.id, targets)) {
                is AppResult.Success -> localState.update {
                    it.copy(snackbar = "Forwarded to ${targets.size} chat${if (targets.size > 1) "s" else ""}.")
                }
                is AppResult.Failure -> localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    // --- Media & Capture ---

    fun createCaptureUri(kind: MessageKind): Uri = mediaRepository.createCaptureUri(kind)

    fun stageMedia(uri: Uri, kind: MessageKind, label: String) {
        localState.update { it.copy(pendingMedia = listOf(PendingMediaDraft(uri, kind, label))) }
    }

    fun stageAll(drafts: List<PendingMediaDraft>) {
        localState.update { it.copy(pendingMedia = drafts) }
    }

    fun replaceDraft(draft: PendingMediaDraft, uri: Uri) {
        localState.update { s -> s.copy(pendingMedia = s.pendingMedia.map { if (it == draft) it.copy(uri = uri) else it }) }
    }

    fun unstage(draft: PendingMediaDraft) {
        localState.update { it.copy(pendingMedia = it.pendingMedia - draft) }
    }

    fun dismissPendingMedia() {
        localState.update { it.copy(pendingMedia = emptyList()) }
    }

    fun acceptRequest() = act { conversationRepository.accept(conversationId) }

    fun declineRequest(then: () -> Unit) = act(then) { conversationRepository.decline(conversationId) }

    fun blockRequest(then: () -> Unit) = act(then) {
        val blocked = uiState.value.summary?.otherUser?.let { profileRepository.block(it) }
        if (blocked is AppResult.Failure) blocked else conversationRepository.decline(conversationId)
    }

    fun setNickname(name: String?) = act { conversationRepository.setNickname(conversationId, name) }

    private fun act(then: () -> Unit = {}, block: suspend () -> AppResult<Unit>) {
        viewModelScope.launch {
            when (val result = block()) {
                is AppResult.Success -> then()
                is AppResult.Failure -> localState.update { it.copy(error = result.error.toUserMessage()) }
            }
        }
    }

    fun sendSticker(sticker: Uri) {
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(replyingTo = null) }
        act {
            when (val sent = messageRepository.sendMedia(conversationId, listOf(OutgoingMedia(sticker, MessageKind.IMAGE, sticker = true)), replyId)) {
                is AppResult.Success -> AppResult.Success(Unit)
                is AppResult.Failure -> sent
            }
        }
    }

    fun sendGif(gif: com.talkora.core.contracts.Gif) {
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(replyingTo = null) }
        act {
            when (val sent = messageRepository.sendGif(conversationId, gif, replyId)) {
                is AppResult.Success -> AppResult.Success(Unit)
                is AppResult.Failure -> sent
            }
        }
    }

    fun sendContact(name: String, number: String) {
        act {
            when (val sent = messageRepository.sendText(conversationId, "\uD83D\uDC64 $name\n$number", null)) {
                is AppResult.Success -> AppResult.Success(Unit)
                is AppResult.Failure -> sent
            }
        }
    }

    /** Someone's Relay profile as a card in this chat. */
    /** What an edited message said before, as far as this phone saw it. */
    suspend fun editHistory(messageId: MessageId): List<com.talkora.core.contracts.MessageEdit> =
        messageRepository.editHistory(conversationId, messageId)

    fun sendProfile(displayName: String, username: String) {
        val card = RelayProfileCard.of(displayName, username) ?: return
        act {
            when (val sent = messageRepository.sendText(conversationId, card.encode(), null)) {
                is AppResult.Success -> AppResult.Success(Unit)
                is AppResult.Failure -> sent
            }
        }
    }

    fun openOnce(message: Message) {
        val local = localState.value
        // Already playing in its bubble: pause and go on, but never from the start again.
        if (local.onceVoiceId == message.id) {
            val file = local.openedOnce?.file ?: return
            if (voicePlayer.state.value.playing) {
                voicePlayer.pause()
            } else {
                voicePlayerOwner.set(instanceToken)
                voicePlayer.playFile(message.id, file)
            }
            return
        }
        if (local.openingOnce) return
        if (local.openedOnce != null) closeOnce()
        localState.update { it.copy(openingOnce = true) }
        viewModelScope.launch {
            when (val opened = messageRepository.openOnce(conversationId, message.id)) {
                is AppResult.Success -> if (opened.value.voice) {
                    if (localState.value.openedOnce != null) closeOnce()
                    localState.update { it.copy(openedOnce = opened.value, onceVoiceId = message.id, openingOnce = false) }
                    voicePlayerOwner.set(instanceToken)
                    voicePlayer.playFile(message.id, opened.value.file)
                } else {
                    if (localState.value.openedOnce != null) closeOnce()
                    localState.update { it.copy(openedOnce = opened.value, onceVoiceId = null, openingOnce = false) }
                }
                is AppResult.Failure -> localState.update { it.copy(error = opened.error.toUserMessage(), openingOnce = false) }
            }
        }
    }

    fun closeOnce() {
        val local = localState.value
        local.openedOnce?.let(messageRepository::closeOnce)
        if (local.onceVoiceId != null && voicePlayer.state.value.messageId == local.onceVoiceId) voicePlayer.stop()
        localState.update { it.copy(openedOnce = null, onceVoiceId = null) }
    }

    fun sendPendingMedia(caption: String, hd: Boolean = false, once: Boolean = false) {
        sendMediaNow(localState.value.pendingMedia, caption, hd, once)
    }

    /** A video message, sent as soon as it is recorded. */
    fun sendVideoNote(uri: Uri) {
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(replyingTo = null) }
        viewModelScope.launch {
            val res = messageRepository.sendMedia(conversationId, listOf(OutgoingMedia(uri, MessageKind.VIDEO, round = true)), replyId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    /** Straight from the paperclip panel: nothing is staged, so the preview never flashes up. */
    fun sendMediaNow(drafts: List<PendingMediaDraft>, caption: String, hd: Boolean = false, once: Boolean = false) {
        if (drafts.isEmpty()) return
        val replyId = localState.value.replyingTo?.id
        localState.update { it.copy(pendingMedia = emptyList(), replyingTo = null) }
        viewModelScope.launch {
            val res = messageRepository.sendMedia(
                id = conversationId,
                items = drafts.mapIndexed { i, draft -> OutgoingMedia(draft.uri, draft.kind, if (i == 0) caption.trim() else "", hd, once) },
                replyTo = replyId,
            )
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun openMediaViewer(message: Message) {
        localState.update { it.copy(viewingMessage = message) }
    }

    fun closeMediaViewer() {
        localState.update { it.copy(viewingMessage = null) }
    }

    fun saveMediaToDevice(ref: MediaRef, fileName: String) {
        viewModelScope.launch {
            when (val res = mediaRepository.saveToDevice(ref, fileName)) {
                is AppResult.Success -> localState.update { it.copy(snackbar = "Saved $fileName to device.") }
                is AppResult.Failure -> localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    fun downloadMedia(ref: MediaRef, onResult: (Uri?, String?) -> Unit) {
        viewModelScope.launch {
            when (val res = mediaRepository.download(ref)) {
                is AppResult.Success -> onResult(res.value, null)
                is AppResult.Failure -> {
                    val msg = res.error.toUserMessage()
                    localState.update { it.copy(error = msg) }
                    onResult(null, msg)
                }
            }
        }
    }

    // --- Voice Recording & Playback ---

    fun startVoiceRecording() {
        voicePlayer.stop()
        voiceRecorderOwner.set(instanceToken)
        viewModelScope.launch {
            val res = voiceRecorder.start()
            if (res is AppResult.Failure) {
                voiceRecorderOwner.compareAndSet(instanceToken, null)
                localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    fun stopVoiceRecording() {
        viewModelScope.launch {
            val res = voiceRecorder.stop()
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun pauseVoiceRecording() = voiceRecorder.pause()

    fun resumeVoiceRecording() = voiceRecorder.resume()

    /** Sends what has been said so far, straight from recording. */
    fun sendVoiceNow(once: Boolean) {
        val replyId = localState.value.replyingTo?.id
        viewModelScope.launch {
            val recording = when (val stopped = voiceRecorder.stop()) {
                is AppResult.Success -> stopped.value
                is AppResult.Failure -> (voiceRecorder.state.value as? RecorderState.Recorded)?.recording ?: run {
                    localState.update { it.copy(error = "Too short to send.") }
                    return@launch
                }
            }
            voicePlayer.stop()
            voiceRecorder.handOff()
            voiceRecorderOwner.compareAndSet(instanceToken, null)
            drafts.setVoice(conversationId, null)
            localState.update { it.copy(replyingTo = null) }
            val res = messageRepository.sendVoice(conversationId, recording, replyId, once)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun setDisappearing(seconds: Int?) {
        viewModelScope.launch {
            val res = conversationRepository.setDisappearing(conversationId, seconds)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun cancelVoiceRecording() {
        voicePlayer.stop()
        voiceRecorder.cancel()
        voiceRecorderOwner.compareAndSet(instanceToken, null)
        drafts.setVoice(conversationId, null)
    }

    fun previewRecordedVoice() {
        val recorded = (voiceRecorder.state.value as? RecorderState.Recorded)?.recording ?: return
        val pb = voicePlayer.state.value
        if (pb.messageId == null && pb.playing) {
            voicePlayer.pause()
        } else {
            voicePlayerOwner.set(instanceToken)
            voicePlayer.preview(recorded)
        }
    }

    fun sendRecordedVoice() {
        val recorded = (voiceRecorder.state.value as? RecorderState.Recorded)?.recording ?: return
        val replyId = localState.value.replyingTo?.id
        voicePlayer.stop()
        voiceRecorder.handOff()
        voiceRecorderOwner.compareAndSet(instanceToken, null)
        drafts.setVoice(conversationId, null)
        localState.update { it.copy(replyingTo = null) }
        viewModelScope.launch {
            val res = messageRepository.sendVoice(conversationId, recorded, replyId)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun toggleVoicePlayback(messageId: MessageId, ref: MediaRef) {
        val pb = voicePlayer.state.value
        if (pb.messageId == messageId && pb.playing) {
            voicePlayer.pause()
        } else {
            voicePlayerOwner.set(instanceToken)
            lastFinishedVoice = null
            voicePlayer.play(messageId, ref)
        }
    }

    /** The voice message that played to its end last, so its end starts the next one only once. */
    private var lastFinishedVoice: MessageId? = null

    /**
     * The voice message to play after [id]: the next one in the chat from someone else, as long as nothing but other
     * voice messages comes between. My own are skipped, and so are ones that play only once or are gone from the server.
     */
    private fun nextVoiceAfter(id: MessageId): Pair<MessageId, MediaRef>? {
        val messages = uiState.value.page.messages.sortedBy { it.sentAt }
        val at = messages.indexOfFirst { it.id == id }
        if (at < 0) return null
        for (m in messages.drop(at + 1)) {
            val content = m.content
            if (content is MessageContent.System) continue
            if (content !is MessageContent.Voice) return null
            if (m.fromMe || content.media.once || content.media.transfer is com.talkora.core.contracts.TransferState.Expired) continue
            val ref = content.media.ref ?: continue
            return m.id to ref
        }
        return null
    }

    fun seekVoice(positionMs: Long) = voicePlayer.seekTo(positionMs)

    fun cyclePlaybackSpeed() {
        val current = voicePlayer.state.value.speed
        val next = when {
            current < 1.25f -> 1.5f
            current < 1.75f -> 2f
            else -> 1f
        }
        voicePlayer.setSpeed(next)
    }

    // --- Calls & Conversation Controls ---

    /** A call going on in this group now, which can be joined. */
    val liveGroupCall = groupCalls.live
        .combine(groupCalls.current) { live, current ->
            live.firstOrNull { it.conversation == conversationId }?.takeIf { current?.conversation != conversationId }
        }
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), null)

    init {
        groupCalls.look()
    }

    fun joinGroupCall() {
        val live = liveGroupCall.value ?: return startCall(video = false)
        viewModelScope.launch {
            val res = groupCalls.join(live.id)
            if (res is AppResult.Failure) localState.update { it.copy(error = com.talkora.ui.calls.groupCallMessage(res.error)) }
        }
    }

    fun startCall(video: Boolean) {
        if (uiState.value.summary?.group != null) {
            viewModelScope.launch {
                val res = groupCalls.start(conversationId, video)
                if (res is AppResult.Failure) localState.update { it.copy(error = com.talkora.ui.calls.groupCallMessage(res.error)) }
            }
            return
        }
        val peerId = uiState.value.summary?.otherUser ?: return
        viewModelScope.launch {
            val res = callManager.start(peerId, video)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun togglePin() {
        val summary = uiState.value.summary ?: return
        viewModelScope.launch {
            val res = conversationRepository.setPinned(conversationId, !summary.pinned)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun toggleMute() {
        val summary = uiState.value.summary ?: return
        val isMuted = summary.mutedUntil?.isAfter(Instant.now()) == true
        viewModelScope.launch {
            val until = if (isMuted) null else Instant.now().plus(365, ChronoUnit.DAYS)
            val res = conversationRepository.mute(conversationId, until)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun toggleArchive() {
        val summary = uiState.value.summary ?: return
        viewModelScope.launch {
            val res = conversationRepository.setArchived(conversationId, !summary.archived)
            if (res is AppResult.Failure) localState.update { it.copy(error = res.error.toUserMessage()) }
        }
    }

    fun toggleBlock() {
        val peerId = uiState.value.summary?.otherUser ?: return
        val blocked = uiState.value.isBlocked
        viewModelScope.launch {
            val res = if (blocked) profileRepository.unblock(peerId) else profileRepository.block(peerId)
            when (res) {
                is AppResult.Success -> localState.update {
                    it.copy(snackbar = if (blocked) "User unblocked." else "User blocked.")
                }
                is AppResult.Failure -> localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    private val translateJobs = mutableMapOf<MessageId, kotlinx.coroutines.Job>()

    fun translateMessage(messageId: MessageId, text: String, targetLang: String) {
        translateJobs[messageId]?.cancel()
        localState.update { it.copy(translatingIds = it.translatingIds + messageId) }
        translateJobs[messageId] = viewModelScope.launch {
            val res = MessageTranslator.translate(text, targetLang)
            localState.update { state ->
                val nextBusy = state.translatingIds - messageId
                if (res != null) {
                    state.copy(translatingIds = nextBusy, translations = state.translations + (messageId to res))
                } else {
                    state.copy(translatingIds = nextBusy, error = "Couldn't translate right now.")
                }
            }
            translateJobs.remove(messageId)
        }
    }

    fun dismissTranslation(messageId: MessageId) {
        translateJobs.remove(messageId)?.cancel()
        localState.update { it.copy(translations = it.translations - messageId, translatingIds = it.translatingIds - messageId) }
    }

    fun reportUser(messageId: MessageId?, reason: String, targetUserId: UserId? = null) {
        val peerId = targetUserId ?: uiState.value.summary?.otherUser ?: return
        if (reason.isBlank()) return
        viewModelScope.launch {
            when (val res = profileRepository.report(peerId, messageId, reason.trim())) {
                is AppResult.Success -> localState.update { it.copy(snackbar = "Report submitted. Thank you.") }
                is AppResult.Failure -> localState.update { it.copy(error = res.error.toUserMessage()) }
            }
        }
    }

    private companion object {
        val activeOwner = java.util.concurrent.atomic.AtomicReference<Any?>(null)
        val voicePlayerOwner = java.util.concurrent.atomic.AtomicReference<Any?>(null)
        val voiceRecorderOwner = java.util.concurrent.atomic.AtomicReference<Any?>(null)
        val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val HTTPS_URL_REGEX = Regex("""https://[^\s<>"]+""")
        val ANY_URL_REGEX = Regex("""(?:https?://|www\.)[^\s<>"]+""", RegexOption.IGNORE_CASE)
    }
}

/** Where live location isn't offered (previews and tests). */
private object NoLiveLocations : com.talkora.core.contracts.LiveLocations {
    override fun positions(id: ConversationId) = kotlinx.coroutines.flow.flowOf(emptyMap<MessageId, com.talkora.core.contracts.LivePosition>())
    override val sharing: StateFlow<Set<MessageId>> = MutableStateFlow(emptySet())
    override suspend fun start(id: ConversationId, place: com.talkora.core.contracts.Place, minutes: Int, replyTo: MessageId?) =
        AppResult.Failure(com.talkora.core.contracts.AppError.Unknown)
    override suspend fun stop(message: MessageId): AppResult<Unit> = AppResult.Success(Unit)
}
