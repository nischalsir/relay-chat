package com.talkora.ui.conversation

import android.content.Context
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.MessageContent
import com.talkora.core.contracts.WalletRepository
import com.talkora.ui.wallet.GiftChecks
import com.talkora.ui.wallet.GiftMessagePayload
import com.talkora.ui.wallet.GiftReplay
import com.talkora.ui.wallet.GiftShowcase
import com.talkora.ui.wallet.RelayGiftMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

/** One full-screen gift moment, waiting or playing. */
data class GiftShow(
    val key: String,
    val gift: GiftMessagePayload,
    val senderLabel: String,
    /** In a group, who it was for when that wasn't me: "to Asha". */
    val toLabel: String?,
    /** The chat message that carries it, saved with the view. */
    val messageId: String?,
    /** Save a view when it ends. False for the sender's own gift and for taps that replay a gift. */
    val record: Boolean,
)

/**
 * Plays gifts full screen over the chat, one at a time.
 *
 * The sender's gift plays the moment the send goes through. Everyone else sees each gift once, the next time they have
 * the chat open, oldest first. A gift only plays when the server confirms it was really sent (so a hand-typed gift
 * message never plays) and this person hasn't watched it yet on any device. It counts as watched only once its
 * animation finishes or is tapped away: then it's saved on this phone at once and on the server (gift_views, one row
 * per gift and person, so two taps or two phones can't make a second record). If the screen closes part way through,
 * the gift plays again next time. Playing only reads the message, so it can never send or charge anything twice.
 *
 * Lives in a view model, so a rotation or a recreated screen keeps the queue and the gift that was playing.
 */
@HiltViewModel
class GiftPlaybackViewModel @Inject constructor(
    private val wallet: WalletRepository,
    @ApplicationContext context: Context,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("relay_gift_views", Context.MODE_PRIVATE)

    private val _current = MutableStateFlow<GiftShow?>(null)
    val current: StateFlow<GiftShow?> = _current.asStateFlow()
    private val queue = ArrayDeque<GiftShow>()
    private val lock = Mutex()

    /** Gifts being checked, waiting or playing, so two triggers at once never play one gift twice. */
    private val busy = HashSet<String>()

    /** Current signed-in user id so local view tracking never bleeds across accounts. */
    @Volatile private var activeAccount: String? = null

    private fun scoped(base: String, account: String?): String =
        if (account.isNullOrBlank()) base else "${base}_$account"

    private fun sinceFor(account: String?): Instant {
        val key = scoped(KEY_SINCE, account)
        val saved = prefs.getLong(key, 0L)
        return if (saved > 0L) {
            Instant.ofEpochMilli(saved)
        } else {
            Instant.now().minus(Duration.ofDays(3)).also { prefs.edit().putLong(key, it.toEpochMilli()).apply() }
        }
    }

    fun bindAccount(account: String?) {
        if (activeAccount == account) return
        activeAccount = account
        GiftChecks.clear()
        synchronized(busy) { busy.clear() }
        viewModelScope.launch {
            lock.withLock {
                queue.clear()
                _current.value = null
            }
            if (!account.isNullOrBlank()) flushUnsynced(account)
        }
    }

    private fun seenHere(account: String?): Set<String> =
        prefs.getStringSet(scoped(KEY_SEEN, account), emptySet()) ?: emptySet()

    private fun addSeen(account: String?, txIds: Collection<String>) {
        if (txIds.isEmpty()) return
        val seen = (seenHere(account) + txIds).toList()
        // This phone keeps the newest few hundred; the server keeps them all.
        prefs.edit().putStringSet(scoped(KEY_SEEN, account), seen.takeLast(MAX_LOCAL).toSet()).apply()
    }

    private fun rememberWatched(account: String?, txId: String, messageId: String?) {
        addSeen(account, listOf(txId))
        val key = scoped(KEY_UNSYNCED, account)
        val unsynced = (prefs.getStringSet(key, emptySet()) ?: emptySet()) + "$txId|${messageId.orEmpty()}"
        prefs.edit().putStringSet(key, unsynced).apply()
    }

    private suspend fun flushUnsynced(account: String? = activeAccount) {
        val key = scoped(KEY_UNSYNCED, account)
        val pending = (prefs.getStringSet(key, emptySet()) ?: emptySet()).toList()
        if (pending.isEmpty()) return
        val done = mutableSetOf<String>()
        for (entry in pending) {
            if (activeAccount != account) return
            val tx = entry.substringBefore('|')
            val msg = entry.substringAfter('|', "").ifEmpty { null }
            if (wallet.markGiftViewed(tx, msg) is AppResult.Success) done.add(entry)
        }
        if (done.isNotEmpty()) {
            val left = (prefs.getStringSet(key, emptySet()) ?: emptySet()) - done
            prefs.edit().putStringSet(key, left).apply()
        }
    }

    /** Plays now, ahead of anything waiting: the sender's own gift, or a tap on a gift in the chat. */
    fun showNow(show: GiftShow) {
        viewModelScope.launch {
            lock.withLock {
                val playing = _current.value
                if (playing != null && playing.gift.txId.isNotBlank() && playing.gift.txId == show.gift.txId) return@withLock
                // Whatever was playing goes back to the front of the line and plays again after this one.
                if (playing != null && playing.record) queue.addFirst(playing)
                synchronized(busy) { busy.add(show.gift.txId) }
                _current.value = show
            }
        }
    }

    /** The messages in the chat now, newest first as the chat holds them. Queues gifts this person hasn't watched. */
    fun consider(messages: List<Message>, peerName: String, inGroup: Boolean, me: String?) {
        bindAccount(me)
        val seen = seenHere(me)
        val cutoff = sinceFor(me)
        val candidates = messages.asSequence()
            .filter { !it.fromMe && !it.sentAt.isBefore(cutoff) }
            .mapNotNull { m ->
                val text = (m.content as? MessageContent.Text)?.text ?: return@mapNotNull null
                val gift = RelayGiftMessage.parse(MessageEffect.strip(text)) ?: return@mapNotNull null
                if (gift.txId.isBlank()) null else m to gift
            }
            .take(MAX_PENDING)
            .filter { (_, g) -> g.txId !in seen }
            .toList()
        val fresh = synchronized(busy) { candidates.filter { busy.add(it.second.txId) } }
        if (fresh.isEmpty()) return
        val ids = fresh.map { it.second.txId }
        viewModelScope.launch {
            val confirmed = when (val r = wallet.verifyGifts(ids)) {
                is AppResult.Success -> r.value.map { it.txId }.toSet().also { GiftChecks.record(ids, it) }
                is AppResult.Failure -> null
            }
            val watched = (wallet.giftViewsSeen(ids) as? AppResult.Success)?.value
            if (confirmed == null || watched == null) {
                // Offline, or the server is older: try again when the chat changes or opens again. Nothing is marked.
                Log.i(TAG, "gift check unavailable for ${ids.size} gifts; will retry")
                synchronized(busy) { busy.removeAll(ids.toSet()) }
                return@launch
            }
            // Watched on another of my devices: remember that here too.
            addSeen(me, watched)
            val toPlay = fresh
                .filter { (_, g) -> g.txId in confirmed && g.txId !in watched }
                .sortedBy { it.first.sentAt }
                .map { (m, g) ->
                    GiftShow(
                        key = "arrive:${g.txId}",
                        gift = g,
                        senderLabel = m.senderName?.ifBlank { null } ?: peerName.ifBlank { "A friend" },
                        toLabel = if (inGroup && g.toId != null && g.toId != me) g.toName else null,
                        messageId = m.id.value,
                        record = true,
                    )
                }
            val playing = toPlay.map { it.gift.txId }.toSet()
            synchronized(busy) { busy.removeAll(ids.toSet() - playing) }
            if (toPlay.isEmpty()) return@launch
            lock.withLock {
                queue.addAll(toPlay)
                if (_current.value == null) _current.value = queue.removeFirstOrNull()
            }
        }
    }

    /** The gift finished or was tapped away. Saves the view, then plays the next one. */
    fun finished(show: GiftShow) {
        viewModelScope.launch {
            lock.withLock {
                if (_current.value?.key != show.key) return@withLock
                _current.value = queue.removeFirstOrNull()
            }
            if (show.record && show.gift.txId.isNotBlank()) {
                val account = activeAccount
                rememberWatched(account, show.gift.txId, show.messageId)
                flushUnsynced(account)
            }
            // Free the gift only once its view is saved here, so a new look at the chat can't queue it again.
            val stillQueued = lock.withLock { _current.value?.gift?.txId == show.gift.txId || queue.any { it.gift.txId == show.gift.txId } }
            if (!stillQueued) synchronized(busy) { busy.remove(show.gift.txId) }
        }
    }

    private companion object {
        const val TAG = "RelayGifts"
        const val KEY_SEEN = "seen"
        const val KEY_UNSYNCED = "unsynced"
        const val KEY_SINCE = "since"
        const val MAX_LOCAL = 400
        const val MAX_PENDING = 30
    }
}

/**
 * The gift layer of a chat. Looks at the chat's messages for gifts this person hasn't watched, takes the sender's own
 * gifts and taps on gifts in the chat, and plays them full screen one after another. It never holds up the chat: the
 * checks run in the background and the chat loads and scrolls as usual underneath.
 */
@Composable
internal fun GiftEffectPlayer(
    vm: GiftPlaybackViewModel,
    messages: List<Message>,
    peerName: String,
    inGroup: Boolean,
    me: String?,
) {
    // Checked again whenever the newest message changes, so gifts that arrive while the chat is open play too.
    LaunchedEffect(messages.firstOrNull()?.id, messages.size, me) {
        vm.consider(messages, peerName, inGroup, me)
    }
    LaunchedEffect(vm) {
        GiftReplay.requests.collect { r ->
            vm.showNow(GiftShow(r.key, r.gift, r.senderLabel, r.toLabel, r.messageId, record = r.record))
        }
    }
    val current by vm.current.collectAsStateWithLifecycle()
    val show = current ?: return
    androidx.compose.runtime.key(show.key) {
        GiftShowcase(gift = show.gift, senderLabel = show.senderLabel, key = show.key, toLabel = show.toLabel) {
            vm.finished(show)
        }
    }
}
