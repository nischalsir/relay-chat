package com.talkora.core.data

import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.UserId
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SessionRulesTest {
    private val id = "00000000-0000-0000-0000-000000000001"
    private val named = AccountState.SignedIn(id, ProfileRow(id = id, username = "asha"))
    private val unnamed = AccountState.SignedIn(id, ProfileRow(id = id))
    private val purgeAt = Instant.parse("2027-01-01T00:00:00Z")
    private val gone = Deactivation(email = "a@example.com", purgeAt = purgeAt, codeSentTo = null)

    @Test
    fun `a deactivated signed-in account routes to Deactivated`() {
        assertEquals(
            SessionState.Deactivated("a@example.com", purgeAt, null),
            sessionFor(named, unverified = null, deviceCode = null, deactivated = gone),
        )
    }

    @Test
    fun `deactivation wins over Ready and NeedsProfile`() {
        val sent = gone.copy(codeSentTo = "a@example.com")
        assertEquals(
            SessionState.Deactivated("a@example.com", purgeAt, "a@example.com"),
            sessionFor(named, null, null, sent),
        )
        assertEquals(SessionState.Deactivated("a@example.com", purgeAt, null), sessionFor(unnamed, null, null, gone))
    }

    @Test
    fun `a pending device code still comes first`() {
        assertEquals(SessionState.NeedsDeviceCode("a@example.com"), sessionFor(named, null, "a@example.com", gone))
    }

    @Test
    fun `signed out ignores a stale deactivation`() {
        assertEquals(SessionState.SignedOut, sessionFor(AccountState.SignedOut, null, null, gone))
    }

    @Test
    fun `no deactivation keeps today's routing`() {
        assertEquals(SessionState.Ready(UserId(id)), sessionFor(named, null, null, null))
        assertEquals(SessionState.NeedsProfile(UserId(id)), sessionFor(unnamed, null, null, null))
        assertEquals(SessionState.Loading, sessionFor(AccountState.SignedIn(id, null), null, null, null))
        assertEquals(SessionState.NeedsEmailVerification("b@example.com"), sessionFor(AccountState.SignedOut, "b@example.com", null, null))
        assertEquals(SessionState.Loading, sessionFor(AccountState.Loading, null, null, null))
    }
}
