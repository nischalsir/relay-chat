package com.talkora.ui.relay

import com.talkora.core.contracts.RelaySettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The settings form catches what the server would refuse, and says what it is. */
class SettingsProblemsTest {
    private val good = RelaySettings(
        fee = 100.0, currency = "NPR", method = "eSewa", note = "Scan and pay.", qr = "settings/qr.png",
        requirements = listOf("Pay the exact fee"), waitMinutes = 60, allowResubmit = true, githubRepo = "nischalsir/relay-chat",
        features = emptyMap(), texts = mapOf("menu" to "Pick one"), relayBio = "",
    )

    private fun problems(s: RelaySettings) = settingsProblems(s)

    @Test
    fun `the live settings are fine`() = assertEquals(emptyList<String>(), problems(good))

    @Test
    fun `each limit the server checks is caught`() {
        assertTrue(problems(good.copy(fee = 0.0)).single().startsWith("The fee"))
        assertTrue(problems(good.copy(fee = 1_000_000.0)).single().startsWith("The fee"))
        assertTrue(problems(good.copy(currency = "RS")).single().startsWith("The currency"))
        assertTrue(problems(good.copy(method = " ")).single().startsWith("Write the payment method"))
        assertTrue(problems(good.copy(requirements = List(11) { "r$it" })).single().startsWith("Up to 10"))
        assertTrue(problems(good.copy(requirements = listOf("x".repeat(201)))).single().startsWith("Each requirement"))
        assertTrue(problems(good.copy(waitMinutes = 4)).single().startsWith("The waiting time"))
        assertTrue(problems(good.copy(githubRepo = "relay-chat")).single().startsWith("The GitHub"))
        assertEquals("\"Help menu\" can be up to 1000 characters.", problems(good.copy(texts = mapOf("menu" to "x".repeat(1001)))).single())
    }

    @Test
    fun `no fee, a lowercase currency and empty texts are allowed`() {
        assertEquals(emptyList<String>(), problems(good.copy(fee = null, currency = "npr", texts = mapOf("menu" to ""))))
    }
}
