package com.talkora.core.data

import com.talkora.core.contracts.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PasskeyOptionsTest {
    @Test
    fun `reads the real server shape with unix seconds expires_at`() {
        val body = """
            {"challenge_id":"c-1","expires_at":1796403690,
             "options":{"publicKey":{"challenge":"abc","rp":{"id":"relay-chat-1fg.pages.dev","name":"Relay"}}}}
        """.trimIndent()
        val challenge = parsePasskeyOptions(200, body)
        assertEquals("c-1", challenge.challengeId)
        assertTrue(challenge.optionsJson.startsWith("{\"challenge\":\"abc\""))
        assertTrue("relay-chat-1fg.pages.dev" in challenge.optionsJson)
    }

    @Test
    fun `accepts options that are not wrapped in publicKey`() {
        val challenge = parsePasskeyOptions(200, """{"challenge_id":"c-2","options":{"challenge":"xyz"},"expires_at":1}""")
        assertEquals("""{"challenge":"xyz"}""", challenge.optionsJson)
    }

    @Test
    fun `server error codes become app errors`() {
        val error = runCatching {
            parsePasskeyOptions(422, """{"code":422,"error_code":"passkey_disabled","msg":"Passkeys are disabled"}""")
        }.exceptionOrNull() ?: return fail("expected a failure")
        assertEquals("passkey_disabled", (error as ServerCodeException).code)
    }

    @Test
    fun `401 without a body means signed out`() {
        val error = runCatching { parsePasskeyOptions(401, "") }.exceptionOrNull()
        assertEquals(AppError.NotSignedIn, error!!.toAppError())
    }

    @Test
    fun `a missing challenge id is a bad response, not a crash`() {
        val error = runCatching { parsePasskeyOptions(200, """{"options":{}}""") }.exceptionOrNull()
        assertEquals("passkey_bad_response", (error as ServerCodeException).code)
    }
}
