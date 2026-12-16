package com.talkora.core.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNotNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RefreshGateTest {
    @Test fun concurrentCallersShareOneRun() = runTest {
        var runs = 0
        val gate = RefreshGate(30_000) { 0L }
        coroutineScope { repeat(5) { launch { gate.run(force = false) { runs++; delay(100) } } } }
        assertEquals(1, runs)
    }

    @Test fun nonForcedSkipsWithinGap() = runTest {
        var now = 0L
        var runs = 0
        val gate = RefreshGate(30_000) { now }
        gate.run(false) { runs++ }
        now = 29_999
        gate.run(false) { runs++ }
        assertEquals(1, runs)
        now = 30_001
        gate.run(false) { runs++ }
        assertEquals(2, runs)
    }

    @Test fun forcedAlwaysRuns() = runTest {
        var runs = 0
        val gate = RefreshGate(30_000) { 0L }
        gate.run(false) { runs++ }
        gate.run(true) { runs++ }
        assertEquals(2, runs)
    }

    @Test fun failureDoesNotCount() = runTest {
        var runs = 0
        val gate = RefreshGate(30_000) { 0L }
        assertFalse(gate.everRan)
        runCatching { gate.run(false) { runs++; error("x") } }
        gate.run(false) { runs++ }
        assertEquals(2, runs)
        assertTrue(gate.everRan)
    }

    /** A forced caller waiting on another run, then cancelled (its screen closed), must stop, not spin. */
    @Test fun cancelledForcedWaiterStops() = runBlocking {
        val gate = RefreshGate(30_000) { 0L }
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val first = launch(Dispatchers.Default) { gate.run(false) { started.complete(Unit); release.await() } }
        started.await()
        val waiter = launch(Dispatchers.Default) { gate.run(true) {} }
        delay(100)
        waiter.cancel()
        val ended = withTimeoutOrNull(2_000) { waiter.join() }
        release.complete(Unit)
        first.join()
        assertNotNull("the cancelled waiter kept running", ended)
    }
}
