package com.talkora.core.testing

import com.talkora.core.contracts.NetworkProxy
import com.talkora.core.contracts.ProxyCheck
import com.talkora.core.contracts.ProxyConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** A proxy setting that is only remembered; a check works for any address with a port. */
class InMemoryProxy : NetworkProxy {
    private val _config = MutableStateFlow(ProxyConfig())
    override val config: StateFlow<ProxyConfig> = _config

    override suspend fun check(config: ProxyConfig): ProxyCheck {
        delay(600)
        return if (config.usable) ProxyCheck.Works else ProxyCheck.Fails("the address or port is missing")
    }

    override fun saveAndRestart(config: ProxyConfig) {
        _config.value = config
    }
}
