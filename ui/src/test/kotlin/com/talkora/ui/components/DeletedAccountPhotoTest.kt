package com.talkora.ui.components

import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.isDeletedAccount
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeletedAccountPhotoTest {
    @Test
    fun `the server's deleted-account marker is a blank person`() {
        assertTrue(MediaRef("relay:deactivated").isDeletedAccount)
    }

    @Test
    fun `a real photo is not`() {
        assertFalse(MediaRef("2a1eafe1-2779-47ed-97fb-028df68dd664/a.jpg").isDeletedAccount)
    }
}
