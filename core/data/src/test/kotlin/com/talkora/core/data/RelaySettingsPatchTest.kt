package com.talkora.core.data

import com.talkora.core.contracts.RelaySettings
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the admin's Save settings sends to relay_admin_save_settings. */
class RelaySettingsPatchTest {
    private fun settings(texts: Map<String, String> = emptyMap(), fee: Double? = 100.0) = RelaySettings(
        fee = fee, currency = "npr ", method = " eSewa", note = "", qr = null, requirements = listOf(" Pay ", "", "Send a receipt"),
        waitMinutes = 60, allowResubmit = true, githubRepo = "nischalsir/relay-chat", features = mapOf("faq" to true),
        texts = texts, relayBio = "",
    )

    @Test
    fun `an emptied text is sent as null so Relay goes back to its built-in words`() {
        val texts = relaySettingsPatch(settings(mapOf("menu" to "Pick one", "human" to "   "))).getValue("texts").jsonObject
        assertEquals(JsonPrimitive("Pick one"), texts["menu"])
        assertEquals(JsonNull, texts["human"])
        assertEquals("every text is sent, set or cleared", RelaySettings.TEXTS.toSet(), texts.keys)
        RelaySettings.TEXTS.filter { it != "menu" }.forEach { assertEquals(it, JsonNull, texts[it]) }
    }

    @Test
    fun `a whole fee goes as a whole number and the rest is tidied`() {
        val patch = relaySettingsPatch(settings())
        assertEquals(JsonPrimitive(100L), patch["fee"])
        assertEquals(JsonPrimitive(499.5), relaySettingsPatch(settings(fee = 499.5))["fee"])
        assertEquals(JsonNull, relaySettingsPatch(settings(fee = null))["fee"])
        assertEquals(JsonPrimitive("NPR"), patch["currency"])
        assertEquals(JsonPrimitive("eSewa"), patch["payment_method"])
        assertEquals("[\"Pay\",\"Send a receipt\"]", patch["requirements"].toString())
    }
}
