package com.talkora.core.calling

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import com.talkora.core.contracts.AppSounds
import com.talkora.core.contracts.AudioRoute
import com.talkora.core.contracts.SoundRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Runs everything on the main thread: audio callbacks arrive there. */
@Suppress("DEPRECATION") // The older calls serve Android 11 and below.
internal class AndroidCallAudio(private val context: Context, private val sounds: SoundRepository) : CallAudio {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val vibrator: Vibrator? = context.getSystemService(Vibrator::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val _routes = MutableStateFlow(CallAudio.Routes(AudioRoute.EARPIECE, listOf(AudioRoute.EARPIECE, AudioRoute.SPEAKER)))
    override val routes: StateFlow<CallAudio.Routes> = _routes
    private val _interrupted = MutableStateFlow(false)
    override val interrupted: StateFlow<Boolean> = _interrupted

    private var running = false
    private var chosen: AudioRoute? = null
    private var ringtone: Ringtone? = null
    private var tone: ToneGenerator? = null

    private val proximity: PowerManager.WakeLock? by lazy {
        val power = context.getSystemService(PowerManager::class.java)
        if (!power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) null
        else power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "talkora:call").apply { setReferenceCounted(false) }
    }

    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        .setAudioAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
        )
        .setOnAudioFocusChangeListener({ change ->
            _interrupted.value = change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
        }, main)
        .build()

    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = devicesChanged()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = devicesChanged()
    }

    override fun start(video: Boolean) = onMain {
        if (running) return@onMain
        running = true
        manager.requestAudioFocus(focus)
        manager.mode = AudioManager.MODE_IN_COMMUNICATION
        manager.registerAudioDeviceCallback(devices, main)
        chosen = null
        val available = available()
        use(
            when {
                AudioRoute.BLUETOOTH in available -> AudioRoute.BLUETOOTH
                AudioRoute.WIRED in available -> AudioRoute.WIRED
                video || AudioRoute.EARPIECE !in available -> AudioRoute.SPEAKER
                else -> AudioRoute.EARPIECE
            },
            available,
        )
    }

    override fun stop() = onMain {
        stopSounds()
        if (!running) return@onMain
        running = false
        manager.unregisterAudioDeviceCallback(devices)
        if (Build.VERSION.SDK_INT >= 31) {
            manager.clearCommunicationDevice()
        } else {
            manager.isSpeakerphoneOn = false
            manager.stopBluetoothSco()
        }
        manager.mode = AudioManager.MODE_NORMAL
        manager.abandonAudioFocusRequest(focus)
        _interrupted.value = false
        updateProximity()
    }

    override fun select(route: AudioRoute) = onMain {
        val available = available()
        if (!running || route !in available) return@onMain
        chosen = route
        use(route, available)
    }

    override fun ring() = onMain {
        stopSounds()
        val mode = manager.ringerMode
        if (mode == AudioManager.RINGER_MODE_NORMAL) {
            val sound = AppSounds.ringtone(sounds.ringtone.value)
            val uri = when {
                sound.id == AppSounds.SILENT -> null
                sound.res != null -> AppSounds.uri(context, sound)
                else -> RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE)
            }
            ringtone = uri?.let { RingtoneManager.getRingtone(context, it) }?.apply {
                audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
                if (Build.VERSION.SDK_INT >= 28) isLooping = true
                play()
            }
        }
        if (mode != AudioManager.RINGER_MODE_SILENT && vibrator?.hasVibrator() == true) {
            vibrator.vibrate(
                VibrationEffect.createWaveform(longArrayOf(0, 900, 1100), 0),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build(),
            )
        }
    }

    override fun ringback() = onMain {
        stopSounds()
        tone = try {
            ToneGenerator(AudioManager.STREAM_VOICE_CALL, 60).apply { startTone(ToneGenerator.TONE_SUP_RINGTONE) }
        } catch (_: RuntimeException) {
            null // The phone is out of sound resources; the call works without it.
        }
    }

    override fun quiet() = onMain { stopSounds() }

    private fun stopSounds() {
        ringtone?.stop()
        ringtone = null
        vibrator?.cancel()
        tone?.stopTone()
        tone?.release()
        tone = null
    }

    private fun devicesChanged() {
        if (!running) return
        val available = available()
        val current = _routes.value.current
        val added = available - _routes.value.available.toSet()
        use(
            when {
                // Plugging something in means wanting to use it.
                AudioRoute.BLUETOOTH in added -> AudioRoute.BLUETOOTH
                AudioRoute.WIRED in added -> AudioRoute.WIRED
                current in available -> current
                chosen?.let { it in available } == true -> chosen!!
                AudioRoute.EARPIECE in available -> AudioRoute.EARPIECE
                else -> AudioRoute.SPEAKER
            },
            available,
        )
    }

    private fun available(): List<AudioRoute> {
        val found = outputs().mapNotNull { routeOf(it.type) }.toMutableSet()
        found += AudioRoute.SPEAKER
        // A plugged-in headset replaces the earpiece.
        if (AudioRoute.WIRED in found) found -= AudioRoute.EARPIECE
        return AudioRoute.entries.filter { it in found }
    }

    private fun outputs(): List<AudioDeviceInfo> =
        if (Build.VERSION.SDK_INT >= 31) manager.availableCommunicationDevices
        else manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()

    private fun routeOf(type: Int): AudioRoute? = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> AudioRoute.EARPIECE
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> AudioRoute.SPEAKER
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO, TYPE_BLE_HEADSET -> AudioRoute.BLUETOOTH
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET -> AudioRoute.WIRED
        else -> null
    }

    private fun use(route: AudioRoute, available: List<AudioRoute>) {
        if (Build.VERSION.SDK_INT >= 31) {
            manager.availableCommunicationDevices.firstOrNull { routeOf(it.type) == route }?.let(manager::setCommunicationDevice)
        } else {
            if (route == AudioRoute.BLUETOOTH) {
                manager.startBluetoothSco()
                manager.isBluetoothScoOn = true
            } else if (manager.isBluetoothScoOn) {
                manager.isBluetoothScoOn = false
                manager.stopBluetoothSco()
            }
            manager.isSpeakerphoneOn = route == AudioRoute.SPEAKER
        }
        _routes.value = CallAudio.Routes(route, available)
        updateProximity()
    }

    /** Held to the ear, the screen goes dark. */
    private fun updateProximity() {
        val lock = proximity ?: return
        if (running && _routes.value.current == AudioRoute.EARPIECE) {
            if (!lock.isHeld) lock.acquire(MAX_CALL_MS)
        } else if (lock.isHeld) {
            lock.release(PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY)
        }
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private companion object {
        const val TYPE_BLE_HEADSET = 26 // AudioDeviceInfo.TYPE_BLE_HEADSET, from Android 12.
        const val MAX_CALL_MS = 12 * 60 * 60 * 1000L
    }
}
