package com.talkora.ui.chats

import com.talkora.core.contracts.AppUpdate
import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateSummaryTest {
    private fun summary(notes: String) = updateSummary(AppUpdate("0.16.0", notes, "https://github.com/x"))

    @Test
    fun `the first real line of the notes, without its bullet`() {
        assertEquals("Photos send faster.", summary("\n- Photos send faster.\n- Update alerts."))
        assertEquals("New look", summary("* New look"))
    }

    @Test
    fun `no notes says how to get it`() {
        assertEquals("Tap Update to get it. Your chats stay.", summary(""))
        assertEquals("Tap Update to get it. Your chats stay.", summary("  \n "))
    }
}
