package com.talkora.ui.conversation

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.coroutineContext
import kotlin.coroutines.resume

@Immutable
data class TranslationLanguage(val code: String, val label: String)

@Immutable
data class TranslationResult(
    val sourceLang: String,
    val targetLang: String,
    val translatedText: String,
)

/** Per-message translation & voice transcription state/callbacks grouped into one holder for MessageItemRow. */
@Immutable
data class MessageSmartState(
    val translation: TranslationResult? = null,
    val translating: Boolean = false,
    val onChangeTranslationLang: (String) -> Unit = {},
    val onDismissTranslation: () -> Unit = {},
    val transcript: String? = null,
    val transcribing: Boolean = false,
    val onTranscribeVoice: (() -> Unit)? = null,
    val onDismissTranscript: () -> Unit = {},
)

/** Free, keyless 1-tap message translation (Nepali, English, Hindi, and global languages). */
object MessageTranslator {
    val languages = listOf(
        TranslationLanguage("en", "English"),
        TranslationLanguage("ne", "Nepali"),
        TranslationLanguage("hi", "Hindi"),
        TranslationLanguage("es", "Spanish"),
        TranslationLanguage("fr", "French"),
        TranslationLanguage("ja", "Japanese"),
        TranslationLanguage("ko", "Korean"),
    )

    /** Smart default: Devanagari (Nepali/Hindi) → English; Latin/other → Nepali. */
    fun defaultTargetFor(text: String): String {
        val hasDevanagari = text.any { it in '\u0900'..'\u097F' }
        return if (hasDevanagari) "en" else "ne"
    }

    fun labelFor(code: String): String = languages.firstOrNull { it.code == code }?.label ?: code.uppercase()

    suspend fun translate(text: String, targetLang: String = defaultTargetFor(text)): TranslationResult? =
        withContext(Dispatchers.IO) {
            val clean = text.trim()
            if (clean.isEmpty()) return@withContext null
            val safeLang = targetLang.trim().lowercase().takeIf { Regex("^[a-z]{2,3}(-[a-z]{2,4})?$").matches(it) } ?: "en"
            var conn: HttpURLConnection? = null
            try {
                val q = URLEncoder.encode(clean.take(1500), "UTF-8")
                val tl = URLEncoder.encode(safeLang, "UTF-8")
                val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$tl&dt=t&q=$q")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                if (conn.responseCode !in 200..299) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                parseGoogleResponse(body, safeLang)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                conn?.disconnect()
            }
        }

    internal fun parseGoogleResponse(body: String, targetLang: String): TranslationResult? {
        val root = JSONArray(body)
        val sentences = root.optJSONArray(0) ?: return null
        val sb = StringBuilder()
        for (i in 0 until sentences.length()) {
            val seg = sentences.optJSONArray(i)?.optString(0).orEmpty()
            sb.append(seg)
        }
        val translated = sb.toString().trim()
        if (translated.isEmpty()) return null
        val detected = root.optString(2).ifBlank { "auto" }
        return TranslationResult(detected, targetLang, translated)
    }
}

/**
 * On-device voice-note transcription using Android 13+ SpeechRecognizer EXTRA_AUDIO_SOURCE
 * fed with PCM decoded from the voice note (.m4a/AAC/OGG) via MediaExtractor + MediaCodec.
 */
object VoiceTranscriber {
    fun isSupportedOnDevice(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context.applicationContext)

    suspend fun transcribe(context: Context, audioUri: Uri): Result<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return Result.failure(IllegalStateException("Voice transcription requires Android 13 or newer."))
        }
        val appContext = context.applicationContext
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            return Result.failure(IllegalStateException("On-device speech recognition isn't available on this phone."))
        }
        val pcm = decodeToPcm(appContext, audioUri)
            ?: return Result.failure(IllegalStateException("Couldn't decode voice note audio."))
        if (pcm.bytes.isEmpty()) {
            return Result.failure(IllegalStateException("Voice note has no audible speech."))
        }

        val text = withTimeoutOrNull(25_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Result<String>> { cont ->
                    val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
                    if (pipe == null) {
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("Audio pipe unavailable.")))
                        return@suspendCancellableCoroutine
                    }
                    val readFd = pipe[0]
                    val writeFd = pipe[1]
                    val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(appContext) }.getOrNull()
                    if (recognizer == null) {
                        runCatching { readFd.close() }
                        runCatching { writeFd.close() }
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("On-device speech recognizer unavailable.")))
                        return@suspendCancellableCoroutine
                    }
                    var writerThread: Thread? = null
                    var settled = false
                    fun cleanup() {
                        runCatching { recognizer.cancel() }
                        runCatching { recognizer.destroy() }
                        runCatching { readFd.close() }
                        runCatching { writeFd.close() }
                        writerThread?.interrupt()
                    }
                    fun finish(r: Result<String>) {
                        if (settled) return
                        settled = true
                        cleanup()
                        if (cont.isActive) cont.resume(r)
                    }
                    recognizer.setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) = Unit
                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() = Unit
                        override fun onError(error: Int) {
                            val msg = when (error) {
                                SpeechRecognizer.ERROR_NO_MATCH -> "No speech detected in this voice note."
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                                    "On-device speech language pack not installed."
                                else -> "Couldn't transcribe voice note (code $error)."
                            }
                            finish(Result.failure(IllegalStateException(msg)))
                        }
                        override fun onResults(results: Bundle?) {
                            val best = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()
                            if (best.isNullOrEmpty()) finish(Result.failure(IllegalStateException("No speech detected.")))
                            else finish(Result.success(best))
                        }
                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                        putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, pcm.channels)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, pcm.sampleRate)
                    }
                    val started = runCatching { recognizer.startListening(intent) }.isSuccess
                    if (!started) {
                        finish(Result.failure(IllegalStateException("Speech recognizer couldn't start.")))
                        return@suspendCancellableCoroutine
                    }
                    // Start streaming PCM only after recognizer is actively listening, and close write end for EOF.
                    writerThread = Thread({
                        try {
                            ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                                var off = 0
                                val chunk = 4096
                                while (off < pcm.bytes.size && !Thread.currentThread().isInterrupted && !settled) {
                                    val len = minOf(chunk, pcm.bytes.size - off)
                                    out.write(pcm.bytes, off, len)
                                    off += len
                                }
                                out.flush()
                            }
                        } catch (_: Exception) {
                            runCatching { writeFd.close() }
                        }
                    }, "relay-voice-pcm").apply {
                        isDaemon = true
                        start()
                    }
                    cont.invokeOnCancellation {
                        settled = true
                        Handler(Looper.getMainLooper()).post { cleanup() }
                    }
                }
            }
        }
        return text ?: Result.failure(IllegalStateException("Transcription timed out."))
    }

    private data class PcmData(val bytes: ByteArray, val sampleRate: Int, val channels: Int)

    private suspend fun decodeToPcm(context: Context, uri: Uri): PcmData? = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = f
                    break
                }
            }
            if (trackIndex < 0 || format == null) return@withContext null
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return@withContext null
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 96_000)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val out = java.io.ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            // Cap at 60 seconds of actual decoded PCM rate (sampleRate * channels * 2 bytes/sample), max 12 MB.
            fun maxBytesForCurrentFormat(): Int =
                (sampleRate.toLong() * channels.toLong() * 2L * 60L).coerceAtMost(12L * 1024L * 1024L).toInt()
            while (!outputDone && out.size() < maxBytesForCurrentFormat() && coroutineContext.isActive) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx) ?: continue
                        val sampleSize = extractor.readSampleData(buf, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            codec.queueInputBuffer(inIdx, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    outIdx >= 0 -> {
                        val outBuf = codec.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            outBuf.get(chunk)
                            out.write(chunk)
                        }
                        codec.releaseOutputBuffer(outIdx, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) outputDone = true
                    }
                    outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val of = codec.outputFormat
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE).coerceIn(8_000, 96_000)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceIn(1, 2)
                    }
                }
            }
            if (!coroutineContext.isActive) throw CancellationException()
            PcmData(out.toByteArray(), sampleRate, channels)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
