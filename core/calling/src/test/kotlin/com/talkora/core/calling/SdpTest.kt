package com.talkora.core.calling

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SdpTest {
    private val offer = listOf(
        "v=0",
        "o=- 1 2 IN IP4 127.0.0.1",
        "m=audio 9 UDP/TLS/RTP/SAVPF 111",
        "a=rtpmap:111 opus/48000/2",
        "a=fmtp:111 minptime=10;useinbandfec=1",
        "m=video 9 UDP/TLS/RTP/SAVPF 96 97 98",
        "a=rtpmap:96 VP8/90000",
        "a=rtpmap:97 rtx/90000",
        "a=fmtp:97 apt=96",
        "a=rtpmap:98 H264/90000",
        "a=fmtp:98 level-asymmetry-allowed=1;packetization-mode=1;profile-level-id=640c1f",
        "",
    ).joinToString("\r\n")

    @Test
    fun videoCodecsStartSharp() {
        val out = Sdp.startSharp(offer).split("\r\n")
        // VP8 had no fmtp line: it gets one straight after its rtpmap.
        assertEquals("a=fmtp:96 x-google-start-bitrate=1500;x-google-min-bitrate=300;x-google-max-bitrate=2500", out[out.indexOf("a=rtpmap:96 VP8/90000") + 1])
        assertTrue(out.single { it.startsWith("a=fmtp:98") }.endsWith(";x-google-start-bitrate=1500;x-google-min-bitrate=300;x-google-max-bitrate=2500"))
    }

    @Test
    fun audioAndRepairCodecsAreLeftAlone() {
        val out = Sdp.startSharp(offer)
        assertTrue("a=fmtp:111 minptime=10;useinbandfec=1\r\n" in out)
        assertTrue("a=fmtp:97 apt=96\r\n" in out)
        assertFalse(out.lines().any { it.startsWith("a=fmtp:111") && "x-google" in it })
        assertTrue(out.endsWith("\r\n"))
    }

    @Test
    fun runningTwiceChangesNothingMore() {
        val once = Sdp.startSharp(offer)
        assertEquals(once, Sdp.startSharp(once))
    }
}
