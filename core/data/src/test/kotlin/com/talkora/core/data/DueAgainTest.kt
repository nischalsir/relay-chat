package com.talkora.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DueAgainTest {
    private val day = 24 * 60 * 60_000L

    @Test fun neverAskedIsDue() = assertTrue(dueAgain(lastAt = 0, now = 5, gapMs = day))

    @Test fun withinGapIsNotDue() = assertFalse(dueAgain(lastAt = 1_000, now = 1_000 + day - 1, gapMs = day))

    @Test fun afterGapIsDue() = assertTrue(dueAgain(lastAt = 1_000, now = 1_000 + day, gapMs = day))

    @Test fun clockMovedBackIsDue() = assertTrue(dueAgain(lastAt = 10_000, now = 5_000, gapMs = day))
}
