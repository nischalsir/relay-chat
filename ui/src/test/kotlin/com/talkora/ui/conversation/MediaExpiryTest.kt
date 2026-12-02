package com.talkora.ui.conversation

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.MessageKind
import com.talkora.core.contracts.TransferState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaExpiryTest {
    @Test
    fun `an expired photo says who to ask`() {
        assertEquals(
            "This photo is no longer on the server. Ask Sam to send it again.",
            expiredExplanation(MessageKind.IMAGE, "Sam"),
        )
    }

    @Test
    fun `each kind is named`() {
        assertEquals("This video is no longer on the server. Ask Sam to send it again.", expiredExplanation(MessageKind.VIDEO, "Sam"))
        assertEquals("This voice message is no longer on the server. Ask Sam to send it again.", expiredExplanation(MessageKind.VOICE, "Sam"))
        assertEquals("This file is no longer on the server. Ask Sam to send it again.", expiredExplanation(MessageKind.FILE, "Sam"))
    }

    @Test
    fun `an expired file cannot be forwarded saved or shared`() {
        assertFalse(canPassOn(TransferState.Expired))
    }

    @Test
    fun `anything else can`() {
        assertTrue(canPassOn(TransferState.Ready))
        assertTrue(canPassOn(TransferState.NotDownloaded))
        assertTrue(canPassOn(TransferState.Failed(AppError.Offline)))
        assertTrue(canPassOn(null))
    }
}
