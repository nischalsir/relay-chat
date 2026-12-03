package com.talkora.ui.auth

import org.junit.Assert.assertEquals
import org.junit.Test

class CheckStepTest {
    @Test
    fun `a pass carries its token`() {
        assertEquals(CheckStep.Passed("0.abc+/="), checkStep("relay://verified?token=0.abc%2B%2F%3D"))
    }

    @Test
    fun `a pass without a token, or any other answer, is a failure`() {
        assertEquals(CheckStep.Failed, checkStep("relay://verified"))
        assertEquals(CheckStep.Failed, checkStep("relay://verified?token="))
        assertEquals(CheckStep.Failed, checkStep("relay://failed"))
        assertEquals(CheckStep.Failed, checkStep("relay://verified?token=" + "x".repeat(3000)))
    }

    @Test
    fun `only the check page and Cloudflare load, nothing else`() {
        assertEquals(CheckStep.Load, checkStep("https://relay-chat-1fg.pages.dev/verify"))
        assertEquals(CheckStep.Load, checkStep("https://challenges.cloudflare.com/turnstile/v0/x"))
        assertEquals(CheckStep.Refuse, checkStep("http://relay-chat-1fg.pages.dev/verify"))
        assertEquals(CheckStep.Refuse, checkStep("https://evil.example/"))
        assertEquals(CheckStep.Refuse, checkStep("intent://x#Intent;end"))
        assertEquals(CheckStep.Refuse, checkStep("not a url"))
    }
}
