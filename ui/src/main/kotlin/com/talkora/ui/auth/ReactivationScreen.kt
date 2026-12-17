package com.talkora.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.theme.TalkoraTheme
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "17 Jan 2027", in the phone's time zone. */
fun deletionDate(at: Instant, zone: ZoneId = ZoneId.systemDefault()): String =
    DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()).withZone(zone).format(at)

/** Shown when someone signs in to an account they deleted less than 15 days ago. */
@Composable
fun ReactivationScreen(
    purgeAt: Instant,
    uiState: AuthUiState,
    onKeep: () -> Unit,
    onNotNow: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp),
        ) {
            Spacer(Modifier.height(48.dp))
            Text(
                text = "Your account is scheduled for deletion",
                style = MaterialTheme.typography.headlineLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "It will be deleted on ${deletionDate(purgeAt)}. Keep it to get everything back.",
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(24.dp))
            FormMessage(error = uiState.error, info = uiState.infoMessage, onDismiss = onDismissError)
            PrimaryPillButton(
                text = "Keep my account",
                loading = uiState.loading,
                enabled = !uiState.loading,
                onClick = onKeep,
            )
            Spacer(Modifier.height(12.dp))
            SecondaryPillButton(
                text = "Not now",
                enabled = !uiState.loading,
                onClick = onNotNow,
            )
        }
    }
}
