package com.talkora.core.testing

import com.talkora.core.contracts.GallerySaver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class InMemoryGallerySaver : GallerySaver {
    private val _on = MutableStateFlow(false)
    override val on: StateFlow<Boolean> = _on
    override fun set(on: Boolean) { _on.value = on }
}
