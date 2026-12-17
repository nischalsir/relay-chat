package com.talkora.ui.auth

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.PasswordRules
import com.talkora.ui.R
import com.talkora.ui.components.DashedAvatarPicker
import com.talkora.ui.components.FieldError
import com.talkora.ui.components.PasswordChecklist
import com.talkora.ui.components.PrimaryPillButton
import com.talkora.ui.components.SecondaryPillButton
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.SoftPillPasswordField
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.PhotoFrame
import com.talkora.ui.profile.rememberPositionedPhotoPicker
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
        Image(
            painter = painterResource(R.drawable.relay_mark),
            contentDescription = "Relay",
            modifier = Modifier.size(172.dp),
        )
        Text(
            text = "Relay",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White.copy(alpha = 0.72f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 36.dp)
                .graphicsLayer { this.alpha = alpha.value },
        )
    }
}

/** The launch screen's navy (app/src/main/res/values/colors.xml splash_background). */
private val SplashNavy = Color(0xFF04173F)

private fun emailProblem(value: String): String? {
    val trimmed = value.trim()
    return if (!trimmed.contains('@') || trimmed.length < 3) "Please enter a valid email address." else null
}

@Composable
fun WelcomeScreen(
    onSignInClick: () -> Unit,
    onCreateAccountClick: () -> Unit,
    backToAccountLabel: String? = null,
    onBackToAccount: (() -> Unit)? = null,
) {
    val colors = TalkoraTheme.colors
    val isDark = colors.background.luminance() < 0.5f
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Image(
            painter = painterResource(R.drawable.welcome_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            alignment = Alignment.TopCenter,
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (isDark) 0.35f else 0.12f),
        )
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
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

                Box(modifier = Modifier.padding(vertical = 16.dp)) {
                    WelcomeHero()
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = heroProgress.value
                            translationY = (1f - heroProgress.value) * 28f
                        },
                ) {
                    EncryptedTag()
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Simple, personal messaging.",
                        style = MaterialTheme.typography.headlineLarge,
                        color = colors.textPrimary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Group chats, stories, voice and video calls, view-once photos and disappearing messages, all in one place.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(20.dp))
                }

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
}

@Composable
private fun EncryptedTag() {
    val colors = TalkoraTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .clip(CircleShape)
            .background(colors.accent.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Icon(
            imageVector = TalkoraIcons.Lock,
            contentDescription = null,
            tint = colors.accent,
            modifier = Modifier.size(15.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = "End-to-end encrypted",
            style = MaterialTheme.typography.labelLarge,
            color = colors.accent,
        )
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
    var emailError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (uiState.loading) return
        val eErr = emailProblem(email)
        val pErr = if (password.isEmpty()) "Enter your password." else null
        emailError = eErr
        passwordError = pErr
        if (eErr != null || pErr != null) return
        onSignIn(email, password)
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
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

            FormMessage(
                error = uiState.error,
                info = uiState.infoMessage,
                onDismiss = onDismissError,
            )

            SoftPillTextField(
                value = email,
                onValueChange = {
                    email = it
                    if (emailError != null) emailError = null
                },
                label = "Email",
                placeholder = "you@example.com",
                errorText = emailError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
            )
            Spacer(Modifier.height(14.dp))
            SoftPillPasswordField(
                value = password,
                onValueChange = {
                    password = it
                    if (passwordError != null) passwordError = null
                },
                label = "Password",
                placeholder = "Enter your password",
                errorText = passwordError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )

            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                TextButton(
                    enabled = !uiState.loading,
                    onClick = onForgotPassword,
                ) {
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
                onClick = { submit() },
            )
            Spacer(Modifier.height(12.dp))
            SecondaryPillButton(
                text = "Sign in with passkey",
                enabled = !uiState.loading,
                onClick = onSignInWithPasskey,
            )

            Spacer(Modifier.height(16.dp))
            SwitchPrompt(
                question = "New to Relay?",
                action = "Create account",
                enabled = !uiState.loading,
                onClick = onCreateAccount,
            )
        }
    }
}

@Composable
fun RegisterScreen(
    uiState: AuthUiState,
    onBack: () -> Unit,
    onRegister: (email: String, password: String, confirm: String, phone: com.talkora.ui.phone.PhoneDraft) -> Unit,
    onSignInClick: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var emailError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var confirmTouched by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var phone by com.talkora.ui.phone.rememberPhoneDraft()
    var phoneError by remember { mutableStateOf<String?>(null) }

    val personal = remember(email) { PasswordRules.personalWords(email) }
    val passwordWeak = password.isNotEmpty() && !PasswordRules.isStrong(password, personal)
    val confirmError = if ((confirmTouched || submitted) && confirmPassword != password) {
        "Passwords do not match"
    } else null

    fun submit() {
        if (uiState.loading) return
        submitted = true
        val eErr = emailProblem(email)
        val pErr = PasswordRules.problem(password, personal)
        val cErr = if (confirmPassword != password) "Passwords do not match" else null
        val phErr = when {
            phone.e164 != null -> null
            phone.number.isBlank() -> "Please enter your phone number."
            else -> "Enter your full number with its country code."
        }
        emailError = eErr
        passwordError = pErr
        phoneError = phErr
        if (eErr != null || pErr != null || cErr != null || phErr != null) return
        onRegister(email, password, confirmPassword, phone)
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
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

            FormMessage(
                error = uiState.error,
                onDismiss = onDismissError,
            )

            SoftPillTextField(
                value = email,
                onValueChange = {
                    email = it
                    if (emailError != null) emailError = null
                },
                label = "Email",
                placeholder = "you@example.com",
                errorText = emailError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
            )
            Spacer(Modifier.height(14.dp))
            com.talkora.ui.phone.PhoneNumberField(
                draft = phone,
                onChange = {
                    phone = it
                    if (phoneError != null) phoneError = null
                },
                supportingText = "Friends who have your number can find you. It isn't shown on your profile.",
                errorText = phoneError,
                enabled = !uiState.loading,
                imeAction = ImeAction.Next,
            )
            Spacer(Modifier.height(14.dp))
            SoftPillPasswordField(
                value = password,
                onValueChange = {
                    password = it
                    if (passwordError != null) passwordError = null
                },
                label = "Password",
                placeholder = "At least 8 characters",
                isError = passwordWeak,
                errorText = passwordError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
            )
            PasswordChecklist(password, personal)
            Spacer(Modifier.height(14.dp))
            SoftPillPasswordField(
                value = confirmPassword,
                onValueChange = {
                    confirmPassword = it
                    confirmTouched = true
                },
                label = "Confirm password",
                placeholder = "Repeat password",
                errorText = confirmError,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submit() }),
            )

            Spacer(Modifier.height(24.dp))
            PrimaryPillButton(
                text = "Continue",
                loading = uiState.loading,
                onClick = { submit() },
            )

            Spacer(Modifier.height(16.dp))
            SwitchPrompt(
                question = "Already have an account?",
                action = "Sign in",
                enabled = !uiState.loading,
                onClick = onSignInClick,
            )
        }
    }
}

@Composable
fun VerifyEmailScreen(
    email: String,
    uiState: AuthUiState,
    onVerify: (String) -> Unit,
    onResend: (onDone: (sent: Boolean) -> Unit) -> Unit,
    onSignOut: () -> Unit,
    onDismissError: () -> Unit,
    title: String = "Verify your email",
    message: String = "Enter the 6-digit code we sent to $email. Don't see it? Check your spam or junk folder.",
    verifyLabel: String = "Verify email",
    leaveLabel: String = "Sign out",
    resendFlow: String = "verify",
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var code by rememberSaveable(email) { mutableStateOf("") }
    var resendState by remember(email, resendFlow) { mutableStateOf<ResendState?>(ResendSchedule.loadOrStart(context, email, flow = resendFlow)) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var resending by remember { mutableStateOf(false) }

    LaunchedEffect(email, resendState) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            if (ResendSchedule.canSend(resendState, nowMillis)) break
            delay(1_000)
        }
    }

    val complete = code.length == 6
    val canResend = ResendSchedule.canSend(resendState, nowMillis) && !uiState.loading && !resending
    val resendLabel = ResendSchedule.label(resendState, nowMillis)

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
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
                TextButton(
                    enabled = !uiState.loading,
                    onClick = onSignOut,
                ) {
                    Text(
                        text = leaveLabel,
                        color = colors.textSecondary,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineLarge,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(24.dp))

            FormMessage(
                error = uiState.error,
                info = uiState.infoMessage,
                onDismiss = onDismissError,
            )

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
                keyboardActions = KeyboardActions(onDone = { if (!uiState.loading && complete) onVerify(code) }),
            )

            Spacer(Modifier.height(24.dp))
            PrimaryPillButton(
                text = verifyLabel,
                loading = uiState.loading && !resending,
                enabled = complete && !resending,
                onClick = { onVerify(code) },
            )
            Spacer(Modifier.height(12.dp))
            SecondaryPillButton(
                text = resendLabel,
                enabled = canResend,
                onClick = {
                    resending = true
                    onResend { sent ->
                        resending = false
                        if (sent) {
                            val now = System.currentTimeMillis()
                            nowMillis = now
                            resendState = ResendSchedule.recordSent(context, email, resendState, now, flow = resendFlow)
                        }
                    }
                },
            )
        }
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
    /** Optional extra personal words (e.g. saved account display name / username for this email). */
    extraPersonalWords: (String) -> List<String> = { emptyList() },
) {
    val colors = TalkoraTheme.colors
    var email by rememberSaveable { mutableStateOf(uiState.resetCodeSentTo.orEmpty()) }
    var code by rememberSaveable { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var emailError by remember { mutableStateOf<String?>(null) }
    var codeError by remember { mutableStateOf<String?>(null) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var cooldown by rememberSaveable { mutableIntStateOf(0) }

    LaunchedEffect(uiState.resetCodeSentTo) {
        if (uiState.resetCodeSentTo != null && cooldown == 0) {
            cooldown = 60
        }
    }
    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1_000)
            cooldown--
        }
    }
    LaunchedEffect(uiState.resetComplete) {
        if (uiState.resetComplete) {
            onBackToSignIn()
        }
    }

    val sentTo = uiState.resetCodeSentTo

    fun submitEmail() {
        if (uiState.loading) return
        val err = emailProblem(email)
        emailError = err
        if (err != null) return
        onSendCode(email.trim())
    }

    fun submitReset() {
        if (uiState.loading || sentTo == null) return
        val cErr = if (code.length != 6) "The code is 6 digits." else null
        val personal = (PasswordRules.personalWords(sentTo) + extraPersonalWords(sentTo)).distinct()
        val pErr = PasswordRules.problem(newPassword, personal)
        codeError = cErr
        passwordError = pErr
        if (cErr != null || pErr != null) return
        onResetPassword(sentTo, code, newPassword)
    }

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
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
                text = if (sentTo == null) {
                    "Enter your account email and we'll send you a reset code."
                } else {
                    "Enter the 6-digit code sent to $sentTo and choose a new password."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(24.dp))

            FormMessage(
                error = uiState.error,
                info = uiState.infoMessage,
                onDismiss = onDismissError,
            )

            if (sentTo == null) {
                SoftPillTextField(
                    value = email,
                    onValueChange = {
                        email = it
                        if (emailError != null) emailError = null
                    },
                    label = "Email",
                    placeholder = "you@example.com",
                    errorText = emailError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitEmail() }),
                )
                Spacer(Modifier.height(24.dp))
                PrimaryPillButton(
                    text = "Send reset code",
                    loading = uiState.loading,
                    onClick = { submitEmail() },
                )
            } else {
                val personal = remember(sentTo) {
                    (PasswordRules.personalWords(sentTo) + extraPersonalWords(sentTo)).distinct()
                }
                SoftPillTextField(
                    value = code,
                    onValueChange = { input ->
                        code = input.filter { it.isDigit() }.take(6)
                        if (codeError != null) codeError = null
                    },
                    label = "Reset code",
                    placeholder = "000000",
                    supportingText = "Check your spam or junk folder if it doesn't arrive within a minute.",
                    errorText = codeError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                )
                Spacer(Modifier.height(14.dp))
                SoftPillPasswordField(
                    value = newPassword,
                    onValueChange = {
                        newPassword = it
                        if (passwordError != null) passwordError = null
                    },
                    label = "New password",
                    placeholder = "At least 8 characters",
                    errorText = passwordError,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitReset() }),
                )
                PasswordChecklist(newPassword, personal)
                Spacer(Modifier.height(24.dp))
                PrimaryPillButton(
                    text = "Update password",
                    loading = uiState.loading,
                    onClick = { submitReset() },
                )
                Spacer(Modifier.height(12.dp))
                SecondaryPillButton(
                    text = if (cooldown > 0) "Resend code (${cooldown}s)" else "Resend code",
                    enabled = !uiState.loading && cooldown == 0,
                    onClick = {
                        cooldown = 60
                        onSendCode(sentTo)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileSetupScreen(
    uiState: AuthUiState,
    onAvatarPicked: (android.net.Uri) -> Unit,
    onComplete: (username: String, displayName: String, bio: String, phone: com.talkora.ui.phone.PhoneDraft?) -> Unit,
    onSignOut: () -> Unit,
    onDismissError: () -> Unit,
    onUsernameChange: (String) -> Unit = {},
    onSelectSuggestion: (String) -> Unit = {},
    onClearFieldError: (SetupField) -> Unit = {},
) {
    val colors = TalkoraTheme.colors
    var displayName by rememberSaveable { mutableStateOf("") }
    var username by rememberSaveable { mutableStateOf("") }
    var bio by rememberSaveable { mutableStateOf("") }
    var phone by com.talkora.ui.phone.rememberPhoneDraft()
    // The number typed on Create account: used here, and the field only shows if it needs fixing.
    androidx.compose.runtime.LaunchedEffect(uiState.signupPhone) { uiState.signupPhone?.let { phone = it } }
    val askPhone = uiState.phoneNeeded &&
        (uiState.signupPhone == null || uiState.setupFieldErrors.containsKey(SetupField.PHONE))

    val pickAvatar = rememberPositionedPhotoPicker(PhotoFrame.Avatar, onReady = onAvatarPicked)

    val avatarName = displayName.trim().ifEmpty { username }
    val takenName = uiState.checkedUsername.ifBlank { username }
    val usernameTakenMessage = if (takenName.isNotBlank()) "The username $takenName is taken." else AppError.UsernameTaken.toUserMessage()
    val usernameSupporting = when (uiState.usernameAvailability) {
        UsernameAvailability.NONE -> "3–20 lowercase letters, numbers, or underscores"
        UsernameAvailability.CHECKING -> "Checking…"
        UsernameAvailability.AVAILABLE -> "${uiState.checkedUsername} is available"
        UsernameAvailability.TAKEN -> usernameTakenMessage
    }
    val usernameError = uiState.setupFieldErrors[SetupField.USERNAME]
        ?: if (uiState.usernameAvailability == UsernameAvailability.TAKEN) usernameTakenMessage else null

    com.talkora.ui.components.GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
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
                Text(
                    text = "Set up profile",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onSignOut) {
                    Text(
                        text = "Sign out",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.accent,
                    )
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
                    name = avatarName,
                    photo = null,
                    localUri = uiState.pickedAvatarUri,
                    onClick = { if (!uiState.loading) pickAvatar() },
                )
            }
            if (uiState.photoError != null) {
                Spacer(Modifier.height(10.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    FieldError(message = uiState.photoError)
                }
            }
            Spacer(Modifier.height(24.dp))

            // Screen order matches Flutter's profile_setup_screen.dart: Name -> Username -> Bio
            SoftPillTextField(
                value = displayName,
                onValueChange = {
                    displayName = it.take(50)
                    onClearFieldError(SetupField.NAME)
                },
                label = "Name",
                placeholder = "Name or nickname",
                errorText = uiState.setupFieldErrors[SetupField.NAME],
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            Spacer(Modifier.height(14.dp))
            SoftPillTextField(
                value = username,
                onValueChange = { input ->
                    val clean = input.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '_' }.take(20)
                    username = clean
                    onUsernameChange(clean)
                },
                label = "Username",
                placeholder = "username",
                supportingText = usernameSupporting,
                errorText = usernameError,
                trailingContent = when (uiState.usernameAvailability) {
                    UsernameAvailability.NONE -> null
                    UsernameAvailability.CHECKING -> ({
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    })
                    UsernameAvailability.AVAILABLE -> ({
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(colors.textPrimary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = TalkoraIcons.Check,
                                contentDescription = "Username available",
                                tint = colors.background,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    })
                    UsernameAvailability.TAKEN -> ({
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(colors.destructive),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = TalkoraIcons.Close,
                                contentDescription = "Username taken",
                                tint = Color.White,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    })
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            )
            AnimatedVisibility(
                visible = uiState.usernameSuggestions.isNotEmpty(),
                enter = expandVertically(tween(TalkoraMotion.EMPHASIZED_MS, easing = TalkoraMotion.EaseOut)) + fadeIn(tween(TalkoraMotion.FAST_MS)),
                exit = shrinkVertically(tween(TalkoraMotion.FAST_MS)) + fadeOut(tween(TalkoraMotion.FAST_MS)),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(start = 6.dp, top = 4.dp, bottom = 2.dp)) {
                    Text(
                        text = "Available suggestions",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(5.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        uiState.usernameSuggestions.forEach { suggestion ->
                            Surface(
                                onClick = {
                                    username = suggestion
                                    onSelectSuggestion(suggestion)
                                },
                                shape = CircleShape,
                                color = colors.surfaceSubtle,
                                border = BorderStroke(1.dp, colors.surfaceBorder),
                            ) {
                                Text(
                                    text = suggestion,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(if (uiState.usernameSuggestions.isNotEmpty()) 10.dp else 14.dp))
            if (askPhone) {
                com.talkora.ui.phone.PhoneNumberField(
                    draft = phone,
                    onChange = {
                        phone = it
                        onClearFieldError(SetupField.PHONE)
                    },
                    supportingText = "Friends who have your number can find you. It isn't shown on your profile.",
                    errorText = uiState.setupFieldErrors[SetupField.PHONE],
                    enabled = !uiState.loading,
                    imeAction = ImeAction.Next,
                )
                Spacer(Modifier.height(14.dp))
            }
            SoftPillTextField(
                value = bio,
                onValueChange = {
                    bio = it.take(160)
                    onClearFieldError(SetupField.BIO)
                },
                label = "Bio (optional)",
                placeholder = "A short note about you",
                singleLine = false,
                maxLines = 3,
                supportingText = "${bio.length}/160",
                errorText = uiState.setupFieldErrors[SetupField.BIO],
            )
            Spacer(Modifier.height(24.dp))

            if (uiState.error != null) {
                FieldError(message = uiState.error)
                Spacer(Modifier.height(12.dp))
            }
            PrimaryPillButton(
                text = "Finish setup",
                loading = uiState.loading,
                onClick = { onComplete(username, displayName, bio, if (uiState.phoneNeeded) phone else null) },
            )
        }
    }
}

@Composable
internal fun FormMessage(
    error: String? = null,
    info: String? = null,
    onDismiss: (() -> Unit)? = null,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(tween(TalkoraMotion.EMPHASIZED_MS, easing = TalkoraMotion.EaseOut)),
    ) {
        if (error != null) {
            TalkoraErrorBanner(message = error, onDismiss = onDismiss)
            Spacer(Modifier.height(16.dp))
        } else if (info != null) {
            InfoBanner(info)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun SwitchPrompt(
    question: String,
    action: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = question,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
        )
        TextButton(enabled = enabled, onClick = onClick) {
            Text(
                text = action,
                style = MaterialTheme.typography.labelLarge,
                color = colors.accent,
                fontWeight = FontWeight.SemiBold,
            )
        }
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
