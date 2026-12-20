package com.talkora.ui.ads

import android.content.Context
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.font.FontWeight
import com.talkora.core.contracts.AdStatus
import com.talkora.ui.theme.TalkoraTheme
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

const val VERIFIED_AD_POPUP_TITLE = "Get Relay Verified free"

private val MIN_ACCOUNT_AGE: Duration = Duration.ofDays(3)

fun verifiedAdPopupMessage(status: AdStatus): String =
    "Watch ${status.adsNeeded} short ads to get ${status.verifiedDays} days of Verified. You've watched ${status.adsDone}."

/**
 * Pure gating predicate for the post-open "Get Relay Verified free" popup:
 * - At most once per day
 * - Never in a user's first 3 days (72h)
 * - Never when opened from a notification or during a call
 * - Never when ads are off or the daily limit is reached
 * - Never when no ad is ready to watch
 * - Never while the app is locked or before ad status has loaded
 */
fun shouldShowVerifiedAdPopup(
    status: AdStatus,
    now: Instant,
    today: LocalDate,
    lastShownDay: String?,
    openedFromNotification: Boolean,
    inCall: Boolean,
    appLocked: Boolean,
    adReady: Boolean,
): Boolean {
    if (!status.loaded) return false
    if (!status.settings.adsEnabled || !status.settings.rewardedVerifiedEnabled) return false
    if (status.adsLeftToday <= 0 || !adReady) return false
    if (openedFromNotification || inCall || appLocked) return false
    if (lastShownDay == today.toString()) return false
    val created = status.accountCreatedAt ?: return false
    if (Duration.between(created, now) < MIN_ACCOUNT_AGE) return false
    return true
}

object VerifiedAdPopupPrefs {
    private const val PREFS = "relay_verified_ad_popup"

    fun lastShownDay(context: Context, userId: String): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("day_$userId", null)

    fun markShownToday(context: Context, userId: String, today: LocalDate = LocalDate.now()) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString("day_$userId", today.toString())
            .apply()
    }
}

@Composable
fun VerifiedAdPopupDialog(
    status: AdStatus,
    onDismiss: () -> Unit,
    onContinue: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = {
            Text(
                text = VERIFIED_AD_POPUP_TITLE,
                color = colors.textPrimary,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Text(
                text = verifiedAdPopupMessage(status),
                color = colors.textSecondary,
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("No", color = colors.textSecondary)
            }
        },
        confirmButton = {
            Button(
                onClick = onContinue,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.accent,
                    contentColor = colors.onAccent,
                ),
            ) {
                Text("Continue", fontWeight = FontWeight.SemiBold)
            }
        },
    )
}
