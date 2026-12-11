package com.talkora.core.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.MessageId
import com.talkora.core.contracts.PlaybackState
import com.talkora.core.contracts.RecorderState
import com.talkora.core.contracts.VoicePlayer
import com.talkora.core.contracts.VoiceRecorder
import com.talkora.core.contracts.VoiceRecording
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.sqrt

/** Records small AAC files, and the loudness for the bars. */
internal class DeviceVoiceRecorder(
    private val context: Context,
    private val scope: CoroutineScope,
    private val folder: File = File(context.cacheDir, "voice"),
    private val protectedFiles: () -> Set<String> = { emptySet() },
) : VoiceRecorder {
    private val _state = MutableStateFlow<RecorderState>(RecorderState.Idle)
    override val state: StateFlow<RecorderState> = _state
    private var recorder: MediaRecorder? = null
    private var file: File? = null
    private var started = 0L
    private var pausedAt = 0L
    private var pausedFor = 0L
    private var meter: Job? = null
    private val levels = mutableListOf<Float>()

    override suspend fun start(): AppResult<Unit> {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            return fail(AppError.PermissionMissing(Manifest.permission.RECORD_AUDIO))
        }
        reset(delete = true)
        val dir = folder.apply { mkdirs() }
        // Sent ones were copied for sending long ago; keep files still referenced by saved drafts.
        val kept = runCatching { protectedFiles() }.getOrDefault(emptySet())
        dir.listFiles()
            ?.filter { it.path !in kept && System.currentTimeMillis() - it.lastModified() > RETENTION_MS }
            ?.forEach { it.delete() }
        val id = UUID.randomUUID().toString()
        // Opus where the phone has it: speech sounds the same as AAC at twice the size, so it sends and arrives
        // twice as fast. Every phone that runs Relay plays it. A recorder that won't do Opus falls back to AAC.
        val (made, target) = (if (Build.VERSION.SDK_INT >= 29) recorder(File(dir, "$id.ogg"), opus = true) else null)
            ?: recorder(File(dir, "$id.m4a"), opus = false)
            ?: run {
                _state.value = RecorderState.Failed(AppError.Unknown)
                return fail(AppError.Unknown)
            }
        return try {
            made.start()
            synchronized(this) {
                recorder = made
                file = target
                started = System.currentTimeMillis()
                pausedAt = 0L
                pausedFor = 0L
                synchronized(levels) { levels.clear() }
                _state.value = RecorderState.Recording(0, 0f)
                meter = scope.launch {
                    while (isActive) {
                        delay(80)
                        val level = synchronized(this@DeviceVoiceRecorder) {
                            val active = recorder ?: return@synchronized -1
                            if (pausedAt != 0L) return@synchronized -2
                            runCatching { active.maxAmplitude }.getOrDefault(0)
                        }
                        if (level == -1) break
                        if (level == -2) continue
                        val shown = sqrt(level / 32_767f).coerceIn(0f, 1f)
                        val recent = synchronized(levels) { levels += shown; levels.takeLast(LIVE) }
                        val elapsedMs = synchronized(this@DeviceVoiceRecorder) {
                            if (recorder == null || pausedAt != 0L) -1L else elapsed()
                        }
                        if (elapsedMs < 0L) continue
                        _state.value = RecorderState.Recording(elapsedMs, shown, false, recent)
                    }
                }
            }
            done
        } catch (e: Exception) {
            made.release()
            target.delete()
            synchronized(this) {
                if (recorder === made) recorder = null
                if (file === target) file = null
                _state.value = RecorderState.Failed(AppError.Unknown)
            }
            fail(AppError.Unknown)
        }
    }

    /** A prepared recorder writing to [target], or null if this phone's recorder refused the settings. */
    private fun recorder(target: File, opus: Boolean): Pair<MediaRecorder, File>? {
        val made = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            made.apply {
                // The plain microphone. VOICE_COMMUNICATION is tuned for calls: on many phones its echo canceller and
                // gain control need a second or two to settle (a silent start) and then keep the level low.
                setAudioSource(MediaRecorder.AudioSource.MIC)
                if (opus && Build.VERSION.SDK_INT >= 29) {
                    setOutputFormat(MediaRecorder.OutputFormat.OGG)
                    setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                    setAudioSamplingRate(48_000)
                    setAudioEncodingBitRate(OPUS_BITRATE)
                } else {
                    setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioSamplingRate(44_100)
                    setAudioEncodingBitRate(AAC_BITRATE)
                }
                setAudioChannels(1)
                setMaxDuration(MAX_MS)
                setOnInfoListener { _, what, _ ->
                    if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
                        scope.launch { stop() }
                    }
                }
                setOutputFile(target.path)
                prepare()
            } to target
        } catch (e: Exception) {
            made.release()
            target.delete()
            null
        }
    }

    override suspend fun stop(): AppResult<VoiceRecording> {
        val made: MediaRecorder
        val target: File
        val length: Long
        synchronized(this) {
            made = recorder ?: return fail(AppError.NotFound)
            target = file ?: return fail(AppError.NotFound)
            length = elapsed()
            recorder = null
            meter?.cancel()
            meter = null
        }
        val fine = runCatching { made.stop() }.isSuccess
        made.release()
        // A tap is not a message.
        if (!fine || length < MIN_MS) {
            target.delete()
            synchronized(this) {
                if (file === target) file = null
                _state.value = RecorderState.Idle
            }
            return fail(AppError.InvalidInput("tooShort"))
        }
        val recording = VoiceRecording(Uri.fromFile(target), length, bars())
        _state.value = RecorderState.Recorded(recording)
        return AppResult.Success(recording)
    }

    override fun cancel() = reset(delete = true)

    @Synchronized
    override fun pause() {
        val made = recorder ?: return
        if (pausedAt != 0L || runCatching { made.pause() }.isFailure) return
        pausedAt = System.currentTimeMillis()
        _state.value = RecorderState.Recording(elapsed(), 0f, true, synchronized(levels) { levels.takeLast(LIVE) })
    }

    @Synchronized
    override fun resume() {
        val made = recorder ?: return
        if (pausedAt == 0L || runCatching { made.resume() }.isFailure) return
        pausedFor += System.currentTimeMillis() - pausedAt
        pausedAt = 0L
    }

    private fun elapsed(): Long = (if (pausedAt != 0L) pausedAt else System.currentTimeMillis()) - started - pausedFor

    override fun handOff() = reset(delete = false)

    @Synchronized
    override fun restore(recording: VoiceRecording) {
        if (recorder != null) return
        file = recording.uri.path?.let(::File)?.takeIf { it.exists() } ?: return
        _state.value = RecorderState.Recorded(recording)
    }

    @Synchronized
    private fun reset(delete: Boolean) {
        meter?.cancel()
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
        if (delete) file?.delete()
        file = null
        _state.value = RecorderState.Idle
    }

    /** 48 bars, 0 to 100. */
    private fun bars(): List<Int> {
        val all = synchronized(levels) { levels.toList() }
        if (all.isEmpty()) return List(BARS) { 0 }
        return List(BARS) { i ->
            val from = i * all.size / BARS
            val to = maxOf(from + 1, (i + 1) * all.size / BARS)
            ((all.subList(from, minOf(to, all.size)).maxOrNull() ?: 0f) * 100).toInt().coerceIn(0, 100)
        }
    }

    private companion object {
        const val MIN_MS = 700L
        /** Opus at 32 kb/s: clear, full-band speech. */
        const val OPUS_BITRATE = 32_000
        const val AAC_BITRATE = 64_000
        const val MAX_MS = 15 * 60 * 1000
        const val BARS = 48
        const val LIVE = 60
        const val RETENTION_MS = 24L * 60 * 60 * 1000
    }
}

/** One voice message at a time, from the device copy of the file. */
internal class DeviceVoicePlayer(
    private val context: Context,
    private val files: StoredFiles,
    private val scope: CoroutineScope,
) : VoicePlayer {
    private val _state = MutableStateFlow(PlaybackState(null, false, false, 0, 0, 1f, null))
    override val state: StateFlow<PlaybackState> = _state
    private var player: ExoPlayer? = null
    private var ticker: Job? = null
    private var loading: Job? = null
    private var source: String? = null
    private var louder: LoudnessEnhancer? = null

    /**
     * Voice messages are often recorded quietly (and older ones were recorded through the call-tuned source), so
     * playback gets a loudness boost. LoudnessEnhancer limits the peaks, so loud messages do not clip.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun boost(session: Int) {
        louder?.let { runCatching { it.release() } }
        louder = null
        if (session == C.AUDIO_SESSION_ID_UNSET) return
        louder = runCatching {
            LoudnessEnhancer(session).apply {
                setTargetGain(BOOST_MB)
                enabled = true
            }
        }.getOrNull()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun player(): ExoPlayer = player ?: ExoPlayer.Builder(context).build().also { made ->
        made.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(), true)
        boost(made.audioSessionId)
        made.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = boost(audioSessionId)

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(playing = isPlaying) }
                if (isPlaying) tick() else ticker?.cancel()
            }

            override fun onPlaybackStateChanged(state: Int) {
                _state.update { it.copy(buffering = state == Player.STATE_BUFFERING, durationMs = made.duration.coerceAtLeast(0)) }
                if (state == Player.STATE_ENDED) {
                    made.pause()
                    made.seekTo(0)
                    _state.update { it.copy(playing = false, positionMs = 0, finished = true) }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(playing = false, buffering = false, error = AppError.Unknown) }
            }
        })
        player = made
    }

    override fun play(messageId: MessageId, ref: MediaRef) {
        if (source == ref.path && _state.value.messageId == messageId) return resume()
        loading?.cancel()
        _state.value = PlaybackState(messageId, false, true, 0, 0, _state.value.speed, null)
        loading = scope.launch(Dispatchers.Main) {
            val file = try {
                withContext(Dispatchers.IO) { files.get(ref.path) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(buffering = false, error = e.toAppError()) }
                return@launch
            }
            start(Uri.fromFile(file), ref.path)
        }
    }

    override fun playFile(messageId: MessageId, file: Uri) {
        if (source == file.toString() && _state.value.messageId == messageId) return resume()
        loading?.cancel()
        _state.value = PlaybackState(messageId, false, true, 0, 0, _state.value.speed, null)
        scope.launch(Dispatchers.Main) { start(file, file.toString()) }
    }

    override fun preview(recording: VoiceRecording) {
        loading?.cancel()
        _state.value = PlaybackState(null, false, true, 0, recording.durationMs, _state.value.speed, null)
        scope.launch(Dispatchers.Main) { start(recording.uri, recording.uri.toString()) }
    }

    private fun start(uri: Uri, key: String) {
        val made = player()
        source = key
        _state.update { it.copy(finished = false) }
        made.setMediaItem(MediaItem.fromUri(uri))
        made.setPlaybackSpeed(_state.value.speed)
        made.prepare()
        made.play()
    }

    private fun resume() {
        scope.launch(Dispatchers.Main) { player?.play() }
    }

    override fun pause() {
        scope.launch(Dispatchers.Main) { player?.pause() }
    }

    override fun seekTo(positionMs: Long) {
        scope.launch(Dispatchers.Main) {
            player?.seekTo(positionMs)
            _state.update { it.copy(positionMs = positionMs) }
        }
    }

    override fun setSpeed(speed: Float) {
        _state.update { it.copy(speed = speed) }
        scope.launch(Dispatchers.Main) { player?.setPlaybackSpeed(speed) }
    }

    override fun stop() {
        loading?.cancel()
        scope.launch(Dispatchers.Main) {
            ticker?.cancel()
            louder?.let { runCatching { it.release() } }
            louder = null
            player?.release()
            player = null
            source = null
            _state.value = PlaybackState(null, false, false, 0, 0, _state.value.speed, null)
        }
    }

    private companion object {
        /** +8 dB. */
        const val BOOST_MB = 800
    }

    private fun tick() {
        ticker?.cancel()
        ticker = scope.launch(Dispatchers.Main) {
            while (isActive) {
                player?.let { p -> _state.update { it.copy(positionMs = p.currentPosition, durationMs = p.duration.coerceAtLeast(0)) } }
                delay(80)
            }
        }
    }
}
