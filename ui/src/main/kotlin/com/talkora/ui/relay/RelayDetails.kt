package com.talkora.ui.relay

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.ConversationSummary
import com.talkora.core.contracts.RelayInfo
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant

/** Relay's details: what it is and what this chat is for. No blocking, reporting or calls: it's the app itself. */
@Composable
fun RelayDetailsScreen(
    summary: ConversationSummary?,
    info: RelayInfo?,
    busy: Boolean,
    error: String? = null,
    onDismissError: () -> Unit = {},
    onBack: () -> Unit,
    onOpenChat: () -> Unit = onBack,
    onGetVerified: () -> Unit,
    onAnnouncements: (Boolean) -> Unit,
    onUpdates: (Boolean) -> Unit,
    onTogglePin: () -> Unit,
    onToggleMute: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenAdmin: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val isMuted = summary?.mutedUntil?.isAfter(Instant.now()) == true
    Column(
        Modifier.fillMaxSize().background(colors.background).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Details", onBack = onBack)
        if (error != null) {
            Spacer(Modifier.height(10.dp))
            TalkoraErrorBanner(message = error, onDismiss = onDismissError)
        }
        Spacer(Modifier.height(20.dp))
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            TalkoraAvatar(name = "Relay", photo = summary?.photo, size = 92.dp)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Relay", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                Spacer(Modifier.width(6.dp))
                OfficialMark(20.dp)
            }
            Text("Official account", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            Spacer(Modifier.height(10.dp))
            Text(
                "App updates and announcements, answers to your questions, help from the Relay team, and account verification.",
                style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(20.dp))
        SettingsSectionCard(title = "About this chat") {
            Text(
                "This is the only chat that isn't end-to-end encrypted, so Relay can answer you and the Relay team can help. " +
                    "Don't send passwords or anything private here. Your chats with friends, your groups and your stories stay end-to-end encrypted: " +
                    "Relay and the Relay team can't read them.",
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, modifier = Modifier.padding(16.dp),
            )
        }
        Spacer(Modifier.height(14.dp))
        SettingsSectionCard(title = "Verification") {
            val request = info?.request
            when {
                info == null -> SettingsRow(TalkoraIcons.Shield, "Checking…", onClick = null, showChevron = false)
                info.verified -> SettingsRow(TalkoraIcons.Shield, "Your account is verified", "The blue tick shows next to your name.", onClick = null, showChevron = false)
                request?.status == "pending" -> SettingsRow(TalkoraIcons.Clock, "Your receipt is being checked", "The Relay team will message you in this chat.", onClick = null, showChevron = false)
                request?.status == "awaiting_payment" -> SettingsRow(TalkoraIcons.Clock, "Waiting for your receipt", "Pay, then tap Upload receipt in the chat.", onClick = onOpenChat)
                request?.status == "needs_more" -> SettingsRow(TalkoraIcons.AlertCircle, "The Relay team needs more", "Open the chat to see what they asked for.", onClick = onOpenChat)
                info.verificationOpen -> SettingsRow(TalkoraIcons.Shield, if (busy) "Starting…" else "Get verified", "Shows the fee and how to pay, in the chat.", onClick = { if (!busy) onGetVerified() })
                else -> SettingsRow(TalkoraIcons.Shield, "Verification isn't open right now", onClick = null, showChevron = false)
            }
        }
        Spacer(Modifier.height(14.dp))
        SettingsSectionCard(title = "Notifications") {
            SettingsToggleRow(TalkoraIcons.Bell, "Announcements", "News and notices from the Relay team", info?.announcementPushes ?: true, onAnnouncements, showDivider = true, enabled = info != null && !busy)
            SettingsToggleRow(TalkoraIcons.Download, "App updates", "When a new version of Relay is out", info?.updatePushes ?: true, onUpdates, enabled = info != null && !busy)
        }
        Text(
            "Announcements still arrive in the chat; these only decide whether your phone tells you.",
            style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
        )
        Spacer(Modifier.height(8.dp))
        SettingsSectionCard {
            SettingsRow(TalkoraIcons.PinOutline, if (summary?.pinned == true) "Unpin chat" else "Pin chat", onClick = onTogglePin, showChevron = false, showDivider = true)
            SettingsRow(TalkoraIcons.BellOff, if (isMuted) "Unmute chat" else "Mute chat", onClick = onToggleMute, showChevron = false, showDivider = true)
            SettingsRow(TalkoraIcons.Image, "Theme & background", onClick = onOpenTheme)
        }
        if (info?.admin == true) {
            Spacer(Modifier.height(14.dp))
            SettingsSectionCard {
                SettingsRow(TalkoraIcons.Settings, "Relay admin", "Verification, inbox, announcements, FAQ and settings", onClick = onOpenAdmin)
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text("Relay is part of the app and always stays in your friends.", style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
        }
    }
}
