package com.talkora.ui.profile

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.talkora.ui.capture.MediaAccess
import com.talkora.ui.components.DeviceChecks
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.findActivity
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

private data class AppPermission(
    val icon: ImageVector,
    val title: String,
    val reason: String,
    /** Empty for settings that Android grants only on its own screen. */
    val permissions: Array<String> = emptyArray(),
    val granted: (Context) -> Boolean,
    /** The system screen for it; the app's own page when null. */
    val settings: ((Context) -> Intent)? = null,
    /** The phone does not say whether it is on. */
    val unknown: (Context) -> Boolean = { false },
) {
    val permission: String? get() = permissions.firstOrNull()
}

private fun holds(permission: String): (Context) -> Boolean = {
    ContextCompat.checkSelfPermission(it, permission) == PackageManager.PERMISSION_GRANTED
}

private fun appPage(context: Context, action: String = Settings.ACTION_APPLICATION_DETAILS_SETTINGS) =
    Intent(action, Uri.fromParts("package", context.packageName, null))

private fun notificationPage(context: Context) =
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

private fun permissions(): List<AppPermission> = buildList {
    add(
        AppPermission(
            TalkoraIcons.Bell, "Notifications", "Tell you about new messages and calls",
            if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS) else emptyArray(),
            { NotificationManagerCompat.from(it).areNotificationsEnabled() }, ::notificationPage,
        ),
    )
    add(AppPermission(TalkoraIcons.Camera, "Camera", "Take photos and make video calls", arrayOf(Manifest.permission.CAMERA), holds(Manifest.permission.CAMERA)))
    add(
        AppPermission(
            TalkoraIcons.Image, "Photos and videos", "Show your newest ones when you attach",
            MediaAccess.wanted(),
            { MediaAccess.any(it) },
        ),
    )
    add(AppPermission(TalkoraIcons.Mic, "Microphone", "Record voice messages and make calls", arrayOf(Manifest.permission.RECORD_AUDIO), holds(Manifest.permission.RECORD_AUDIO)))
    add(
        AppPermission(
            TalkoraIcons.Friends, "Contacts", "Find friends from your phone contacts and invite the rest",
            arrayOf(Manifest.permission.READ_CONTACTS), holds(Manifest.permission.READ_CONTACTS),
        ),
    )
    add(
        AppPermission(
            TalkoraIcons.PinOutline, "Location", "Share your location in chats when you tap Send location",
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            { holds(Manifest.permission.ACCESS_FINE_LOCATION)(it) || holds(Manifest.permission.ACCESS_COARSE_LOCATION)(it) },
        ),
    )
    if (Build.VERSION.SDK_INT >= 34) {
        add(
            AppPermission(
                TalkoraIcons.Video, "Full-screen calls", "Show incoming calls on the lock screen", emptyArray(),
                { it.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true },
                { appPage(it, Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT) },
            ),
        )
    }
    add(
        AppPermission(
            TalkoraIcons.Shield, "Run in background", "Set battery use to Unrestricted so messages arrive on time", emptyArray(),
            { it.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(it.packageName) == true },
            { Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS) },
        ),
    )
    if (DeviceChecks.isXiaomi) {
        add(
            AppPermission(
                TalkoraIcons.Shield, "Autostart", "Without it, closed means no messages and no calls", emptyArray(),
                { DeviceChecks.autostart(it) == true }, { DeviceChecks.autostartSettings() }, { DeviceChecks.autostart(it) == null },
            ),
        )
        add(
            AppPermission(
                TalkoraIcons.Video, "Lock screen and pop-ups", "Turn on \"Show on Lock screen\" and \"pop-up windows\" for calls", emptyArray(),
                { DeviceChecks.lockScreenCalls(it) == true }, DeviceChecks::lockScreenSettings, { DeviceChecks.lockScreenCalls(it) == null },
            ),
        )
    }
}

/** Every permission Talkora can use, its real state, and a way to change it. */
@Composable
fun PermissionsScreen(onBack: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val all = remember { permissions() }
    // Read again whenever the user comes back, for example from system settings.
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        reads++
        onPauseOrDispose { }
    }
    val granted = remember(reads) { all.map { it.granted(context) } }
    var asking by remember { mutableStateOf<AppPermission?>(null) }

    fun openSettings(item: AppPermission) {
        runCatching { context.startActivity(item.settings?.invoke(context) ?: appPage(context)) }
            .onFailure { runCatching { context.startActivity(appPage(context)) } }
    }

    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        val item = asking
        asking = null
        reads++
        val allowed = item != null && (item.granted(context) || results.values.any { it })
        val name = item?.permission
        val activity = context.findActivity()
        // Android no longer shows the question once it has been refused twice.
        if (!allowed && item != null && name != null && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(activity, name)
        ) {
            openSettings(item)
        }
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        ) {
            SubScreenTopBar(title = "App permissions", onBack = onBack)
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Relay asks for these only when you use them. Change any of them here.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(16.dp))
            SettingsSectionCard(title = "Permissions") {
                all.forEachIndexed { index, item ->
                    PermissionRow(item, granted[index]) {
                        if (!granted[index] && item.permissions.isNotEmpty()) {
                            asking = item
                            request.launch(item.permissions)
                        } else {
                            openSettings(item)
                        }
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(
                text = "Without access to photos you can still pick them with Gallery, which needs no permission.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun PermissionRow(item: AppPermission, granted: Boolean, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    val pill by animateColorAsState(
        if (granted) colors.online.copy(alpha = 0.14f) else colors.accent, tween(180), label = "permissionPill",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 64.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.talkora.ui.components.SettingsTile(item.icon, com.talkora.ui.components.settingsTone(item.icon))
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(item.reason, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Spacer(Modifier.width(10.dp))
        Surface(shape = CircleShape, color = pill) {
            AnimatedContent(
                targetState = granted,
                transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(100))) },
                label = "permissionState",
            ) { on ->
                Text(
                    text = if (item.unknown(LocalContext.current)) "Open" else if (on) "Allowed" else "Allow",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) colors.online else colors.onAccent,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
