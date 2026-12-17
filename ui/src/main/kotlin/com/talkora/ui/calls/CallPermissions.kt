package com.talkora.ui.calls

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

/** Asks for the microphone, and for a video call the camera, then goes on. */
@Composable
internal fun rememberCallPermission(): (video: Boolean, then: () -> Unit) -> Unit {
    val context = LocalContext.current
    var waiting by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        val then = waiting
        waiting = null
        if (answers.isNotEmpty() && answers.values.all { it }) {
            then?.invoke()
        } else if (answers.isNotEmpty()) {
            val what = if (answers.containsKey(Manifest.permission.CAMERA)) "microphone and camera" else "microphone"
            Toast.makeText(context, "Calls need the $what. You can allow it in Settings > App permissions.", Toast.LENGTH_LONG).show()
        }
    }
    return { video, then ->
        val needed = listOfNotNull(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA.takeIf { video })
            .filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (needed.isEmpty()) {
            then()
        } else {
            waiting = then
            launcher.launch(needed.toTypedArray())
        }
    }
}

/** Once, after signing in: without it calls and messages stay silent while the app is closed. */
@Composable
internal fun AskForNotificationsOnce() {
    if (Build.VERSION.SDK_INT < 33) return
    val context = LocalContext.current
    var asked by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        val store = context.getSharedPreferences("asked", Context.MODE_PRIVATE)
        val allowed = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (asked || allowed || store.getBoolean("notifications", false)) return@LaunchedEffect
        asked = true
        store.edit().putBoolean("notifications", true).apply()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

internal fun Context.isLocked(): Boolean = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

/** Over a locked screen only the call may be seen, so leaving it means unlocking first. */
internal fun Context.afterUnlock(then: () -> Unit) {
    if (!isLocked()) return then()
    var context: Context? = this
    while (context is ContextWrapper && context !is Activity) context = context.baseContext
    val activity = context as? Activity ?: return
    val km = getSystemService(KeyguardManager::class.java) ?: return then()
    km.requestDismissKeyguard(
        activity,
        object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = then()
        },
    )
}
