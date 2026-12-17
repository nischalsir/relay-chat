package com.talkora.ui.components

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.BackHandler
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.talkora.core.contracts.AppLockState
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

/** Set while the phone asks for a fingerprint or PIN, so leaving for its screen does not lock again. */
object LockPrompt {
    @Volatile var showing = false
}

fun canLock(context: Context): Boolean =
    BiometricManager.from(context).canAuthenticate(BIOMETRIC_WEAK or DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS

/** Fingerprint, face, or the phone's own PIN. [onResult] gets null on success, or why not. */
fun unlockWithPhone(context: Context, title: String, onResult: (String?) -> Unit) {
    val activity = context.findActivity() ?: return onResult("Could not ask for your fingerprint here.")
    if (!canLock(context)) return onResult("Set a screen lock or fingerprint on this phone first.")
    LockPrompt.showing = true
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                LockPrompt.showing = false
                onResult(null)
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                LockPrompt.showing = false
                onResult(
                    if (errorCode == BiometricPrompt.ERROR_USER_CANCELED || errorCode == BiometricPrompt.ERROR_CANCELED ||
                        errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                    ) "" else errString.toString(),
                )
            }
        },
    )
    runCatching {
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle("Use your fingerprint, face or phone PIN")
                .setAllowedAuthenticators(BIOMETRIC_WEAK or DEVICE_CREDENTIAL)
                .build(),
        )
    }.onFailure {
        LockPrompt.showing = false
        onResult("Could not open the lock screen prompt.")
    }
}

internal tailrec fun Context.findActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Covers the whole app while it is locked. Calls still show over it. */
@Composable
fun AppLockGate(locked: Boolean, overDialogs: Boolean = true, onUnlocked: () -> Unit) {
    BackHandler(enabled = locked) {}
    if (locked && overDialogs) {
        Dialog(
            onDismissRequest = {},
            properties = DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
        ) {
            LockedCover("Relay is locked", "Unlock to see your chats.", onUnlocked, forApp = true)
        }
    }
    AnimatedVisibility(locked && !overDialogs, enter = fadeIn(), exit = fadeOut()) {
        // Keep the app obscured behind the incoming/active call UI without popping BiometricPrompt over the call.
        LockedCover("Relay is locked", "Unlock to see your chats.", onUnlocked, forApp = true, autoPrompt = false)
    }
}

@Composable
fun LockedCover(
    title: String,
    subtitle: String,
    onUnlocked: () -> Unit,
    modifier: Modifier = Modifier,
    forApp: Boolean = false,
    autoPrompt: Boolean = true,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var problem by remember { mutableStateOf<String?>(null) }
    fun ask() = unlockWithPhone(context, title) { why ->
        if (why == null) onUnlocked() else problem = why.ifBlank { null }
    }
    // Not while the whole app is asking already, not while a call overlay is on top, and not as the cover fades out.
    val appLocked by AppLockState.locked.collectAsState()
    LaunchedEffect(forApp, appLocked, autoPrompt) { if (autoPrompt && if (forApp) appLocked else !appLocked) ask() }
    Box(
        modifier
            .fillMaxSize()
            .background(colors.groupedBackground)
            // Nothing underneath can be touched.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center, modifier = Modifier.padding(32.dp)) {
            Box(Modifier.size(84.dp).background(colors.groupedCard, CircleShape), contentAlignment = Alignment.Center) {
                Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(36.dp))
            }
            Spacer(Modifier.height(20.dp))
            Text(title, style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
            Spacer(Modifier.height(6.dp))
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, textAlign = TextAlign.Center)
            problem?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.destructive, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.height(24.dp))
            com.talkora.ui.components.KitPillButton(text = "Unlock", onClick = ::ask, modifier = Modifier.width(200.dp))
        }
    }
}
