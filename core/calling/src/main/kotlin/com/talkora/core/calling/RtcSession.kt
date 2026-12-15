package com.talkora.core.calling

import android.content.Context
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.webrtc.AudioTrack
import org.webrtc.Camera2Enumerator
import org.webrtc.CameraVideoCapturer
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.RtpCapabilities
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpParameters
import org.webrtc.RtpReceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@Serializable
internal data class IceServerInfo(val urls: List<String>, val username: String? = null, val credential: String? = null)

@Serializable
internal data class CandidateInfo(val mid: String, val line: Int, val sdp: String)

internal val callJson = Json { ignoreUnknownKeys = true }

internal sealed interface RtcEvent {
    data class Candidate(val value: CandidateInfo) : RtcEvent
    data class Connection(val state: PeerConnection.PeerConnectionState) : RtcEvent
    data class RemoteCamera(val on: Boolean) : RtcEvent
    data class Reaction(val emoji: String) : RtcEvent

    /** The other person hung up: said over the call itself, so this phone ends at once instead of waiting for the server. */
    data object Hangup : RtcEvent
}

/** The WebRTC engine, once per process. */
internal class Rtc(private val context: Context) {
    val egl: EglBase by lazy { EglBase.create() }

    val factory: PeerConnectionFactory by lazy {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions(),
        )
        val audio = JavaAudioDeviceModule.builder(context).createAudioDeviceModule()
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(audio)
            .setVideoEncoderFactory(DefaultVideoEncoderFactory(egl.eglBaseContext, true, true))
            .setVideoDecoderFactory(DefaultVideoDecoderFactory(egl.eglBaseContext))
            .createPeerConnectionFactory()
            .also { audio.release() } // The factory holds its own reference.
    }

    /** The front camera, or any camera, or none. */
    fun camera(): VideoCapturer? {
        val cameras = Camera2Enumerator(context)
        val names = cameras.deviceNames.toList()
        val name = names.firstOrNull(cameras::isFrontFacing) ?: names.firstOrNull() ?: return null
        return cameras.createCapturer(name, null)
    }

    fun session(servers: List<IceServerInfo>, video: Boolean, relayOnly: Boolean = false, camera: () -> VideoCapturer? = ::camera) =
        RtcSession(context, this, servers, camera, video, relayOnly)

    /** A connection in a group call: it sends the call's one [SharedCamera]. */
    fun groupSession(servers: List<IceServerInfo>, shared: SharedCamera) =
        RtcSession(context, this, servers, ::camera, video = false, relayOnly = false, shared = shared)

    fun sharedCamera() = SharedCamera(context, this, ::camera)
}

/** One connection to one person. */
internal class RtcSession(
    private val context: Context,
    private val rtc: Rtc,
    servers: List<IceServerInfo>,
    private val makeCamera: () -> VideoCapturer?,
    video: Boolean,
    relayOnly: Boolean,
    /** In a group call: the call's one camera, which this connection sends but does not own. */
    private val shared: SharedCamera? = null,
) {
    /** Made when the camera is first wanted: an audio call does not open it. */
    private var capturer: VideoCapturer? = null
    private var screenCapturer: org.webrtc.ScreenCapturerAndroid? = null
    /** The screen gets its own texture helper: sharing the camera's left it waiting on the camera's last frame. */
    private var screenHelper: SurfaceTextureHelper? = null
    @Volatile private var screenFrames = 0
    val events = Channel<RtcEvent>(Channel.UNLIMITED)

    private val _remoteVideo = MutableStateFlow<VideoTrack?>(null)
    val remoteVideo: StateFlow<VideoTrack?> = _remoteVideo
    val localVideo: VideoTrack
    var frontCamera = true
        private set

    private val lock = Mutex()
    private val early = mutableListOf<CandidateInfo>()
    @Volatile private var closed = false
    private var capturing = false
    private var cameraOn = false
    private val helper: SurfaceTextureHelper?
    private val videoSource: VideoSource
    private var audioSource = rtc.factory.createAudioSource(audioConstraints(quiet = true))
    private var audioTrack: AudioTrack = rtc.factory.createAudioTrack("audio", audioSource)
    @Volatile private var noiseCancelling = true
    private val connection: PeerConnection
    private val state: DataChannel
    private val videoSender: org.webrtc.RtpSender
    private val audioSender: org.webrtc.RtpSender
    @Volatile private var slowNetwork = false
    @Volatile private var savingData = false

    init {
        val config = PeerConnection.RTCConfiguration(
            servers.map {
                PeerConnection.IceServer.builder(it.urls).apply {
                    it.username?.let(::setUsername)
                    it.credential?.let(::setPassword)
                }.createIceServer()
            },
        ).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            if (relayOnly) iceTransportsType = PeerConnection.IceTransportsType.RELAY
        }
        connection = checkNotNull(rtc.factory.createPeerConnection(config, Observer())) { "no connection" }
        audioSender = connection.addTrack(audioTrack, listOf("talkora"))
        // On a weak network the voice goes first: picture gives way before sound does, and sound may use longer
        // packets (less overhead) when the network can carry little.
        runCatching {
            audioSender.parameters = audioSender.parameters.apply {
                encodings.forEach {
                    it.networkPriority = 3 // org.webrtc.Priority.HIGH
                    it.bitratePriority = AUDIO_PRIORITY
                    it.adaptiveAudioPacketTime = true
                }
            }
        }

        // Every call carries a picture channel, so an audio call can turn into a video call without starting over.
        // Until the camera is on it sends nothing.
        val track: VideoTrack
        if (shared != null) {
            videoSource = shared.source
            track = shared.track
            helper = null
        } else {
            videoSource = rtc.factory.createVideoSource(false)
            track = rtc.factory.createVideoTrack("video", videoSource)
            track.setEnabled(false)
            helper = SurfaceTextureHelper.create("camera", rtc.egl.eglBaseContext)
        }
        localVideo = track
        if (video) openCamera()
        val sender = connection.addTrack(track, listOf("talkora"))
        videoSender = sender
        // Sharp picture: keeping the frame rate at any cost made WebRTC drop to a blurry resolution as soon as the
        // network or the encoder struggled. Balanced gives up a little of each, with more room to send.
        sender.parameters = sender.parameters.apply {
            degradationPreference = RtpParameters.DegradationPreference.BALANCED
            encodings.forEach {
                it.maxBitrateBps = fullVideoBps
                it.maxFramerate = fullFps
            }
        }
        // The phone's hardware H.264 encoder first: it keeps 720p without heating the CPU, which software VP8 does not.
        connection.transceivers.firstOrNull { it.sender.id() == sender.id() }?.let { transceiver ->
            runCatching {
                val codecs = rtc.factory.getRtpSenderCapabilities(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO).codecs
                transceiver.setCodecPreferences(codecs.sortedBy(::codecRank))
            }
        }
        // Both sides create it, so nobody waits for the other to announce it.
        state = connection.createDataChannel("state", DataChannel.Init().apply { negotiated = true; id = 0 })
        state.registerObserver(object : DataChannel.Observer {
            override fun onBufferedAmountChange(previous: Long) = Unit
            override fun onStateChange() {
                if (!closed && state.state() == DataChannel.State.OPEN) announceCamera()
            }

            override fun onMessage(buffer: DataChannel.Buffer) {
                val bytes = ByteArray(buffer.data.remaining().coerceAtMost(100)).also { buffer.data.get(it) }
                val msg = String(bytes)
                when {
                    msg == "camera:on" -> {
                        android.util.Log.w("RelayShare", "other phone says camera:on")
                        events.trySend(RtcEvent.RemoteCamera(true))
                    }
                    msg == "camera:off" -> {
                        android.util.Log.w("RelayShare", "other phone says camera:off")
                        events.trySend(RtcEvent.RemoteCamera(false))
                    }
                    msg == "bye" -> events.trySend(RtcEvent.Hangup)
                    msg.startsWith("react:") -> {
                        val emoji = msg.removePrefix("react:").trim().take(16)
                        if (emoji.isNotEmpty()) events.trySend(RtcEvent.Reaction(emoji))
                    }
                }
            }
        })
    }

    suspend fun offer(restart: Boolean): String = lock.withLock {
        val constraints = MediaConstraints().apply {
            if (restart) mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
        }
        val sdp = describe { connection.createOffer(it, constraints) }
        apply { connection.setLocalDescription(it, sdp) }
        Sdp.startSharp(sdp.description)
    }

    suspend fun answer(offer: String): String = lock.withLock {
        apply { connection.setRemoteDescription(it, SessionDescription(SessionDescription.Type.OFFER, offer)) }
        addEarly()
        val sdp = describe { connection.createAnswer(it, MediaConstraints()) }
        apply { connection.setLocalDescription(it, sdp) }
        Sdp.startSharp(sdp.description)
    }

    suspend fun answered(answer: String) = lock.withLock {
        if (closed) return@withLock
        // A repeated answer is not an error.
        if (connection.signalingState() != PeerConnection.SignalingState.HAVE_LOCAL_OFFER) return@withLock
        apply { connection.setRemoteDescription(it, SessionDescription(SessionDescription.Type.ANSWER, answer)) }
        addEarly()
    }

    suspend fun candidates(list: List<CandidateInfo>) = lock.withLock {
        if (closed) return@withLock
        early += list
        if (connection.remoteDescription != null) addEarly()
    }

    private fun addEarly() {
        early.forEach { connection.addIceCandidate(IceCandidate(it.mid, it.line, it.sdp)) }
        early.clear()
    }

    /**
     * Noise cancelling: the phone's own noise filter plus WebRTC's, at its strongest, and a filter for low hum like
     * fans and traffic. Off sends the microphone as it is, for music. The microphone gets a new source and track,
     * swapped in on the same sender, so the call carries on without renegotiating.
     */
    @Synchronized
    fun setNoiseCancelling(on: Boolean) {
        if (closed || on == noiseCancelling) return
        noiseCancelling = on
        val source = rtc.factory.createAudioSource(audioConstraints(quiet = on))
        val track = rtc.factory.createAudioTrack("audio-${System.nanoTime()}", source)
        track.setEnabled(audioTrack.enabled())
        if (!audioSender.setTrack(track, false)) {
            track.dispose()
            source.dispose()
            noiseCancelling = !on
            return
        }
        audioTrack.dispose()
        audioSource.dispose()
        audioTrack = track
        audioSource = source
    }

    @Synchronized
    fun setMic(on: Boolean) {
        if (closed) return
        audioTrack.setEnabled(on)
    }

    /** The camera is on and there is one. */
    val cameraWorks: Boolean get() = cameraOn && (if (shared != null) shared.on else capturer != null)

    /** A group call shares one picture with every connection, so each may send less than a one-to-one call. */
    private val fullVideoBps get() = if (shared != null) GROUP_VIDEO_BPS else MAX_VIDEO_BPS
    private val fullFps get() = if (shared != null) 24 else 30

    private fun openCamera(): VideoCapturer? {
        if (shared != null || helper == null) return null // The group call opens its own camera.
        capturer?.let { return it }
        return makeCamera()?.also {
            it.initialize(helper, context, videoSource.capturerObserver)
            capturer = it
        }
    }

    /** Whether the other phone agreed to a picture channel; phones on older versions of the app did not. */
    val canSendVideo: Boolean
        @Synchronized get() = !closed && connection.transceivers.any {
            it.mediaType == org.webrtc.MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO &&
                (it.currentDirection == org.webrtc.RtpTransceiver.RtpTransceiverDirection.SEND_RECV ||
                    it.currentDirection == org.webrtc.RtpTransceiver.RtpTransceiverDirection.SEND_ONLY)
        }

    /** Off means the camera itself is released, not just hidden. */
    @Synchronized
    fun setCamera(on: Boolean) {
        cameraOn = on
        if (closed) return
        if (shared != null) {
            // The group call films; this connection only says whether the picture is coming.
            announceCamera()
            return
        }
        // While screen sharing is active, keep the shared screen video track enabled.
        if (screenCapturer != null) return
        val capturer = if (on) openCamera() else capturer
        if (capturer == null) {
            cameraOn = false
            announceCamera()
            return
        }
        if (on && !capturing) capturer.startCapture(1280, 720, 30)
        if (!on && capturing) {
            try {
                capturer.stopCapture()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        capturing = on
        localVideo.setEnabled(on)
        announceCamera()
    }

    @Synchronized
    fun switchCamera(done: (front: Boolean) -> Unit) {
        if (closed || shared != null) return
        (capturer as? CameraVideoCapturer)?.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(front: Boolean) {
                frontCamera = front
                done(front)
            }

            override fun onCameraSwitchError(error: String?) = Unit
        })
    }

    @Synchronized
    private fun announceCamera() {
        if (closed || state.state() != DataChannel.State.OPEN) return
        val on = cameraWorks || screenCapturer != null
        state.send(DataChannel.Buffer(ByteBuffer.wrap((if (on) "camera:on" else "camera:off").toByteArray()), false))
    }

    /** Tells the other phone straight away that this side hung up. */
    @Synchronized
    fun sendBye() {
        if (closed || state.state() != DataChannel.State.OPEN) return
        runCatching { state.send(DataChannel.Buffer(ByteBuffer.wrap("bye".toByteArray()), false)) }
    }

    @Synchronized
    fun sendReaction(emoji: String) {
        if (closed || state.state() != DataChannel.State.OPEN) return
        val payload = "react:${emoji.take(16)}".toByteArray()
        state.send(DataChannel.Buffer(ByteBuffer.wrap(payload), false))
    }

    @Synchronized
    fun startScreenShare(permissionData: android.content.Intent, onStopped: () -> Unit): Boolean {
        if (closed || shared != null) return false
        var sc: org.webrtc.ScreenCapturerAndroid? = null
        return try {
            if (capturing) {
                runCatching { capturer?.stopCapture() }
                capturing = false
            }
            screenCapturer?.let {
                runCatching { it.stopCapture() }
                runCatching { it.dispose() }
            }
            screenCapturer = null
            screenHelper?.dispose()
            val screenTextures = checkNotNull(SurfaceTextureHelper.create("screen", rtc.egl.eglBaseContext)) { "no screen texture" }
            screenHelper = screenTextures
            screenFrames = 0
            val source = videoSource.capturerObserver
            val counting = object : org.webrtc.CapturerObserver {
                override fun onCapturerStarted(success: Boolean) {
                    android.util.Log.w("RelayShare", "screen capturer started=$success")
                    source.onCapturerStarted(success)
                }

                override fun onCapturerStopped() = source.onCapturerStopped()

                override fun onFrameCaptured(frame: org.webrtc.VideoFrame) {
                    if (screenFrames++ == 0) android.util.Log.w("RelayShare", "first screen frame ${frame.rotatedWidth}x${frame.rotatedHeight}")
                    source.onFrameCaptured(frame)
                }
            }
            val created = org.webrtc.ScreenCapturerAndroid(
                permissionData,
                object : android.media.projection.MediaProjection.Callback() {
                    override fun onStop() {
                        onStopped()
                    }
                },
            )
            sc = created
            created.initialize(screenTextures, context, counting)
            // The screen's own shape, with its long side at most 1280, so nothing is stretched or cut.
            val metrics = context.resources.displayMetrics
            val longSide = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1)
            val scale = minOf(1f, 1280f / longSide)
            // Many phone video encoders (MediaTek and Exynos among them) only take sizes in steps of 16; an odd
            // width such as 590 gives the other phone a black or frozen picture.
            val w = ((metrics.widthPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
            val h = ((metrics.heightPixels * scale).toInt() / 16 * 16).coerceAtLeast(16)
            created.startCapture(w, h, 15)
            screenCapturer = created
            // Text on a shared screen must stay readable: keep the size and let the frame rate give way instead.
            runCatching {
                videoSender.parameters = videoSender.parameters.apply {
                    degradationPreference = RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION
                }
            }
            localVideo.setEnabled(true)
            announceCamera()
            android.util.Log.w("RelayShare", "screen capture started ${w}x$h, track on=${localVideo.enabled()}")
            true
        } catch (e: Exception) {
            android.util.Log.w("RelayShare", "screen capture failed to start", e)
            sc?.let {
                runCatching { it.stopCapture() }
                runCatching { it.dispose() }
            }
            screenCapturer = null
            screenHelper?.let { runCatching { it.dispose() } }
            screenHelper = null
            if (!closed && cameraOn) {
                capturer?.let {
                    runCatching {
                        it.startCapture(1280, 720, 30)
                        capturing = true
                    }
                }
                localVideo.setEnabled(capturing)
                announceCamera()
            }
            false
        }
    }

    @Synchronized
    fun stopScreenShare() {
        val sc = screenCapturer ?: return
        screenCapturer = null
        runCatching { sc.stopCapture() }
        runCatching { sc.dispose() }
        screenHelper?.let { runCatching { it.dispose() } }
        screenHelper = null
        android.util.Log.w("RelayShare", "screen capture stopped after $screenFrames frames", Throwable("stopped from"))
        runCatching {
            videoSender.parameters = videoSender.parameters.apply {
                degradationPreference = RtpParameters.DegradationPreference.BALANCED
            }
        }
        if (!closed && cameraOn) {
            (capturer ?: openCamera())?.let {
                runCatching { it.startCapture(1280, 720, 30); capturing = true }
            }
            localVideo.setEnabled(capturing)
        } else if (!closed) {
            localVideo.setEnabled(false)
        }
        announceCamera()
    }

    /**
     * On a slow or lossy network the picture asks for less (a lower ceiling and 15 frames a second, so each frame
     * stays sharp and the sound keeps flowing); once the network recovers it goes back to full quality.
     */
    fun fitNetwork(slow: Boolean) {
        synchronized(this) {
            if (closed || slow == slowNetwork) return
            slowNetwork = slow
            applyCeiling()
        }
    }

    /**
     * Data saver on mobile data: a small picture (half the camera's size, 15 frames a second, at most 300 kbps) and
     * sound at 24 kbps, about a fifth of what a full-quality video call uses. Off again when the phone reaches Wi-Fi.
     */
    fun saveData(on: Boolean) {
        synchronized(this) {
            if (closed || on == savingData) return
            savingData = on
            applyCeiling()
        }
    }

    private fun applyCeiling() {
        runCatching {
            videoSender.parameters = videoSender.parameters.apply {
                encodings.forEach {
                    it.maxBitrateBps = when {
                        savingData -> LOW_DATA_VIDEO_BPS
                        slowNetwork -> minOf(SLOW_VIDEO_BPS, fullVideoBps)
                        else -> fullVideoBps
                    }
                    it.maxFramerate = if (savingData || slowNetwork) 15 else fullFps
                    it.scaleResolutionDownBy = if (savingData) 2.0 else 1.0
                }
            }
        }
        runCatching {
            audioSender.parameters = audioSender.parameters.apply {
                encodings.forEach { it.maxBitrateBps = if (savingData) LOW_DATA_AUDIO_BPS else null }
            }
        }
    }

    /** The share of our picture's packets the other phone reports lost lately, from 0 to 1. */
    suspend fun videoLoss(): Double? = suspendCancellableCoroutine { waiting ->
        synchronized(this) {
            if (closed) {
                if (waiting.isActive) waiting.resume(null)
                return@suspendCancellableCoroutine
            }
            try {
                connection.getStats { report ->
                    val lost = report.statsMap.values
                        .firstOrNull { it.type == "remote-inbound-rtp" && it.members["kind"] == "video" }
                        ?.members?.get("fractionLost") as? Number
                    if (waiting.isActive) waiting.resume(lost?.toDouble())
                }
            } catch (_: RuntimeException) {
                if (waiting.isActive) waiting.resume(null)
            }
        }
    }

    /** Writes what the picture channel is doing to the log, both ways: frames sent and frames shown. */
    fun logPicture() {
        synchronized(this) {
            if (closed) return
            runCatching {
                if (screenCapturer != null) android.util.Log.w("RelayShare", "screen frames captured so far=$screenFrames")
                connection.getStats { report ->
                    report.statsMap.values.filter { it.members["kind"] == "video" && (it.type == "outbound-rtp" || it.type == "inbound-rtp") }
                        .forEach {
                            val m = it.members
                            if (it.type == "outbound-rtp") {
                                android.util.Log.w(
                                    "RelayShare",
                                    "sending picture: encoded=${m["framesEncoded"]} sent=${m["framesSent"]} size=${m["frameWidth"]}x${m["frameHeight"]} " +
                                        "encoder=${m["encoderImplementation"]} limit=${m["qualityLimitationReason"]} bytes=${m["bytesSent"]}",
                                )
                            } else {
                                android.util.Log.w(
                                    "RelayShare",
                                    "receiving picture: received=${m["framesReceived"]} decoded=${m["framesDecoded"]} size=${m["frameWidth"]}x${m["frameHeight"]} " +
                                        "decoder=${m["decoderImplementation"]} bytes=${m["bytesReceived"]}",
                                )
                            }
                        }
                }
            }
        }
    }

    /** Current ICE candidate-pair round-trip time in milliseconds, or null if unavailable. */
    suspend fun roundTripMs(): Int? = suspendCancellableCoroutine { waiting ->
        synchronized(this) {
            if (closed) {
                if (waiting.isActive) waiting.resume(null)
                return@suspendCancellableCoroutine
            }
            try {
                connection.getStats { report ->
                    val rttSec = report.statsMap.values
                        .firstOrNull { it.type == "candidate-pair" && it.members["state"] == "succeeded" && it.members["nominated"] == true }
                        ?.members?.get("currentRoundTripTime") as? Number
                    if (waiting.isActive) waiting.resume(rttSec?.let { (it.toDouble() * 1000.0).toInt() })
                }
            } catch (_: RuntimeException) {
                if (waiting.isActive) waiting.resume(null)
            }
        }
    }

    /** Total bytes of sound and picture received. */
    suspend fun received(): Map<String, Long> = suspendCancellableCoroutine { waiting ->
        synchronized(this) {
            if (closed) {
                if (waiting.isActive) waiting.resume(emptyMap())
                return@suspendCancellableCoroutine
            }
            try {
                connection.getStats { report ->
                    if (waiting.isActive) {
                        waiting.resume(
                            report.statsMap.values.filter { it.type == "inbound-rtp" }.associate {
                                it.members["kind"].toString() to ((it.members["bytesReceived"] as? Number)?.toLong() ?: 0L)
                            },
                        )
                    }
                }
            } catch (_: RuntimeException) {
                if (waiting.isActive) waiting.resume(emptyMap())
            }
        }
    }

    /** Must not be called from a WebRTC callback. */
    @Synchronized
    fun close() {
        if (closed) return
        closed = true
        cameraOn = false
        stopScreenShare()
        if (capturing) {
            try {
                capturer?.stopCapture()
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: RuntimeException) {
            }
            capturing = false
        }
        _remoteVideo.value = null
        state.unregisterObserver()
        connection.close()
        state.dispose()
        connection.dispose()
        // A group call's camera belongs to the call, and goes when the call ends.
        if (shared == null) {
            capturer?.dispose()
            localVideo.dispose()
            videoSource.dispose()
            helper?.dispose()
        }
        audioTrack.dispose()
        audioSource.dispose()
        events.close()
    }

    private suspend fun describe(start: (SdpObserver) -> Unit): SessionDescription = suspendCancellableCoroutine { waiting ->
        start(object : SdpObserver {
            override fun onCreateSuccess(sdp: SessionDescription) = waiting.resume(sdp)
            override fun onCreateFailure(error: String?) = waiting.resumeWithException(IllegalStateException(error))
            override fun onSetSuccess() = Unit
            override fun onSetFailure(error: String?) = Unit
        })
    }

    private suspend fun apply(start: (SdpObserver) -> Unit): Unit = suspendCancellableCoroutine { waiting ->
        start(object : SdpObserver {
            override fun onSetSuccess() = waiting.resume(Unit)
            override fun onSetFailure(error: String?) = waiting.resumeWithException(IllegalStateException(error))
            override fun onCreateSuccess(sdp: SessionDescription?) = Unit
            override fun onCreateFailure(error: String?) = Unit
        })
    }

    private inner class Observer : PeerConnection.Observer {
        override fun onIceCandidate(candidate: IceCandidate) {
            events.trySend(RtcEvent.Candidate(CandidateInfo(candidate.sdpMid.orEmpty(), candidate.sdpMLineIndex, candidate.sdp)))
        }

        override fun onConnectionChange(newState: PeerConnection.PeerConnectionState) {
            events.trySend(RtcEvent.Connection(newState))
        }

        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
            (receiver.track() as? VideoTrack)?.let {
                android.util.Log.w("RelayShare", "picture track from the other phone arrived")
                _remoteVideo.value = it
            }
        }

        override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit
        override fun onAddStream(stream: MediaStream?) = Unit
        override fun onRemoveStream(stream: MediaStream?) = Unit
        override fun onDataChannel(channel: DataChannel?) = Unit
        override fun onRenegotiationNeeded() = Unit
    }
}

/** The picture's ceiling on a good network; WebRTC still goes lower whenever the network can't carry it. */
private const val MAX_VIDEO_BPS = 4_000_000

/** Each connection's ceiling in a group call, where the phone sends its picture to everyone separately. */
private const val GROUP_VIDEO_BPS = 700_000

/** The ceiling while the network is slow or losing packets (see RtcSession.fitNetwork). */
private const val SLOW_VIDEO_BPS = 600_000

/** The picture's ceiling with data saver on mobile data (see RtcSession.saveData). */
private const val LOW_DATA_VIDEO_BPS = 300_000

/** The sound's ceiling with data saver on mobile data: still clear speech with Opus. */
private const val LOW_DATA_AUDIO_BPS = 24_000

/** Sound gets four times the picture's share when the two compete for a weak network. */
private const val AUDIO_PRIORITY = 4.0

/** H.264 High first, then H.264, VP8, VP9; repair and redundancy codecs keep their place after them. */
private fun codecRank(codec: RtpCapabilities.CodecCapability): Int = when {
    codec.name.equals("H264", true) && codec.parameters["profile-level-id"]?.startsWith("64") == true -> 0
    codec.name.equals("H264", true) -> 1
    codec.name.equals("VP8", true) -> 2
    codec.name.equals("VP9", true) -> 3
    else -> 4
}

/** Changes to the description sent to the other phone, which reads them for what it sends back. */
internal object Sdp {
    private val VIDEO_CODECS = setOf("H264", "VP8", "VP9", "AV1")
    private const val START = "x-google-start-bitrate=1200;x-google-min-bitrate=80;x-google-max-bitrate=4000"

    /**
     * Video starts at 1.2 Mbps instead of WebRTC's cautious default, so the first seconds are not a blur while it
     * finds out what the network can carry, and may go up to 4 Mbps on a good network. The floor is low (80 kbps):
     * a floor of 300 kbps kept pushing more than a weak network could carry, and the call froze and lost its sound.
     */
    fun startSharp(sdp: String): String {
        val lines = sdp.split("\r\n")
        val out = ArrayList<String>(lines.size + 8)
        var video = false
        var pts = emptySet<String>()
        var withFmtp = mutableSetOf<String>()
        val pending = ArrayList<String>()

        fun flush() {
            // Codecs that had no fmtp line get one, right after their rtpmap.
            if (!video) { out += pending; pending.clear(); return }
            for (line in pending) {
                out += line
                if (line.startsWith("a=rtpmap:")) {
                    val pt = line.removePrefix("a=rtpmap:").substringBefore(' ')
                    if (pt in pts && pt !in withFmtp) out += "a=fmtp:$pt $START"
                }
            }
            pending.clear()
        }

        for (line in lines) {
            if (line.startsWith("m=")) {
                flush()
                video = line.startsWith("m=video")
                if (video) {
                    val section = lines.dropWhile { it != line }.drop(1).takeWhile { !it.startsWith("m=") }
                    pts = section.filter { it.startsWith("a=rtpmap:") }
                        .filter { it.substringAfter(' ').substringBefore('/').uppercase() in VIDEO_CODECS }
                        .map { it.removePrefix("a=rtpmap:").substringBefore(' ') }.toSet()
                    withFmtp = section.filter { it.startsWith("a=fmtp:") }
                        .map { it.removePrefix("a=fmtp:").substringBefore(' ') }.toMutableSet()
                }
                pending += line
                continue
            }
            if (video && line.startsWith("a=fmtp:")) {
                val pt = line.removePrefix("a=fmtp:").substringBefore(' ')
                if (pt in pts && "x-google-start-bitrate" !in line) {
                    pending += "$line;$START"
                    continue
                }
            }
            pending += line
        }
        flush()
        return out.joinToString("\r\n")
    }
}

/** The microphone's processing. Echo cancelling and level control always stay on: without them calls break up. */
internal fun audioConstraints(quiet: Boolean) = MediaConstraints().apply {
    fun put(key: String, on: Boolean) = mandatory.add(MediaConstraints.KeyValuePair(key, on.toString()))
    put("googEchoCancellation", true)
    put("googAutoGainControl", true)
    put("googNoiseSuppression", quiet)
    put("googHighpassFilter", quiet)
}
