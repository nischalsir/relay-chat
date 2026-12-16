package com.talkora.core.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileFallbackTest {
    @Test fun networkErrorStopsAtFirstStep() = runTest {
        var calls = 0
        val r = runCatching {
            withFallback(listOf<Pair<String, suspend () -> Int>>(
                "get_profile_v4" to { calls++; throw java.io.IOException("down") },
                "get_profile_v3" to { calls++; 1 },
            ))
        }
        assertTrue(r.isFailure)
        assertEquals(1, calls)
    }

    @Test fun missingFunctionFallsBack() = runTest {
        val r = withFallback(listOf<Pair<String, suspend () -> Int>>(
            "get_profile_v4" to { throw RuntimeException("PGRST202 Could not find the function public.get_profile_v4") },
            "get_profile_v3" to { 3 },
        ))
        assertEquals(3, r)
    }

    @Test fun lastStepErrorIsThrown() = runTest {
        val r = runCatching {
            withFallback(listOf<Pair<String, suspend () -> Int>>(
                "get_profile" to { throw RuntimeException("PGRST202 Could not find the function public.get_profile") },
            ))
        }
        assertTrue(r.exceptionOrNull()?.message.orEmpty().contains("get_profile"))
    }
}
