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
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.talkora.core.contracts.UserId
import com.talkora.ui.components.DashedAvatarPicker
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
import com.talkora.ui.theme.TalkoraTheme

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
    /** Shown to the Relay team only; the server checks every admin action anyway. */
    onRelayAdminClick: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val me = uiState.me
    var confirmSignOut by remember { mutableStateOf(false) }
    var showReferralDialog by remember { mutableStateOf(false) }
    var refInput by rememberSaveable { mutableStateOf("") }
    androidx.compose.runtime.LaunchedEffect(Unit) { onLoadReferrals() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 116.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Settings",
                style = MaterialTheme.typography.headlineLarge,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            SoftCircleIconButton(
                icon = TalkoraIcons.Edit,
                contentDescription = "Edit profile",
                onClick = onEditProfile,
            )
        }

        if (uiState.error != null) {
            Spacer(Modifier.height(12.dp))
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
        }

        Spacer(Modifier.height(20.dp))

        val accentTint = remember(me?.accentColor) {
            me?.accentColor?.let { hex ->
                runCatching { androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(hex)) }.getOrNull()
            }
        }
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = accentTint?.copy(alpha = 0.14f) ?: androidx.compose.ui.graphics.Color.Transparent,
            modifier = Modifier.fillMaxWidth(),
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = if (accentTint != null) 18.dp else 0.dp, horizontal = if (accentTint != null) 14.dp else 0.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TalkoraAvatar(
                name = me?.displayName ?: "You",
                photo = me?.photo,
                size = 86.dp,
            )
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = me?.displayName ?: "Loading...",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                )
                com.talkora.ui.relay.NameBadge(me?.id, 20.dp, Modifier.padding(start = 6.dp))
            }
            if (me != null && me.username.isNotBlank()) {
                Text(
                    text = "@${me.username}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.accent,
                    fontWeight = FontWeight.Medium,
                )
            }
            if (me != null && me.bio.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = me.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
            if (onSwitchAccountClick != null) {
                Spacer(Modifier.height(12.dp))
                Surface(
                    onClick = onSwitchAccountClick,
                    shape = RoundedCornerShape(50),
                    color = colors.surfaceSubtle,
                ) {
                    Text(
                        text = if (savedAccountCount > 1) "Switch account ($savedAccountCount)" else "Switch or add account",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
        }
        }

        Spacer(Modifier.height(24.dp))

        SettingsSectionCard(title = "Preferences") {
            SettingsRow(
                icon = TalkoraIcons.Edit,
                title = "Edit profile",
                subtitle = "Name, photo, and bio",
                onClick = onEditProfile,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Image,
                title = "Chat theme",
                subtitle = "Bubble colours and backgrounds",
                onClick = onAppearanceClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Star,
                title = "Starred messages",
                subtitle = "Messages you keep",
                onClick = onStarredClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.PersonCircle,
                title = "My QR code",
                subtitle = "Add friends without typing names",
                onClick = onMyCodeClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Bell,
                title = "Notifications",
                subtitle = if (uiState.settings.messageNotifications || uiState.settings.callNotifications) {
                    "Messages & calls enabled"
                } else {
                    "Muted"
                },
                onClick = onNotificationsClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Shield,
                title = "Privacy",
                subtitle = "Last seen, read receipts",
                onClick = onPrivacyClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Block,
                title = "Blocked users",
                subtitle = "${uiState.blockedUsers.size} blocked",
                onClick = onBlockedUsersClick,
            )
        }

        Spacer(Modifier.height(18.dp))

        SettingsSectionCard(title = "Invite friends") {
            val myHandle = me?.username.orEmpty()
            val invited = uiState.referrals.invitedCount
            SettingsRow(
                icon = TalkoraIcons.Plus,
                title = "Share your invite link",
                subtitle = when (invited) {
                    0 -> "Invite friends to Relay and track who joins"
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
                showDivider = true,
            )
            val referredBy = uiState.referrals.referredBy
            SettingsRow(
                icon = TalkoraIcons.PersonCircle,
                title = if (referredBy != null) "Invited by @$referredBy" else "Have a friend's invite?",
                subtitle = if (referredBy != null) "Thanks for joining Relay" else "Enter the @username who invited you",
                showChevron = referredBy == null,
                onClick = if (referredBy == null) ({ showReferralDialog = true }) else null,
            )
        }

        Spacer(Modifier.height(18.dp))

        if (onRelayAdminClick != null) {
            SettingsSectionCard(title = "Relay team") {
                SettingsRow(
                    icon = TalkoraIcons.Settings,
                    title = "Relay admin",
                    subtitle = "Verification, inbox, announcements, FAQ and settings",
                    onClick = onRelayAdminClick,
                )
            }
            Spacer(Modifier.height(18.dp))
        }

        SettingsSectionCard(title = "Account & device") {
            SettingsRow(
                icon = TalkoraIcons.Download,
                title = "Chat backup",
                subtitle = backupSubtitle,
                onClick = onBackupClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Shield,
                title = "App permissions",
                subtitle = "Notifications, camera, microphone",
                onClick = onPermissionsClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.Lock,
                title = "Account & security",
                subtitle = "Password, sessions, delete account",
                onClick = onAccountSecurityClick,
                showDivider = true,
            )
            SettingsRow(
                icon = TalkoraIcons.SignOut,
                title = "Sign out",
                destructive = true,
                showChevron = false,
                onClick = { confirmSignOut = true },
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

@Composable
fun EditProfileScreen(
    uiState: ProfileUiState,
    onBack: () -> Unit,
    onPickPhoto: (android.net.Uri) -> Unit,
    onRemovePhoto: () -> Unit,
    onSave: (username: String, displayName: String, bio: String) -> Unit,
    onSelectAccent: (String?) -> Unit = {},
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val me = uiState.me
    var username by rememberSaveable(me?.username) { mutableStateOf(me?.username.orEmpty()) }
    var displayName by rememberSaveable(me?.displayName) { mutableStateOf(me?.displayName.orEmpty()) }
    var bio by rememberSaveable(me?.bio) { mutableStateOf(me?.bio.orEmpty()) }
    val nextUsernameAt = remember(me?.usernameChangedAt) {
        me?.usernameChangedAt?.plus(15, java.time.temporal.ChronoUnit.DAYS)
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
        else -> "You can change your username once every 15 days."
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onPickPhoto(uri) }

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
        Spacer(Modifier.height(20.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            DashedAvatarPicker(
                name = displayName.ifBlank { "You" },
                photo = me?.photo,
                localUri = null,
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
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
            onValueChange = { bio = it.take(160) },
            label = "Bio",
            placeholder = "About you",
            singleLine = false,
            maxLines = 3,
            cornerRadius = 20.dp,
            supportingText = "${bio.length}/160",
        )
        Spacer(Modifier.height(18.dp))
        Text(
            text = "Profile accent (Verified perk)",
            style = MaterialTheme.typography.labelLarge,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(8.dp))
        val accentOptions = listOf(
            null to "Default",
            "#8B5CF6" to "Violet",
            "#2F6BFF" to "Cobalt",
            "#10B981" to "Emerald",
            "#F59E0B" to "Gold",
            "#EC4899" to "Rose",
            "#EF4444" to "Crimson",
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            accentOptions.forEach { (hex, label) ->
                val active = me?.accentColor.equals(hex, ignoreCase = true) || (hex == null && me?.accentColor.isNullOrBlank())
                val swatch = hex?.let { androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(it)) } ?: colors.surfaceSubtle
                Surface(
                    onClick = { onSelectAccent(hex) },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = swatch,
                    border = if (active) androidx.compose.foundation.BorderStroke(2.5.dp, colors.textPrimary) else null,
                    modifier = Modifier.weight(1f).height(34.dp),
                ) {
                    if (hex == null) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("×", color = colors.textSecondary, fontWeight = FontWeight.Bold)
                        }
                    }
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

    val hasPostNotifPermission = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else true
    }
    var notifGranted by remember { mutableStateOf(hasPostNotifPermission) }
    var notifDeniedOnce by remember { mutableStateOf(false) }
    fun checkFullScreenIntent(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.canUseFullScreenIntent() ?: true
    } else true
    var canUseFullScreenIntent by remember { mutableStateOf(checkFullScreenIntent()) }
    // The user may have changed permissions in system settings.
    LifecycleResumeEffect(Unit) {
        notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        canUseFullScreenIntent = checkFullScreenIntent()
        onPauseOrDispose { }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notifGranted = granted
        if (!granted) notifDeniedOnce = true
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

        if (!notifGranted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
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
                    PrimaryPillButton(
                        text = if (notifDeniedOnce) "Open notification settings" else "Allow notifications",
                        onClick = {
                            if (notifDeniedOnce) {
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                runCatching { context.startActivity(intent) }
                            } else {
                                showNotifRationale = true
                            }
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
    var currentPw by rememberSaveable { mutableStateOf("") }
    var newPw by rememberSaveable { mutableStateOf("") }
    var confirmPw by rememberSaveable { mutableStateOf("") }
    var otpCode by rememberSaveable { mutableStateOf("") }
    var resendCooldown by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    var deletePw by rememberSaveable { mutableStateOf("") }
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
