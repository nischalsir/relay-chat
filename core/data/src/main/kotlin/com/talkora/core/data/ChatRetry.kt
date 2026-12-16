package com.talkora.core.data

import java.util.concurrent.ConcurrentHashMap

/** A chat that could not be caught up waits a while on its own (2 s, doubling to 60 s); the others carry on. */
internal class ChatRetry(private val clock: () -> Long = System::currentTimeMillis) {
    private class Wait(val tries: Int, val dueAt: Long)

    private val waits = ConcurrentHashMap<String, Wait>()

    fun failed(id: String) {
        val tries = (waits[id]?.tries ?: 0) + 1
        val pause = (FIRST shl (tries - 1).coerceAtMost(SHIFT_MAX)).coerceAtMost(MAX)
        waits[id] = Wait(tries, clock() + pause)
    }

    fun succeeded(id: String) {
        waits.remove(id)
    }

    fun due(id: String): Boolean = waits[id]?.let { clock() >= it.dueAt } ?: true

    /** When the soonest waiting chat may be tried again, or null when none is waiting. */
    fun nextDueAt(): Long? = waits.values.minOfOrNull { it.dueAt }

    /** Forgets chats no longer listed (deleted, left, an expired story), so they never hold a wait. */
    fun retainOnly(ids: Set<String>) {
        waits.keys.retainAll(ids)
    }

    /** When to wake for the soonest waiting chat: never in the past, so a wait that ended mid-pass is still woken for. */
    fun wakeAt(): Long? = nextDueAt()?.let { maxOf(it, clock() + MIN_WAKE) }

    private companion object {
        const val FIRST = 2_000L
        const val MAX = 60_000L
        const val SHIFT_MAX = 10
        const val MIN_WAKE = 1_000L
    }
}
