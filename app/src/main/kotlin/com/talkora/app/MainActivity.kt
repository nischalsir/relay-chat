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

private object AppLockProcess {
    @Volatile var started = false
}

@AndroidEntryPoint
class MainActivity : FragmentActivity() {
    @Inject lateinit var calls: CallManager
    @Inject lateinit var locks: PrivacyLocks
    private var leftAt = 0L
    private var leftForLockPrompt = false
    private var pickedSomething = false
    private var target by mutableStateOf<StartTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppWindow.pip.value = isInPictureInPictureMode
        val coldProcess = !AppLockProcess.started
        AppLockProcess.started = true
        if (savedInstanceState == null) {
            readShare(intent)
            target = targetOf(intent)
            if (locks.app.value.enabled) AppLockState.locked.value = true
        } else {
            leftAt = savedInstanceState.getLong(STATE_LEFT_AT, 0L)
            leftForLockPrompt = savedInstanceState.getBoolean(STATE_LEFT_FOR_PROMPT, false)
            val lock = locks.app.value
            if (lock.enabled) {
                val away = if (leftAt == 0L) -1L else SystemClock.elapsedRealtime() - leftAt
                val threshold = if (leftForLockPrompt) lock.afterMs.coerceAtLeast(60_000L) else lock.afterMs
                if (coldProcess || (leftAt != 0L && (away < 0L || away >= threshold))) {
                    AppLockState.chatsOpen.value = false
                    AppLockState.locked.value = true
                }
            }
        }
        showOverLock(hasCall(calls.current.value?.phase) || AppWindow.inGroupCall.value)
        AppWindow.blockScreenshots.value = com.talkora.ui.profile.PrivacyFlags.blockScreenshots(this)
        lifecycleScope.launch {
            AppWindow.blockScreenshots.collect { block ->
                if (block) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        // Only a call may be seen over a locked screen, and only while there is one.
        lifecycleScope.launch {
            kotlinx.coroutines.flow.combine(calls.current, AppWindow.inGroupCall) { call, group -> hasCall(call?.phase) || group }
                .distinctUntilChanged().collect(::showOverLock)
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
        readShare(intent)
        targetOf(intent)?.let { target = it }
    }

    /** Photos, videos, files or text shared from another app: Relay asks which chat they go to. */
    private fun readShare(intent: Intent?) {
        if (intent == null || !com.talkora.ui.share.IncomingShares.isShare(intent)) return
        val shared = Intent(intent)
        lifecycleScope.launch {
            com.talkora.ui.share.IncomingShares.read(applicationContext, shared)?.let {
                com.talkora.ui.share.IncomingShares.pending.value = it
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        AppWindow.focused.value = hasFocus
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val savedLeftAt = when {
            isChangingConfigurations -> 0L
            leftAt != 0L -> leftAt
            else -> SystemClock.elapsedRealtime()
        }
        outState.putLong(STATE_LEFT_AT, savedLeftAt)
        outState.putBoolean(STATE_LEFT_FOR_PROMPT, if (isChangingConfigurations) false else (leftForLockPrompt || LockPrompt.showing))
    }

    override fun onStop() {
        AppWindow.focused.value = false
        if (!isChangingConfigurations) {
            leftForLockPrompt = LockPrompt.showing
            leftAt = SystemClock.elapsedRealtime()
        }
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
        val promptWasShowing = leftForLockPrompt || LockPrompt.showing
        LockPrompt.showing = false
        leftForLockPrompt = false
        // Coming back from a photo, file or contact picker is not leaving the app.
        val away = if (leftAt == 0L || pickedSomething) -1L else SystemClock.elapsedRealtime() - leftAt
        leftAt = 0L
        pickedSomething = false
        if (away < 0) return
        val lock = locks.app.value
        val promptThreshold = lock.afterMs.coerceAtLeast(60_000L)
        if (promptWasShowing && away < promptThreshold) return
        AppLockState.chatsOpen.value = false
        val threshold = if (promptWasShowing) promptThreshold else lock.afterMs
        if (lock.enabled && away >= threshold) AppLockState.locked.value = true
    }

    override fun onDestroy() {
        LockPrompt.showing = false
        AppWindow.pip.value = false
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
        if (intent == null) return null
        val isInternal = intent.component?.className == INTERNAL_LAUNCHER
        if (isInternal) {
            intent.getStringExtra(LaunchExtras.CALL_ID)?.takeIf { it.isNotBlank() }?.let {
                return StartTarget.Call(CallId(it), intent.getBooleanExtra(LaunchExtras.ANSWER, false))
            }
            intent.getStringExtra(LaunchExtras.GROUP_CALL_ID)?.takeIf { it.isNotBlank() }?.let {
                return StartTarget.GroupCall(CallId(it), join = intent.getBooleanExtra(LaunchExtras.ANSWER, false))
            }
            if (intent.getBooleanExtra(LaunchExtras.UPDATES, false)) return StartTarget.Updates
            if (intent.getBooleanExtra(LaunchExtras.WALLET, false)) return StartTarget.Wallet
            if (intent.getBooleanExtra(LaunchExtras.VERIFIED, false)) return StartTarget.Verified
            if (intent.getBooleanExtra(LaunchExtras.SECURITY, false)) return StartTarget.Security
            if (intent.getBooleanExtra(LaunchExtras.FRIENDS, false)) {
                return StartTarget.Friends(requests = intent.getBooleanExtra(LaunchExtras.FRIENDS_REQUESTS, false))
            }
        }
        intent.data?.let { uri ->
            val username = when {
                uri.scheme == "relay" && uri.host == "add" -> uri.lastPathSegment
                uri.scheme == "https" && uri.host == "relay-chat-1fg.pages.dev" && uri.pathSegments.size >= 2 && uri.pathSegments[0] == "u" ->
                    uri.pathSegments[1]
                else -> null
            }
            if (!username.isNullOrBlank()) {
                val referrer = uri.getQueryParameter("ref")
                    ?.trim()
                    ?.removePrefix("@")
                    ?.lowercase()
                    ?.takeIf { Regex("^[a-z0-9_]{3,20}$").matches(it) }
                if (referrer != null) {
                    com.talkora.ui.profile.PendingInvitePrefs.save(this, referrer)
                }
                return StartTarget.AddUser(username, referrer = referrer)
            }
        }
        return intent.getStringExtra(LaunchExtras.CONVERSATION_ID)
            ?.takeIf { it.isNotBlank() }
            ?.let { StartTarget.Conversation(ConversationId(it), null) }
    }

    private companion object {
        const val STATE_LEFT_AT = "left_at"
        const val STATE_LEFT_FOR_PROMPT = "left_for_lock_prompt"
        const val INTERNAL_LAUNCHER = "com.talkora.app.InternalLauncher"
    }
}
