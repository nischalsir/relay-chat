package com.talkora.core.data

import android.content.Context
import com.talkora.core.contracts.NetworkProxy
import com.talkora.core.contracts.ProxyCheck
import com.talkora.core.contracts.ProxyConfig
import com.talkora.core.contracts.ProxyType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.Authenticator
import java.net.InetSocketAddress
import java.net.PasswordAuthentication
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Where every connection of this app goes. Loaded once, before the first client is made, and set as the default, so
 * every OkHttp client follows it. A change takes effect after a restart: open connections keep their route.
 */
internal object ProxyRoute : ProxySelector() {
    private const val PREFS = "network_proxy"

    @Volatile var current: ProxyConfig = ProxyConfig()
        private set

    /** A proxy being checked: scoped strictly to the check's host to avoid leaking credentials to unrelated requests. */
    @Volatile var checking: ProxyConfig? = null

    @Volatile private var loaded = false

    @Synchronized
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        current = read(context)
        setDefault(this)
        Authenticator.setDefault(object : Authenticator() {
            override fun getPasswordAuthentication(): PasswordAuthentication? {
                val active = checking?.takeIf { requestingHost.equals(it.host.trim(), ignoreCase = true) } ?: current
                if (active.username.isBlank()) return null
                val forProxy = (requestorType == Authenticator.RequestorType.PROXY ||
                    requestingProtocol?.startsWith("SOCKS", ignoreCase = true) == true) &&
                    (active.host.isBlank() || requestingHost.equals(active.host.trim(), ignoreCase = true))
                return if (forProxy) PasswordAuthentication(active.username, active.password.toCharArray()) else null
            }
        })
    }

    fun read(context: Context): ProxyConfig {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val secure = KeystoreSecureStore(context, "${PREFS}_secure")
        // One-time migration of legacy plaintext proxy credentials to Keystore-backed SecureStore.
        val legacyUser = p.getString("username", null)
        val legacyPass = p.getString("password", null)
        val (user, pass) = kotlinx.coroutines.runBlocking {
            if (!legacyUser.isNullOrEmpty() || !legacyPass.isNullOrEmpty()) {
                if (!legacyUser.isNullOrEmpty() && secure.get("username") == null) secure.put("username", legacyUser)
                if (!legacyPass.isNullOrEmpty() && secure.get("password") == null) secure.put("password", legacyPass)
                p.edit().remove("username").remove("password").apply()
            }
            secure.get("username").orEmpty() to secure.get("password").orEmpty()
        }
        return ProxyConfig(
            on = p.getBoolean("on", false),
            type = runCatching { ProxyType.valueOf(p.getString("type", null) ?: "") }.getOrDefault(ProxyType.SOCKS5),
            host = p.getString("host", "").orEmpty(),
            port = p.getInt("port", 1080),
            username = user,
            password = pass,
        )
    }

    fun write(context: Context, config: ProxyConfig) {
        val secure = KeystoreSecureStore(context, "${PREFS}_secure")
        kotlinx.coroutines.runBlocking {
            secure.clear()
            if (config.username.isNotEmpty()) secure.put("username", config.username)
            if (config.password.isNotEmpty()) secure.put("password", config.password)
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("on", config.on)
            .putString("type", config.type.name)
            .putString("host", config.host.trim())
            .putInt("port", config.port)
            .remove("username")
            .remove("password")
            .commit()
        current = config
    }

    fun proxyOf(config: ProxyConfig): Proxy =
        if (!config.on || !config.usable) {
            Proxy.NO_PROXY
        } else {
            Proxy(
                if (config.type == ProxyType.HTTP) Proxy.Type.HTTP else Proxy.Type.SOCKS,
                InetSocketAddress.createUnresolved(config.host.trim(), config.port),
            )
        }

    override fun select(uri: URI?): List<Proxy> = listOf(proxyOf(current))

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) = Unit
}

/** Sends a client's connections the way [ProxyRoute] says, with the proxy's sign-in. SOCKS sign-in goes through [Authenticator]. */
internal fun OkHttpClient.Builder.followProxy(): OkHttpClient.Builder =
    proxySelector(ProxyRoute).proxyAuthenticator(okhttp3.Authenticator.JAVA_NET_AUTHENTICATOR)

internal class DeviceProxy(
    private val context: Context,
    private val backend: BackendConfig,
) : NetworkProxy {
    init {
        ProxyRoute.load(context)
    }

    private val _config = MutableStateFlow(ProxyRoute.current)
    override val config: StateFlow<ProxyConfig> = _config

    override suspend fun check(config: ProxyConfig): ProxyCheck = withContext(Dispatchers.IO) {
        if (!config.usable) return@withContext ProxyCheck.Fails("the address or port is missing")
        val proxy = ProxyRoute.proxyOf(config.copy(on = true))
        val client = OkHttpClient.Builder()
            .proxy(proxy)
            .proxyAuthenticator { _, response ->
                if (config.username.isBlank() || response.request.header("Proxy-Authorization") != null) {
                    null
                } else {
                    response.request.newBuilder()
                        .header("Proxy-Authorization", Credentials.basic(config.username, config.password))
                        .build()
                }
            }
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
        ProxyRoute.checking = config
        try {
            val request = Request.Builder()
                .url(backend.url.trimEnd('/') + "/auth/v1/health")
                .header("apikey", backend.key)
                .build()
            client.newCall(request).execute().use { response ->
                when {
                    response.code == 407 -> ProxyCheck.Fails("the proxy refused the username or password")
                    response.code in 200..499 -> ProxyCheck.Works
                    else -> ProxyCheck.Fails("Relay's server didn't answer through it")
                }
            }
        } catch (e: IOException) {
            val text = e.message.orEmpty()
            ProxyCheck.Fails(
                when {
                    text.contains("auth", ignoreCase = true) -> "the proxy refused the username or password"
                    text.contains("timeout", ignoreCase = true) || text.contains("timed out", ignoreCase = true) -> "the proxy didn't answer in time"
                    else -> "couldn't connect through the proxy"
                },
            )
        } finally {
            ProxyRoute.checking = null
            client.connectionPool.evictAll()
        }
    }

    override fun saveAndRestart(config: ProxyConfig) {
        ProxyRoute.write(context, config)
        _config.value = config
        AccountVault.restartProcess(context)
    }
}
