package com.talkora.ui.relay

import org.junit.Assert.assertEquals
import org.junit.Test

class AiKeyCleanTest {
    private val key = "nvapi-AbCdEf0123456789_xyz-QRS"

    @Test
    fun `a plain key stays the same`() = assertEquals(key, cleanAiKey(key))

    @Test
    fun `bearer prefix, quotes and spaces are dropped`() {
        assertEquals(key, cleanAiKey("  Bearer $key \n"))
        assertEquals(key, cleanAiKey("\"Authorization\": \"Bearer $key\""))
    }

    @Test
    fun `the key is found inside a code sample`() {
        val sample = "client = OpenAI(\n  base_url = \"https://integrate.api.nvidia.com/v1\",\n  api_key = \"$key\"\n)"
        assertEquals(key, cleanAiKey(sample))
    }

    @Test
    fun `a key that wrapped onto two lines is joined`() =
        assertEquals("nvapi-AbCdEf0123456789xyzQRS", cleanAiKey("nvapi-AbCdEf0123456789\nxyzQRS"))
}
