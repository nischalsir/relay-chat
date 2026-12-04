package com.talkora.ui.conversation

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.SafetyNumber
import com.talkora.core.contracts.SafetyNumbers
import com.talkora.core.contracts.SafetyState
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.CodeCamera
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.profile.qrBitmap
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The safety number of one chat, and whether its code changed. Used by the chat (for the notice) and this screen. */
@HiltViewModel
@OptIn(ExperimentalCoroutinesApi::class)
class SafetyViewModel @Inject constructor(private val safety: SafetyNumbers) : ViewModel() {
    private val user = MutableStateFlow<UserId?>(null)
    val state: StateFlow<SafetyState> = user.filterNotNull().flatMapLatest { safety.state(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SafetyState())

    var number by mutableStateOf<SafetyNumber?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    /** The other person has no phone that encrypts yet. */
    var unavailable by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    /** After a scan: whether the codes matched. */
    var matched by mutableStateOf<Boolean?>(null)
        private set

    /** Notes the current code, so a changed one shows in the chat. */
    fun watch(other: UserId) {
        if (user.value == other) return
        user.value = other
        viewModelScope.launch { safety.check(other) }
    }

    fun load(other: UserId) {
        if (user.value != other) {
            number = null
            unavailable = false
            problem = null
            matched = null
        }
        user.value = other
        viewModelScope.launch { refresh(other) }
    }

    private suspend fun refresh(other: UserId) {
        loading = true
        when (val r = safety.number(other)) {
            is AppResult.Success -> {
                number = r.value
                unavailable = r.value == null
                problem = null
            }
            is AppResult.Failure -> problem = "Couldn't get the code. Check your connection and try again."
        }
        loading = false
    }

    fun setVerified(verified: Boolean) {
        val other = user.value ?: return
        viewModelScope.launch {
            if (safety.setVerified(other, verified) is AppResult.Failure) problem = "Couldn't change it. Try again."
            refresh(other)
        }
    }

    /** A code from the camera; anything that is not a safety code is ignored. */
    fun scanned(text: String) {
        val other = user.value ?: return
        viewModelScope.launch {
            val r = safety.matches(other, text)
            val same = (r as? AppResult.Success)?.value ?: return@launch
            matched = same
            if (same) {
                safety.setVerified(other, true)
                refresh(other)
            }
        }
    }

    fun clearMatched() {
        matched = null
    }

    fun dismissChange() {
        user.value?.let(safety::dismissChange)
    }
}

/** "Encryption" in a chat's details: the code to compare, as a QR code and as 60 digits. */
@Composable
fun SafetyScreen(name: String, other: UserId?, vm: SafetyViewModel, onBack: () -> Unit) {
    val colors = TalkoraTheme.colors
    var scanning by remember { mutableStateOf(false) }
    LaunchedEffect(other) { other?.let(vm::load) }

    Column(
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SubScreenTopBar(title = "Encryption", onBack = onBack)
        Spacer(Modifier.height(18.dp))
        Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(34.dp))
        Spacer(Modifier.height(10.dp))
        Text(
            "Messages and calls with $name are end-to-end encrypted. To be sure nobody is in between, compare this " +
                "code with the one on $name's phone: scan it when you're together, or read the numbers to each other.",
            style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(20.dp))
        val number = vm.number
        when {
            other == null -> Text(
                "Safety numbers are only available for one-to-one chats.",
                style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, textAlign = TextAlign.Center,
            )
            vm.loading && number == null -> CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(28.dp))
            vm.unavailable -> Text(
                "Not available yet. It shows once you and $name both have the latest Relay open and signed in.",
                style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, textAlign = TextAlign.Center,
            )
            number != null -> {
                SafetyCode(number)
                Spacer(Modifier.height(14.dp))
                if (number.verified) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(TalkoraIcons.Check, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Verified", color = colors.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
                    }
                    Spacer(Modifier.height(14.dp))
                }
                PrimaryPillButton(text = "Scan their code", onClick = { scanning = true }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                SecondaryPillButton(
                    text = if (number.verified) "Clear verified" else "Mark as verified",
                    onClick = { vm.setVerified(!number.verified) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    "The code changes when $name reinstalls Relay or signs in on another phone. Check it again then.",
                    style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = TextAlign.Center,
                )
            }
        }
        vm.problem?.let {
            Spacer(Modifier.height(12.dp))
            Text(it, color = colors.destructive, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
            if (number == null && other != null) {
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { vm.load(other) }) {
                    Text("Try again", color = colors.accent, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (scanning) {
        ScanSafetyCode(onBack = { scanning = false }, onText = { text -> vm.scanned(text) })
    }
    LaunchedEffect(vm.matched) { if (vm.matched != null) scanning = false }
    vm.matched?.let { same ->
        AlertDialog(
            onDismissRequest = vm::clearMatched,
            confirmButton = { TextButton(onClick = vm::clearMatched) { Text("OK", color = colors.accent) } },
            title = { Text(if (same) "Codes match" else "Codes don't match", color = colors.textPrimary) },
            text = {
                Text(
                    if (same) "$name is verified. If the code ever changes, the chat will tell you."
                    else "This is not the code for your chat with $name. Make sure you scanned $name's code for this chat. " +
                        "If it still doesn't match, someone may be in between, or one of you has a new phone: check again in person.",
                    color = colors.textSecondary,
                )
            },
            containerColor = colors.surfaceElevated,
        )
    }
}

@Composable
private fun SafetyCode(number: SafetyNumber) {
    val colors = TalkoraTheme.colors
    val qr = remember(number.qr) { qrBitmap(number.qr, 512).asImageBitmap() }
    Surface(shape = RoundedCornerShape(24.dp), color = Color.White, modifier = Modifier.semantics { contentDescription = "Safety code as a QR code" }) {
        Image(qr, contentDescription = null, modifier = Modifier.padding(14.dp).size(200.dp))
    }
    Spacer(Modifier.height(18.dp))
    val groups = SafetyNumbers.groups(number.digits)
    Column(
        Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Safety number " + groups.joinToString(" ") },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        groups.chunked(3).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                row.forEach {
                    Text(it, fontFamily = FontFamily.Monospace, fontSize = 18.sp, letterSpacing = 1.sp, color = colors.textPrimary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ScanSafetyCode(onBack: () -> Unit, onText: (String) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(Unit) { if (!allowed) ask.launch(Manifest.permission.CAMERA) }
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            if (allowed) CodeCamera(onText)
            Box(Modifier.align(Alignment.Center).size(250.dp).border(3.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(28.dp)))
            Row(
                Modifier.align(Alignment.TopStart).statusBarsPadding().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(onClick = onBack, shape = RoundedCornerShape(22.dp), color = Color.Black.copy(alpha = 0.45f), modifier = Modifier.size(44.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(20.dp)) }
                }
                Spacer(Modifier.width(12.dp))
                Text("Scan their code", style = MaterialTheme.typography.titleMedium, color = Color.White)
            }
            Text(
                if (allowed) "Open Encryption in your chat on their phone, and point at the code" else "Allow the camera to scan codes.",
                color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center,
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(28.dp),
            )
        }
    }
}

/** In the chat: the other person's code changed since this phone last saw it. */
@Composable
internal fun CodeChangedBar(name: String, onVerify: () -> Unit, onOk: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Shield, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "$name's security code changed. This happens after a reinstall or on a new phone.",
                style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.weight(1f),
            )
            Text(
                "Verify", color = colors.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable(onClick = onVerify).padding(horizontal = 8.dp, vertical = 6.dp),
            )
            Text(
                "OK", color = colors.textSecondary, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.clickable(onClick = onOk).padding(horizontal = 8.dp, vertical = 6.dp),
            )
        }
    }
}
