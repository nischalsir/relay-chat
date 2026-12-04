package com.talkora.core.data

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Badge
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SupabaseBadgesTest {
    @Test
    fun `users requested while a batch is in flight are still fetched`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<List<UserId>>()
        val badges = SupabaseBadges(scope = this, debounceMs = 100L) { batch ->
            calls += batch
            if (calls.size == 1) gate.await()
            AppResult.Success(batch.associateWith { Badge(official = false, verified = true) })
        }

        val u1 = UserId("u1")
        val u2 = UserId("u2")
        badges.want(listOf(u1))
        advanceTimeBy(150L)
        assertEquals(listOf(listOf(u1)), calls)

        // While batch 1 is still awaiting network, scrolling asks for u2.
        badges.want(listOf(u2))
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf(listOf(u1), listOf(u2)), calls)
        assertTrue(badges.all.value[u1]?.verified == true)
        assertTrue(badges.all.value[u2]?.verified == true)
    }

    @Test
    fun `a failed batch can be requested again later`() = runTest {
        var attempts = 0
        val badges = SupabaseBadges(scope = this, debounceMs = 50L) { batch ->
            attempts++
            if (attempts == 1) AppResult.Failure(AppError.Offline)
            else AppResult.Success(batch.associateWith { Badge(official = false, verified = true) })
        }

        val u1 = UserId("u1")
        badges.want(listOf(u1))
        advanceUntilIdle()
        assertEquals(null, badges.all.value[u1])

        badges.want(listOf(u1))
        advanceUntilIdle()
        assertTrue(badges.all.value[u1]?.verified == true)
        assertEquals(2, attempts)
    }
}
