package com.talkora.ui.profile

import com.talkora.ui.components.statusBarScrim
import androidx.lifecycle.compose.LifecycleResumeEffect
import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.SocialLink
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DashedAvatarPicker
import com.talkora.ui.components.findActivity
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.PermissionRationaleDialog
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsTile
import com.talkora.ui.components.SettingsTones
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SettingsToggleRow
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.components.TalkoraEmptyState
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.relay.NameBadge
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.relay.VerifiedPerk
import com.talkora.ui.theme.ChatBackdropView
import com.talkora.ui.theme.TalkoraTheme

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    uiState: ProfileUiState,
    onEditProfile: () -> Unit,
    onAppearanceClick: () -> Unit,
    onNotificationsClick: () -> Unit,
    onPrivacyClick: () -> Unit,
    onBlockedUsersClick: () -> Unit,
    onPermissionsClick: () -> Unit,
    onAccountSecurityClick: () -> Unit,
    onSignOut: () -> Unit,
    onWalletClick: () -> Unit = {},
    starBalance: Long? = null,
    onStarredClick: () -> Unit = {},
    onPacksClick: () -> Unit = {},
    onUpdatesClick: () -> Unit = {},
    onMyCodeClick: () -> Unit = {},
    onBackupClick: () -> Unit = {},
    backupSubtitle: String = "Off",
    onDismissFeedback: () -> Unit = {},
    savedAccountCount: Int = 1,
    onSwitchAccountClick: (() -> Unit)? = null,
    onLoadReferrals: () -> Unit = {},
    onClaimReferral: (String) -> Unit = {},
    onLoadPasskeys: () -> Unit = {},
    /** Shown to the Relay team only; the server checks every admin action anyway. */
    onRelayAdminClick: (() -> Unit)? = null,
    /** Takes the song off your profile, from the song sheet. */
    onRemoveSong: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val verified = LocalVerified.current
    val me = uiState.me
    var confirmSignOut by remember { mutableStateOf(false) }
    var showReferralDialog by remember { mutableStateOf(false) }
    var refInput by rememberSaveable { mutableStateOf("") }
    // Closing the card is remembered (and saved with the account's settings), so it stays closed.
    val bannerPrefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE)
    val bannerKey = "passkeyBanner_" + me?.id?.value.orEmpty()
    var dismissPasskeyBanner by remember(bannerKey) { mutableStateOf(bannerPrefs.getBoolean(bannerKey, false)) }
    LaunchedEffect(me?.id?.value) {
        onLoadReferrals()
        onLoadPasskeys()
    }

    val daysLeft = remember(verified.info?.verifiedUntil) {
        verified.info?.verifiedUntil?.let { until ->
            java.time.Duration.between(java.time.Instant.now(), until).toDays().coerceAtLeast(0L)
        }
    }

    if (me == null) {
        com.talkora.ui.components.ProfileDetailsSkeleton(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.background)
                .navigationBarsPadding(),
        )
        return
    }

    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .navigationBarsPadding()
            .statusBarScrim(scroll, colors.background)
            .verticalScroll(scroll)
            .padding(bottom = 116.dp),
    ) {
        // Cover photo that fades into the page, with the avatar sitting on its lower part.
        Box(modifier = Modifier.fillMaxWidth()) {
            FadedCover(
                cover = me?.coverPhoto,
                height = COVER_HEIGHT,
                contentDescription = "Cover photo",
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = COVER_HEIGHT - AVATAR_RING + AVATAR_DROP)
                    .size(AVATAR_RING)
                    .clip(CircleShape)
                    .background(colors.background)
                    .clickable(onClick = onEditProfile)
                    .padding(4.dp),
                contentAlignment = Alignment.Center,
            ) {
                TalkoraAvatar(
                    name = me?.displayName ?: "You",
                    photo = me?.photo,
                    size = AVATAR_RING - 8.dp,
                    ring = if (verified.isVerified) com.talkora.ui.relay.myRing(3.dp) else Modifier,
                )
            }
        }

        // Name + verified badge, centred as one group. Tapping the name switches account.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .then(
                        if (onSwitchAccountClick != null) {
                            Modifier.clickable(onClickLabel = "Switch account", onClick = onSwitchAccountClick)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            ) {
                StyledName(
                    text = me?.displayName ?: "Loading...",
                    style = me?.nameStyle,
                    textStyle = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    modifier = Modifier.widthIn(max = 250.dp),
                )
                NameBadge(
                    user = me?.id,
                    size = 20.dp,
                    modifier = Modifier.padding(start = 6.dp),
                    name = me?.displayName.orEmpty(),
                    username = me?.username,
                    photo = me?.photo,
                    isMe = true,
                )
                if (onSwitchAccountClick != null) {
                    Icon(
                        imageVector = TalkoraIcons.ChevronRight,
                        contentDescription = null,
                        tint = colors.textSecondary,
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .size(18.dp)
                            .graphicsLayer { rotationZ = 90f },
                    )
                }
            }
            if (savedAccountCount > 1 && onSwitchAccountClick != null) {
                Text(
                    text = "$savedAccountCount accounts · tap your name to switch",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary.copy(alpha = 0.8f),
                )
            }
            if (me != null && me.username.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "@${me.username}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (me != null && me.bio.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = me.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            // The song and social links as one row of pills, side by side.
            if (me != null && (me.song != null || me.socialLinks.isNotEmpty())) {
                Spacer(Modifier.height(12.dp))
                SocialLinksRow(
                    links = me.socialLinks,
                    leading = me.song?.let { song ->
                        {
                            ProfileSongCard(
                                song, name = me.displayName, photo = me.photo,
                                onEdit = onEditProfile, onRemove = onRemoveSong,
                            )
                        }
                    },
                )
            }
            me?.id?.let { id ->
                Spacer(Modifier.height(14.dp))
                com.talkora.ui.stories.HighlightsRow(user = id, isMe = true)
            }
        }

        if (uiState.error != null) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.padding(horizontal = 20.dp)) {
                TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            }
        }
        if (uiState.message != null) {
            Spacer(Modifier.height(14.dp))
            Surface(
                onClick = onDismissFeedback,
                shape = RoundedCornerShape(16.dp),
                color = colors.accentSoft,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
            ) {
                Text(
                    text = uiState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent,
                    modifier = Modifier.padding(14.dp),
                )
            }
        }

        // A quiet nudge to add a passkey, until there is one or it is closed.
        if (!dismissPasskeyBanner && uiState.passkeys.isEmpty()) {
            Spacer(Modifier.height(18.dp))
            Surface(
                onClick = onAccountSecurityClick,
                shape = RoundedCornerShape(22.dp),
                color = colors.surfaceSubtle,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SettingsTile(TalkoraIcons.Shield, SettingsTones.Mint, size = 40.dp)
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Add a passkey",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Text(
                            text = "Sign in with your face, fingerprint or screen lock. No password to forget.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(onClickLabel = "Dismiss") {
                                dismissPasskeyBanner = true
                                bannerPrefs.edit().putBoolean(bannerKey, true).apply()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TalkoraIcons.Close,
                            contentDescription = "Dismiss",
                            tint = colors.textMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // The four things reached for most, one tap each.
        val myHandle = me.username
        val invited = uiState.referrals.invitedCount
        val invite = {
            if (myHandle.isNotBlank()) {
                val link = Invite.inviteLink(myHandle)
                val text = "Join me on Relay — private, end-to-end encrypted messaging!\n$link"
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                        "Invite friends to Relay",
                    ),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            QuickAction(TalkoraIcons.Edit, "Edit profile", SettingsTones.Violet, onEditProfile, Modifier.weight(1f))
            QuickAction(TalkoraIcons.QrCode, "My code", SettingsTones.Slate, onMyCodeClick, Modifier.weight(1f))
            QuickAction(TalkoraIcons.Star, "Starred", SettingsTones.Amber, onStarredClick, Modifier.weight(1f))
            QuickAction(
                TalkoraIcons.PersonAdd, "Invite", SettingsTones.Indigo, invite, Modifier.weight(1f),
                badge = invited.takeIf { it > 0 }?.toString(),
            )
        }

        // Relay Verified: its own card, because it is the one thing here that is new to most people.
        Spacer(Modifier.height(14.dp))
        VerifiedCard(
            verified = verified.isVerified,
            subtitle = when {
                verified.isVerified && daysLeft != null -> "Active · $daysLeft day${if (daysLeft == 1L) "" else "s"} left"
                verified.isVerified -> "You're Verified"
                verified.info?.trialEligible == true -> "Badge, themes, app icons and more. Free for a month."
                else -> "Unlock perks instantly with Relay Stars"
            },
            action = when {
                verified.isVerified -> "Manage"
                verified.info?.trialEligible == true -> "Try free"
                else -> "See perks"
            },
            onClick = verified.onOpenVerifiedPage,
        )

        Spacer(Modifier.height(10.dp))
        StarsWalletCard(
            balance = starBalance,
            onClick = onWalletClick,
        )

        val groups = Modifier
            .padding(horizontal = 16.dp)
            .padding(top = 22.dp)
        SettingsSectionCard(title = "Account", modifier = groups) {
            SettingsRow(
                icon = TalkoraIcons.Lock,
                title = "Account & security",
                subtitle = "Passkeys, devices, password",
                onClick = onAccountSecurityClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Shield,
                title = "Privacy",
                subtitle = "Last seen, read receipts, app lock",
                onClick = onPrivacyClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Block,
                title = "Blocked",
                value = uiState.blockedUsers.size.takeIf { it > 0 }?.toString() ?: "None",
                onClick = onBlockedUsersClick,
            )
        }
        SettingsSectionCard(title = "Chats", modifier = groups) {
            SettingsRow(
                icon = TalkoraIcons.Palette,
                title = "Appearance",
                subtitle = "Themes, wallpapers, app icon, reactions",
                onClick = onAppearanceClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Sticker,
                title = "Packs",
                subtitle = "Stickers, wallpapers and chat themes",
                onClick = onPacksClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Bell,
                title = "Notifications",
                value = if (uiState.settings.messageNotifications || uiState.settings.callNotifications) null else "Muted",
                subtitle = "Messages, groups and call tones",
                onClick = onNotificationsClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Download,
                title = "Chat backup",
                subtitle = backupSubtitle.takeIf { it != "Off" },
                value = "Off".takeIf { backupSubtitle == "Off" },
                onClick = onBackupClick,
            )
        }
        SettingsSectionCard(title = "App", modifier = groups) {
            SettingsRow(
                icon = TalkoraIcons.Settings,
                title = "Permissions",
                subtitle = "Notifications, camera, microphone",
                onClick = onPermissionsClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Refresh,
                title = "Updates",
                subtitle = "Get the newest Relay",
                onClick = onUpdatesClick,
            )
        }
        val referredBy = uiState.referrals.referredBy
        SettingsSectionCard(
            title = "Invites",
            modifier = groups,
            footer = when (invited) {
                0 -> "Tap Invite above to share your link. You'll see here who joins."
                1 -> "1 friend joined through your invite."
                else -> "$invited friends joined through your invite."
            },
        ) {
            if (referredBy == null) {
                SettingsRow(
                    icon = TalkoraIcons.PersonCircle,
                    title = "Who invited you?",
                    subtitle = "Enter their @username",
                    onClick = { showReferralDialog = true },
                )
            } else {
                SettingsRow(
                    icon = TalkoraIcons.PersonCircle,
                    title = "Invited by @$referredBy",
                    subtitle = "Thanks for joining Relay",
                    onClick = null,
                )
            }
        }

        if (onRelayAdminClick != null) {
            SettingsSectionCard(title = "Relay team", modifier = groups) {
                SettingsRow(
                    icon = TalkoraIcons.Shield,
                    title = "Relay admin",
                    subtitle = "Verification, inbox, announcements, festivals",
                    tone = SettingsTones.Amber,
                    onClick = onRelayAdminClick,
                )
            }
        }

        Spacer(Modifier.height(22.dp))
        Surface(
            onClick = { confirmSignOut = true },
            shape = RoundedCornerShape(22.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .height(54.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "Sign out",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.destructive,
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 18.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(12.dp))
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Messages and calls are end-to-end encrypted",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
            )
        }
    }

    if (showReferralDialog) {
        AlertDialog(
            onDismissRequest = { showReferralDialog = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Who invited you?", color = colors.textPrimary) },
            text = {
                SoftPillTextField(
                    value = refInput,
                    onValueChange = { refInput = it.removePrefix("@").lowercase().take(20) },
                    label = "Friend's username",
                    placeholder = "username",
                )
            },
            confirmButton = {
                TextButton(
                    enabled = refInput.trim().length >= 3 && !uiState.busy,
                    onClick = {
                        showReferralDialog = false
                        onClaimReferral(refInput)
                    },
                ) { Text("Link", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showReferralDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Sign out of Relay?", color = colors.textPrimary) },
            text = { Text("You can sign back in anytime.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { confirmSignOut = false; onSignOut() }) {
                    Text("Sign out", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOut = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }
}

private val COVER_HEIGHT = 230.dp
private val AVATAR_RING = 104.dp
/** How far the avatar hangs below the cover's bottom edge. */
private val AVATAR_DROP = 26.dp

/** One of the four shortcuts under the profile: a coloured tile over its name. */
@Composable
private fun QuickAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tone: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: String? = null,
) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceSubtle,
        modifier = modifier.height(84.dp),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box {
                SettingsTile(icon, tone, size = 36.dp)
                if (badge != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 7.dp, y = (-5).dp)
                            .clip(CircleShape)
                            .background(colors.background)
                            .padding(2.dp)
                            .clip(CircleShape)
                            .background(colors.accent)
                            .padding(horizontal = 5.dp, vertical = 1.dp),
                    ) {
                        Text(badge, color = colors.onAccent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = colors.textPrimary,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** Stars Wallet card matching Relay's VerifiedCard aesthetic. */
@Composable
private fun StarsWalletCard(balance: Long?, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Box(
            modifier = Modifier
                .background(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Color(0xFFB45309), Color(0xFFD97706), Color(0xFFF59E0B)),
                    ),
                )
                .drawBehind {
                    drawCircle(
                        androidx.compose.ui.graphics.Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.24f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.9f, 0f),
                            radius = size.width * 0.52f,
                        ),
                        radius = size.width * 0.52f,
                        center = androidx.compose.ui.geometry.Offset(size.width * 0.9f, 0f),
                    )
                },
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 14.dp, top = 15.dp, bottom = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TalkoraIcons.Star,
                        contentDescription = null,
                        tint = Color(0xFFD97706),
                        modifier = Modifier.size(24.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = balance?.let { "Stars Wallet · $it ★" } ?: "Stars Wallet",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        text = "Buy Stars, send gifts & view history",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.86f),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = "Open",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFFB45309),
                    )
                }
            }
        }
    }
}

/** Relay Verified, as a card of its own colour with one clear action. */
@Composable
private fun VerifiedCard(verified: Boolean, subtitle: String, action: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Box(
            modifier = Modifier
                .background(
                    androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Color(0xFF1D4ED8), Color(0xFF4F46E5), Color(0xFF7C3AED)),
                    ),
                )
                .drawBehind {
                    // A soft light in the corner, so the card isn't flat.
                    drawCircle(
                        androidx.compose.ui.graphics.Brush.radialGradient(
                            listOf(Color.White.copy(alpha = 0.22f), Color.Transparent),
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, 0f),
                            radius = size.width * 0.55f,
                        ),
                        radius = size.width * 0.55f,
                        center = androidx.compose.ui.geometry.Offset(size.width * 0.92f, 0f),
                    )
                },
        ) {
            Row(
                modifier = Modifier.padding(start = 16.dp, end = 14.dp, top = 16.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    VerifiedMark(size = 28.dp)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (verified) "Relay Verified" else "Get Relay Verified",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.82f),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .padding(horizontal = 14.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = action,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF3730A3),
                    )
                }
            }
        }
    }
}

@Composable
fun EditProfileScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onPickPhoto: (android.net.Uri) -> Unit,
    onRemovePhoto: () -> Unit,
    onPickCoverPhoto: (android.net.Uri) -> Unit = {},
    onRemoveCoverPhoto: () -> Unit = {},
    onSave: (username: String, displayName: String, bio: String, links: List<SocialLink>) -> Unit,
    onDismissFeedback: () -> Unit,
    onSetSong: (com.talkora.core.contracts.NoteSong?) -> Unit = {},
    onSetNameStyle: (String?) -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val me = uiState.me
    val maxBio = if (verified.isVerified) 300 else 160
    val cooldownDays = if (verified.isVerified) 3L else 15L
    var username by rememberSaveable(me?.username) { mutableStateOf(me?.username.orEmpty()) }
    var displayName by rememberSaveable(me?.displayName) { mutableStateOf(me?.displayName.orEmpty()) }
    var bio by rememberSaveable(me?.bio) { mutableStateOf(me?.bio.orEmpty()) }
    var links by rememberSaveable(me?.socialLinks, stateSaver = SocialDraftsSaver) {
        mutableStateOf(me?.socialLinks.orEmpty().map(SocialLinkRules::draft))
    }
    var linkErrors by remember { mutableStateOf(emptyMap<Int, String>()) }
    val nextUsernameAt = remember(me?.usernameChangedAt, cooldownDays) {
        me?.usernameChangedAt?.plus(cooldownDays, java.time.temporal.ChronoUnit.DAYS)
    }
    val remainingCooldown = remember(nextUsernameAt) {
        nextUsernameAt?.let { java.time.Duration.between(java.time.Instant.now(), it) }?.takeIf { !it.isNegative && !it.isZero }
    }
    val usernameLocked = remainingCooldown != null
    val usernameHint = when {
        remainingCooldown != null -> {
            val days = ((remainingCooldown.toHours() + 23) / 24).coerceAtLeast(1)
            "You can change your username again in $days day${if (days == 1L) "" else "s"}."
        }
        username.isNotEmpty() && !Regex("^[a-z0-9_]{3,20}$").matches(username) ->
            "3–20 lowercase letters, numbers, or underscores."
        else -> "You can change your username once every $cooldownDays days."
    }

    val pickPhoto = rememberPositionedPhotoPicker(PhotoFrame.Avatar, onPickPhoto)
    val pickCover = rememberPositionedPhotoPicker(PhotoFrame.Cover, onPickCoverPhoto)

    // Same layout as Set up profile: title, line of help, photo in the middle, then the fields in its order
    // (username, display name, bio), followed by the extras only an existing profile has.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SoftCircleIconButton(icon = TalkoraIcons.Back, contentDescription = "Back", onClick = onBack)
            Spacer(Modifier.width(12.dp))
            Text(
                text = "Edit profile",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Update how friends see you on Relay.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box {
                DashedAvatarPicker(
                    name = displayName.ifBlank { username.ifBlank { "You" } },
                    photo = me?.photo,
                    localUri = null,
                    onClick = { pickPhoto() },
                )
                Surface(
                    onClick = { pickPhoto() },
                    shape = CircleShape,
                    color = colors.accent,
                    border = BorderStroke(3.dp, colors.background),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .size(32.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Camera, contentDescription = "Change profile photo", tint = colors.onAccent, modifier = Modifier.size(14.dp))
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                TextButton(onClick = { pickPhoto() }) {
                    Text(if (me?.photo != null) "Change photo" else "Add photo", color = colors.accent)
                }
                if (me?.photo != null) {
                    TextButton(onClick = onRemovePhoto) {
                        Text("Remove", color = colors.destructive)
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(16.dp))
        }
        if (uiState.message != null) {
            Surface(
                onClick = onDismissFeedback,
                shape = RoundedCornerShape(16.dp),
                color = colors.accentSoft,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = uiState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent,
                    modifier = Modifier.padding(14.dp),
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        SoftPillTextField(
            value = if (usernameLocked) "@$username" else username,
            onValueChange = { input ->
                if (!usernameLocked) {
                    username = input.removePrefix("@").lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20)
                }
            },
            label = "Username",
            placeholder = "your_handle",
            enabled = !usernameLocked,
            isError = !usernameLocked && username.isNotEmpty() && !Regex("^[a-z0-9_]{3,20}$").matches(username),
            supportingText = usernameHint,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        if (usernameLocked && !verified.isVerified) {
            Spacer(Modifier.height(6.dp))
            VerifiedHintChip(
                text = "Change every 3 days with Verified",
                onClick = { verified.onRequirePerk(VerifiedPerk.FASTER_USERNAME) },
            )
        }
        Spacer(Modifier.height(14.dp))
        SoftPillTextField(
            value = displayName,
            onValueChange = { displayName = it.take(50) },
            label = "Display name",
            placeholder = "How others see you",
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        Spacer(Modifier.height(14.dp))
        SoftPillTextField(
            value = bio,
            onValueChange = { bio = it.take(maxBio) },
            label = "Bio (optional)",
            placeholder = "A short note about you",
            singleLine = false,
            maxLines = 5,
            cornerRadius = 20.dp,
            supportingText = "${bio.length}/$maxBio",
        )
        if (!verified.isVerified && bio.length >= 130) {
            Spacer(Modifier.height(6.dp))
            VerifiedHintChip(
                text = "Unlock 300-character bio with Verified",
                onClick = { verified.onRequirePerk(VerifiedPerk.LONGER_BIO) },
            )
        }

        Spacer(Modifier.height(24.dp))
        CoverPhotoField(
            cover = me?.coverPhoto,
            onPick = { pickCover() },
            onRemove = onRemoveCoverPhoto,
        )

        Spacer(Modifier.height(24.dp))
        ProfileSongField(song = me?.song, busy = uiState.busy, onSet = onSetSong)

        Spacer(Modifier.height(24.dp))
        NameStyleField(current = me?.nameStyle, name = displayName, busy = uiState.busy, onSet = onSetNameStyle)

        Spacer(Modifier.height(24.dp))
        SocialLinksEditor(
            drafts = links,
            errors = linkErrors,
            onChange = {
                links = it
                linkErrors = emptyMap()
            },
        )

        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Save changes",
            loading = uiState.busy,
            onClick = {
                val result = SocialLinkRules.check(links)
                linkErrors = result.errors
                if (result.errors.isEmpty()) onSave(username, displayName, bio, result.links)
            },
        )
    }
}

/** The cover photo as a field: a rounded preview (tap to change) with Change and Remove on it. */
@Composable
private fun CoverPhotoField(cover: MediaRef?, onPick: () -> Unit, onRemove: () -> Unit) {
    val colors = TalkoraTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Cover photo",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 6.dp, bottom = 6.dp),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(EDIT_COVER_HEIGHT)
                .clip(RoundedCornerShape(20.dp))
                .background(colors.surfaceSubtle)
                .clickable(onClickLabel = "Change cover photo", onClick = onPick),
        ) {
            if (cover != null) {
                AsyncImage(
                    model = cover,
                    contentDescription = "Cover photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ChatBackdropView("doodles", Modifier.fillMaxSize())
            }
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (cover != null) {
                    Surface(
                        onClick = onRemove,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.45f),
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(TalkoraIcons.Trash, contentDescription = "Remove cover photo", tint = Color.White, modifier = Modifier.size(17.dp))
                        }
                    }
                }
                Surface(onClick = onPick, shape = CircleShape, color = Color.Black.copy(alpha = 0.45f)) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(TalkoraIcons.Camera, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                        Text(
                            text = if (cover != null) "Change cover" else "Add cover",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VerifiedHintChip(text: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color(0xFF0095F6).copy(alpha = 0.12f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            VerifiedMark(size = 13.dp)
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFF0095F6),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

private val EDIT_COVER_HEIGHT = 132.dp

@Composable
fun NotificationSettingsScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onUpdateSettings: ((com.talkora.core.contracts.UserSettings) -> com.talkora.core.contracts.UserSettings) -> Unit,
    onDismissFeedback: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var showNotifRationale by remember { mutableStateOf(false) }

    fun checkNotifEnabled(): Boolean =
        androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    var notifGranted by remember { mutableStateOf(checkNotifEnabled()) }
    var notifDeniedOnce by remember { mutableStateOf(false) }
    fun openNotifSettings() {
        val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }
        runCatching { context.startActivity(intent) }
    }
    fun checkFullScreenIntent(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.canUseFullScreenIntent() ?: true
    } else true
    var canUseFullScreenIntent by remember { mutableStateOf(checkFullScreenIntent()) }
    // The user may have changed permissions in system settings.
    LifecycleResumeEffect(Unit) {
        notifGranted = checkNotifEnabled()
        canUseFullScreenIntent = checkFullScreenIntent()
        onPauseOrDispose { }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifGranted = checkNotifEnabled()
        if (!granted) {
            val permanentlyDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.findActivity()?.let { act ->
                    !androidx.core.app.ActivityCompat.shouldShowRequestPermissionRationale(act, Manifest.permission.POST_NOTIFICATIONS)
                } == true
            notifDeniedOnce = true
            if (permanentlyDenied) openNotifSettings()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Notifications", onBack = onBack)
        Spacer(Modifier.height(18.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(12.dp))
        }

        if (!notifGranted) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = colors.accentSoft,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Notifications are off on this device",
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.accent,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Allow notifications so new messages and incoming calls can alert you when Relay is closed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(10.dp))
                    val mustOpenSettings = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || notifDeniedOnce
                    PrimaryPillButton(
                        text = if (mustOpenSettings) "Open notification settings" else "Allow notifications",
                        onClick = {
                            if (mustOpenSettings) openNotifSettings() else showNotifRationale = true
                        },
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        SettingsSectionCard(title = "In-app preferences") {
            SettingsToggleRow(
                icon = TalkoraIcons.ChatBubble,
                title = "Message notifications",
                subtitle = "Alerts for new direct messages",
                checked = uiState.settings.messageNotifications,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(messageNotifications = checked) }
                },
                showDivider = true,
            )
            SettingsToggleRow(
                icon = TalkoraIcons.Phone,
                title = "Call notifications",
                subtitle = "Incoming and missed call alerts",
                checked = uiState.settings.callNotifications,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(callNotifications = checked) }
                },
                showDivider = true,
            )
            SettingsToggleRow(
                icon = TalkoraIcons.Eye,
                title = "Show message preview",
                subtitle = "Display sender text in notification banners",
                checked = uiState.settings.showPreview,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(showPreview = checked) }
                },
            )
        }

        Spacer(Modifier.height(18.dp))

        SoundSettings()

        Spacer(Modifier.height(18.dp))

        SettingsSectionCard(title = "Android system channels") {
            SettingsRow(
                icon = TalkoraIcons.Settings,
                title = "App notification settings",
                subtitle = "Customize sounds, vibration & channels",
                onClick = {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    }
                    runCatching { context.startActivity(intent) }
                },
                showDivider = !canUseFullScreenIntent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            )
            if (!canUseFullScreenIntent && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                SettingsRow(
                    icon = TalkoraIcons.Phone,
                    title = "Full-screen incoming calls",
                    subtitle = "Disabled — calls will appear as heads-up banners",
                    onClick = {
                        val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                            data = android.net.Uri.parse("package:${context.packageName}")
                        }
                        runCatching { context.startActivity(intent) }
                    },
                )
            }
        }
    }

    if (showNotifRationale && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        PermissionRationaleDialog(
            icon = TalkoraIcons.Bell,
            title = "Stay notified",
            message = "Relay uses notifications to deliver messages and ring incoming calls even when the app is in the background.",
            onConfirm = {
                showNotifRationale = false
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            onDismiss = { showNotifRationale = false },
        )
    }
}

@Composable
fun PrivacySettingsScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onUpdateSettings: ((com.talkora.core.contracts.UserSettings) -> com.talkora.core.contracts.UserSettings) -> Unit,
    onOpenBlockedUsers: () -> Unit,
    lockSettings: (@Composable () -> Unit)? = null,
    onDismissFeedback: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var blockShots by remember { mutableStateOf(PrivacyFlags.blockScreenshots(context)) }
    var vaultSet by remember { mutableStateOf(PrivacyFlags.hasVaultCode(context)) }
    var editingVault by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Privacy", onBack = onBack)
        Spacer(Modifier.height(18.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(12.dp))
        }

        SettingsSectionCard(title = "Activity visibility") {
            SettingsToggleRow(
                icon = TalkoraIcons.Clock,
                title = "Share last seen & online",
                subtitle = "Let contacts see when you're active",
                checked = uiState.settings.shareLastSeen,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(shareLastSeen = checked) }
                },
                showDivider = true,
            )
            SettingsToggleRow(
                icon = TalkoraIcons.DoubleCheck,
                title = "Read receipts",
                subtitle = "Show blue checkmarks when you read messages",
                checked = uiState.settings.shareReadReceipts,
                onCheckedChange = { checked ->
                    onUpdateSettings { it.copy(shareReadReceipts = checked) }
                },
            )
        }

        Spacer(Modifier.height(18.dp))

        lockSettings?.let {
            it()
            Spacer(Modifier.height(18.dp))
        }

        SettingsSectionCard(title = "Device protection") {
            SettingsToggleRow(
                icon = TalkoraIcons.Shield,
                title = "Block screenshots",
                subtitle = "Prevent screenshots and screen recordings inside Relay",
                checked = blockShots,
                onCheckedChange = { checked ->
                    blockShots = checked
                    PrivacyFlags.setBlockScreenshots(context, checked)
                },
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Lock,
                title = "Hidden locked chats",
                subtitle = if (vaultSet) {
                    "On. Type your secret code in Chats search to open them"
                } else {
                    "Set a secret code to hide Locked chats from your Chats list"
                },
                onClick = { editingVault = true },
            )
        }

        Spacer(Modifier.height(18.dp))

        SettingsSectionCard(title = "Safety") {
            SettingsRow(
                icon = TalkoraIcons.Block,
                title = "Blocked users",
                subtitle = "${uiState.blockedUsers.size} blocked",
                onClick = onOpenBlockedUsers,
            )
        }
    }

    if (editingVault) {
        SecretCodeSheet(onDismiss = { editingVault = false }, onChanged = { vaultSet = it })
    }
}

@Composable
fun BlockedUsersScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onUnblock: (UserId) -> Unit,
    onDismissFeedback: () -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Blocked users", onBack = onBack)
        Spacer(Modifier.height(16.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(12.dp))
        }

        if (uiState.blockedUsers.isEmpty()) {
            TalkoraEmptyState(
                icon = TalkoraIcons.Block,
                title = "No blocked users",
                subtitle = "People you block cannot message or call you.",
            )
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(uiState.blockedUsers, key = { it.id.value }) { user ->
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceSubtle,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TalkoraAvatar(name = user.displayName, photo = user.photo, size = 44.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = user.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = colors.textPrimary,
                                )
                                Text(
                                    text = "@${user.username}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSecondary,
                                )
                            }
                            TextButton(onClick = { onUnblock(user.id) }) {
                                Text("Unblock", color = colors.accent, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AccountSecurityScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onLoadPasskeys: () -> Unit = {},
    onAddPasskey: () -> Unit = {},
    onDeletePasskey: (String) -> Unit = {},
    onLoadDevices: () -> Unit = {},
    onRevokeDevice: (String) -> Unit = {},
    onRequestPasswordCode: (current: String, next: String, confirm: String, onSent: () -> Unit) -> Unit,
    onResendPasswordCode: (onSent: () -> Unit) -> Unit,
    onConfirmPasswordChange: (next: String, code: String, onDone: () -> Unit) -> Unit,
    onCancelPasswordChange: () -> Unit,
    onSignOut: () -> Unit,
    onSignOutEverywhere: () -> Unit,
    onDeleteAccount: (currentPassword: String) -> Unit,
    onDismissFeedback: () -> Unit,
    /** My name, username and email words, which a new password may not contain. */
    passwordPersonal: List<String> = emptyList(),
) {
    val colors = TalkoraTheme.colors
    var confirmSignOutMode by remember { mutableStateOf<String?>(null) }
    var deletePasskeyTarget by remember { mutableStateOf<com.talkora.core.contracts.PasskeyInfo?>(null) }
    var revokeDeviceTarget by remember { mutableStateOf<com.talkora.core.contracts.ActiveDevice?>(null) }
    var showChangePassword by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var deletePw by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        onLoadPasskeys()
        onLoadDevices()
    }

    if (showChangePassword || uiState.passwordCodeSent) {
        ChangePasswordScreen(
            uiState = uiState,
            personal = passwordPersonal,
            onBack = {
                showChangePassword = false
                onCancelPasswordChange()
            },
            onRequestPasswordCode = onRequestPasswordCode,
            onResendPasswordCode = onResendPasswordCode,
            onConfirmPasswordChange = { next, code, done ->
                onConfirmPasswordChange(next, code) {
                    showChangePassword = false
                    done()
                }
            },
            onDismissFeedback = onDismissFeedback,
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        SubScreenTopBar(title = "Account & security", onBack = onBack)
        Spacer(Modifier.height(18.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
            Spacer(Modifier.height(12.dp))
        }
        if (uiState.message != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = colors.accentSoft,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = uiState.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.accent,
                    modifier = Modifier.padding(14.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
        }

        SettingsSectionCard(title = "Passkeys") {
            SettingsRow(
                icon = TalkoraIcons.Shield,
                title = "Add a passkey",
                subtitle = "Sign in with your fingerprint or screen lock when logged out",
                onClick = if (uiState.busy) null else onAddPasskey,
                showDivider = uiState.passkeys.isNotEmpty(),
            )
            uiState.passkeys.forEachIndexed { idx, pk ->
                val addedLabel = (pk.lastUsedAt ?: pk.createdAt).formatChatListTime()
                val sub = if (pk.lastUsedAt != null) "Last used $addedLabel · Tap to remove" else "Added $addedLabel · Tap to remove"
                SettingsRow(
                    icon = TalkoraIcons.Lock,
                    title = pk.friendlyName?.takeIf { it.isNotBlank() } ?: "Passkey",
                    subtitle = sub,
                    showChevron = false,
                    onClick = if (uiState.busy) null else ({ deletePasskeyTarget = pk }),
                    showDivider = idx < uiState.passkeys.lastIndex,
                )
            }
        }

        Spacer(Modifier.height(16.dp))

        if (uiState.devices.isNotEmpty()) {
            SettingsSectionCard(title = "Active devices") {
                uiState.devices.forEachIndexed { idx, dev ->
                    val seenLabel = dev.updatedAt.formatChatListTime()
                    val ver = dev.appVersion.takeIf { it.isNotBlank() }?.let { "v$it · " }.orEmpty()
                    SettingsRow(
                        icon = TalkoraIcons.Smartphone,
                        title = dev.model,
                        subtitle = "${ver}Active $seenLabel · Tap to remove",
                        showChevron = false,
                        onClick = if (uiState.busy) null else ({ revokeDeviceTarget = dev }),
                        showDivider = idx < uiState.devices.lastIndex,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        }

        SettingsSectionCard(title = "Password & sessions") {
            SettingsRow(
                icon = TalkoraIcons.Lock,
                title = "Change password",
                subtitle = "Verified with your password and a 6-digit email code",
                onClick = { showChangePassword = true },
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.SignOut,
                title = "Sign out everywhere",
                subtitle = "Revoke sessions on all devices",
                showChevron = false,
                onClick = { confirmSignOutMode = "all" },
            )
        }

        Spacer(Modifier.height(22.dp))

        SettingsSectionCard(title = "Danger zone") {
            SettingsRow(
                icon = TalkoraIcons.Trash,
                title = "Delete account",
                subtitle = "Permanently remove your profile and sign out",
                destructive = true,
                showChevron = false,
                onClick = { showDeleteDialog = true },
            )
        }
    }

    revokeDeviceTarget?.let { dev ->
        AlertDialog(
            onDismissRequest = { revokeDeviceTarget = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Remove device?", color = colors.textPrimary) },
            text = {
                Text(
                    "\"${dev.model}\" will stop receiving notifications for your account.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        revokeDeviceTarget = null
                        onRevokeDevice(dev.fid)
                    },
                ) { Text("Remove", color = colors.destructive, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { revokeDeviceTarget = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    deletePasskeyTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deletePasskeyTarget = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Remove passkey?", color = colors.textPrimary) },
            text = {
                Text(
                    "You won't be able to sign in with \"${target.friendlyName ?: "Passkey"}\" anymore.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletePasskeyTarget = null
                        onDeletePasskey(target.id)
                    },
                ) {
                    Text("Remove", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletePasskeyTarget = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    confirmSignOutMode?.let { mode ->
        val all = mode == "all"
        AlertDialog(
            onDismissRequest = { confirmSignOutMode = null },
            containerColor = colors.surfaceElevated,
            title = { Text(if (all) "Sign out everywhere?" else "Sign out on this device?", color = colors.textPrimary) },
            text = {
                Text(
                    if (all) "All your devices will be signed out of Relay." else "You can sign back in on this device anytime.",
                    color = colors.textSecondary,
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmSignOutMode = null
                        if (all) onSignOutEverywhere() else onSignOut()
                    },
                ) {
                    Text("Sign out", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmSignOutMode = null }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Delete account?", color = colors.textPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "Enter your current password to confirm permanent account deletion.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                    SoftPillPasswordField(
                        value = deletePw,
                        onValueChange = { deletePw = it },
                        placeholder = "Current password",
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteDialog = false
                        onDeleteAccount(deletePw)
                        deletePw = ""
                    },
                ) {
                    Text("Delete", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancel", color = colors.textSecondary)
                }
            },
        )
    }
}

@Composable
fun SubScreenTopBar(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Back,
            contentDescription = "Back",
            onClick = onBack,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = TalkoraTheme.colors.textPrimary,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}
