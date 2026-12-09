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

/** Per-message translation state and callbacks, grouped into one holder for MessageItemRow. */
@Immutable
data class MessageSmartState(
    val translation: TranslationResult? = null,
    val translating: Boolean = false,
    val onChangeTranslationLang: (String) -> Unit = {},
    val onDismissTranslation: () -> Unit = {},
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

