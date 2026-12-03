package com.talkora.core.calling

import android.Manifest
import android.content.Context
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.talkora.core.contracts.*
import com.talkora.core.data.CallHint
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.MemoryCodeVerifierCache
import io.github.jan.supabase.auth.MemorySessionManager
import io.github.jan.supabase.auth.OtpType
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.auth.providers.builtin.Email
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.functions.Functions
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.webrtc.CapturerObserver
import org.webrtc.JavaI420Buffer
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoFrame
import org.webrtc.VideoSink
import java.net.URL
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Two people with real WebRTC and the local Supabase stack. Only the camera and the phone around them are stand-ins. */
@RunWith(AndroidJUnit4::class)
class CallTest {
    @get:Rule val timeout: Timeout = Timeout.seconds(150)
    @get:Rule val permissions: GrantPermissionRule = GrantPermissionRule.grant(Manifest.permission.RECORD_AUDIO)

    private val arguments = InstrumentationRegistry.getArguments()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val url = arguments.getString("talkoraUrl").orEmpty()
    private val key = arguments.getString("talkoraKey").orEmpty()
    private val mail = arguments.getString("talkoraMail").orEmpty()
    private val phones = mutableListOf<Phone>()
    private val rtc = Rtc(context)

    @Before fun needsLocalStack() = assumeTrue(url.isNotEmpty() && key.isNotEmpty() && mail.isNotEmpty())

    @After fun close() = runBlocking {
        phones.forEach { it.controller.current.value?.let { c -> it.controller.end(c.id) } }
        delay(700)
        phones.forEach { it.scope.cancel() }
    }

    /** Draws a moving grey picture. */
    private class FakeCamera : VideoCapturer {
        private var observer: CapturerObserver? = null
        @Volatile private var running = false
        val starts = AtomicInteger()

        override fun initialize(helper: SurfaceTextureHelper?, context: Context?, observer: CapturerObserver) { this.observer = observer }
        override fun startCapture(width: Int, height: Int, framerate: Int) {
            starts.incrementAndGet()
            running = true
            Thread {
                var shade = 0
                while (running) {
                    val buffer = JavaI420Buffer.allocate(320, 240)
                    val y = buffer.dataY
                    while (y.hasRemaining()) y.put((shade++ and 0xFF).toByte())
                    val frame = VideoFrame(buffer, 0, SystemClock.elapsedRealtimeNanos())
                    observer?.onFrameCaptured(frame)
                    frame.release()
                    Thread.sleep(66)
                }
            }.start()
        }
        override fun stopCapture() { running = false }
        override fun changeCaptureFormat(width: Int, height: Int, framerate: Int) = Unit
        override fun dispose() { running = false }
        override fun isScreencast() = false
    }

    private class FakeAudio : CallAudio {
        override val routes = MutableStateFlow(CallAudio.Routes(AudioRoute.EARPIECE, listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER)))
        override val interrupted = MutableStateFlow(false)
        @Volatile var running = false
        @Volatile var sound = "quiet"
        override fun start(video: Boolean) { running = true }
        override fun stop() { running = false }
        override fun select(route: AudioRoute) { routes.value = routes.value.copy(current = route) }
        override fun ring() { sound = "ring" }
        override fun ringback() { sound = "ringback" }
        override fun quiet() { sound = "quiet" }
    }

    private class FakePlatform : CallPlatform {
        override val visible = MutableStateFlow(true)
        @Volatile var missing: String? = null
        @Volatile var shown = "nothing"
        val missed = AtomicInteger()
        override fun missingPermission(video: Boolean) = missing
        override fun show(call: CallState) { shown = "ongoing" }
        override fun showIncoming(call: CallState) { shown = "incoming" }
        override fun showMissed(call: CallState) { missed.incrementAndGet() }
        override fun clear() { shown = "nothing" }
    }

    private inner class Phone(val client: io.github.jan.supabase.SupabaseClient, val id: UserId) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val audio = FakeAudio()
        val platform = FakePlatform()
        val camera = FakeCamera()
        val me = MutableStateFlow<UserId?>(id)
        val hints = MutableSharedFlow<CallHint>(extraBufferCapacity = 64)
        val server = CallServer(client)
        var sessions = 0
        /** How call keys are locked; set before calling. */
        @Volatile var sealing: CallSealing = CallSealing.None
        val controller = CallController(
            server, hints, me, { servers, video -> sessions++; rtc.session(servers, video) { camera } }, audio, platform, scope,
            sealing = object : CallSealing {
                override suspend fun start(peer: String) = sealing.start(peer)
                override suspend fun open(peer: String, wrap: String) = sealing.open(peer, wrap)
                override suspend fun expected(peer: String) = sealing.expected(peer)
            },
        )

        init {
            phones += this
            scope.launch {
                val channel = client.channel("user:${id.value}") { isPrivate = true }
                launch { channel.broadcastFlow<JsonObject>("call").collect { hints.emit(CallHint.CALL) } }
                launch { channel.broadcastFlow<JsonObject>("signal").collect { hints.emit(CallHint.SIGNAL) } }
                channel.subscribe(blockUntilSubscribed = true)
                hints.emit(CallHint.CALL)
            }
        }

        suspend fun until(what: String, ok: (CallState?) -> Boolean): CallState? {
            var seen: CallState? = null
            return try {
                withTimeout(25_000) { controller.current.first { seen = it; ok(it) } }
            } catch (_: TimeoutCancellationException) {
                throw AssertionError("$what; last seen: ${seen?.phase} ${seen?.outcome}")
            }
        }

        suspend fun phase(phase: CallPhase) = until("waiting for $phase") { it?.phase == phase }!!
        suspend fun gone() = until("waiting for no call") { it == null }
        suspend fun answer(): CallState = phase(CallPhase.INCOMING_RINGING).also {
            assertEquals(AppResult.Success(Unit), controller.accept(it.id))
        }
    }

    private fun newClient() = createSupabaseClient(url, key) {
        httpEngine = OkHttp.create()
        install(Auth) {
            sessionManager = MemorySessionManager()
            codeVerifierCache = MemoryCodeVerifierCache()
            enableLifecycleCallbacks = false
            autoLoadFromStorage = false
        }
        install(Postgrest)
        install(Functions)
        install(Realtime)
    }

    private suspend fun join(): Phone {
        val address = "c${UUID.randomUUID()}@example.com"
        val client = newClient()
        client.auth.signUpWith(Email) { email = address; password = "correct horse 42" }
        val code = withTimeout(15_000) {
            var found: String? = null
            while (found == null) {
                val list = URL("$mail/api/v1/search?query=to:$address").readText()
                val body = Regex("\"ID\":\"([^\"]+)\"").find(list)?.let { URL("$mail/api/v1/message/${it.groupValues[1]}").readText() }.orEmpty()
                found = Regex("strong(?:>|\\\\u003e)(\\d{6})(?:<|\\\\u003c)").find(body)?.groupValues?.get(1)
                if (found == null) delay(200)
            }
            found
        }
        client.auth.verifyEmailOtp(OtpType.Email.EMAIL, address, code)
        client.postgrest.rpc("claim_username", buildJsonObject { put("username", "c" + UUID.randomUUID().toString().replace("-", "").take(12)) })
        return Phone(client, UserId(client.auth.currentUserOrNull()!!.id)).also { delay(500) } // Connected, as an open app is.
    }

    /** Two people who accepted each other, and a third for the first two when needed. */
    private suspend fun friends(count: Int = 2): List<Phone> = kotlinx.coroutines.coroutineScope {
        val all = (1..count).map { async { join() } }.awaitAll()
        for (i in all.indices) for (j in i + 1 until all.size) {
            all[i].client.postgrest.rpc("add_friend", buildJsonObject { put("user_id", all[j].id.value) })
            all[j].client.postgrest.rpc("add_friend", buildJsonObject { put("user_id", all[i].id.value) })
            all[i].client.postgrest.rpc("open_direct_conversation", buildJsonObject { put("user_id", all[j].id.value) })
        }
        all
    }

    private fun <T> AppResult<T>.ok(): T = (this as? AppResult.Success)?.value ?: throw AssertionError(toString())

    private suspend fun received(phone: Phone): Map<String, Long> = phone.controller.session.value!!.received().also { android.util.Log.i("CallTest", "received $it") }

    /** Stands in for the Signal locking of the key (tested in the data module): both phones share the same table. */
    private class SharedKeys(private val table: java.util.concurrent.ConcurrentHashMap<String, ByteArray>) : CallSealing {
        override suspend fun start(peer: String): Pair<ByteArray, String> {
            val key = SealedSignals.newKey()
            val wrap = UUID.randomUUID().toString()
            table[wrap] = key
            return key to wrap
        }
        override suspend fun open(peer: String, wrap: String) = table[wrap]
        override suspend fun expected(peer: String) = true
    }

    @Test
    fun sealedCallSetupConnectsAndTheServerCannotReadIt() = runBlocking {
        val (a, b) = friends()
        val table = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        a.sealing = SharedKeys(table)
        b.sealing = SharedKeys(table)
        val id = a.controller.start(b.id, video = false).ok()
        b.answer()
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        // What the server holds, from each side: sealed offer, answer and candidates, no readable setup.
        val fromA = b.server.signals(id.value, 0)
        val fromB = a.server.signals(id.value, 0)
        assertTrue("a sent an offer and candidates", fromA.any { it.kind == "offer" } && fromA.any { it.kind == "candidate" })
        assertTrue("b sent an answer", fromB.any { it.kind == "answer" })
        for (s in fromA + fromB) {
            assertTrue("sealed: ${s.kind}", s.payload.startsWith("relay-e1:"))
            assertFalse("no fingerprint readable", "fingerprint" in s.payload || "candidate:" in s.payload)
        }
    }

    @Test
    fun readableSetupIsRefusedWhenTheCallerSealsCalls() = runBlocking {
        val (a, b) = friends()
        // a's app sends setup readable, but b knows a's phones all seal it: so it can't be a's.
        b.sealing = SharedKeys(java.util.concurrent.ConcurrentHashMap())
        a.controller.start(b.id, video = false).ok()
        b.answer()
        delay(8_000)
        assertTrue("b never connects to it", b.controller.current.value?.phase != CallPhase.ACTIVE)
        assertTrue("b sent no answer", a.server.signals(a.controller.current.value?.id?.value ?: return@runBlocking, 0).none { it.kind == "answer" })
    }

    @Test
    fun audioCallConnectsAndSoundArrivesBothWays() = runBlocking {
        val (a, b) = friends()
        val id = a.controller.start(b.id, video = false).ok()
        assertEquals("ringback", a.audio.sound)
        assertEquals(CallPhase.OUTGOING_RINGING, a.controller.current.value!!.phase)
        val incoming = b.phase(CallPhase.INCOMING_RINGING)
        assertEquals(id, incoming.id)
        assertEquals(a.id, incoming.peer.id)
        assertEquals("ring", b.audio.sound)
        assertNull("no connection before answering", b.controller.session.value)
        b.answer()
        assertEquals("quiet", b.audio.sound)
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        assertEquals("quiet", a.audio.sound)
        assertEquals("ongoing", a.platform.shown)
        assertTrue(a.audio.running && b.audio.running)

        delay(1_500)
        val before = received(a)["audio"]!! to received(b)["audio"]!!
        delay(2_000)
        assertTrue("sound reaches a", received(a)["audio"]!! > before.first + 500)
        assertTrue("sound reaches b", received(b)["audio"]!! > before.second + 500)

        assertEquals(AppResult.Success(Unit), b.controller.end(id))
        assertEquals(CallOutcome.COMPLETED, b.phase(CallPhase.ENDED).outcome)
        assertEquals(CallOutcome.COMPLETED, a.phase(CallPhase.ENDED).outcome)
        a.gone()
        b.gone()
        assertFalse(a.audio.running || b.audio.running)
        assertNull(a.controller.session.value)
        val record = withTimeout(10_000) { a.controller.observeHistory().first { it.isNotEmpty() } }.single()
        assertEquals(CallOutcome.COMPLETED, record.outcome)
        assertTrue(record.outgoing && record.durationSeconds in 2..60)
        assertEquals(b.id, record.peer.id)
        assertFalse(withTimeout(10_000) { b.controller.observeHistory().first { it.isNotEmpty() } }.single().outgoing)
    }

    @Test
    fun anAudioCallTurnsIntoAVideoCall() = runBlocking {
        val (a, b) = friends()
        val id = a.controller.start(b.id, video = false).ok()
        b.answer()
        a.until("connected, and video is possible") { it?.phase == CallPhase.ACTIVE && it.canAddVideo }
        b.until("for both") { it?.phase == CallPhase.ACTIVE && it.canAddVideo }
        assertEquals("an audio call does not open the camera", 0, a.camera.starts.get() + b.camera.starts.get())
        a.controller.turnIntoVideo()
        a.until("my camera is on") { it?.video == true && it.cameraOn }
        b.until("they see it") { it?.video == true && it.remoteVideoOn && !it.cameraOn }
        val frames = AtomicInteger()
        val sink = VideoSink { frames.incrementAndGet() }
        val track = withTimeout(10_000) { b.controller.session.value!!.remoteVideo.first { it != null } }!!
        track.addSink(sink)
        withTimeout(15_000) { while (frames.get() < 10) delay(100) }
        track.removeSink(sink)
        assertEquals("theirs stays off until they choose", 0, b.camera.starts.get())
        b.controller.setCameraOn(true)
        a.until("and then both") { it?.remoteVideoOn == true }
        assertTrue(b.camera.starts.get() >= 1)
        a.controller.end(id)
        b.gone()
        a.gone()
        Unit
    }

    @Test
    fun videoCallShowsBothPicturesAndTheCameraTurnsOff() = runBlocking {
        val (a, b) = friends()
        a.controller.start(b.id, video = true).ok()
        assertFalse("not filming before answering", b.phase(CallPhase.INCOMING_RINGING).cameraOn)
        assertEquals(0, b.camera.starts.get())
        b.answer()
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        for ((from, to) in listOf(a to b, b to a)) {
            to.until("sees the other's camera is on") { it?.remoteVideoOn == true }
            val frames = AtomicInteger()
            val sink = VideoSink { frames.incrementAndGet() }
            val track = withTimeout(10_000) { to.controller.session.value!!.remoteVideo.first { it != null } }!!
            track.addSink(sink)
            withTimeout(15_000) { while (frames.get() < 10) delay(100) }
            track.removeSink(sink)
            assertTrue(from.camera.starts.get() >= 1)
        }
        a.controller.setCameraOn(false)
        b.until("learns the camera is off") { it?.remoteVideoOn == false }
        a.controller.setCameraOn(true)
        b.until("and on again") { it?.remoteVideoOn == true }
        a.platform.visible.value = false
        b.until("off while the app is not on screen") { it?.remoteVideoOn == false }
        a.platform.visible.value = true
        b.until("back with the app") { it?.remoteVideoOn == true }
        a.controller.setMicMuted(true)
        a.until("muted") { it?.micMuted == true }
        a.controller.end(a.controller.current.value!!.id)
        b.gone()
        a.gone()
        Unit
    }

    @Test
    fun declineCancelAndMiss() = runBlocking {
        val (a, b) = friends()
        a.controller.start(b.id, video = false).ok()
        b.controller.decline(b.phase(CallPhase.INCOMING_RINGING).id)
        assertEquals(CallOutcome.DECLINED, a.phase(CallPhase.ENDED).outcome)
        assertEquals(0, b.platform.missed.get())
        a.gone(); b.gone()

        b.platform.visible.value = false
        val id = a.controller.start(b.id, video = true).ok()
        b.phase(CallPhase.INCOMING_RINGING)
        delay(300)
        assertEquals("a notification rings when the app is not on screen", "incoming", b.platform.shown)
        a.controller.end(id)
        b.gone()
        assertEquals("quiet", b.audio.sound)
        assertEquals("then says who called", 1, b.platform.missed.get())
        a.gone()
        val history = withTimeout(10_000) { b.controller.observeHistory().first { it.size == 2 } }
        assertEquals(listOf(CallOutcome.MISSED, CallOutcome.DECLINED), history.map { it.outcome })
        assertEquals(0, b.sessions)
    }

    @Test
    fun busyPeopleAreNotRung() = runBlocking {
        val (a, b, c) = friends(3)
        a.controller.start(b.id, video = false).ok()
        b.answer()
        a.phase(CallPhase.ACTIVE)
        c.controller.start(b.id, video = false).ok()
        assertEquals(CallOutcome.BUSY, c.phase(CallPhase.ENDED).outcome)
        assertEquals(CallPhase.ACTIVE, b.phase(CallPhase.ACTIVE).phase)
        assertTrue("one call at a time", b.controller.start(c.id, false) is AppResult.Failure)
    }

    @Test
    fun callingEachOtherAtOnceMakesOneCall() = runBlocking {
        val (a, b) = friends()
        val both = listOf(async { a.controller.start(b.id, false) }, async { b.controller.start(a.id, false) }).awaitAll()
        assertTrue(both.toString(), both.any { it is AppResult.Success })
        if (both.any { it is AppResult.Failure }) {
            // The second person's attempt lost the race; the first one's call is ringing for them.
            (if (both[0] is AppResult.Success) b else a).answer()
        }
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        assertEquals(a.controller.current.value!!.id, b.controller.current.value!!.id)
    }

    @Test
    fun anotherPhoneOfTheSamePersonStopsRinging() = runBlocking {
        val (a, b) = friends()
        val tablet = Phone(b.client, b.id)
        a.controller.start(b.id, video = false).ok()
        tablet.hints.emit(CallHint.CALL)
        tablet.phase(CallPhase.INCOMING_RINGING)
        b.answer()
        tablet.hints.emit(CallHint.CALL)
        tablet.gone()
        assertEquals(0, tablet.platform.missed.get())
        assertEquals(0, tablet.sessions)
        a.phase(CallPhase.ACTIVE)
        assertEquals(CallPhase.ACTIVE, b.phase(CallPhase.ACTIVE).phase)
    }

    @Test
    fun withoutPermissionNothingStartsButItKeepsRinging() = runBlocking {
        val (a, b) = friends()
        a.platform.missing = Manifest.permission.RECORD_AUDIO
        assertEquals(AppResult.Failure(AppError.PermissionMissing(Manifest.permission.RECORD_AUDIO)), a.controller.start(b.id, false))
        a.platform.missing = null
        a.controller.start(b.id, video = false).ok()
        val call = b.phase(CallPhase.INCOMING_RINGING)
        b.platform.missing = Manifest.permission.RECORD_AUDIO
        assertTrue(b.controller.accept(call.id) is AppResult.Failure)
        assertEquals(CallPhase.INCOMING_RINGING, b.controller.current.value!!.phase)
        b.platform.missing = null
        b.answer()
        a.phase(CallPhase.ACTIVE)
        Unit
    }

    @Test
    fun theOtherPhoneVanishingEndsTheCall() = runBlocking {
        val (a, b) = friends()
        a.controller.start(b.id, video = false).ok()
        b.answer()
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        // The connection dies without a goodbye, as when a battery runs out.
        val session = b.controller.session.value!!
        b.scope.cancel()
        session.close()
        withTimeout(60_000) { a.controller.current.first { it?.phase == CallPhase.RECONNECTING || it?.phase == CallPhase.ENDED } }
        val ended = withTimeout(60_000) { a.controller.current.first { it?.phase == CallPhase.ENDED } }!!
        assertEquals(CallOutcome.FAILED, ended.outcome)
        a.gone()
        Unit
    }

    @Test
    fun aConnectionIsRepairedByAnIceRestart() = runBlocking {
        val (a, b) = friends()
        a.controller.start(b.id, video = false).ok()
        b.answer()
        a.phase(CallPhase.ACTIVE)
        b.phase(CallPhase.ACTIVE)
        // The callee asks; the caller offers again; sound goes on.
        b.server.send(b.controller.current.value!!.id.value, "restart", "{}")
        delay(4_000)
        val before = received(b)["audio"]!!
        delay(2_000)
        assertTrue("sound continues after the restart", received(b)["audio"]!! > before + 500)
        assertEquals(CallPhase.ACTIVE, a.controller.current.value!!.phase)
        assertEquals(CallPhase.ACTIVE, b.controller.current.value!!.phase)
    }

    @Test
    fun aStrangerCannotCall() = runBlocking {
        val (a, b) = listOf(async { join() }, async { join() }).awaitAll()
        assertEquals(AppResult.Failure(AppError.NotFriends), a.controller.start(b.id, video = false))
        delay(1_500)
        assertNull(b.controller.current.value)
    }

    @Test
    fun signingOutHangsUp() = runBlocking {
        val (a, b) = friends()
        a.controller.start(b.id, video = false).ok()
        b.answer()
        a.phase(CallPhase.ACTIVE)
        b.me.value = null
        assertEquals(CallOutcome.COMPLETED, a.phase(CallPhase.ENDED).outcome)
        b.gone()
        assertTrue(withTimeout(5_000) { b.controller.observeHistory().first() }.isEmpty())
    }
}
