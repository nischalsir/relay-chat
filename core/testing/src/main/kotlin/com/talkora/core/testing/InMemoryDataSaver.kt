package com.talkora.core.testing

import com.talkora.core.contracts.DataSaver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class InMemoryDataSaver : DataSaver {
    private val _on = MutableStateFlow(false)
    override val on: StateFlow<Boolean> = _on
    override fun set(on: Boolean) { _on.value = on }
    override fun savingNow(): Boolean = _on.value
}
