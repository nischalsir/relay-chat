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
    /** Shown to the Relay team only; the server checks every admin action anyway. */
    onRelayAdminClick: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val me = uiState.me
    var confirmSignOut by remember { mutableStateOf(false) }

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

        Column(
            modifier = Modifier.fillMaxWidth(),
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
    onSave: (displayName: String, bio: String) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val me = uiState.me
    var displayName by rememberSaveable(me?.displayName) { mutableStateOf(me?.displayName.orEmpty()) }
    var bio by rememberSaveable(me?.bio) { mutableStateOf(me?.bio.orEmpty()) }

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
            value = me?.username?.let { "@$it" }.orEmpty(),
            onValueChange = {},
            label = "Username",
            placeholder = "",
            enabled = false,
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
        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Save changes",
            loading = uiState.busy,
            onClick = { onSave(displayName, bio) },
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
    // The user may have changed it in system settings.
    LifecycleResumeEffect(Unit) {
        notifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        onPauseOrDispose { }
    }

    val canUseFullScreenIntent = remember(context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.canUseFullScreenIntent() ?: true
        } else true
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted -> notifGranted = granted }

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
                        text = "Allow notifications",
                        onClick = { showNotifRationale = true },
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

        SettingsSectionCard(title = "Safety") {
            SettingsRow(
                icon = TalkoraIcons.Block,
                title = "Blocked users",
                subtitle = "${uiState.blockedUsers.size} blocked",
                onClick = onOpenBlockedUsers,
            )
        }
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
    onChangePassword: (current: String, next: String, onDone: () -> Unit) -> Unit,
    onSignOut: () -> Unit,
    onSignOutEverywhere: () -> Unit,
    onDeleteAccount: (currentPassword: String) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var confirmSignOutMode by remember { mutableStateOf<String?>(null) }
    var showChangePassword by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var currentPw by rememberSaveable { mutableStateOf("") }
    var newPw by rememberSaveable { mutableStateOf("") }
    var deletePw by rememberSaveable { mutableStateOf("") }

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

        SettingsSectionCard(title = "Password & sessions") {
            SettingsRow(
                icon = TalkoraIcons.Lock,
                title = "Change password",
                subtitle = "Requires your current password",
                onClick = { showChangePassword = !showChangePassword },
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

        if (showChangePassword) {
            Spacer(Modifier.height(16.dp))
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
            )
            Spacer(Modifier.height(14.dp))
            PrimaryPillButton(
                text = "Update password",
                loading = uiState.busy,
                onClick = {
                    onChangePassword(currentPw, newPw) {
                        currentPw = ""
                        newPw = ""
                        showChangePassword = false
                    }
                },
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
