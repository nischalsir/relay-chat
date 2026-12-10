package com.talkora.app

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.os.SystemClock
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.talkora.core.contracts.AppLockState
import com.talkora.core.contracts.AppWindow
import com.talkora.core.contracts.PrivacyLocks
import com.talkora.ui.components.LockPrompt
import com.talkora.core.contracts.CallId
import com.talkora.core.contracts.CallManager
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.LaunchExtras
import com.talkora.core.contracts.StartTarget
import com.talkora.ui.ChatApp
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var calls: CallManager
    @Inject lateinit var locks: PrivacyLocks
    private var leftAt = 0L
    private var pickedSomething = false
    private var target by mutableStateOf<StartTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            target = targetOf(intent)
            if (locks.app.value.enabled) AppLockState.locked.value = true
        }
        showOverLock(hasCall(calls.current.value?.phase))
        AppWindow.blockScreenshots.value = com.talkora.ui.profile.PrivacyFlags.blockScreenshots(this)
        lifecycleScope.launch {
            AppWindow.blockScreenshots.collect { block ->
                if (block) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        // Only a call may be seen over a locked screen, and only while there is one.
        lifecycleScope.launch {
            calls.current.map { hasCall(it?.phase) }.distinctUntilChanged().collect(::showOverLock)
        }
        // A video call may float in a small window when the app is left.
        lifecycleScope.launch {
            calls.current.map { videoCall(it) }.distinctUntilChanged().collect { on ->
                if (Build.VERSION.SDK_INT >= 31) runCatching { setPictureInPictureParams(pipParams(on)) }
            }
        }
        lifecycleScope.launch {
            calls.current.map { it == null }.distinctUntilChanged().collect { gone ->
                if (gone && isInPictureInPictureMode) moveTaskToBack(false)
            }
        }
        setContent { ChatApp(startTarget = target, onTargetConsumed = { target = null }) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        targetOf(intent)?.let { target = it }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        AppWindow.focused.value = hasFocus
    }

    override fun onStop() {
        AppWindow.focused.value = false
        if (!LockPrompt.showing) leftAt = SystemClock.elapsedRealtime()
        super.onStop()
    }

    @Deprecated("Still called for every result, before onResume.")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        pickedSomething = true
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        LockPrompt.showing = false
        // Coming back from a photo, file or contact picker is not leaving the app.
        val away = if (leftAt == 0L || pickedSomething) -1L else SystemClock.elapsedRealtime() - leftAt
        leftAt = 0L
        pickedSomething = false
        if (away < 0) return
        AppLockState.chatsOpen.value = false
        val lock = locks.app.value
        if (lock.enabled && away >= lock.afterMs) AppLockState.locked.value = true
    }

    override fun onDestroy() {
        LockPrompt.showing = false
        super.onDestroy()
    }

    private fun hasCall(phase: CallPhase?) = phase != null && phase != CallPhase.ENDED

    private fun videoCall(call: com.talkora.core.contracts.CallState?) =
        call != null && call.video && (call.phase == CallPhase.ACTIVE || call.phase == CallPhase.RECONNECTING)

    private fun pipParams(auto: Boolean): android.app.PictureInPictureParams =
        android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(9, 16)).apply {
            if (Build.VERSION.SDK_INT >= 31) setAutoEnterEnabled(auto)
        }.build()

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Before Android 12 the window has to be asked for.
        if (Build.VERSION.SDK_INT < 31 && videoCall(calls.current.value)) runCatching { enterPictureInPictureMode(pipParams(true)) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        AppWindow.pip.value = isInPictureInPictureMode
    }

    private fun showOverLock(show: Boolean) {
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(show)
            setTurnScreenOn(show)
        } else {
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (show) window.addFlags(flags) else window.clearFlags(flags)
        }
        if (show) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun targetOf(intent: Intent?): StartTarget? {
        intent?.getStringExtra(LaunchExtras.CALL_ID)?.let {
            return StartTarget.Call(CallId(it), intent.getBooleanExtra(LaunchExtras.ANSWER, false))
        }
        if (intent?.getBooleanExtra(LaunchExtras.UPDATES, false) == true) return StartTarget.Updates
        if (intent?.getBooleanExtra(LaunchExtras.FRIENDS, false) == true) {
            return StartTarget.Friends(requests = intent.getBooleanExtra(LaunchExtras.FRIENDS_REQUESTS, false))
        }
        intent?.data?.let { uri ->
            val username = when {
                uri.scheme == "relay" && uri.host == "add" -> uri.lastPathSegment
                uri.scheme == "https" && uri.host == "relay-chat-1fg.pages.dev" && uri.pathSegments.size >= 2 && uri.pathSegments[0] == "u" ->
                    uri.pathSegments[1]
                else -> null
            }
            if (!username.isNullOrBlank()) return StartTarget.AddUser(username)
        }
        return intent?.getStringExtra(LaunchExtras.CONVERSATION_ID)?.let { StartTarget.Conversation(ConversationId(it), null) }
    }
}
