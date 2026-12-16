package com.talkora.core.data

import com.talkora.core.contracts.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorKindsTest {
    @Test fun gatewayStatusesCountAsNetwork() {
        listOf(408, 502, 503, 504, 520, 524, 530).forEach { assertTrue("$it", gatewayStatus(it)) }
        listOf(400, 401, 404, 409, 500, 501, 531).forEach { assertFalse("$it", gatewayStatus(it)) }
    }

    @Test fun timeoutsAreOffline() {
        assertEquals(AppError.Offline, java.net.SocketTimeoutException("t").toAppError())
        assertEquals(AppError.Offline, io.ktor.client.plugins.HttpRequestTimeoutException("u", 10_000).toAppError())
    }
}
