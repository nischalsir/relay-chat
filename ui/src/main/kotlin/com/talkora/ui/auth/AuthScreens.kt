package com.talkora.ui.auth

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.talkora.ui.components.DashedAvatarPicker
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.rememberReducedMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun SplashScreen() {
    val reducedMotion = rememberReducedMotion()
    val alpha = remember { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        alpha.animateTo(1f, tween(TalkoraMotion.STANDARD_MS, easing = TalkoraMotion.EaseOut))
    }

    // Same look as the phone's own launch screen: the white mark on Relay navy, the name at the bottom.
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(SplashNavy),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(com.talkora.ui.R.drawable.relay_mark),
            contentDescription = "Relay",
            // Same size and place as on the phone's launch screen, so the handover doesn't jump.
            modifier = Modifier.size(172.dp),
        )
        Text(
            text = "Relay",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.72f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp)
                .graphicsLayer { this.alpha = alpha.value },
        )
    }
}

/** The launch screen's navy (app/src/main/res/values/colors.xml splash_background). */
private val SplashNavy = androidx.compose.ui.graphics.Color(0xFF04173F)

@Composable
fun WelcomeScreen(
    onSignInClick: () -> Unit,
    onCreateAccountClick: () -> Unit,
    backToAccountLabel: String? = null,
    onBackToAccount: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val reducedMotion = rememberReducedMotion()
    val brandProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val heroProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }
    val ctaProgress = remember { Animatable(if (reducedMotion) 1f else 0f) }

    LaunchedEffect(Unit) {
        if (reducedMotion) return@LaunchedEffect
        val spec = tween<Float>(TalkoraMotion.EMPHASIZED_MS, easing = TalkoraMotion.EaseOut)
        launch { brandProgress.animateTo(1f, spec) }
        delay(55)
        launch { heroProgress.animateTo(1f, spec) }
        delay(65)
        launch { ctaProgress.animateTo(1f, spec) }
    }

    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .heightIn(min = maxHeight)
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = brandProgress.value
                        translationY = (1f - brandProgress.value) * 18f
                    },
            ) {
                TalkoraLogo(size = 42.dp)
                Text(
                    text = "Relay",
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (backToAccountLabel != null && onBackToAccount != null) {
                    TextButton(onClick = onBackToAccount) {
                        Text(
                            text = backToAccountLabel,
                            color = colors.accent,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            WelcomeHero()
            Spacer(Modifier.height(16.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = heroProgress.value
                        translationY = (1f - heroProgress.value) * 28f
                    },
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = "Simple, personal messaging.",
                    style = MaterialTheme.typography.headlineLarge,
                    color = colors.textPrimary,
                )
                Text(
                    text = "Private chats, groups and stories with the people you care about. Unsend anything, anytime.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textSecondary,
                )
            }

            Spacer(Modifier.height(20.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.graphicsLayer {
                    alpha = ctaProgress.value
                    translationY = (1f - ctaProgress.value) * 24f
                },
            ) {
                PrimaryPillButton(
                    text = "Create account",
                    onClick = onCreateAccountClick,
                )
                SecondaryPillButton(
                    text = "Sign in",
                    onClick = onSignInClick,
                )
            }
        }
    }
}

@Composable
fun LoginScreen(
    uiState: AuthUiState,
    /** Null when Sign in is the first screen (the welcome screen was seen already): no back button. */
    onBack: (() -> Unit)?,
    onSignIn: (String, String) -> Unit,
    onSignInWithPasskey: () -> Unit = {},
    onForgotPassword: () -> Unit,
    onCreateAccount: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }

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
        if (onBack != null) {
            SoftCircleIconButton(
                icon = TalkoraIcons.Back,
                contentDescription = "Back",
                onClick = onBack,
            )
            Spacer(Modifier.height(24.dp))
        } else {
            TalkoraLogo(size = 48.dp)
            Spacer(Modifier.height(20.dp))
        }
        Text(
            text = "Welcome back",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Sign in to continue your conversations.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissError)
            Spacer(Modifier.height(16.dp))
        }
        if (uiState.infoMessage != null) {
            InfoBanner(uiState.infoMessage)
            Spacer(Modifier.height(16.dp))
        }

        SoftPillTextField(
            value = email,
            onValueChange = { email = it },
            label = "Email",
            placeholder = "you@example.com",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
        Spacer(Modifier.height(14.dp))
        SoftPillPasswordField(
            value = password,
            onValueChange = { password = it },
            label = "Password",
            placeholder = "Enter your password",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (!uiState.loading) onSignIn(email, password) }),
        )

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            TextButton(onClick = onForgotPassword) {
                Text(
                    text = "Forgot password?",
                    color = colors.accent,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }

        Spacer(Modifier.height(12.dp))
        PrimaryPillButton(
            text = "Sign in",
            loading = uiState.loading,
            onClick = { onSignIn(email, password) },
        )
        Spacer(Modifier.height(12.dp))
        SecondaryPillButton(
            text = "Sign in with passkey",
            enabled = !uiState.loading,
            onClick = onSignInWithPasskey,
        )

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "New to Relay?",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            TextButton(onClick = onCreateAccount) {
                Text(
                    text = "Create account",
                    color = colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun RegisterScreen(
    uiState: AuthUiState,
    onBack: () -> Unit,
    onRegister: (String, String, String) -> Unit,
    onSignInClick: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }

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
        SoftCircleIconButton(
            icon = TalkoraIcons.Back,
            contentDescription = "Back",
            onClick = onBack,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = "Create account",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Use your email and a strong password to get started.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissError)
            Spacer(Modifier.height(16.dp))
        }

        SoftPillTextField(
            value = email,
            onValueChange = { email = it },
            label = "Email",
            placeholder = "you@example.com",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Email,
                imeAction = ImeAction.Next,
            ),
        )
        Spacer(Modifier.height(14.dp))
        SoftPillPasswordField(
            value = password,
            onValueChange = { password = it },
            label = "Password",
            placeholder = "At least 8 characters",
            isError = password.isNotEmpty() && !com.talkora.core.contracts.PasswordRules.isStrong(password, com.talkora.core.contracts.PasswordRules.personalWords(email)),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Next,
            ),
        )
        com.talkora.ui.components.PasswordChecklist(password, com.talkora.core.contracts.PasswordRules.personalWords(email))
        Spacer(Modifier.height(14.dp))
        SoftPillPasswordField(
            value = confirmPassword,
            onValueChange = { confirmPassword = it },
            label = "Confirm password",
            placeholder = "Repeat password",
            isError = confirmPassword.isNotEmpty() && confirmPassword != password,
            supportingText = if (confirmPassword.isNotEmpty() && confirmPassword != password) {
                "Passwords do not match"
            } else null,
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (!uiState.loading) onRegister(email, password, confirmPassword) }),
        )

        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Continue",
            loading = uiState.loading,
            onClick = { onRegister(email, password, confirmPassword) },
        )

        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Already have an account?",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            TextButton(onClick = onSignInClick) {
                Text(
                    text = "Sign in",
                    color = colors.accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
fun VerifyEmailScreen(
    email: String,
    uiState: AuthUiState,
    onVerify: (String) -> Unit,
    onResend: (onSent: () -> Unit) -> Unit,
    onSignOut: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var code by rememberSaveable { mutableStateOf("") }
    var cooldown by rememberSaveable(email) { androidx.compose.runtime.mutableIntStateOf(60) }
    androidx.compose.runtime.LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            kotlinx.coroutines.delay(1_000)
            cooldown--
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
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            TextButton(onClick = onSignOut) {
                Text(
                    text = "Sign out",
                    color = colors.textSecondary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "Verify your email",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Enter the 6-digit code we sent to $email. Don't see it? Check your spam or junk folder.",
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissError)
            Spacer(Modifier.height(16.dp))
        }
        if (uiState.infoMessage != null) {
            InfoBanner(uiState.infoMessage)
            Spacer(Modifier.height(16.dp))
        }

        SoftPillTextField(
            value = code,
            onValueChange = { input -> code = input.filter { it.isDigit() }.take(6) },
            label = "Verification code",
            placeholder = "000000",
            supportingText = "Check your spam or junk folder if it doesn't arrive within a minute.",
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { if (!uiState.loading && code.length == 6) onVerify(code) }),
        )

        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Verify email",
            loading = uiState.loading,
            enabled = code.length == 6,
            onClick = { onVerify(code) },
        )
        Spacer(Modifier.height(12.dp))
        SecondaryPillButton(
            text = if (cooldown > 0) "Resend code (${cooldown}s)" else "Resend code",
            enabled = !uiState.loading && cooldown == 0,
            onClick = { onResend { cooldown = 60 } },
        )
    }
}

@Composable
fun ResetPasswordScreen(
    uiState: AuthUiState,
    onBack: () -> Unit,
    onSendCode: (String) -> Unit,
    onResetPassword: (String, String, String) -> Unit,
    onBackToSignIn: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var email by rememberSaveable { mutableStateOf(uiState.resetCodeSentTo.orEmpty()) }
    var code by rememberSaveable { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var cooldown by rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1_000)
            cooldown--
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
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        SoftCircleIconButton(
            icon = TalkoraIcons.Back,
            contentDescription = "Back",
            onClick = onBack,
        )
        Spacer(Modifier.height(24.dp))
        Text(
            text = "Reset password",
            style = MaterialTheme.typography.headlineLarge,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (uiState.resetCodeSentTo == null) {
                "Enter your account email and we'll send you a reset code."
            } else {
                "Enter the 6-digit code sent to ${uiState.resetCodeSentTo} and choose a new password. Don't see it? Check your spam or junk folder."
            },
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissError)
            Spacer(Modifier.height(16.dp))
        }
        if (uiState.infoMessage != null) {
            InfoBanner(uiState.infoMessage)
            Spacer(Modifier.height(16.dp))
        }

        if (uiState.resetComplete) {
            PrimaryPillButton(
                text = "Return to sign in",
                onClick = onBackToSignIn,
            )
        } else if (uiState.resetCodeSentTo == null) {
            SoftPillTextField(
                value = email,
                onValueChange = { email = it },
                label = "Email",
                placeholder = "you@example.com",
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { if (!uiState.loading) onSendCode(email) }),
            )
            Spacer(Modifier.height(24.dp))
            PrimaryPillButton(
                text = "Send reset code",
                loading = uiState.loading,
                onClick = { onSendCode(email) },
            )
        } else {
            SoftPillTextField(
                value = code,
                onValueChange = { input -> code = input.filter { it.isDigit() }.take(6) },
                label = "Reset code",
                placeholder = "000000",
                supportingText = "Check your spam or junk folder if it doesn't arrive within a minute.",
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Next,
                ),
            )
            Spacer(Modifier.height(14.dp))
            SoftPillPasswordField(
                value = newPassword,
                onValueChange = { newPassword = it },
                label = "New password",
                placeholder = "At least 8 characters",
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = { if (!uiState.loading) onResetPassword(uiState.resetCodeSentTo, code, newPassword) },
                ),
            )
            com.talkora.ui.components.PasswordChecklist(newPassword, com.talkora.core.contracts.PasswordRules.personalWords(uiState.resetCodeSentTo))
            Spacer(Modifier.height(24.dp))
            PrimaryPillButton(
                text = "Update password",
                loading = uiState.loading,
                onClick = { onResetPassword(uiState.resetCodeSentTo, code, newPassword) },
            )
            Spacer(Modifier.height(12.dp))
            SecondaryPillButton(
                text = if (cooldown > 0) "Resend code (${cooldown}s)" else "Resend code",
                enabled = !uiState.loading && cooldown == 0,
                onClick = {
                    cooldown = 60
                    onSendCode(uiState.resetCodeSentTo)
                },
            )
        }
    }
}

@Composable
fun ProfileSetupScreen(
    uiState: AuthUiState,
    onAvatarPicked: (android.net.Uri) -> Unit,
    onComplete: (username: String, displayName: String, bio: String) -> Unit,
    onSignOut: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var username by rememberSaveable { mutableStateOf("") }
    var displayName by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onAvatarPicked(uri) }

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
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Set up profile",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.textPrimary,
            )
            TextButton(onClick = onSignOut) {
                Text("Sign out", color = colors.textSecondary)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Pick a unique username so friends can find and message you.",
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(24.dp))

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            DashedAvatarPicker(
                name = displayName.ifBlank { username.ifBlank { "You" } },
                photo = null,
                localUri = uiState.pickedAvatarUri,
                onClick = {
                    photoPicker.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
            )
        }
        Spacer(Modifier.height(24.dp))

        if (uiState.error != null) {
            TalkoraErrorBanner(message = uiState.error, onDismiss = onDismissError)
            Spacer(Modifier.height(16.dp))
        }

        SoftPillTextField(
            value = username,
            onValueChange = { input ->
                username = input.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20)
            },
            label = "Username",
            placeholder = "your_handle",
            supportingText = "3–20 lowercase letters, numbers, or underscores",
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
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
            onValueChange = { bio = it.take(160) },
            label = "Bio (optional)",
            placeholder = "A short note about you",
            singleLine = false,
            maxLines = 3,
            cornerRadius = 20.dp,
            supportingText = "${bio.length}/160",
        )
        Spacer(Modifier.height(24.dp))
        PrimaryPillButton(
            text = "Finish setup",
            loading = uiState.loading,
            onClick = { onComplete(username, displayName, bio) },
        )
    }
}

@Composable
private fun InfoBanner(text: String) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.accentSoft,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = colors.accent,
            textAlign = TextAlign.Start,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}
