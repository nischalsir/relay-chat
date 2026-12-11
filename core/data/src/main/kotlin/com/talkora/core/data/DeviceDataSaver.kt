package com.talkora.core.data

import android.content.Context
import android.net.ConnectivityManager
import com.talkora.core.contracts.DataSaver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** [DataSaver] for this phone. Not saved with the account: someone may want it on one phone and not on another. */
internal class DeviceDataSaver(context: Context) : DataSaver {
    private val store = context.getSharedPreferences("data_saver", Context.MODE_PRIVATE)
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val _on = MutableStateFlow(store.getBoolean(ON, false))
    override val on: StateFlow<Boolean> = _on

    override fun set(on: Boolean) {
        store.edit().putBoolean(ON, on).apply()
        _on.value = on
    }

    // When Android can't tell, the connection is taken as metered: saving data by mistake costs less than spending it.
    override fun savingNow(): Boolean = _on.value && (runCatching { connectivity?.isActiveNetworkMetered }.getOrNull() ?: true)

    private companion object {
        const val ON = "on"
    }
}
