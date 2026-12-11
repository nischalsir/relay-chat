package com.talkora.ui.profile

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.PasswordRules
import com.talkora.ui.components.PasswordChecklist
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.delay

/**
 * Change password, on its own page: current and new password first; once the email code is sent, the code box
 * appears underneath, so the person never loses sight of what they typed.
 */
@Composable
internal fun ChangePasswordScreen(
    uiState: ProfileUiState,
    personal: List<String>,
    onBack: () -> Unit,
    onRequestPasswordCode: (current: String, next: String, confirm: String, onSent: () -> Unit) -> Unit,
    onResendPasswordCode: (onSent: () -> Unit) -> Unit,
    onConfirmPasswordChange: (next: String, code: String, onDone: () -> Unit) -> Unit,
    onDismissFeedback: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var currentPw by remember { mutableStateOf("") }
    var newPw by remember { mutableStateOf("") }
    var confirmPw by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var resendCooldown by rememberSaveable { mutableIntStateOf(0) }
    val sent = uiState.passwordCodeSent
    val strong = PasswordRules.isStrong(newPw, personal)
    LaunchedEffect(resendCooldown) {
        if (resendCooldown > 0) {
            delay(1_000)
            resendCooldown--
        }
    }
    BackHandler(onBack = onBack)

    fun confirm() {
        if (uiState.busy || code.length != 6 || !strong || confirmPw != newPw) return
        onConfirmPasswordChange(newPw, code) {
            currentPw = ""; newPw = ""; confirmPw = ""; code = ""
        }
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 14.dp),
        ) {
            SubScreenTopBar(title = "Change password", onBack = onBack)
            Spacer(Modifier.height(10.dp))
            Text(
                "Your new password needs 8+ characters with upper and lower case letters and a number. It can't contain your name, username or email.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(16.dp))
            if (uiState.error != null) {
                TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissFeedback)
                Spacer(Modifier.height(12.dp))
            }

            SoftPillPasswordField(
                value = currentPw,
                onValueChange = { currentPw = it },
                label = "Current password",
                placeholder = "Enter current password",
                enabled = !sent,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(12.dp))
            SoftPillPasswordField(
                value = newPw,
                onValueChange = { newPw = it },
                label = "New password",
                placeholder = "At least 8 characters",
                isError = newPw.isNotEmpty() && !strong,
                enabled = !sent,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
            )
            PasswordChecklist(newPw, personal)
            Spacer(Modifier.height(8.dp))
            SoftPillPasswordField(
                value = confirmPw,
                onValueChange = { confirmPw = it },
                label = "Confirm new password",
                placeholder = "Repeat new password",
                isError = confirmPw.isNotEmpty() && confirmPw != newPw,
                supportingText = if (confirmPw.isNotEmpty() && confirmPw != newPw) "Passwords do not match" else null,
                enabled = !sent,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            )
            Spacer(Modifier.height(16.dp))

            if (!sent) {
                PrimaryPillButton(
                    text = "Send code to my email",
                    loading = uiState.busy,
                    enabled = currentPw.isNotBlank() && strong && confirmPw == newPw,
                    onClick = {
                        onRequestPasswordCode(currentPw, newPw, confirmPw) {
                            code = ""
                            resendCooldown = 60
                        }
                    },
                )
            }

            // Revealed once the email is on its way.
            AnimatedVisibility(visible = sent, enter = fadeIn() + expandVertically()) {
                Column {
                    Surface(shape = RoundedCornerShape(16.dp), color = colors.accentSoft, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            "We sent a 6-digit code to ${uiState.email ?: "your email"}. Not there? Check spam or junk.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.accent,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    SoftPillTextField(
                        value = code,
                        onValueChange = { input -> code = input.filter(Char::isDigit).take(6) },
                        label = "Email code",
                        placeholder = "000000",
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirm() }),
                    )
                    Spacer(Modifier.height(14.dp))
                    PrimaryPillButton(
                        text = "Update password",
                        loading = uiState.busy,
                        enabled = code.length == 6 && strong && confirmPw == newPw,
                        onClick = { confirm() },
                    )
                    Spacer(Modifier.height(10.dp))
                    SecondaryPillButton(
                        text = if (resendCooldown > 0) "Resend code (${resendCooldown}s)" else "Resend code",
                        enabled = !uiState.busy && resendCooldown == 0,
                        onClick = { onResendPasswordCode { resendCooldown = 60 } },
                    )
                    TextButton(onClick = onBack, enabled = !uiState.busy, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Cancel", color = colors.textSecondary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}
