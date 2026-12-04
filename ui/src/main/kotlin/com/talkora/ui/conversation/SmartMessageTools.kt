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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume

data class TranslationLanguage(val code: String, val label: String)

data class TranslationResult(
    val sourceLang: String,
    val targetLang: String,
    val translatedText: String,
)

/** Per-message translation & voice transcription state/callbacks grouped into one holder for MessageItemRow. */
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
            runCatching {
                val q = URLEncoder.encode(clean.take(1500), "UTF-8")
                val url = URL("https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$targetLang&dt=t&q=$q")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()
                parseGoogleResponse(body, targetLang)
            }.getOrNull()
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
    suspend fun transcribe(context: Context, audioUri: Uri): Result<String> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return Result.failure(IllegalStateException("Voice transcription requires Android 13 or newer."))
        }
        val pcm = decodeToPcm(context, audioUri)
            ?: return Result.failure(IllegalStateException("Couldn't decode voice note audio."))
        if (pcm.bytes.isEmpty()) {
            return Result.failure(IllegalStateException("Voice note has no audible speech."))
        }
        val pipe = runCatching { ParcelFileDescriptor.createPipe() }.getOrNull()
            ?: return Result.failure(IllegalStateException("Audio pipe unavailable."))
        val readFd = pipe[0]
        val writeFd = pipe[1]

        // Stream PCM into the pipe in the background, then close write end so recognizer sees EOF.
        val writerThread = Thread {
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeFd).use { out ->
                    out.write(pcm.bytes)
                    out.flush()
                }
            } catch (_: Exception) {
                runCatching { writeFd.close() }
            }
        }.apply { start() }

        val text = withTimeoutOrNull(25_000L) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<Result<String>> { cont ->
                    if (!SpeechRecognizer.isRecognitionAvailable(context)) {
                        runCatching { readFd.close() }
                        if (cont.isActive) cont.resume(Result.failure(IllegalStateException("No speech recognition engine available on this phone.")))
                        return@suspendCancellableCoroutine
                    }
                    val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
                    var settled = false
                    fun finish(r: Result<String>) {
                        if (settled) return
                        settled = true
                        runCatching { recognizer.destroy() }
                        runCatching { readFd.close() }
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
                                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network needed for speech recognition."
                                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "Speech language pack not installed."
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
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, readFd)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, pcm.channels)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                        putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, pcm.sampleRate)
                    }
                    runCatching { recognizer.startListening(intent) }.onFailure {
                        finish(Result.failure(IllegalStateException("Speech recognizer couldn't start.")))
                    }
                    cont.invokeOnCancellation {
                        Handler(Looper.getMainLooper()).post {
                            runCatching { recognizer.cancel(); recognizer.destroy() }
                            runCatching { readFd.close() }
                        }
                    }
                }
            }
        }
        writerThread.interrupt()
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
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(format, null, null, 0)
                start()
            }
            val out = java.io.ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            val maxBytes = 16_000 * 2 * 60 // cap at ~60s of audio to keep memory light
            while (!outputDone && out.size() < maxBytes) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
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
                        if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                }
            }
            PcmData(out.toByteArray(), sampleRate, channels.coerceIn(1, 2))
        } catch (_: Exception) {
            null
        } finally {
            runCatching { codec?.stop(); codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
