package com.talkora.ui.profile

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InviteTextTest {
    @Test
    fun `an invite offers days of Verified and carries the link`() {
        val text = inviteText("asha")
        assertTrue(text.contains("3 days of Relay Verified"))
        assertTrue(text.endsWith(Invite.inviteLink("asha")))
        assertFalse(text.contains("Stars"))
    }
}
