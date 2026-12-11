package com.talkora.core.calling

import android.content.Context

/** Whether noise cancelling is on for my calls. On by default; kept on this phone. */
internal interface NoisePrefs {
    var on: Boolean

    class Memory(override var on: Boolean = true) : NoisePrefs

    class Device(context: Context) : NoisePrefs {
        private val store = context.getSharedPreferences("calls", Context.MODE_PRIVATE)
        override var on: Boolean
            get() = store.getBoolean(KEY, true)
            set(value) = store.edit().putBoolean(KEY, value).apply()

        private companion object {
            const val KEY = "noise_cancelling"
        }
    }
}
