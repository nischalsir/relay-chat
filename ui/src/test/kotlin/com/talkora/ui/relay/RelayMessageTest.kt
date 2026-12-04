package com.talkora.ui.relay

import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.RelayUpload
import org.junit.Assert.assertTrue
import org.junit.Test

class RelayMessageTest {
    @Test
    fun `upload errors describe the right limits for receipts and admin uploads`() {
        val err = AppError.TooLarge(99L * 1024 * 1024)
        assertTrue(err.relayMessage().contains("5 MB"))
        assertTrue(err.relayMessage(RelayUpload.QR).contains("10 MB"))
        assertTrue(err.relayMessage(RelayUpload.ANNOUNCEMENT).contains("50 MB"))
        assertTrue(err.relayMessage(RelayUpload.AVATAR).contains("photo", ignoreCase = true))
    }
}
