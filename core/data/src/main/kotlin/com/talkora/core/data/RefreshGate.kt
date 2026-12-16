package com.talkora.core.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * One refresh at a time. Callers that arrive while one runs share it; a non-forced call is skipped
 * when the last successful run is younger than [minGapMs]. A forced call that arrives mid-run waits
 * for it and then runs its own, so a change made just now is never answered by an older fetch.
 */
internal class RefreshGate(
    private val minGapMs: Long,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    @Volatile private var running: CompletableDeferred<Unit>? = null
    @Volatile private var lastSuccess: Long? = null

    /** A run has succeeded at least once. */
    val everRan: Boolean get() = lastSuccess != null

    suspend fun run(force: Boolean, block: suspend () -> Unit) {
        while (true) {
            var other: CompletableDeferred<Unit>? = null
            val mine = lock.withLock {
                val current = running
                if (current != null) {
                    other = current
                    null
                } else {
                    val last = lastSuccess
                    if (!force && last != null && clock() - last < minGapMs) return
                    CompletableDeferred<Unit>().also { running = it }
                }
            }
            if (mine == null) {
                if (!force) return other!!.await()
                // Its outcome doesn't matter, but this caller being cancelled does: stop rather than loop.
                try {
                    other!!.await()
                } catch (_: Throwable) {
                }
                currentCoroutineContext().ensureActive()
                continue
            }
            try {
                block()
                lastSuccess = clock()
                running = null
                mine.complete(Unit)
            } catch (e: Throwable) {
                running = null
                mine.completeExceptionally(if (e is CancellationException) IOException("refresh stopped") else e)
                throw e
            }
            return
        }
    }
}

/** Whether something last done at [lastAt] (0: never) may be done again at [now]. A clock set back counts as due. */
internal fun dueAgain(lastAt: Long, now: Long, gapMs: Long): Boolean = lastAt <= 0 || now < lastAt || now - lastAt >= gapMs
