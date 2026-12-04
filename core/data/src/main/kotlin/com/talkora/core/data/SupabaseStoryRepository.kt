package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.GroupRepository
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.MessageRepository
import com.talkora.core.contracts.OutgoingMedia
import com.talkora.core.contracts.Receipt
import com.talkora.core.contracts.Story
import com.talkora.core.contracts.StoryRepository
import com.talkora.core.contracts.StoryRing
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant

/**
 * Each person's story is a hidden chat of them and their friends (see the stories migration). Posting is sending a
 * message there; the messages are shown through the message repository, so they open like any encrypted message.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
internal class SupabaseStoryRepository(
    private val remote: ChatRemote,
    private val dao: ChatDao,
    private val engine: SyncEngine,
    private val account: Account,
    private val messages: MessageRepository,
    private val groups: GroupRepository,
    private val e2e: com.talkora.core.data.e2e.E2e,
) : StoryRepository {
    private val making = Mutex()

    /** Ticks each minute, so stories that run out leave. */
    private val minutes = flow { while (true) { emit(Unit); delay(60_000) } }

    override fun observe(): Flow<List<StoryRing>> = combine(dao.stories(), dao.storyMessages(), minutes) { chats, rows, _ -> chats to rows }
        .flatMapLatest { (chats, rows) ->
            val me = account.userId
            val now = System.currentTimeMillis()
            val live = rows.filter { it.expiresAt == null || it.expiresAt > now }.groupBy { it.conversationId }
            val shown = chats.filter { it.otherUserId == me || live[it.id].orEmpty().isNotEmpty() }
            // Before my first post my story isn't made yet; it is still listed, empty.
            val profile = (account.state.value as? AccountState.SignedIn)?.profile?.toProfile()
            val empty = if (me != null && shown.none { it.otherUserId == me }) {
                listOf(StoryRing(UserId(me), profile?.displayName?.ifBlank { null } ?: "You", profile?.photo, ConversationId(""), true, emptyList()))
            } else emptyList()
            if (shown.isEmpty()) return@flatMapLatest flowOf(empty)
            // Opened (and described) by the message repository, as in a chat.
            val pages = shown.map { chat -> messages.observe(ConversationId(chat.id)).map { page -> chat to page.messages } }
            combine(pages) { all ->
                // Merge a person's regular story & Close Friends story into one unified Instagram-style ring.
                val byOwner = all.groupBy { (chat, _) -> UserId(chat.otherUserId.orEmpty()) }
                byOwner.map { (owner, pairs) ->
                    val primary = pairs.firstOrNull { !it.first.closeFriendsStory }?.first ?: pairs.first().first
                    val mine = owner.value == me
                    val mergedStories = pairs.flatMap { (chat, list) ->
                        val ids = live[chat.id].orEmpty().map { it.id }.toSet()
                        val seq = live[chat.id].orEmpty().associate { it.id to (it.seq ?: Long.MAX_VALUE) }
                        list.filter { it.id.value in ids && it.content !is MessageContent.Deleted }.map { msg ->
                            Story(
                                message = msg,
                                seen = mine || (seq[msg.id.value] ?: Long.MAX_VALUE) <= chat.readWanted,
                                closeFriends = chat.closeFriendsStory,
                                conversation = ConversationId(chat.id),
                            )
                        }
                    }.sortedBy { it.message.sentAt }
                    StoryRing(
                        owner = owner,
                        name = primary.title,
                        photo = primary.avatarPath?.let(::MediaRef),
                        conversation = ConversationId(primary.id),
                        mine = mine,
                        stories = mergedStories,
                    )
                }.plus(empty).sortedWith(
                    compareByDescending<StoryRing> { it.mine }.thenByDescending { it.unseen }
                        .thenByDescending { it.stories.lastOrNull()?.message?.sentAt ?: Instant.EPOCH },
                )
            }
        }.distinctUntilChanged()

    /** My story's chat (all friends or Close Friends), created/synced and fetched so this phone has its latest members. */
    private suspend fun mine(closeFriends: Boolean): AppResult<ConversationId> = making.withLock {
        val made = attempt {
            if (closeFriends) {
                remote.myCloseStory().also { engine.refresh() }
            } else {
                remote.myStory().also { if (dao.conversation(it)?.story != true) engine.refresh() }
            }
        }
        if (made is AppResult.Failure) return@withLock made
        val id = (made as AppResult.Success).value
        if (dao.conversation(id) == null) fail(AppError.Unknown) else AppResult.Success(ConversationId(id))
    }

    override suspend fun post(media: OutgoingMedia, closeFriends: Boolean): AppResult<Unit> {
        val id = when (val r = mine(closeFriends)) { is AppResult.Success -> r.value; is AppResult.Failure -> return r }
        return when (val sent = messages.sendMedia(id, listOf(media.copy(once = false, sticker = false)))) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> sent
        }
    }

    override suspend fun postText(text: String, closeFriends: Boolean): AppResult<Unit> {
        val id = when (val r = mine(closeFriends)) { is AppResult.Success -> r.value; is AppResult.Failure -> return r }
        return when (val sent = messages.sendText(id, text)) {
            is AppResult.Success -> AppResult.Success(Unit)
            is AppResult.Failure -> sent
        }
    }

    override suspend fun markSeen(ring: StoryRing, story: MessageId) {
        if (ring.mine) return
        val conv = dao.message(story.value)?.conversationId?.let(::ConversationId) ?: ring.conversation
        messages.markRead(conv, story)
    }

    override suspend fun viewers(story: MessageId): AppResult<List<Receipt>> =
        when (val r = groups.receipts(story)) {
            is AppResult.Success -> AppResult.Success(r.value.filter { it.readAt != null }.sortedByDescending { it.readAt })
            is AppResult.Failure -> r
        }

    override suspend fun notShownTo(closeFriends: Boolean): AppResult<List<String>> {
        val id = when (val r = mine(closeFriends)) { is AppResult.Success -> r.value; is AppResult.Failure -> return r }
        val ids = e2e.withoutStories(id.value) ?: return fail(AppError.Unknown)
        if (ids.isEmpty()) return AppResult.Success(emptyList())
        val names = dao.allPeople().associate { it.id to it.name }
        return AppResult.Success(ids.map { names[it]?.ifBlank { null } ?: "A friend" }.sorted())
    }

    override suspend fun delete(story: MessageId): AppResult<Unit> {
        val row = dao.message(story.value) ?: return fail(AppError.NotFound)
        return messages.deleteForEveryone(ConversationId(row.conversationId), story)
    }
}
