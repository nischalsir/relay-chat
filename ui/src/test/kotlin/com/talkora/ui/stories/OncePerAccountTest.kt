package com.talkora.ui.stories

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OncePerAccountTest {
    @Test
    fun firstAskForAnAccountGoesAhead() {
        assertTrue(OncePerAccount().claim("me"))
    }

    @Test
    fun laterAsksForTheSameAccountAreSkipped() {
        val once = OncePerAccount()
        once.claim("me")
        assertFalse(once.claim("me"))
    }

    @Test
    fun anotherAccountAsksAgain() {
        val once = OncePerAccount()
        once.claim("me")
        assertTrue(once.claim("other"))
    }

    @Test
    fun aFailedAskCanBeTriedAgain() {
        val once = OncePerAccount()
        once.claim("me")
        once.release("me")
        assertTrue(once.claim("me"))
    }
}
