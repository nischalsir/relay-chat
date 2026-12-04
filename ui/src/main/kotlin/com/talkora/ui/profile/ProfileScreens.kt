package com.talkora.ui.profile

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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DashedAvatarPicker
import com.talkora.ui.components.findActivity
import com.talkora.ui.components.formatChatListTime
import com.talkora.ui.components.PermissionRationaleDialog
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SettingsRow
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
    onStarredClick: () -> Unit = {},
    onMyCodeClick: () -> Unit = {},
    onBackupClick: () -> Unit = {},
    backupSubtitle: String = "Off",
    onDismissFeedback: () -> Unit = {},
    savedAccountCount: Int = 1,
    onSwitchAccountClick: (() -> Unit)? = null,
    onLoadReferrals: () -> Unit = {},
    onClaimReferral: (String) -> Unit = {},
    onPickCoverPhoto: (android.net.Uri) -> Unit = {},
    onRemoveCoverPhoto: () -> Unit = {},
    onLoadPasskeys: () -> Unit = {},
    /** Shown to the Relay team only; the server checks every admin action anyway. */
    onRelayAdminClick: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val verified = LocalVerified.current
    val me = uiState.me
    var confirmSignOut by remember { mutableStateOf(false) }
    var showReferralDialog by remember { mutableStateOf(false) }
    var refInput by rememberSaveable { mutableStateOf("") }
    var showCoverSheet by remember { mutableStateOf(false) }
    var dismissPasskeyBanner by rememberSaveable(me?.id?.value) { mutableStateOf(false) }
    val pickCover = rememberPositionedPhotoPicker(PhotoFrame.Cover, onPickCoverPhoto)

    LaunchedEffect(me?.id?.value) {
        onLoadReferrals()
        onLoadPasskeys()
    }

    val daysLeft = remember(verified.info?.verifiedUntil) {
        verified.info?.verifiedUntil?.let { until ->
            java.time.Duration.between(java.time.Instant.now(), until).toDays().coerceAtLeast(0L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 116.dp),
    ) {
        // WhatsApp-inspired Cover Photo header with overlapping centered avatar & floating Note pill
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(COVER_HEIGHT)
                    .clickable { showCoverSheet = true },
            ) {
                val cover = me?.coverPhoto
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
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = 0.34f),
                                    Color.Transparent,
                                    colors.background.copy(alpha = 0.85f),
                                ),
                            ),
                        ),
                )
                // Top action bar over cover photo
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { showCoverSheet = true },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.40f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = TalkoraIcons.Camera,
                                contentDescription = "Cover photo",
                                tint = Color.White,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (cover != null) "Cover" else "Add cover",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Surface(
                        onClick = onMyCodeClick,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.40f),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TalkoraIcons.PersonCircle,
                                contentDescription = "My QR code",
                                tint = Color.White,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        onClick = onEditProfile,
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.40f),
                        modifier = Modifier.size(38.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TalkoraIcons.Edit,
                                contentDescription = "Edit profile",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // Avatar overlapping the bottom edge of the cover, centred (WhatsApp style).
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = COVER_HEIGHT - AVATAR_RING / 2)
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
                    ring = if (verified.isVerified) com.talkora.ui.relay.glowRing(3.dp) else Modifier,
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
                Text(
                    text = me?.displayName ?: "Loading...",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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

        // WhatsApp-style dismissible "Protect your account" passkey promo card
        if (!dismissPasskeyBanner && uiState.passkeys.isEmpty()) {
            Spacer(Modifier.height(18.dp))
            Surface(
                onClick = onAccountSecurityClick,
                shape = RoundedCornerShape(18.dp),
                color = Color(0xFF10B981).copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                border = BorderStroke(0.75.dp, Color(0xFF10B981).copy(alpha = 0.28f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        imageVector = TalkoraIcons.Shield,
                        contentDescription = null,
                        tint = Color(0xFF10B981),
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(22.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = "Protect your account",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "Log in faster with your face, fingerprint or screen lock. Create passkey",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Icon(
                        imageVector = TalkoraIcons.Close,
                        contentDescription = "Dismiss",
                        tint = colors.textSecondary,
                        modifier = Modifier
                            .size(18.dp)
                            .clickable { dismissPasskeyBanner = true },
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        // WhatsApp-style clean flat list rows
        WhatsAppSettingRow(
            title = if (verified.isVerified) "Relay Verified" else "Get Relay Verified",
            subtitle = when {
                verified.isVerified && daysLeft != null -> "Active · $daysLeft day${if (daysLeft == 1L) "" else "s"} left · Manage perks"
                verified.isVerified -> "You're Verified · Manage perks"
                verified.info?.trialEligible == true -> "Try free for 1 month · Badge, themes, icons & more"
                else -> "Explore monthly Verified perks"
            },
            leading = { VerifiedMark(size = 22.dp) },
            onClick = verified.onOpenVerifiedPage,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Lock,
            title = "Account & security",
            subtitle = "Passkeys, linked devices, password, delete account",
            onClick = onAccountSecurityClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Shield,
            title = "Privacy",
            subtitle = "Last seen, read receipts, app lock",
            onClick = onPrivacyClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Block,
            title = "Blocked users",
            subtitle = "${uiState.blockedUsers.size} blocked",
            onClick = onBlockedUsersClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Image,
            title = "Appearance",
            subtitle = "Chat themes, wallpapers, app icon, quick reactions",
            onClick = onAppearanceClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Star,
            title = "Starred messages",
            subtitle = "Messages you keep",
            onClick = onStarredClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Download,
            title = "Chat backup",
            subtitle = backupSubtitle,
            onClick = onBackupClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Bell,
            title = "Notifications",
            subtitle = if (uiState.settings.messageNotifications || uiState.settings.callNotifications) {
                "Messages, groups & call tones"
            } else {
                "Muted"
            },
            onClick = onNotificationsClick,
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.Settings,
            title = "App permissions",
            subtitle = "Notifications, camera, microphone",
            onClick = onPermissionsClick,
        )

        val myHandle = me?.username.orEmpty()
        val invited = uiState.referrals.invitedCount
        WhatsAppSettingRow(
            icon = TalkoraIcons.Plus,
            title = "Invite a friend",
            subtitle = when (invited) {
                0 -> "Share your invite link and track who joins"
                1 -> "1 friend joined through your invite"
                else -> "$invited friends joined through your invite"
            },
            onClick = if (myHandle.isBlank()) null else ({
                val link = Invite.inviteLink(myHandle)
                val text = "Join me on Relay — private, end-to-end encrypted messaging!\n$link"
                context.startActivity(
                    Intent.createChooser(
                        Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                        "Invite friends to Relay",
                    ),
                )
            }),
        )
        val referredBy = uiState.referrals.referredBy
        if (referredBy == null) {
            WhatsAppSettingRow(
                icon = TalkoraIcons.PersonCircle,
                title = "Have a friend's invite?",
                subtitle = "Enter the @username who invited you",
                onClick = { showReferralDialog = true },
            )
        } else {
            WhatsAppSettingRow(
                icon = TalkoraIcons.PersonCircle,
                title = "Invited by @$referredBy",
                subtitle = "Thanks for joining Relay",
                onClick = null,
            )
        }

        if (onRelayAdminClick != null) {
            HorizontalDivider(
                color = colors.divider.copy(alpha = 0.6f),
                modifier = Modifier.padding(vertical = 6.dp),
            )
            WhatsAppSettingRow(
                icon = TalkoraIcons.Shield,
                title = "Relay admin",
                subtitle = "Verification, inbox, announcements, FAQ and settings",
                onClick = onRelayAdminClick,
            )
        }

        HorizontalDivider(
            color = colors.divider.copy(alpha = 0.6f),
            modifier = Modifier.padding(vertical = 6.dp),
        )
        WhatsAppSettingRow(
            icon = TalkoraIcons.SignOut,
            title = "Sign out",
            subtitle = null,
            destructive = true,
            onClick = { confirmSignOut = true },
        )
    }

    if (showCoverSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCoverSheet = false },
            containerColor = colors.surfaceElevated,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 22.dp),
            ) {
                Text(
                    text = "Cover photo",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                )
                WhatsAppSettingRow(
                    icon = TalkoraIcons.Image,
                    title = if (me?.coverPhoto != null) "Change cover photo" else "Choose cover photo",
                    subtitle = "Pick a photo from your gallery",
                    onClick = {
                        showCoverSheet = false
                        pickCover()
                    },
                )
                if (me?.coverPhoto != null) {
                    WhatsAppSettingRow(
                        icon = TalkoraIcons.Trash,
                        title = "Remove cover photo",
                        subtitle = "Restore the default Relay pattern",
                        destructive = true,
                        onClick = {
                            showCoverSheet = false
                            onRemoveCoverPhoto()
                        },
                    )
                }
            }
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

private val COVER_HEIGHT = 176.dp
private val AVATAR_RING = 104.dp

@Composable
private fun WhatsAppSettingRow(
    title: String,
    subtitle: String?,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    destructive: Boolean = false,
    onClick: (() -> Unit)?,
) {
    val colors = TalkoraTheme.colors
    val iconTint = if (destructive) colors.destructive else colors.textSecondary
    val titleColor = if (destructive) colors.destructive else colors.textPrimary
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Box(
            modifier = Modifier.size(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            when {
                leading != null -> leading()
                icon != null -> Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = titleColor,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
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
    onSave: (username: String, displayName: String, bio: String) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val me = uiState.me
    val maxBio = if (verified.isVerified) 300 else 160
    val cooldownDays = if (verified.isVerified) 3L else 15L
    var username by rememberSaveable(me?.username) { mutableStateOf(me?.username.orEmpty()) }
    var displayName by rememberSaveable(me?.displayName) { mutableStateOf(me?.displayName.orEmpty()) }
    var bio by rememberSaveable(me?.bio) { mutableStateOf(me?.bio.orEmpty()) }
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
        SubScreenTopBar(title = "Edit profile", onBack = onBack)
        Spacer(Modifier.height(16.dp))

        // Free Cover Photo preview + picker
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable {
                    pickCover()
                },
        ) {
            if (me?.coverPhoto != null) {
                AsyncImage(
                    model = me.coverPhoto,
                    contentDescription = "Cover photo",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                ChatBackdropView("doodles", Modifier.fillMaxSize())
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f)),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        onClick = { pickCover() },
                        shape = CircleShape,
                        color = Color.Black.copy(alpha = 0.55f),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                TalkoraIcons.Camera,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = if (me?.coverPhoto != null) "Change cover" else "Add cover photo",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (me?.coverPhoto != null) {
                        Surface(
                            onClick = onRemoveCoverPhoto,
                            shape = CircleShape,
                            color = Color.Black.copy(alpha = 0.55f),
                        ) {
                            Text(
                                text = "Remove",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color(0xFFFF8A80),
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DashedAvatarPicker(
                name = displayName.ifBlank { "You" },
                photo = me?.photo,
                localUri = null,
                onClick = {
                    pickPhoto()
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        pickPhoto()
                    },
                ) {
                    Text("Change photo", color = colors.accent)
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
            Spacer(Modifier.height(12.dp))
        }

        SoftPillTextField(
            value = if (usernameLocked) "@$username" else username,
            onValueChange = { input ->
                if (!usernameLocked) {
                    username = input.removePrefix("@").lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20)
                }
            },
            label = "Username",
            placeholder = "your_username",
            enabled = !usernameLocked,
            isError = !usernameLocked && username.isNotEmpty() && !Regex("^[a-z0-9_]{3,20}$").matches(username),
            supportingText = usernameHint,
        )
        if (usernameLocked && !verified.isVerified) {
            Spacer(Modifier.height(6.dp))
            Surface(
                onClick = { verified.onRequirePerk(VerifiedPerk.FASTER_USERNAME) },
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
                        text = "Change every 3 days with Verified",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF0095F6),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        SoftPillTextField(
            value = displayName,
            onValueChange = { displayName = it.take(50) },
            label = "Display name",
            placeholder = "Your name",
        )
        Spacer(Modifier.height(14.dp))
        SoftPillTextField(
            value = bio,
            onValueChange = { bio = it.take(maxBio) },
            label = "Bio",
            placeholder = "About you",
            singleLine = false,
            maxLines = 5,
            cornerRadius = 20.dp,
            supportingText = "${bio.length}/$maxBio",
        )
        if (!verified.isVerified && bio.length >= 130) {
            Spacer(Modifier.height(6.dp))
            Surface(
                onClick = { verified.onRequirePerk(VerifiedPerk.LONGER_BIO) },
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
                        text = "Unlock 300-character bio with Verified",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFF0095F6),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Save changes",
            loading = uiState.busy,
            onClick = { onSave(username, displayName, bio) },
        )
    }
}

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
                icon = TalkoraIcons.Bell,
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
    var vaultCode by remember { mutableStateOf(PrivacyFlags.vaultCode(context)) }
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
                subtitle = if (vaultCode.length >= 4) {
                    "Hidden — type your secret code in Search to open locked chats"
                } else {
                    "Set a secret code to hide the Locked chats banner completely"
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
        var draft by remember { mutableStateOf(PrivacyFlags.vaultCode(context)) }
        AlertDialog(
            onDismissRequest = { editingVault = false },
            containerColor = colors.surfaceElevated,
            title = { Text("Secret vault code", color = colors.textPrimary) },
            text = {
                Column {
                    Text(
                        "When set (4–12 characters), the Locked chats banner disappears from your Chats list. Type this exact code in Search to open your locked chats.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(10.dp))
                    SoftPillTextField(
                        value = draft,
                        onValueChange = { draft = it.take(12) },
                        label = "Secret code",
                        placeholder = "e.g. #4242",
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = draft.trim().length >= 4,
                    onClick = {
                        PrivacyFlags.setVaultCode(context, draft.trim())
                        vaultCode = draft.trim()
                        editingVault = false
                    },
                ) { Text("Save", color = colors.accent, fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                Row {
                    if (vaultCode.isNotEmpty()) {
                        TextButton(
                            onClick = {
                                PrivacyFlags.setVaultCode(context, null)
                                vaultCode = ""
                                editingVault = false
                            },
                        ) { Text("Turn off", color = colors.destructive) }
                    }
                    TextButton(onClick = { editingVault = false }) {
                        Text("Cancel", color = colors.textSecondary)
                    }
                }
            },
        )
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
) {
    val colors = TalkoraTheme.colors
    var confirmSignOutMode by remember { mutableStateOf<String?>(null) }
    var deletePasskeyTarget by remember { mutableStateOf<com.talkora.core.contracts.PasskeyInfo?>(null) }
    var revokeDeviceTarget by remember { mutableStateOf<com.talkora.core.contracts.ActiveDevice?>(null) }
    var showChangePassword by rememberSaveable { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var currentPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var confirmPw by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var resendCooldown by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var deletePw by remember { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        onLoadPasskeys()
        onLoadDevices()
    }
    androidx.compose.runtime.LaunchedEffect(resendCooldown) {
        if (resendCooldown > 0) {
            kotlinx.coroutines.delay(1_000)
            resendCooldown--
        }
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
                        icon = TalkoraIcons.Phone,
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
                onClick = {
                    if (showChangePassword) {
                        showChangePassword = false
                        onCancelPasswordChange()
                        otpCode = ""
                    } else {
                        showChangePassword = true
                    }
                },
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.SignOut,
                title = "Sign out on this device",
                showChevron = false,
                onClick = { confirmSignOutMode = "here" },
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

        if (showChangePassword || uiState.passwordCodeSent) {
            Spacer(Modifier.height(16.dp))
            if (!uiState.passwordCodeSent) {
                SoftPillPasswordField(
                    value = currentPw,
                    onValueChange = { currentPw = it },
                    label = "Current password",
                    placeholder = "Enter current password",
                )
                Spacer(Modifier.height(12.dp))
                SoftPillPasswordField(
                    value = newPw,
                    onValueChange = { newPw = it },
                    label = "New password",
                    placeholder = "At least 10 characters",
                    isError = newPw.isNotEmpty() && newPw.length < 10,
                    supportingText = if (newPw.isNotEmpty() && newPw.length < 10) {
                        "${10 - newPw.length} more characters needed"
                    } else {
                        "Minimum 10 characters"
                    },
                )
                Spacer(Modifier.height(12.dp))
                SoftPillPasswordField(
                    value = confirmPw,
                    onValueChange = { confirmPw = it },
                    label = "Confirm new password",
                    placeholder = "Repeat new password",
                    isError = confirmPw.isNotEmpty() && confirmPw != newPw,
                    supportingText = if (confirmPw.isNotEmpty() && confirmPw != newPw) "Passwords do not match" else null,
                )
                Spacer(Modifier.height(14.dp))
                PrimaryPillButton(
                    text = "Send verification code",
                    loading = uiState.busy,
                    enabled = currentPw.isNotBlank() && newPw.length >= 10 && confirmPw == newPw,
                    onClick = {
                        onRequestPasswordCode(currentPw, newPw, confirmPw) {
                            otpCode = ""
                            resendCooldown = 60
                        }
                    },
                )
            } else {
                Text(
                    text = "Enter the 6-digit security code we sent to ${uiState.email ?: "your email"}. Don't see it? Check your spam or junk folder.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                )
                Spacer(Modifier.height(12.dp))
                SoftPillTextField(
                    value = otpCode,
                    onValueChange = { input -> otpCode = input.filter(Char::isDigit).take(6) },
                    label = "Verification code",
                    placeholder = "000000",
                    supportingText = "Check your spam or junk folder if it doesn't arrive within a minute.",
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
                        imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                    ),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(
                        onDone = {
                            if (!uiState.busy && otpCode.length == 6) {
                                onConfirmPasswordChange(newPw, otpCode) {
                                    currentPw = ""
                                    newPw = ""
                                    confirmPw = ""
                                    otpCode = ""
                                    showChangePassword = false
                                }
                            }
                        },
                    ),
                )
                Spacer(Modifier.height(14.dp))
                PrimaryPillButton(
                    text = "Update password",
                    loading = uiState.busy,
                    enabled = otpCode.length == 6,
                    onClick = {
                        onConfirmPasswordChange(newPw, otpCode) {
                            currentPw = ""
                            newPw = ""
                            confirmPw = ""
                            otpCode = ""
                            showChangePassword = false
                        }
                    },
                )
                Spacer(Modifier.height(10.dp))
                SecondaryPillButton(
                    text = if (resendCooldown > 0) "Resend code (${resendCooldown}s)" else "Resend code",
                    enabled = !uiState.busy && resendCooldown == 0,
                    onClick = { onResendPasswordCode { resendCooldown = 60 } },
                )
                TextButton(
                    onClick = {
                        otpCode = ""
                        onCancelPasswordChange()
                    },
                    enabled = !uiState.busy,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Back to passwords", color = colors.textSecondary)
                }
            }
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
