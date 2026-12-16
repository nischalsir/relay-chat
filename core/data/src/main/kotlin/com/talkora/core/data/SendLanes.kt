package com.talkora.core.data

import com.talkora.core.contracts.AppError

/** What a failed send leads to. */
internal enum class SendOutcome { RETRY, FAIL }

/**
 * The network, a sign-in being renewed or a busy server mean "try again": the message keeps its clock and
 * never turns failed on its own. An unknown fault is tried [UNKNOWN_TRIES] times; a refusal fails at once.
 */
internal fun outcomeOf(error: AppError, unknownTries: Int): SendOutcome = when (error) {
    AppError.Offline, AppError.NotSignedIn, is AppError.RateLimited -> SendOutcome.RETRY
    AppError.Unknown -> if (unknownTries < UNKNOWN_TRIES) SendOutcome.RETRY else SendOutcome.FAIL
    else -> SendOutcome.FAIL
}

private const val UNKNOWN_TRIES = 3

/**
 * One sending lane per chat. Each chat sends its oldest waiting message first; a chat waiting to try again
 * (1 s, doubling to 6 s) is skipped, and the other chats keep going.
 */
internal class SendLanes(private val clock: () -> Long = System::currentTimeMillis) {
    private class Rest(val tries: Int, val until: Long)

    private val rests = java.util.concurrent.ConcurrentHashMap<String, Rest>()

    /** The next message to send: the oldest head among chats that are not resting. */
    fun next(rows: List<MessageRow>): MessageRow? {
        val now = clock()
        return rows.groupBy { it.conversationId }
            .filterKeys { chat -> rests[chat]?.let { now >= it.until } ?: true }
            .values
            .map { lane -> lane.minWith(ORDER) }
            .minWithOrNull(ORDER)
    }

    fun rest(chat: String) {
        val tries = (rests[chat]?.tries ?: 0) + 1
        // On a weak network a message tries again soon: a longer wait felt like the app had stopped.
        val pause = (FIRST shl (tries - 1).coerceAtMost(SHIFT_MAX)).coerceAtMost(SEND_RETRY_MAX_MS)
        rests[chat] = Rest(tries, clock() + pause)
    }

    fun clear(chat: String) {
        rests.remove(chat)
    }

    /** The network came back: every chat may try at once. */
    fun wakeAll() {
        rests.clear()
    }

    /** When the soonest resting chat may try again; null when none is resting. */
    fun nextWakeAt(): Long? {
        val now = clock()
        return rests.values.map { it.until }.filter { it > now }.minOrNull()
    }

    private companion object {
        const val FIRST = 1_000L
        const val SHIFT_MAX = 10
        val ORDER = compareBy<MessageRow>({ it.sentAt }, { it.id })
    }
}

/** The longest a waiting message rests between tries while the network is down or weak. */
internal const val SEND_RETRY_MAX_MS = 6_000L
