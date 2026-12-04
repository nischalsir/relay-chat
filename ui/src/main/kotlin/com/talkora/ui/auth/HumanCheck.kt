package com.talkora.ui.auth

import android.annotation.SuppressLint
import android.graphics.Color
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.talkora.ui.theme.TalkoraTheme

/** The Cloudflare Turnstile check, on the Relay website. The page answers by opening relay://verified or relay://failed. */
const val HUMAN_CHECK_URL = "https://relay-chat-1fg.pages.dev/verify"

/** What a page in the check window may do: answer, or load the check itself. Everything else is refused. */
internal sealed interface CheckStep {
    data class Passed(val token: String) : CheckStep
    data object Failed : CheckStep
    data object Load : CheckStep
    data object Refuse : CheckStep
}

internal fun checkStep(url: String): CheckStep {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return CheckStep.Refuse
    return when {
        uri.scheme == "relay" && uri.host == "verified" -> uri.rawQuery.orEmpty().split('&')
            .firstOrNull { it.startsWith("token=") }?.removePrefix("token=")
            ?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
            ?.takeIf { it.isNotBlank() && it.length <= 2048 }?.let { CheckStep.Passed(it) } ?: CheckStep.Failed
        uri.scheme == "relay" -> CheckStep.Failed
        uri.scheme == "https" && uri.host in setOf("relay-chat-1fg.pages.dev", "challenges.cloudflare.com") -> CheckStep.Load
        else -> CheckStep.Refuse
    }
}

/** Shown when creating an account. Usually passes by itself within a second or two. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HumanCheckDialog(onPassed: (String) -> Unit, onFailed: () -> Unit, onCancel: () -> Unit) {
    val colors = TalkoraTheme.colors
    val passed by rememberUpdatedState(onPassed)
    val failed by rememberUpdatedState(onFailed)
    var answered by remember { mutableStateOf(false) }
    fun answer(step: CheckStep) {
        if (answered) return
        when (step) {
            is CheckStep.Passed -> { answered = true; passed(step.token) }
            CheckStep.Failed -> { answered = true; failed() }
            else -> Unit
        }
    }
    Dialog(onDismissRequest = onCancel) {
        Surface(shape = RoundedCornerShape(24.dp), color = colors.surfaceElevated) {
            Column(Modifier.padding(top = 20.dp, bottom = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Quick check", style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                Text(
                    "Making sure you're a person, not a bot.",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                )
                var loading by remember { mutableStateOf(true) }
                Box(
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 340.dp).padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().wrapContentHeight(),
                        factory = { context ->
                            WebView(context).apply {
                                setBackgroundColor(Color.TRANSPARENT)
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = true
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                webViewClient = object : WebViewClient() {
                                    override fun onPageFinished(view: WebView, url: String?) {
                                        loading = false
                                    }

                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        // Cloudflare's own frame inside the page goes where it needs to.
                                        if (!request.isForMainFrame) return false
                                        val step = checkStep(request.url.toString())
                                        answer(step)
                                        return step != CheckStep.Load
                                    }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (request.isForMainFrame) {
                                            loading = false
                                            answer(CheckStep.Failed)
                                        }
                                    }

                                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                        if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                            loading = false
                                            answer(CheckStep.Failed)
                                        }
                                    }
                                }
                                loadUrl(HUMAN_CHECK_URL)
                            }
                        },
                        onRelease = { webView ->
                            webView.stopLoading()
                            webView.webViewClient = WebViewClient()
                            webView.destroy()
                        },
                    )
                    if (loading) {
                        CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(24.dp))
                    }
                }
                TextButton(onClick = onCancel) { Text("Cancel", color = colors.textSecondary) }
            }
        }
    }
}
