package com.talkora.ui.profile

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.core.contracts.ProfileRepository
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import javax.inject.Inject

/** relay://add/<username>: what the code and the shared link carry. */
object Invite {
    const val SCHEME = "relay"
    const val HOST = "add"
    const val WEB_BASE = "https://relay-chat-1fg.pages.dev"
    fun link(username: String) = "$SCHEME://$HOST/$username"
    fun webLink(username: String) = "$WEB_BASE/u/$username"
    fun inviteLink(username: String) = "$WEB_BASE/u/$username?ref=$username"
    fun username(text: String): String? {
        val raw = text.trim()
        val schemePrefix = "$SCHEME://$HOST/"
        val webPrefix = "$WEB_BASE/u/"
        val name = when {
            raw.startsWith(schemePrefix, ignoreCase = true) ->
                raw.substring(schemePrefix.length).substringBefore('?').substringBefore('#').substringBefore('/')
            raw.startsWith(webPrefix, ignoreCase = true) ->
                raw.substring(webPrefix.length).substringBefore('?').substringBefore('#').substringBefore('/')
            raw.startsWith("@") -> raw.removePrefix("@")
            else -> return null
        }.trim().removePrefix("@").lowercase()
        return name.takeIf { Regex("^[a-z0-9_]{3,20}$").matches(it) }
    }

    /** Extracts a referrer username from plain input, @handle, invite URL, or a full pasted invite message. */
    fun parseReferrer(input: String): String? {
        val raw = input.trim()
        if (raw.isEmpty()) return null
        val fromRef = Regex("[?&]ref=([^&#\\s]+)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
            ?.removePrefix("@")?.trim()?.lowercase()
        if (fromRef != null && Regex("^[a-z0-9_]{3,20}$").matches(fromRef)) return fromRef
        val fromWeb = Regex("/u/@?([a-z0-9_]{3,20})(?:[/?#\\s]|$)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
            ?.lowercase()
        if (fromWeb != null && Regex("^[a-z0-9_]{3,20}$").matches(fromWeb)) return fromWeb
        val fromDeep = Regex("relay://add/@?([a-z0-9_]{3,20})(?:[/?#\\s]|$)", RegexOption.IGNORE_CASE).find(raw)?.groupValues?.get(1)
            ?.lowercase()
        if (fromDeep != null && Regex("^[a-z0-9_]{3,20}$").matches(fromDeep)) return fromDeep
        username(raw)?.let { return it }
        val plain = raw.removePrefix("@").trim().lowercase()
        return plain.takeIf { Regex("^[a-z0-9_]{3,20}$").matches(it) }
    }
}

/** Remembers a ?ref=<username> invite link across Sign Up / Sign In so both users get their days of Verified. */
object PendingInvitePrefs {
    private const val PREFS = "pending_invite"
    private const val KEY_REF = "referrer"

    fun save(context: Context, referrer: String) {
        val clean = Invite.parseReferrer(referrer) ?: return
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_REF, clean).apply()
    }

    fun get(context: Context): String? =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_REF, null)
            ?.takeIf { Regex("^[a-z0-9_]{3,20}$").matches(it) }

    fun clear(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY_REF).apply()
    }
}

@HiltViewModel
class AddByCodeViewModel @Inject constructor(
    private val profiles: ProfileRepository,
    private val conversations: ConversationRepository,
    private val friends: com.talkora.core.contracts.FriendRepository,
) : ViewModel() {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    fun open(username: String, me: String?, onOpened: (ConversationId) -> Unit): Boolean {
        if (busy) return false
        busy = true
        problem = null
        notice = null
        viewModelScope.launch {
            val self = me ?: kotlinx.coroutines.withTimeoutOrNull(2_000) { profiles.observeMe().filterNotNull().first() }?.username
            if (self != null && username.equals(self, ignoreCase = true)) {
                busy = false
                problem = "That is your own code."
                return@launch
            }
            val found = (profiles.search(username) as? AppResult.Success)?.value?.firstOrNull { it.username.equals(username, ignoreCase = true) }
            if (found == null) {
                busy = false
                problem = "Nobody is called @$username on Relay."
                return@launch
            }
            // A friend's chat opens; anyone else is asked to be friends (or becomes one, if they asked first).
            val known = kotlinx.coroutines.withTimeoutOrNull(5_000) { friends.observe().filterNotNull().first() }
                ?.firstOrNull { it.user == found.id }?.state
            val friendsNow = known == com.talkora.core.contracts.FriendState.FRIEND || when (val added = friends.add(found.id)) {
                is AppResult.Success -> added.value
                is AppResult.Failure -> { problem = added.error.toUserMessage(); busy = false; return@launch }
            }
            if (!friendsNow) {
                notice = "Friend request sent to @$username. You can chat once they accept."
                busy = false
                return@launch
            }
            when (val opened = conversations.openDirect(found.id)) {
                is AppResult.Success -> onOpened(opened.value)
                is AppResult.Failure -> problem = opened.error.toUserMessage()
            }
            busy = false
        }
        return true
    }

    fun clearProblem() {
        problem = null
        notice = null
    }
}

internal fun qrBitmap(text: String, size: Int): Bitmap {
    val matrix = QRCodeWriter().encode(
        text, BarcodeFormat.QR_CODE, size, size,
        mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
    )
    val pixels = IntArray(size * size) { i -> if (matrix[i % size, i / size]) 0xFF111318.toInt() else 0xFFFFFFFF.toInt() }
    return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
}

/** The camera, looking for a Relay code. */
@Composable
fun ScanCodeScreen(vm: AddByCodeViewModel, me: String?, onBack: () -> Unit, onOpened: (ConversationId) -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    var askedOnce by remember { mutableStateOf(false) }
    var scanReset by remember { mutableStateOf(0) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        askedOnce = true
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        allowed = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    com.talkora.ui.calls.LightStatusIcons()
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (allowed) {
            CodeCamera(
                resetKey = scanReset,
                onAccept = { text ->
                    Invite.username(text)?.let { vm.open(it, me, onOpened) } ?: false
                },
            )
        }
        Box(
            Modifier.align(Alignment.Center).size(250.dp).border(3.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(28.dp)),
        )
        Column(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = onBack, shape = RoundedCornerShape(22.dp), color = Color.Black.copy(alpha = 0.45f), modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }
                Spacer(Modifier.width(12.dp))
                Text("Scan a Relay code", style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when {
                !allowed -> {
                    Text("Allow the camera to scan codes.", color = Color.White, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        onClick = {
                            if (askedOnce) {
                                context.startActivity(
                                    Intent(
                                        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        android.net.Uri.fromParts("package", context.packageName, null),
                                    ),
                                )
                            } else {
                                ask.launch(Manifest.permission.CAMERA)
                            }
                        },
                        shape = RoundedCornerShape(24.dp),
                        color = Color.White,
                    ) {
                        Text(
                            if (askedOnce) "Open settings" else "Allow camera",
                            color = Color.Black,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
                        )
                    }
                }
                vm.busy -> CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
                vm.notice != null -> Surface(onClick = { vm.clearProblem(); scanReset++ }, shape = RoundedCornerShape(14.dp), color = colors.accent) {
                    Text(vm.notice.orEmpty(), color = colors.onAccent, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
                vm.problem != null -> Surface(onClick = { vm.clearProblem(); scanReset++ }, shape = RoundedCornerShape(14.dp), color = colors.destructive) {
                    Text(vm.problem.orEmpty(), color = Color.White, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
                }
                else -> Text("Point at a friend's code", color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
internal fun CodeCamera(
    onText: (String) -> Unit = {},
    resetKey: Int = 0,
    onAccept: ((String) -> Boolean)? = null,
) {
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val latestOnText by rememberUpdatedState(onText)
    val latestOnAccept by rememberUpdatedState(onAccept)
    val worker = remember { Executors.newSingleThreadExecutor() }
    val reader = remember { MultiFormatReader().apply { setHints(mapOf(DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE))) } }
    val last = remember { java.util.concurrent.atomic.AtomicReference("") }
    val pending = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val disposed = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val boundProvider = remember { java.util.concurrent.atomic.AtomicReference<ProcessCameraProvider?>(null) }
    LaunchedEffect(resetKey) { last.set("") }
    DisposableEffect(Unit) {
        onDispose {
            disposed.set(true)
            runCatching { boundProvider.getAndSet(null)?.unbindAll() }
            worker.shutdown()
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            val view = PreviewView(ctx)
            val future = ProcessCameraProvider.getInstance(ctx)
            var frameBuf = ByteArray(0)
            future.addListener({
                if (disposed.get()) return@addListener
                val provider = runCatching { future.get() }.getOrNull() ?: return@addListener
                if (disposed.get()) return@addListener
                boundProvider.set(provider)
                val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
                analysis.setAnalyzer(worker) { image ->
                    try {
                        if (disposed.get()) return@setAnalyzer
                        val plane = image.planes[0]
                        val needed = plane.buffer.remaining()
                        if (frameBuf.size < needed) frameBuf = ByteArray(needed)
                        plane.buffer.get(frameBuf, 0, needed)
                        val source = PlanarYUVLuminanceSource(frameBuf, plane.rowStride, image.height, 0, 0, image.width, image.height, false)
                        val text = runCatching { reader.decodeWithState(BinaryBitmap(HybridBinarizer(source))).text }.getOrNull()
                        reader.reset()
                        if (text != null && !disposed.get() && last.get() != text && pending.compareAndSet(false, true)) {
                            ContextCompat.getMainExecutor(ctx).execute {
                                try {
                                    if (!disposed.get()) {
                                        val accepted = latestOnAccept?.invoke(text) ?: run {
                                            latestOnText(text)
                                            true
                                        }
                                        if (accepted) last.set(text)
                                    }
                                } finally {
                                    pending.set(false)
                                }
                            }
                        }
                    } finally {
                        image.close()
                    }
                }
                runCatching {
                    provider.unbindAll()
                    provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
                }
            }, ContextCompat.getMainExecutor(ctx))
            view
        },
        onRelease = {
            disposed.set(true)
            runCatching { boundProvider.getAndSet(null)?.unbindAll() }
        },
    )
}

/** What an invite says when it's shared. */
internal fun inviteText(username: String): String =
    "Join me on Relay: private, end-to-end encrypted messaging! Use my invite link and we both get 3 days of Relay Verified:\n" + Invite.inviteLink(username)

/** Opens the phone's share list with this person's invite link. */
fun shareInvite(context: android.content.Context, username: String) {
    if (username.isBlank()) return
    context.startActivity(
        android.content.Intent.createChooser(
            android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, inviteText(username)),
            "Invite friends to Relay",
        ),
    )
}
