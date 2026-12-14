package com.talkora.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.NetworkProxy
import com.talkora.core.contracts.ProxyCheck
import com.talkora.core.contracts.ProxyConfig
import com.talkora.core.contracts.ProxyType
import com.talkora.ui.components.GroupedPage
import com.talkora.ui.components.IosCheck
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ProxyViewModel @Inject constructor(private val proxy: NetworkProxy) : ViewModel() {
    val saved: StateFlow<ProxyConfig> = proxy.config

    private val _checking = MutableStateFlow(false)
    val checking: StateFlow<Boolean> = _checking

    private val _result = MutableStateFlow<ProxyCheck?>(null)
    val result: StateFlow<ProxyCheck?> = _result

    fun check(config: ProxyConfig) {
        if (_checking.value) return
        _checking.value = true
        _result.value = null
        viewModelScope.launch {
            _result.value = runCatching { proxy.check(config) }.getOrElse { ProxyCheck.Fails("couldn't connect through the proxy") }
            _checking.value = false
        }
    }

    fun forgetResult() {
        _result.value = null
    }

    fun saveAndRestart(config: ProxyConfig) = proxy.saveAndRestart(config)
}

/** The Proxy row in Settings: On or Off. */
@Composable
internal fun ProxyRow(onClick: () -> Unit, showDivider: Boolean = true) {
    val config by hiltViewModel<ProxyViewModel>().saved.collectAsStateWithLifecycle()
    SettingsRow(
        icon = TalkoraIcons.Shield,
        title = "Proxy",
        value = if (config.on && config.usable) "On" else "Off",
        onClick = onClick,
        showDivider = showDivider,
    )
}

/** Proxy: send Relay's connections through a SOCKS5 or HTTP proxy, for networks that block Relay. */
@Composable
fun ProxyScreen(onBack: () -> Unit, viewModel: ProxyViewModel = hiltViewModel()) {
    val colors = TalkoraTheme.colors
    val saved by viewModel.saved.collectAsStateWithLifecycle()
    val checking by viewModel.checking.collectAsStateWithLifecycle()
    val result by viewModel.result.collectAsStateWithLifecycle()

    var on by rememberSaveable { mutableStateOf(saved.on) }
    var type by rememberSaveable { mutableStateOf(saved.type) }
    var host by rememberSaveable { mutableStateOf(saved.host) }
    var port by rememberSaveable { mutableStateOf(if (saved.host.isBlank()) "" else saved.port.toString()) }
    var username by rememberSaveable { mutableStateOf(saved.username) }
    var password by rememberSaveable { mutableStateOf(saved.password) }
    var confirmRestart by remember { mutableStateOf(false) }

    val draft = ProxyConfig(
        on = on,
        type = type,
        host = host.trim(),
        port = port.toIntOrNull() ?: 0,
        username = username.trim(),
        password = password,
    )
    val changed = draft != saved
    val canSave = changed && (!on || draft.usable)

    // A result is about the address that was checked; editing it makes the result stale.
    LaunchedEffect(type, host, port, username, password) { viewModel.forgetResult() }

    GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        ) {
            SubScreenTopBar(title = "Proxy", onBack = onBack)
            Spacer(Modifier.height(18.dp))

            SettingsSectionCard(title = null) {
                SettingsToggleRow(
                    icon = TalkoraIcons.Shield,
                    title = "Use a proxy",
                    subtitle = "For networks that block Relay. Messages, photos and sign-in go through it.",
                    checked = on,
                    onCheckedChange = { on = it },
                )
            }

            Spacer(Modifier.height(18.dp))
            SettingsSectionCard(title = "Type") {
                ProxyTypeRow("SOCKS5", type == ProxyType.SOCKS5, showDivider = true) { type = ProxyType.SOCKS5 }
                ProxyTypeRow("HTTP", type == ProxyType.HTTP, showDivider = false) { type = ProxyType.HTTP }
            }

            Spacer(Modifier.height(18.dp))
            SoftPillTextField(
                value = host,
                onValueChange = { host = it.trim() },
                placeholder = "proxy.example.com",
                label = "Server",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            )
            Spacer(Modifier.height(12.dp))
            SoftPillTextField(
                value = port,
                onValueChange = { new -> port = new.filter(Char::isDigit).take(5) },
                placeholder = if (type == ProxyType.HTTP) "8080" else "1080",
                label = "Port",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.height(12.dp))
            SoftPillTextField(
                value = username,
                onValueChange = { username = it },
                placeholder = "Optional",
                label = "Username",
            )
            Spacer(Modifier.height(12.dp))
            SoftPillPasswordField(
                value = password,
                onValueChange = { password = it },
                placeholder = "Optional",
                label = "Password",
            )

            Spacer(Modifier.height(16.dp))
            SecondaryPillButton(
                text = if (checking) "Checking…" else "Check connection",
                onClick = { viewModel.check(draft.copy(on = true)) },
                enabled = !checking && draft.usable,
                modifier = Modifier.fillMaxWidth(),
            )
            result?.let { r ->
                Spacer(Modifier.height(10.dp))
                Text(
                    text = when (r) {
                        ProxyCheck.Works -> "It works. Relay's server answered through this proxy."
                        is ProxyCheck.Fails -> "It didn't work: ${r.reason}."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (r == ProxyCheck.Works) colors.online else colors.destructive,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }

            Spacer(Modifier.height(12.dp))
            PrimaryPillButton(
                text = "Save and restart",
                onClick = { confirmRestart = true },
                enabled = canSave,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(14.dp))
            Text(
                text = "Calls and notifications don't go through the proxy. The proxy's owner can see that you use Relay, " +
                    "but not your messages, which stay encrypted.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = 6.dp),
            )
        }
    }

    if (confirmRestart) {
        AlertDialog(
            onDismissRequest = { confirmRestart = false },
            title = { Text("Restart Relay?") },
            text = {
                val unchecked = result != ProxyCheck.Works
                Text(
                    when {
                        !on -> "Relay restarts and connects directly again."
                        unchecked -> "Relay restarts so every connection goes through the proxy. You haven't checked it yet, " +
                            "and if it doesn't work, Relay won't connect until you turn it off here."
                        else -> "Relay restarts so every connection goes through the proxy."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestart = false
                    viewModel.saveAndRestart(draft)
                }) { Text("Restart", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { confirmRestart = false }) { Text("Cancel", color = colors.textSecondary) }
            },
        )
    }
}

@Composable
private fun ProxyTypeRow(title: String, selected: Boolean, showDivider: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            IosCheck(checked = selected)
        }
        if (showDivider) HorizontalDivider(color = colors.divider, modifier = Modifier.padding(start = 16.dp))
    }
}
