package com.talkora.ui.components

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process

/** Phone settings that decide whether anything arrives while the app is closed. */
internal object DeviceChecks {
    val isXiaomi: Boolean get() = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)

    private const val AUTOSTART = 10008
    private const val SHOW_ON_LOCK = 10020
    private const val BACKGROUND_POPUP = 10021

    fun autostart(context: Context): Boolean? = miui(context, AUTOSTART)

    /** Both switches a call needs. */
    fun lockScreenCalls(context: Context): Boolean? {
        val lock = miui(context, SHOW_ON_LOCK) ?: return null
        val popup = miui(context, BACKGROUND_POPUP) ?: return null
        return lock && popup
    }

    /** Xiaomi's own switches are readable only this way. Null: this phone does not say. */
    private fun miui(context: Context, operation: Int): Boolean? {
        if (!isXiaomi) return null
        return runCatching {
            val method = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
            )
            method.invoke(context.getSystemService(AppOpsManager::class.java), operation, Process.myUid(), context.packageName) ==
                AppOpsManager.MODE_ALLOWED
        }.getOrNull()
    }

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

    /** Something is known to be holding messages back. */
    fun needsHelp(context: Context): Boolean = isXiaomi && (autostart(context) == false || !batteryUnrestricted(context))

    fun autostartSettings() =
        Intent().setClassName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")

    fun lockScreenSettings(context: Context) = Intent("miui.intent.action.APP_PERM_EDITOR")
        .setClassName("com.miui.securitycenter", "com.miui.permcenter.permissions.PermissionsEditorActivity")
        .putExtra("extra_pkgname", context.packageName)
}
