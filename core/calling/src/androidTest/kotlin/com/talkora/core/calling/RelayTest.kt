package com.talkora.core.calling

import android.Manifest
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.webrtc.PeerConnection
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A call that may only go through the relay (TURN) gets sound both ways. The relay servers and their short-lived login
 * come in as an argument, as the server hands them out during a call; without it the test is skipped.
 */
@RunWith(AndroidJUnit4::class)
class RelayTest {
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val servers: List<IceServerInfo>? = InstrumentationRegistry.getArguments().getString("relayServers")?.let {
        callJson.decodeFromString(ListSerializer(IceServerInfo.serializer()), String(Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP)))
    }

    @Test
    fun soundGoesThroughTheRelayOnly() = runBlocking {
        assumeTrue("no relay servers given", servers != null)
        val rtc = Rtc(context)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val a = rtc.session(servers!!, video = false, relayOnly = true)
        val b = rtc.session(servers, video = false, relayOnly = true)
        val states = listOf(a, b).associateWith { MutableStateFlow(PeerConnection.PeerConnectionState.NEW) }
        val sent = CopyOnWriteArrayList<String>()
        try {
            for ((from, to) in listOf(a to b, b to a)) {
                scope.launch {
                    for (event in from.events) when (event) {
                        is RtcEvent.Candidate -> {
                            sent += event.value.sdp
                            to.candidates(listOf(event.value))
                        }
                        is RtcEvent.Connection -> states.getValue(from).value = event.state
                        else -> Unit
                    }
                }
            }
            a.answered(b.answer(a.offer(restart = false)))
            withTimeout(40_000) {
                states.getValue(a).first { it == PeerConnection.PeerConnectionState.CONNECTED }
                states.getValue(b).first { it == PeerConnection.PeerConnectionState.CONNECTED }
            }
            assertTrue("relay addresses were offered", sent.isNotEmpty())
            assertTrue("only relay addresses: $sent", sent.all { " typ relay" in it })
            delay(1_500)
            val before = a.received()["audio"]!! to b.received()["audio"]!!
            delay(2_500)
            assertTrue("sound reaches a through the relay", a.received()["audio"]!! > before.first + 500)
            assertTrue("sound reaches b through the relay", b.received()["audio"]!! > before.second + 500)
        } finally {
            scope.cancel()
            a.close()
            b.close()
        }
    }
}
