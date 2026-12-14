package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow

enum class ProxyType { SOCKS5, HTTP }

/** A proxy that Relay's connections go through, for networks that block Relay. Kept on this phone only. */
data class ProxyConfig(
    val on: Boolean = false,
    val type: ProxyType = ProxyType.SOCKS5,
    val host: String = "",
    val port: Int = 1080,
    val username: String = "",
    val password: String = "",
) {
    val usable: Boolean get() = host.isNotBlank() && port in 1..65535
}

sealed interface ProxyCheck {
    data object Works : ProxyCheck
    /** [reason] is short and plain: "couldn't reach the proxy", "the proxy refused the sign-in". */
    data class Fails(val reason: String) : ProxyCheck
}

/**
 * Messages, files and sign-in go through the proxy. Calls and push notifications don't: calls use their own
 * connections, and notifications come through Google.
 */
interface NetworkProxy {
    val config: StateFlow<ProxyConfig>

    /** Tries to reach Relay's server through [config], without saving it. */
    suspend fun check(config: ProxyConfig): ProxyCheck

    /** Saves [config] and restarts Relay, so every connection goes the new way. */
    fun saveAndRestart(config: ProxyConfig)
}
