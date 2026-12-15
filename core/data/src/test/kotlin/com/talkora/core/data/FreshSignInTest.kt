package com.talkora.core.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class FreshSignInTest {
    private fun token(claims: String): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("""{"alg":"HS256"}""".toByteArray()) + "." +
            enc.encodeToString(claims.toByteArray()) + ".signature"
    }

    @Test fun anExpiredSignInIsRenewed() {
        assertTrue(FreshSignIn.runningOut(token("""{"sub":"u1","exp":1000}"""), nowSeconds = 2_000))
    }

    @Test fun aSignInAboutToRunOutIsRenewed() {
        assertTrue(FreshSignIn.runningOut(token("""{"sub":"u1","exp":2010}"""), nowSeconds = 2_000))
    }

    @Test fun aFreshSignInIsLeftAlone() {
        assertFalse(FreshSignIn.runningOut(token("""{"sub":"u1","exp":5000}"""), nowSeconds = 2_000))
    }

    @Test fun theSignInServiceIsLeftAlone() {
        assertTrue(FreshSignIn.isSignInService(listOf("", "auth", "v1", "token")))
        assertFalse(FreshSignIn.isSignInService(listOf("", "rest", "v1", "rpc", "device_check")))
        assertFalse(FreshSignIn.isSignInService(listOf("", "rest", "v1", "auth")))
    }

    @Test fun keysAndOddTokensAreLeftAlone() {
        assertFalse(FreshSignIn.runningOut("sb_publishable_abc", nowSeconds = 2_000))
        assertFalse(FreshSignIn.runningOut(token("""{"role":"anon","exp":1000}"""), nowSeconds = 2_000))
        assertFalse(FreshSignIn.runningOut("a.b.c", nowSeconds = 2_000))
    }
}
