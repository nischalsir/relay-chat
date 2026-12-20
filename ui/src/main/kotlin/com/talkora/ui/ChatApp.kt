package com.talkora.ui

import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.consumeWindowInsets
import com.talkora.core.contracts.AppLockState
import com.talkora.ui.components.unlockWithPhone
import com.talkora.ui.components.AppLockGate
import com.talkora.ui.conversation.StarredViewModel
import com.talkora.ui.conversation.StarredScreen
import com.talkora.ui.chats.LockedChatsViewModel
import com.talkora.ui.chats.LockedChatsScreen
import com.talkora.ui.chats.LocksViewModel
import com.talkora.ui.chats.AppLockSection
import com.talkora.ui.profile.PermissionsScreen
import androidx.compose.runtime.CompositionLocalProvider
import com.talkora.core.contracts.isRelay
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import com.talkora.ui.components.readableWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.talkora.core.contracts.CallPhase
import com.talkora.core.contracts.CallState
import com.talkora.core.contracts.SessionState
import com.talkora.core.contracts.StartTarget
import com.talkora.ui.auth.AuthViewModel
import com.talkora.ui.auth.LoginScreen
import com.talkora.ui.auth.ProfileSetupScreen
import com.talkora.ui.auth.RegisterScreen
import com.talkora.ui.auth.ResetPasswordScreen
import com.talkora.ui.auth.SplashScreen
import com.talkora.ui.auth.VerifyEmailScreen
import com.talkora.ui.auth.WelcomeScreen
import com.talkora.ui.appearance.AppearanceScreen
import com.talkora.ui.appearance.AppearanceViewModel
import com.talkora.ui.calls.ActiveCallOverlay
import com.talkora.ui.calls.AskForNotificationsOnce
import com.talkora.ui.calls.afterUnlock
import com.talkora.ui.calls.isLocked
import com.talkora.ui.calls.rememberCallPermission
import com.talkora.ui.calls.ActiveCallViewModel
import com.talkora.ui.calls.CallHistoryScreen
import com.talkora.ui.calls.CallHistoryViewModel
import com.talkora.ui.chats.ChatsScreen
import com.talkora.ui.chats.RequestsScreen
import com.talkora.ui.chats.RequestsViewModel
import com.talkora.ui.chats.rememberPhotoToSend
import com.talkora.ui.chats.ChatsViewModel
import com.talkora.ui.chats.SearchAndNewChatScreen
import com.talkora.ui.chats.SearchAndNewChatViewModel
import com.talkora.ui.components.MainNavTab
import com.talkora.ui.components.TalkoraFloatingBottomBar
import com.talkora.ui.conversation.ConversationDetailsScreen
import com.talkora.ui.conversation.ConversationScreen
import com.talkora.ui.conversation.ConversationViewModel
import com.talkora.ui.profile.AccountSecurityScreen
import com.talkora.ui.profile.BlockedUsersScreen
import com.talkora.ui.profile.EditProfileScreen
import com.talkora.ui.profile.NotificationSettingsScreen
import com.talkora.ui.profile.PrivacySettingsScreen
import com.talkora.ui.profile.ProfileScreen
import com.talkora.ui.profile.ProfileViewModel
import com.talkora.ui.theme.ChatTheming
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.rememberReducedMotion
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private object Routes {
    const val WELCOME = "welcome"
    const val LOGIN = "login"
    const val REGISTER = "register"
    const val RESET_PASSWORD = "reset_password"

    const val HOME = "home"
    const val SEARCH = "search"
    const val ADD_FRIEND = "add_friend"
    const val CONVERSATION = "conversation/{conversationId}"
    const val CONVERSATION_DETAILS = "conversation_details/{conversationId}"
    const val CONVERSATION_SAFETY = "conversation_safety/{conversationId}"
    const val NEW_GROUP = "new_group"
    const val CHANNELS = "channels"
    const val CHANNEL_APPLY = "channel_apply"
    const val CHANNEL_EDIT = "channel_edit/{conversationId}"
    const val GROUP_ADD = "group_add/{conversationId}"
    const val NEW_CALL = "new_call"
    const val REQUESTS = "requests"
    const val STARRED = "starred"
    const val MY_CODE = "my_code"
    const val SCAN_CODE = "scan_code"
    const val LOCKED = "locked"
    const val APPEARANCE = "appearance"
    const val CHAT_APPEARANCE = "appearance/{conversationId}"
    const val EDIT_PROFILE = "edit_profile"
    const val SETTINGS_NOTIFICATIONS = "settings_notifications"
    const val SETTINGS_PRIVACY = "settings_privacy"
    const val SETTINGS_BLOCKED = "settings_blocked"
    const val SETTINGS_SECURITY = "settings_security"
    const val SETTINGS_PERMISSIONS = "settings_permissions"
    const val SETTINGS_BACKUP = "settings_backup"
    const val SETTINGS_STORAGE = "settings_storage"
    const val SETTINGS_PROXY = "settings_proxy"
    const val WALLET = "wallet"
    const val RELAY_ADMIN = "relay_admin"
    const val PACKS = "packs"
    const val UPDATES = "updates"

    fun conversation(id: String) = "conversation/${Uri.encode(id)}"
    fun channelEdit(id: String) = "channel_edit/${Uri.encode(id)}"
    fun chatAppearance(id: String) = "appearance/${Uri.encode(id)}"
    fun conversationDetails(id: String) = "conversation_details/${Uri.encode(id)}"
    fun conversationSafety(id: String) = "conversation_safety/${Uri.encode(id)}"
    fun groupAdd(id: String) = "group_add/${Uri.encode(id)}"
}

/** Entry point called by :app. Signature preserved per ANTIGRAVITY_START.md. */
@Composable
fun ChatApp(startTarget: StartTarget?, onTargetConsumed: () -> Unit) {
    val features = hiltViewModel<AppFeaturesViewModel>().features
    CompositionLocalProvider(LocalFeatures provides features) { TalkoraTheme {
        val authViewModel: AuthViewModel = hiltViewModel()
        val session by authViewModel.session.collectAsStateWithLifecycle()
        val authUiState by authViewModel.uiState.collectAsStateWithLifecycle()
        val reducedMotion = rememberReducedMotion()
        // Anyone who has an account on this phone has been welcomed: signing out goes straight to Sign in.
        val appContext = LocalContext.current
        // Signing in (not a normal launch): the app loads under the "Logging in as" cover.
        val signingIn: com.talkora.ui.auth.SigningInViewModel = hiltViewModel()
        val signingInLoading by signingIn.loading.collectAsStateWithLifecycle()
        LaunchedEffect(session) {
            when (val s = session) {
                SessionState.Loading -> Unit
                SessionState.SignedOut -> {
                    signingIn.cancel()
                    com.talkora.ui.conversation.MessageReminders.onSignedOut(appContext)
                }
                is SessionState.Ready -> {
                    com.talkora.ui.auth.WelcomePrefs.markSeen(appContext)
                    com.talkora.ui.conversation.MessageReminders.setActiveUser(appContext, s.userId.value)
                }
                else -> {
                    signingIn.cancel()
                    com.talkora.ui.auth.WelcomePrefs.markSeen(appContext)
                }
            }
        }

        // Show SplashScreen only on cold launch; once an auth or app screen is visible, keep showing it
        // (with its own button loading spinner) while the next session state resolves so SplashScreen
        // never flashes between Verify email / Sign in and Profile setup.
        var displaySession by remember { mutableStateOf(session) }
        val enteringReady = session is SessionState.Ready && displaySession != SessionState.Loading && displaySession !is SessionState.Ready
        if (session != SessionState.Loading) {
            if (enteringReady) {
                // Once, as the switch to the app is applied; the warm-up runs in the view model, not here.
                androidx.compose.runtime.SideEffect { signingIn.begin() }
            }
            displaySession = session
        }

        Box(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = displaySession,
            contentKey = {
                when (it) {
                    is SessionState.Ready -> "Ready:${it.userId.value}"
                    is SessionState.NeedsEmailVerification -> "Verify:${it.email}"
                    is SessionState.NeedsDeviceCode -> "DeviceCode:${it.email}"
                    is SessionState.Deactivated -> if (it.codeSentTo == null) "Deactivated" else "KeepCode:${it.codeSentTo}"
                    is SessionState.NeedsProfile -> "Profile:${it.userId.value}"
                    else -> it::class.simpleName
                }
            },
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(TalkoraMotion.FAST_MS)).togetherWith(fadeOut(tween(TalkoraMotion.FAST_MS)))
                } else {
                    (fadeIn(tween(TalkoraMotion.STANDARD_MS, easing = TalkoraMotion.EaseOut)) +
                        scaleIn(tween(TalkoraMotion.STANDARD_MS, easing = TalkoraMotion.EaseOut), initialScale = 0.97f))
                        .togetherWith(fadeOut(tween(180)))
                }
            },
            label = "sessionRoot",
        ) { state ->
            when (state) {
                SessionState.Loading -> SplashScreen()
                is SessionState.Deactivated -> {
                    com.talkora.ui.components.ReadableColumn {
                        val sentTo = state.codeSentTo
                        if (sentTo == null) {
                            com.talkora.ui.auth.ReactivationScreen(
                                purgeAt = state.purgeAt,
                                uiState = authUiState,
                                onKeep = authViewModel::keepAccount,
                                onNotNow = authViewModel::signOut,
                                onDismissError = authViewModel::clearMessages,
                            )
                        } else {
                            VerifyEmailScreen(
                                email = sentTo,
                                uiState = authUiState,
                                onVerify = authViewModel::confirmKeepAccount,
                                onResend = { onDone -> authViewModel.resendKeepAccountCode(sentTo, onDone) },
                                onSignOut = authViewModel::signOut,
                                onDismissError = authViewModel::clearMessages,
                                title = "Keep your account",
                                message = "Enter the 6-digit code we sent to $sentTo.",
                                verifyLabel = "Keep my account",
                                leaveLabel = "Not now",
                                resendFlow = "device",
                            )
                        }
                    }
                }

                SessionState.SignedOut -> {
                    SignedOutNavGraph(authViewModel = authViewModel, authUiState = authUiState)
                }

                is SessionState.NeedsEmailVerification -> {
                    com.talkora.ui.components.ReadableColumn {
                        VerifyEmailScreen(
                            email = state.email,
                            uiState = authUiState,
                            onVerify = { code -> authViewModel.verifyEmail(state.email, code) },
                            onResend = { onDone -> authViewModel.resendVerification(state.email, onDone) },
                            onSignOut = authViewModel::signOut,
                            onDismissError = authViewModel::clearMessages,
                        )
                    }
                }

                is SessionState.NeedsDeviceCode -> {
                    com.talkora.ui.components.ReadableColumn {
                        VerifyEmailScreen(
                            email = state.email,
                            uiState = authUiState,
                            onVerify = { code -> authViewModel.verifyDeviceCode(state.email, code) },
                            onResend = { onDone -> authViewModel.resendDeviceCode(state.email, onDone) },
                            onSignOut = authViewModel::cancelDeviceCode,
                            onDismissError = authViewModel::clearMessages,
                            title = "New phone",
                            message = "To keep your account safe, enter the 6-digit sign-in code we sent to ${state.email}. Don't see it? Check your spam or junk folder.",
                            verifyLabel = "Sign in",
                            leaveLabel = "Back",
                            resendFlow = "device",
                        )
                    }
                }

                is SessionState.NeedsProfile -> {
                    com.talkora.ui.components.ReadableColumn {
                        ProfileSetupScreen(
                            uiState = authUiState,
                            onAvatarPicked = authViewModel::onAvatarPicked,
                            onComplete = authViewModel::completeProfileSetup,
                            onSignOut = authViewModel::signOut,
                            onDismissError = authViewModel::clearMessages,
                            onUsernameChange = authViewModel::onSetupUsernameChanged,
                            onSelectSuggestion = authViewModel::selectUsernameSuggestion,
                            onClearFieldError = authViewModel::clearSetupFieldError,
                        )
                    }
                }

                is SessionState.Ready -> {
                    AuthenticatedAppShell(
                        myUserId = state.userId.value,
                        startTarget = startTarget,
                        onTargetConsumed = onTargetConsumed,
                    )
                }
            }
        }
        com.talkora.ui.auth.SigningInCover(visible = (signingInLoading || enteringReady) && displaySession is SessionState.Ready, vm = signingIn)
        }
    } }
}

@Composable
private fun SignedOutNavGraph(
    authViewModel: AuthViewModel,
    authUiState: com.talkora.ui.auth.AuthUiState,
) {
    val navController = rememberNavController()
    val reducedMotion = rememberReducedMotion()
    val switchVm: com.talkora.ui.profile.AccountSwitchViewModel = hiltViewModel()
    val savedAccounts by switchVm.accounts.collectAsStateWithLifecycle()
    val canReturn by switchVm.canReturnToPrevious.collectAsStateWithLifecycle()
    val backLabel = if (canReturn) {
        savedAccounts.firstOrNull()?.let { "Back to @${it.username}" } ?: "Back to account"
    } else null
    val signedOutContext = LocalContext.current
    // Welcome only on a fresh install (or after clearing data). Adding another account keeps it for its "Back to" button.
    val startRoute = remember {
        if (canReturn || !com.talkora.ui.auth.WelcomePrefs.seen(signedOutContext)) Routes.WELCOME else Routes.LOGIN
    }
    NavHost(
        // A tablet shows the sign-in screens in a column in the middle.
        modifier = Modifier.fillMaxSize().background(com.talkora.ui.components.wideBackdrop())
            .then(Modifier.fillMaxHeight().readableWidth()),
        navController = navController,
        startDestination = startRoute,
        enterTransition = { TalkoraMotion.pushEnter(reducedMotion) },
        exitTransition = { TalkoraMotion.pushExit(reducedMotion) },
        popEnterTransition = { TalkoraMotion.popEnter(reducedMotion) },
        popExitTransition = { TalkoraMotion.popExit(reducedMotion) },
        predictivePopEnterTransition = { _ -> TalkoraMotion.gestureEnter(reducedMotion) },
        predictivePopExitTransition = { _ -> TalkoraMotion.gestureExit(reducedMotion) },
    ) {
        composable(Routes.WELCOME) {
            WelcomeScreen(
                onSignInClick = {
                    com.talkora.ui.auth.WelcomePrefs.markSeen(signedOutContext)
                    authViewModel.clearMessages()
                    navController.navigate(Routes.LOGIN)
                },
                onCreateAccountClick = {
                    com.talkora.ui.auth.WelcomePrefs.markSeen(signedOutContext)
                    authViewModel.clearMessages()
                    navController.navigate(Routes.REGISTER)
                },
                backToAccountLabel = backLabel,
                onBackToAccount = if (canReturn) switchVm::cancelAddAccount else null,
            )
        }
        composable(Routes.LOGIN) {
            val activityContext = LocalContext.current
            LoginScreen(
                uiState = authUiState,
                onBack = if (navController.previousBackStackEntry != null) {
                    { authViewModel.clearMessages(); navController.popBackStack() }
                } else {
                    null
                },
                onSignIn = authViewModel::signIn,
                onSignInWithPasskey = {
                    authViewModel.signInWithPasskey { optionsJson ->
                        com.talkora.ui.auth.PasskeyManager.getPasskey(activityContext, optionsJson)
                    }
                },
                onForgotPassword = {
                    authViewModel.resetPasswordFlowState()
                    navController.navigate(Routes.RESET_PASSWORD)
                },
                onCreateAccount = {
                    authViewModel.clearMessages()
                    navController.navigate(Routes.REGISTER)
                },
                onDismissError = authViewModel::clearMessages,
            )
        }
        composable(Routes.REGISTER) {
            val humanCheck = LocalFeatures.current.humanCheck
            // Waiting for the sign-up check: email, password, confirmation.
            var checking by remember { mutableStateOf<Triple<String, String, String>?>(null) }
            checking?.let { (email, password, confirm) ->
                com.talkora.ui.auth.HumanCheckDialog(
                    onPassed = { token ->
                        checking = null
                        authViewModel.register(email, password, confirm, token)
                    },
                    onFailed = {
                        checking = null
                        authViewModel.humanCheckFailed()
                    },
                    onCancel = { checking = null },
                )
            }
            RegisterScreen(
                uiState = authUiState,
                onBack = { authViewModel.clearMessages(); navController.popBackStack() },
                onRegister = { email, password, confirm, phone ->
                    authViewModel.setSignupPhone(phone)
                    if (!humanCheck) authViewModel.register(email, password, confirm)
                    else if (authViewModel.canRegister(email, password, confirm)) checking = Triple(email, password, confirm)
                },
                onSignInClick = {
                    authViewModel.clearMessages()
                    navController.navigate(Routes.LOGIN) {
                        popUpTo(startRoute) { inclusive = startRoute == Routes.LOGIN }
                    }
                },
                onDismissError = authViewModel::clearMessages,
            )
        }
        composable(Routes.RESET_PASSWORD) {
            ResetPasswordScreen(
                uiState = authUiState,
                onBack = { authViewModel.clearMessages(); navController.popBackStack() },
                onSendCode = authViewModel::sendPasswordReset,
                onResetPassword = authViewModel::resetPassword,
                onBackToSignIn = {
                    authViewModel.setLoginNotice("Password updated. Sign in with your new password.")
                    navController.popBackStack(Routes.LOGIN, inclusive = false)
                },
                onDismissError = authViewModel::clearMessages,
                extraPersonalWords = { email ->
                    val match = savedAccounts.firstOrNull { it.email.equals(email.trim(), ignoreCase = true) }
                    if (match != null) com.talkora.core.contracts.PasswordRules.personalWords(match.displayName, match.username)
                    else emptyList()
                },
            )
        }
    }
}

@Composable
private fun AuthenticatedAppShell(
    myUserId: String,
    startTarget: StartTarget?,
    onTargetConsumed: () -> Unit,
) {
    val navController = rememberNavController()
    // Packs: downloaded chat themes join the theme list, and the Relay team's event icon replaces the normal one.
    val packsVm: com.talkora.ui.packs.PacksViewModel = hiltViewModel()
    val installedPacks by packsVm.installed.collectAsStateWithLifecycle()
    val eventIcon by packsVm.eventIcon.collectAsStateWithLifecycle()
    val shellContext = androidx.compose.ui.platform.LocalContext.current
    LaunchedEffect(installedPacks) { com.talkora.ui.theme.ChatThemes.downloaded = com.talkora.ui.packs.packThemes(installedPacks) }
    LaunchedEffect(eventIcon) { com.talkora.ui.relay.VerifiedPrefs.applyEvent(shellContext, eventIcon) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        packsVm.refresh()
        onPauseOrDispose { }
    }
    // Which tab Home shows; a notification about friends opens Friends (and Requests when it's a request).
    val homeTab = rememberSaveable { mutableStateOf(MainNavTab.CHATS) }
    val friendsShowRequests = rememberSaveable { mutableStateOf(false) }
    val callViewModel: ActiveCallViewModel = hiltViewModel()
    val activeCall by callViewModel.currentCall.collectAsStateWithLifecycle()
    var callMinimized by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val withCallPermission = rememberCallPermission()
    val addByCode: com.talkora.ui.profile.AddByCodeViewModel = hiltViewModel()
    fun accept(call: CallState) = withCallPermission(call.video) { callViewModel.accept(call.id) }
    // Group voice calls.
    val groupVm: com.talkora.ui.calls.GroupCallViewModel = hiltViewModel()
    val groupCall by groupVm.current.collectAsStateWithLifecycle()
    var groupMinimized by remember { mutableStateOf(false) }
    LaunchedEffect(groupCall?.id) { groupMinimized = false }
    val groupError by groupVm.error.collectAsStateWithLifecycle()
    LaunchedEffect(groupError) {
        groupError?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            groupVm.clearError()
        }
    }
    AskForNotificationsOnce()

    val callError by callViewModel.error.collectAsStateWithLifecycle()
    LaunchedEffect(callError) {
        callError?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            callViewModel.clearError()
        }
    }
    LaunchedEffect(addByCode.problem, addByCode.notice) {
        val msg = addByCode.notice ?: addByCode.problem ?: return@LaunchedEffect
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        addByCode.clearProblem()
    }

    // Reset minimized flag whenever a new call arrives or ends
    LaunchedEffect(activeCall?.id) {
        callMinimized = false
    }

    var showVerifiedDialog by remember { mutableStateOf(false) }

    // Handle notification / deep-link StartTarget once signed in
    LaunchedEffect(startTarget) {
        when (startTarget) {
            is StartTarget.Conversation -> {
                navController.navigate(Routes.conversation(startTarget.id.value)) {
                    launchSingleTop = true
                }
                onTargetConsumed()
            }
            is StartTarget.Call -> {
                callMinimized = false
                // The app may have been started by the notification, so the call may still be loading.
                val call = withTimeoutOrNull(8_000) {
                    snapshotFlow { activeCall }.first { it?.id == startTarget.id }
                }
                if (startTarget.answer && call?.phase == CallPhase.INCOMING_RINGING) accept(call)
                onTargetConsumed()
            }
            is StartTarget.GroupCall -> {
                groupMinimized = false
                val call = withTimeoutOrNull(8_000) {
                    snapshotFlow { groupCall }.first { it?.id == startTarget.id }
                }
                if (startTarget.join && call?.phase == com.talkora.core.contracts.GroupCallPhase.RINGING) {
                    withCallPermission(false) { groupVm.join(call.id) }
                }
                onTargetConsumed()
            }
            is StartTarget.AddUser -> {
                startTarget.referrer?.let { com.talkora.ui.profile.PendingInvitePrefs.save(context, it) }
                addByCode.open(startTarget.username.lowercase(), null) { id ->
                    navController.navigate(Routes.conversation(id.value)) { launchSingleTop = true }
                }
                onTargetConsumed()
            }
            is StartTarget.Friends -> {
                navController.popBackStack(Routes.HOME, inclusive = false)
                homeTab.value = MainNavTab.FRIENDS
                friendsShowRequests.value = startTarget.requests
                onTargetConsumed()
            }
            StartTarget.Updates -> {
                navController.navigate(Routes.UPDATES) { launchSingleTop = true }
                onTargetConsumed()
            }
            StartTarget.Wallet -> {
                navController.navigate(Routes.WALLET) { launchSingleTop = true }
                onTargetConsumed()
            }
            StartTarget.Verified -> {
                showVerifiedDialog = true
                onTargetConsumed()
            }
            StartTarget.Security -> {
                navController.navigate(Routes.SETTINGS_SECURITY) { launchSingleTop = true }
                onTargetConsumed()
            }
            null -> Unit
        }
    }

    val reducedMotion = rememberReducedMotion()
    val appLocked by AppLockState.locked.collectAsStateWithLifecycle()
    // What is behind a call or app lock is not read out either.
    val behindCall = activeCall?.let { call ->
        !callMinimized && (call.video || call.outgoing || call.phase != CallPhase.INCOMING_RINGING || context.isLocked())
    } == true
    // A call going on behind the app: a bar across the top that pushes everything down.
    val barCall = activeCall?.takeIf { callMinimized && it.phase != CallPhase.INCOMING_RINGING && it.phase != CallPhase.ENDED }
    val groupBar = groupCall?.takeIf { groupMinimized && it.phase != com.talkora.core.contracts.GroupCallPhase.RINGING && it.phase != com.talkora.core.contracts.GroupCallPhase.ENDED }
    val groupShown = groupCall != null && !groupMinimized
    // Relay's mark and verified ticks, wherever a name is shown.
    val relayVm: com.talkora.ui.relay.RelayViewModel = hiltViewModel()
    val badgeMap by relayVm.badgeMap.collectAsStateWithLifecycle()
    val badgeSource = remember(badgeMap) { com.talkora.ui.relay.BadgeSource(badgeMap, relayVm::want) }
    val relayInfo by relayVm.info.collectAsStateWithLifecycle()
    val myChannelsVm: com.talkora.ui.profile.MyChannelsViewModel = hiltViewModel()
    val myChannels by myChannelsVm.mine.collectAsStateWithLifecycle()
    val relayUiState by relayVm.state.collectAsStateWithLifecycle()
    val walletVm: com.talkora.ui.wallet.WalletViewModel = hiltViewModel()
    val walletSummary by walletVm.summary.collectAsStateWithLifecycle()
    val walletUiState by walletVm.state.collectAsStateWithLifecycle()
    val shellProfileVm: ProfileViewModel = hiltViewModel()

    var verifiedDialogBadge by remember { mutableStateOf<com.talkora.ui.relay.BadgeTap?>(null) }
    var showBuyStarsSheet by remember { mutableStateOf(false) }
    var officialSheetOpen by remember { mutableStateOf(false) }
    var upsellPerk by remember { mutableStateOf<com.talkora.ui.relay.VerifiedPerk?>(null) }

    var referralRefreshTick by remember { mutableIntStateOf(0) }
    val pendingRefKey = (startTarget as? StartTarget.AddUser)?.referrer
    LaunchedEffect(myUserId, pendingRefKey) {
        val pendingRef = pendingRefKey ?: com.talkora.ui.profile.PendingInvitePrefs.get(context)
        if (myUserId.isNotBlank() && pendingRef != null) {
            shellProfileVm.claimPendingReferral(pendingRef) { claimed, shouldClear, cleanRef ->
                if (shouldClear) com.talkora.ui.profile.PendingInvitePrefs.clear(context)
                if (claimed) {
                    referralRefreshTick++
                    walletVm.refresh()
                    relayVm.refresh()
                    Toast.makeText(context, "Invite reward! You and @$cleanRef both got 50 ★ bonus Stars!", Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    LaunchedEffect(myUserId) {
        com.talkora.ui.relay.VerifiedPrefs.load(context, myUserId)
        relayVm.refresh()
        walletVm.refresh()
    }
    LaunchedEffect(relayInfo?.verified, myUserId) {
        if (myUserId.isNotBlank()) {
            relayVm.want(listOf(com.talkora.core.contracts.UserId(myUserId)))
        }
    }
    LaunchedEffect(relayUiState.notice) {
        relayUiState.notice?.let { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            relayVm.dismiss()
        }
    }

    fun openRelayChat() {
        val cid = relayInfo?.conversation?.value
        if (cid != null) {
            navController.navigate(Routes.conversation(cid)) { launchSingleTop = true }
        } else {
            relayVm.refresh()
        }
    }

    /** The switcher: My account is the app itself; a channel opens as it does today; Relay admin is its own space. */
    fun openMode(mode: com.talkora.ui.profile.AppMode) {
        // Admin mode and channel mode are screens over the account; leaving one goes back to where it was opened.
        val inMode = navController.currentDestination?.route.let { it == Routes.RELAY_ADMIN || it == Routes.CONVERSATION }
        when (mode) {
            com.talkora.ui.profile.AppMode.Account -> if (inMode) navController.popBackStack()
            is com.talkora.ui.profile.AppMode.Channel -> {
                myChannelsVm.open(
                    mode.id,
                    onOpen = { id ->
                        if (inMode) navController.popBackStack()
                        navController.navigate(Routes.conversation(id.value)) { launchSingleTop = true }
                    },
                    onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
                )
            }
            com.talkora.ui.profile.AppMode.Admin -> navController.navigate(Routes.RELAY_ADMIN) { launchSingleTop = true }
        }
    }

    val verifiedContext = remember(relayInfo, myUserId) {
        com.talkora.ui.relay.VerifiedContext(
            isVerified = relayInfo?.verified == true,
            info = relayInfo,
            myUserId = myUserId,
            onTapBadge = { tap ->
                if (tap.official) {
                    officialSheetOpen = true
                } else {
                    verifiedDialogBadge = tap
                    showVerifiedDialog = true
                    relayVm.refresh()
                }
            },
            onRequirePerk = { perk ->
                upsellPerk = perk
                relayVm.refresh()
            },
            onOpenVerifiedPage = {
                verifiedDialogBadge = null
                showVerifiedDialog = true
                relayVm.refresh()
            },
        )
    }

    val adsVm: com.talkora.ui.ads.AdsViewModel = hiltViewModel()
    val adStatus by adsVm.status.collectAsStateWithLifecycle()
    var openedFromNotification by rememberSaveable { mutableStateOf(false) }
    if (startTarget != null) openedFromNotification = true
    var showVerifiedAdPopup by remember { mutableStateOf(false) }
    var popupEvaluated by remember(myUserId) { mutableStateOf(false) }
    LaunchedEffect(myUserId) {
        if (myUserId.isNotBlank()) {
            adsVm.refresh()
            adsVm.preloadForUser()
        }
    }
    LaunchedEffect(adStatus.settings.adsEnabled, adStatus.canWatchVerifiedAd, adStatus.canWatchAiAd) {
        if (myUserId.isNotBlank()) adsVm.preloadForUser()
    }
    LaunchedEffect(myUserId, adStatus.loaded, appLocked, activeCall, groupCall, openedFromNotification) {
        if (popupEvaluated || !adStatus.loaded || myUserId.isBlank()) return@LaunchedEffect
        kotlinx.coroutines.delay(1_500L)
        if (popupEvaluated) return@LaunchedEffect
        val shouldShow = com.talkora.ui.ads.shouldShowVerifiedAdPopup(
            status = adStatus,
            now = java.time.Instant.now(),
            today = java.time.LocalDate.now(),
            lastShownDay = com.talkora.ui.ads.VerifiedAdPopupPrefs.lastShownDay(context, myUserId),
            openedFromNotification = openedFromNotification,
            inCall = activeCall != null || groupCall != null,
            appLocked = appLocked,
        )
        popupEvaluated = true
        if (shouldShow) {
            com.talkora.ui.ads.VerifiedAdPopupPrefs.markShownToday(context, myUserId)
            showVerifiedAdPopup = true
        }
    }
    if (showVerifiedAdPopup) {
        com.talkora.ui.ads.VerifiedAdPopupDialog(
            status = adStatus,
            onDismiss = { showVerifiedAdPopup = false },
            onContinue = {
                showVerifiedAdPopup = false
                navController.navigate(Routes.WALLET) { launchSingleTop = true }
            },
        )
    }
    val adsContext = remember(adStatus, adsVm.engine, myUserId) {
        com.talkora.ui.ads.AdsUiContext(
            status = adStatus,
            engine = adsVm.engine,
            myUserId = myUserId,
            onWatchAiAd = {
                val act = com.talkora.ui.ads.findActivity(context)
                val uid = myUserId
                if (act != null && uid.isNotBlank()) {
                    adsVm.watchRewardedAd(act, com.talkora.core.contracts.AdRewardKind.AI, uid) { msg, err ->
                        val toast = msg ?: err
                        if (!toast.isNullOrBlank()) Toast.makeText(context, toast, Toast.LENGTH_LONG).show()
                    }
                }
            },
        )
    }

    // On a tablet the sides around the app's column are the app's own background.
    Box(modifier = Modifier.fillMaxSize().background(com.talkora.ui.components.wideBackdrop())) {
      androidx.compose.runtime.CompositionLocalProvider(
          com.talkora.ui.calls.LocalActiveCall provides activeCall,
          com.talkora.ui.relay.LocalBadges provides badgeSource,
          com.talkora.ui.relay.LocalVerified provides verifiedContext,
          com.talkora.ui.ads.LocalAds provides adsContext,
      ) {
      androidx.compose.foundation.layout.Column(
          Modifier.fillMaxSize().then(if (behindCall || groupShown || appLocked) Modifier.clearAndSetSemantics {} else Modifier),
      ) {
        androidx.compose.animation.AnimatedVisibility(barCall != null) {
            (barCall ?: activeCall)?.let { call ->
                com.talkora.ui.calls.CallTopBar(
                    call = call,
                    onOpen = { callMinimized = false },
                    onToggleMic = callViewModel::toggleMic,
                    onEnd = { callViewModel.end(call.id) },
                )
            }
        }
        androidx.compose.animation.AnimatedVisibility(groupBar != null && barCall == null) {
            (groupBar ?: groupCall)?.let { call ->
                com.talkora.ui.calls.GroupCallBar(call = call, onOpen = { groupMinimized = false })
            }
        }
        CompositionLocalProvider(com.talkora.ui.packs.LocalOpenPacks provides { navController.navigate(Routes.PACKS) }) {
        // A tablet held sideways keeps the home screen on the left; what it opens shows on the right.
        val twoPane = com.talkora.ui.components.isTwoPane()
        val paneNav = remember(navController, twoPane) { com.talkora.ui.components.PaneNavigator(navController, twoPane, Routes.HOME) }
        // The chat open on the right, so the list can tint its row.
        val rightEntry by navController.currentBackStackEntryAsState()
        val openChatId = if (twoPane && rightEntry?.destination?.route == Routes.CONVERSATION)
            rightEntry?.arguments?.getString("conversationId")?.let { com.talkora.core.contracts.ConversationId(it) } else null
        val homeScreen: @Composable () -> Unit = {
                @Suppress("NAME_SHADOWING") val navController = paneNav
                var selectedTab by homeTab
                // Back returns to Chats before leaving the app.
                BackHandler(enabled = selectedTab != MainNavTab.CHATS) { selectedTab = MainNavTab.CHATS }
                val chatsVm: ChatsViewModel = hiltViewModel()
                val savedVm: com.talkora.ui.chats.SavedMessagesViewModel = hiltViewModel()
                // Phone numbers: the one-time "Add your number" card, the number sheet, and friends from contacts.
                val phoneVm: com.talkora.ui.phone.PhoneViewModel = hiltViewModel()
                val phoneState by phoneVm.state.collectAsStateWithLifecycle()
                var phoneSheet by remember { mutableStateOf(false) }
                val contactsPermission = androidx.activity.compose.rememberLauncherForActivityResult(
                    androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                ) { granted ->
                    if (granted) phoneVm.findContacts(force = true)
                    else Toast.makeText(context, "Relay needs your contacts to find friends there.", Toast.LENGTH_SHORT).show()
                }
                val findContacts = {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.READ_CONTACTS) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) phoneVm.findContacts(force = true)
                    else contactsPermission.launch(android.Manifest.permission.READ_CONTACTS)
                }
                if (phoneSheet) {
                    com.talkora.ui.phone.AddPhoneSheet(
                        state = phoneState,
                        onSave = { draft, done -> phoneVm.save(draft, done) },
                        onDismiss = { phoneSheet = false; phoneVm.clearError() },
                        onTyping = phoneVm::clearError,
                        onDiscoverable = phoneVm::setDiscoverable,
                        onRemove = phoneVm::remove,
                    )
                }
                val chatsState by chatsVm.uiState.collectAsStateWithLifecycle()
                val chatDrafts by chatsVm.drafts.collectAsStateWithLifecycle()
                val updateVm: com.talkora.ui.chats.UpdateViewModel = hiltViewModel()
                val update by updateVm.available.collectAsStateWithLifecycle()
                val updateProgress by updateVm.progress.collectAsStateWithLifecycle()
                com.talkora.ui.chats.HandleInAppInstall(updateVm)
                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                val backupVm: com.talkora.ui.profile.BackupViewModel = hiltViewModel()
                val backupStatus by backupVm.status.collectAsStateWithLifecycle()
                val backupOffer by backupVm.offer.collectAsStateWithLifecycle()
                val backupBusy by backupVm.busy.collectAsStateWithLifecycle()
                val backupNote by backupVm.note.collectAsStateWithLifecycle()
                LaunchedEffect(backupNote) {
                    backupNote?.let {
                        Toast.makeText(context, it, Toast.LENGTH_LONG).show()
                        backupVm.clearNote()
                    }
                }
                LaunchedEffect(myUserId) { com.talkora.ui.conversation.MessageReminders.restore(context, myUserId) }
                androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                    updateVm.check()
                    backupVm.refresh()
                    onPauseOrDispose { }
                }
                val callsVm: CallHistoryViewModel = hiltViewModel()
                val callsState by callsVm.uiState.collectAsStateWithLifecycle()
                val profileVm: ProfileViewModel = hiltViewModel()
                val profileState by profileVm.uiState.collectAsStateWithLifecycle()
                LaunchedEffect(referralRefreshTick) {
                    if (referralRefreshTick > 0) profileVm.loadReferrals()
                }
                val friendsVm: com.talkora.ui.friends.FriendsViewModel = hiltViewModel()
                val friendsState by friendsVm.uiState.collectAsStateWithLifecycle()
                val friendsOnline by friendsVm.online.collectAsStateWithLifecycle()
                val requestsVm: RequestsViewModel = hiltViewModel()
                val requests by requestsVm.requests.collectAsStateWithLifecycle()
                val takePhoto = rememberPhotoToSend(chatsState.allActiveConversations) { id ->
                    navController.navigate(Routes.conversation(id.value))
                }
                val userScopeKey = myUserId
                val seen = remember { context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE) }
                val missedKey = if (userScopeKey.isBlank()) "missedCalls" else "missedCalls_$userScopeKey"
                var missedSeen by remember(missedKey) { mutableLongStateOf(seen.getLong(missedKey, 0)) }
                // Missed calls new when the Calls tab was opened stay counted while it is open, and not the next time.
                var missedCountedAfter by remember(missedKey) { mutableLongStateOf(missedSeen) }
                LaunchedEffect(selectedTab) { if (selectedTab != MainNavTab.CALLS) missedCountedAfter = missedSeen }
                LaunchedEffect(selectedTab, callsState.lastMissedAt, missedKey) {
                    if (selectedTab == MainNavTab.CALLS && callsState.lastMissedAt > missedSeen) {
                        missedSeen = callsState.lastMissedAt
                        seen.edit().putLong(missedKey, missedSeen).apply()
                    }
                }

                // Friends' stories, so their photos in the chat list get a ring that opens the story.
                val chatStoriesVm: com.talkora.ui.stories.StoriesViewModel = hiltViewModel()
                val chatRings by chatStoriesVm.rings.collectAsStateWithLifecycle()
                val chatStoryRings = remember(chatRings) {
                    chatRings.filter { !it.mine && it.stories.isNotEmpty() }.associate { it.owner to it.unseen }
                }
                var chatStoryFor by remember { mutableStateOf<com.talkora.core.contracts.UserId?>(null) }
                chatStoryFor?.let { owner ->
                    com.talkora.ui.stories.FriendStoryViewer(chatStoriesVm, owner) { chatStoryFor = null }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Crossfade(
                        targetState = selectedTab,
                        animationSpec = tween(TalkoraMotion.FAST_MS, easing = TalkoraMotion.EaseOut),
                        label = "mainTabs",
                    ) { tab ->
                        when (tab) {
                            MainNavTab.CHATS -> {
                                ChatsScreen(
                                    selectedId = openChatId,
                                    stories = { com.talkora.ui.stories.StoriesRow(hiltViewModel(), com.talkora.ui.stories.StripMode.NOTES) },
                                    storyRings = chatStoryRings,
                                    onOpenStory = { chatStoryFor = it },
                                    userScope = myUserId,
                                    onNewGroupClick = { navController.navigate(Routes.NEW_GROUP) },
                                    onChannelsClick = { navController.navigate(Routes.CHANNELS) },
                                    onSavedClick = { savedVm.open(context) { cid -> navController.navigate(Routes.conversation(cid.value)) } },
                                    uiState = chatsState,
                                    onSelectFilter = chatsVm::selectFilter,
                                    onConversationClick = { cid ->
                                        navController.navigate(Routes.conversation(cid.value))
                                    },
                                    onSearchClick = { navController.navigate(Routes.SEARCH) },
                                    onNewChatClick = { selectedTab = MainNavTab.FRIENDS },
                                    onCamera = takePhoto,
                                    // Message requests plus people asking to be friends.
                                    requestCount = requests.size + friendsState.incoming.size,
                                    onRequests = { navController.navigate(Routes.REQUESTS) },
                                    onLockedChats = {
                                        if (AppLockState.chatsOpen.value) navController.navigate(Routes.LOCKED)
                                        else unlockWithPhone(context, "Open locked chats") { why ->
                                            if (why == null) {
                                                AppLockState.chatsOpen.value = true
                                                navController.navigate(Routes.LOCKED)
                                            } else if (why.isNotBlank()) {
                                                android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    },
                                    onFixDelivery = { navController.navigate(Routes.SETTINGS_PERMISSIONS) },
                                    onSettingsClick = { selectedTab = MainNavTab.SETTINGS },
                                    onOpenUserProfile = { cid, _ ->
                                        navController.navigate(Routes.conversationDetails(cid.value))
                                    },
                                    onTogglePin = chatsVm::togglePin,
                                    onToggleMute = chatsVm::toggleMute,
                                    onToggleArchive = chatsVm::toggleArchive,
                                    onDismissError = chatsVm::dismissError,
                                    update = update,
                                    // Downloaded and installed inside Relay; the web page only when there's no APK.
                                    onUpdate = { if (!updateVm.get(it)) runCatching { uriHandler.openUri(it.downloadUrl) } },
                                    updateProgress = updateProgress,
                                    onUpdateLater = updateVm::later,
                                    extraCard = {
                                        val invitesVm: com.talkora.ui.chats.GroupInvitesViewModel = hiltViewModel()
                                        androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
                                            invitesVm.refresh()
                                            onPauseOrDispose {}
                                        }
                                        com.talkora.ui.chats.GroupInviteCards(
                                            vm = invitesVm,
                                            balance = walletSummary?.balance,
                                            onJoined = { cid ->
                                                walletVm.refresh()
                                                navController.navigate(Routes.conversation(cid.value))
                                            },
                                            onBuyStars = { navController.navigate(Routes.WALLET) },
                                        )
                                        com.talkora.ui.profile.RestoreCard(
                                            offer = backupOffer,
                                            busy = backupBusy,
                                            onRestore = backupVm::restore,
                                            onNotNow = backupVm::notNow,
                                        )
                                        com.talkora.ui.phone.AddPhoneCard(
                                            state = phoneState,
                                            onAdd = { phoneSheet = true },
                                            onSkip = phoneVm::skipCard,
                                        )
                                    },
                                    onDeleteChat = { summary ->
                                        if (summary.otherUser?.isRelay == true) {
                                            context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE)
                                                .edit().putBoolean("relayIntroSeen", false).apply()
                                        }
                                        chatsVm.deleteChat(summary)
                                    },
                                    onClearChat = { summary ->
                                        if (summary.otherUser?.isRelay == true) {
                                            context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE)
                                                .edit().putBoolean("relayIntroSeen", false).apply()
                                        }
                                        chatsVm.clearChat(summary)
                                    },
                                    drafts = chatDrafts,
                                )
                            }

                            MainNavTab.CALLS -> {
                                CallHistoryScreen(
                                    uiState = callsState.copy(missedCount = callsState.missedTimes.count { it > missedCountedAfter }),
                                    onSelectFilter = callsVm::selectFilter,
                                    onCallUser = { user, video -> withCallPermission(video) { callsVm.startCall(user, video) } },
                                    onOpenChat = { user ->
                                        val known = friendsState.all.orEmpty().firstOrNull { it.user == user }?.conversation
                                        friendsVm.open(user, known) { cid -> navController.navigate(Routes.conversation(cid.value)) }
                                    },
                                    onNewCallClick = { navController.navigate(Routes.NEW_CALL) },
                                    onDismissError = callsVm::dismissError,
                                    onDelete = callsVm::delete,
                                )
                            }

                            MainNavTab.FRIENDS -> {
                                // Already allowed: look through the contacts once per visit, without a tap.
                                LaunchedEffect(phoneState.available) {
                                    if (phoneState.available && androidx.core.content.ContextCompat.checkSelfPermission(
                                            context, android.Manifest.permission.READ_CONTACTS,
                                        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                                    ) phoneVm.findContacts()
                                }
                                val openFriend = { f: com.talkora.core.contracts.Friend ->
                                    friendsVm.open(f.user, f.conversation) { cid -> navController.navigate(Routes.conversation(cid.value)) }
                                }
                                com.talkora.ui.friends.FriendsScreen(
                                    state = friendsState,
                                    online = chatsState.onlineUsers + friendsOnline,
                                    onAddFriend = { navController.navigate(Routes.ADD_FRIEND) },
                                    onOpen = openFriend,
                                    onAnswer = friendsVm::answer,
                                    onCancel = friendsVm::cancel,
                                    onRemove = friendsVm::remove,
                                    onCall = { f, video -> withCallPermission(video) { callsVm.startCall(f.user, video) } },
                                    onMyCode = { navController.navigate(Routes.MY_CODE) },
                                    onDismissFeedback = friendsVm::dismiss,
                                    showRequests = friendsShowRequests.value,
                                    onShowRequestsChange = { friendsShowRequests.value = it },
                                    stories = { com.talkora.ui.stories.StoriesRow(hiltViewModel(), com.talkora.ui.stories.StripMode.STORIES) },
                                    contacts = phoneState.contacts.takeIf { phoneState.available },
                                    onFindContacts = findContacts,
                                    onAddContact = phoneVm::addContact,
                                    onOpenContact = { m -> friendsVm.open(m.user, null) { cid -> navController.navigate(Routes.conversation(cid.value)) } },
                                    onInviteContact = { c ->
                                        // Opens the phone's own messages app with the text filled in; they send it themselves.
                                        val handle = profileState.me?.username.orEmpty()
                                        val link = if (handle.isNotBlank()) com.talkora.ui.profile.Invite.inviteLink(handle) else com.talkora.ui.profile.Invite.WEB_BASE
                                        val text = "Hi ${c.name.substringBefore(' ')}, I'm on Relay for chats and calls. Join me here: $link"
                                        val sms = android.content.Intent(android.content.Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + c.e164))
                                            .putExtra("sms_body", text)
                                        val opened = runCatching { context.startActivity(sms) }.isSuccess
                                        if (!opened) context.startActivity(
                                            android.content.Intent.createChooser(
                                                android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                                                    .putExtra(android.content.Intent.EXTRA_TEXT, text),
                                                "Invite ${c.name}",
                                            ),
                                        )
                                    },
                                )
                            }

                            MainNavTab.SETTINGS -> {
                                LaunchedEffect(Unit) { if (relayInfo == null) relayVm.refresh() }
                                val switchVm: com.talkora.ui.profile.AccountSwitchViewModel = hiltViewModel()
                                val savedAccounts by switchVm.accounts.collectAsStateWithLifecycle()
                                val canAddMore by switchVm.canAddMore.collectAsStateWithLifecycle()
                                var showSwitcher by remember { mutableStateOf(false) }
                                com.talkora.ui.components.GroupedPage { ProfileScreen(
                                    uiState = profileState,
                                    onEditProfile = { navController.navigate(Routes.EDIT_PROFILE) },
                                    onRemoveSong = { profileVm.setProfileSong(null) },
                                    onAppearanceClick = { navController.navigate(Routes.APPEARANCE) },
                                    onPacksClick = { navController.navigate(Routes.PACKS) },
                                    onUpdatesClick = { navController.navigate(Routes.UPDATES) },
                                    onNotificationsClick = { navController.navigate(Routes.SETTINGS_NOTIFICATIONS) },
                                    onPrivacyClick = { navController.navigate(Routes.SETTINGS_PRIVACY) },
                                    onBlockedUsersClick = { navController.navigate(Routes.SETTINGS_BLOCKED) },
                                    onPermissionsClick = { navController.navigate(Routes.SETTINGS_PERMISSIONS) },
                                    onAccountSecurityClick = { navController.navigate(Routes.SETTINGS_SECURITY) },
                                    onSignOut = profileVm::signOut,
                                    onWalletClick = { navController.navigate(Routes.WALLET) },
                                    starBalance = walletSummary?.balance ?: relayInfo?.stars,
                                    onStarredClick = { navController.navigate(Routes.STARRED) },
                                    onMyCodeClick = { navController.navigate(Routes.MY_CODE) },
                                    onBackupClick = { navController.navigate(Routes.SETTINGS_BACKUP) },
                                    onStorageClick = { navController.navigate(Routes.SETTINGS_STORAGE) },
                                    onProxyClick = { navController.navigate(Routes.SETTINGS_PROXY) },
                                    backupSubtitle = if (backupStatus.on) "On · " + com.talkora.ui.profile.backupSummary(backupStatus) else "Off",
                                    onDismissFeedback = profileVm::clearFeedback,
                                    savedAccountCount = savedAccounts.size.coerceAtLeast(1),
                                    onSwitchAccountClick = { myChannelsVm.load(); showSwitcher = true },
                                    onLoadReferrals = profileVm::loadReferrals,
                                    onClaimReferral = { raw, cb ->
                                        profileVm.claimReferral(raw) { ok, text ->
                                            if (ok) {
                                                walletVm.refresh()
                                                relayVm.refresh()
                                            }
                                            cb(ok, text)
                                        }
                                    },
                                    onLoadPasskeys = profileVm::loadPasskeys,
                                ) }
                                if (showSwitcher) {
                                    com.talkora.ui.profile.SwitchAccountSheet(
                                        accounts = savedAccounts,
                                        canAddMore = canAddMore,
                                        onSwitchTo = switchVm::switchTo,
                                        onAddAccount = switchVm::addAccount,
                                        onDismiss = { showSwitcher = false },
                                        modes = com.talkora.ui.profile.switchModes(relayInfo?.admin == true, myChannels),
                                        onMode = { mode -> openMode(mode) },
                                    )
                                }
                            }
                        }
                    }

                    TalkoraFloatingBottomBar(
                        selectedTab = selectedTab,
                        totalUnread = chatsState.totalUnread,
                        onSelectTab = { selectedTab = it },
                        friendRequests = friendsState.incoming.size,
                        missedCalls = callsState.lastMissedAt > missedSeen,
                        onSearch = { navController.navigate(Routes.SEARCH) },
                        page = if (selectedTab == MainNavTab.SETTINGS) TalkoraTheme.colors.groupedBackground else TalkoraTheme.colors.background,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
        }
        androidx.compose.foundation.layout.Row(Modifier.weight(1f).fillMaxWidth()) {
        if (twoPane) {
            Box(Modifier.width(com.talkora.ui.components.ListPaneWidth).fillMaxHeight()) { homeScreen() }
            androidx.compose.material3.VerticalDivider(color = TalkoraTheme.colors.divider)
        }
        NavHost(
            // A tablet shows the app in a column in the middle, as wide as a big phone.
            modifier = (if (twoPane) Modifier.weight(1f).fillMaxHeight() else Modifier.weight(1f).fillMaxHeight().readableWidth())
                .then(if (barCall != null || groupBar != null) Modifier.consumeWindowInsets(androidx.compose.foundation.layout.WindowInsets.statusBars) else Modifier),
            navController = navController,
            startDestination = Routes.HOME,
            enterTransition = { TalkoraMotion.pushEnter(reducedMotion) },
            exitTransition = { TalkoraMotion.pushExit(reducedMotion) },
            popEnterTransition = { TalkoraMotion.popEnter(reducedMotion) },
            popExitTransition = { TalkoraMotion.popExit(reducedMotion) },
            predictivePopEnterTransition = { _ -> TalkoraMotion.gestureEnter(reducedMotion) },
            predictivePopExitTransition = { _ -> TalkoraMotion.gestureExit(reducedMotion) },
        ) {
            composable(Routes.HOME) {
                // Beside the list, the right side starts empty; on a phone this is the home screen.
                if (twoPane) com.talkora.ui.components.EmptyPane() else homeScreen()
            }

            composable(Routes.ADD_FRIEND) {
                val vm: com.talkora.ui.friends.FriendsViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                state.notice?.let { text ->
                    LaunchedEffect(text) {
                        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show()
                        vm.dismiss()
                    }
                }
                state.error?.let { text ->
                    LaunchedEffect(text) {
                        android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
                        vm.dismiss()
                    }
                }
                com.talkora.ui.friends.AddFriendScreen(
                    state = state,
                    onBack = { navController.popBackStack() },
                    onQuery = vm::onQuery,
                    onAdd = vm::add,
                    onAccept = { vm.answer(it, true) },
                    onOpen = { p ->
                        vm.open(p.id, state.all.orEmpty().firstOrNull { it.user == p.id }?.conversation) { cid ->
                            navController.navigate(Routes.conversation(cid.value)) { popUpTo(Routes.HOME) }
                        }
                    },
                    onScan = { navController.navigate(Routes.SCAN_CODE) },
                )
            }

            composable(Routes.SEARCH) {
                val vm: SearchAndNewChatViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                SearchAndNewChatScreen(
                    title = "Search",
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onQueryChange = vm::onQueryChange,
                    onOpenVault = {
                        AppLockState.chatsOpen.value = true
                        navController.navigate(Routes.LOCKED)
                    },
                    onMessageClick = { cid, mid ->
                        com.talkora.ui.conversation.PendingJump.set(cid.value, mid.value)
                        navController.navigate(Routes.conversation(cid.value)) {
                            popUpTo(Routes.HOME)
                        }
                    },
                    onConversationClick = { cid ->
                        navController.navigate(Routes.conversation(cid.value)) {
                            popUpTo(Routes.HOME)
                        }
                    },
                    onUserClick = { uid ->
                        vm.openChatWith(uid) { cid ->
                            navController.navigate(Routes.conversation(cid.value)) {
                                popUpTo(Routes.HOME)
                            }
                        }
                    },
                    onDismissError = vm::dismissError,
                )
            }

            composable(Routes.NEW_CALL) {
                val vm: SearchAndNewChatViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                val callsVm: CallHistoryViewModel = hiltViewModel()
                val calls by callsVm.uiState.collectAsStateWithLifecycle()
                SearchAndNewChatScreen(
                    title = "New call",
                    uiState = state.copy(error = state.error ?: calls.error),
                    onBack = { navController.popBackStack() },
                    onQueryChange = vm::onQueryChange,
                    onConversationClick = { cid -> navController.navigate(Routes.conversation(cid.value)) },
                    onUserClick = { uid ->
                        vm.openChatWith(uid) { cid -> navController.navigate(Routes.conversation(cid.value)) }
                    },
                    onDismissError = { vm.dismissError(); callsVm.dismissError() },
                    onCall = { user, video -> withCallPermission(video) { callsVm.startCall(user, video) } },
                )
            }

            composable(Routes.MY_CODE) {
                val profileVm: com.talkora.ui.profile.ProfileViewModel = hiltViewModel()
                val me by profileVm.uiState.collectAsStateWithLifecycle()
                val profile = me.me
                if (profile != null) {
                    com.talkora.ui.profile.MyCodeScreen(
                        name = profile.displayName, username = profile.username, photo = profile.photo,
                        cardDesign = profile.cardDesign, cardPublic = profile.cardPublic,
                        onBack = { navController.popBackStack() },
                        onScan = { navController.navigate(Routes.SCAN_CODE) },
                    )
                } else {
                    val colors = TalkoraTheme.colors
                    androidx.compose.foundation.layout.Column(
                        Modifier
                            .fillMaxSize()
                            .background(colors.background)
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp, vertical = 14.dp),
                    ) {
                        com.talkora.ui.profile.SubScreenTopBar(title = "My QR code", onBack = { navController.popBackStack() })
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            com.talkora.ui.components.QrCardSkeleton()
                        }
                    }
                }
            }

            composable(Routes.SCAN_CODE) {
                val profileVm: com.talkora.ui.profile.ProfileViewModel = hiltViewModel()
                val me by profileVm.uiState.collectAsStateWithLifecycle()
                com.talkora.ui.profile.ScanCodeScreen(
                    vm = hiltViewModel(),
                    me = me.me?.username,
                    onBack = { navController.popBackStack() },
                    onOpened = { id -> navController.navigate(Routes.conversation(id.value)) { popUpTo(Routes.HOME) } },
                )
            }

            composable(Routes.STARRED) {
                val vm: StarredViewModel = hiltViewModel()
                val chatsOpen by AppLockState.chatsOpen.collectAsStateWithLifecycle()
                val locksVm: LocksViewModel = hiltViewModel()
                val lockedIds by locksVm.lockedChats.collectAsStateWithLifecycle()
                StarredScreen(
                    vm = vm,
                    lockedChats = if (chatsOpen) emptySet() else lockedIds,
                    onBack = { navController.popBackStack() },
                    onOpen = { navController.navigate(Routes.conversation(it.value)) },
                )
            }

            composable(Routes.LOCKED) {
                LockedChatsScreen(
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onOpen = { navController.navigate(Routes.conversation(it.value)) },
                )
            }

            composable(Routes.REQUESTS) {
                val vm: RequestsViewModel = hiltViewModel()
                val requests by vm.requests.collectAsStateWithLifecycle()
                val error by vm.error.collectAsStateWithLifecycle()
                val friendsVm: com.talkora.ui.friends.FriendsViewModel = hiltViewModel()
                val friendsState by friendsVm.uiState.collectAsStateWithLifecycle()
                RequestsScreen(
                    requests = requests,
                    error = error ?: friendsState.error,
                    friendRequests = friendsState.incoming,
                    busyFriends = friendsState.busy,
                    onAnswerFriend = friendsVm::answer,
                    loading = friendsState.all == null && requests.isEmpty(),
                    onBack = { navController.popBackStack() },
                    onOpen = { navController.navigate(Routes.conversation(it.value)) },
                    onAccept = { id -> vm.accept(id) { navController.navigate(Routes.conversation(id.value)) { popUpTo(Routes.HOME) } } },
                    onDecline = vm::decline,
                    onDismissError = { vm.dismissError(); friendsVm.dismiss() },
                )
            }

            listOf(Routes.APPEARANCE, Routes.CHAT_APPEARANCE).forEach { route ->
                composable(
                    route = route,
                    arguments = if (route == Routes.APPEARANCE) emptyList()
                    else listOf(navArgument("conversationId") { type = NavType.StringType }),
                ) {
                    val vm: AppearanceViewModel = hiltViewModel()
                    val state by vm.uiState.collectAsStateWithLifecycle()
                    AppearanceScreen(
                        uiState = state,
                        onBack = { navController.popBackStack() },
                        onTheme = vm::theme,
                        onBackground = vm::background,
                        onPhoto = vm::photo,
                        onUseDefault = vm::useDefault,
                        onDismissError = vm::dismissError,
                    )
                }
            }

            composable(
                route = Routes.CONVERSATION,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
            ) {
                val vm: ConversationViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                val friendsVm: com.talkora.ui.friends.FriendsViewModel = hiltViewModel()
                val friendsState by friendsVm.uiState.collectAsStateWithLifecycle()
                val peer = state.summary?.otherUser
                // Known only once the list has loaded, so nothing flashes while it does.
                val standing = if (peer == null || friendsState.all == null) null else friendsState.stateOf(peer)
                val lookVm: AppearanceViewModel = hiltViewModel()
                val look by lookVm.uiState.collectAsStateWithLifecycle()
                val textScale by lookVm.textScale.collectAsStateWithLifecycle()
                val safetyVm: com.talkora.ui.conversation.SafetyViewModel = hiltViewModel()
                val safety by safetyVm.state.collectAsStateWithLifecycle()
                LaunchedEffect(peer) { peer?.let(safetyVm::watch) }
                // Opening a chat, from anywhere, takes away my own "unread" mark.
                LaunchedEffect(vm.conversationId) {
                    com.talkora.ui.chats.ChatUnreadMarks.clear(context, myUserId, vm.conversationId.value)
                }
                val relayState by relayVm.state.collectAsStateWithLifecycle()
                // A channel: its page header, loaded again whenever the chat changes (a rename, a new pin, a countdown).
                val channelPageVm: com.talkora.ui.chats.ChannelPageViewModel = hiltViewModel()
                val isChannel = state.summary?.channel != null
                val topEntry by navController.currentBackStackEntryAsState()
                LaunchedEffect(isChannel, state.summary?.pinnedMessage, state.summary?.title, state.summary?.photo, topEntry?.id) {
                    if (isChannel) channelPageVm.load(com.talkora.core.contracts.ConversationId(vm.conversationId.value))
                }
                val channelPage = if (isChannel) channelPageVm.page else null
                var switchingMode by remember { mutableStateOf(false) }
                var receiptFor by rememberSaveable { mutableStateOf<String?>(null) }
                var topupReceiptFor by rememberSaveable { mutableStateOf<String?>(null) }
                var pendingGiftId by rememberSaveable { mutableStateOf<String?>(null) }
                var loadingVideo by remember { mutableStateOf<com.talkora.core.contracts.MediaRef?>(null) }
                var playingVideo by remember { mutableStateOf<Uri?>(null) }
                val relayHooks = if (peer?.isRelay == true) com.talkora.ui.relay.RelayChatHooks(relayInfo, loadingVideo = loadingVideo) { action ->
                    when (action) {
                        is com.talkora.ui.relay.RelayAction.Say -> {
                            if (action.text.startsWith("Watch ad for +", ignoreCase = true)) {
                                val act = com.talkora.ui.ads.findActivity(context)
                                val uid = myUserId
                                if (act != null && uid != null) {
                                    adsVm.watchRewardedAd(act, com.talkora.core.contracts.AdRewardKind.AI, uid) { msg, err ->
                                        val toast = msg ?: err
                                        if (!toast.isNullOrBlank()) Toast.makeText(context, toast, Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    Toast.makeText(context, "Could not open ad right now.", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                vm.sendQuick(action.text)
                            }
                        }
                        com.talkora.ui.relay.RelayAction.StartVerification -> relayVm.startVerification()
                        is com.talkora.ui.relay.RelayAction.UploadReceipt -> { relayVm.dismiss(); receiptFor = action.request }
                        is com.talkora.ui.relay.RelayAction.Cancel -> relayVm.cancel(action.request)
                        is com.talkora.ui.relay.RelayAction.UploadTopupReceipt -> { walletVm.dismissFeedback(); topupReceiptFor = action.topupId }
                        is com.talkora.ui.relay.RelayAction.CancelTopup -> walletVm.cancelTopup(action.topupId)
                        is com.talkora.ui.relay.RelayAction.OpenLink -> runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(action.url)))
                        }.onFailure {
                            Toast.makeText(context, "Couldn't open that link.", Toast.LENGTH_SHORT).show()
                        }
                        is com.talkora.ui.relay.RelayAction.OpenVideo -> {
                            if (loadingVideo != null) return@RelayChatHooks
                            loadingVideo = action.ref
                            vm.downloadMedia(action.ref) { uri, err ->
                                loadingVideo = null
                                if (uri != null) playingVideo = uri
                                else Toast.makeText(context, err ?: "Couldn't load the video.", Toast.LENGTH_LONG).show()
                            }
                        }
                    }
                } else null
                playingVideo?.let { videoUri ->
                    androidx.compose.ui.window.Dialog(
                        onDismissRequest = { playingVideo = null },
                        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                    ) {
                        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                            com.talkora.ui.conversation.VideoPlayer(uri = videoUri, modifier = Modifier.fillMaxSize())
                            androidx.compose.material3.IconButton(
                                onClick = { playingVideo = null },
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .statusBarsPadding()
                                    .padding(12.dp),
                            ) {
                                androidx.compose.material3.Icon(
                                    com.talkora.ui.icons.TalkoraIcons.Close,
                                    contentDescription = "Close video",
                                    tint = androidx.compose.ui.graphics.Color.White,
                                )
                            }
                        }
                    }
                }
                LaunchedEffect(peer) { if (peer?.isRelay == true) relayVm.refresh() }
                if (receiptFor == null && relayState.error != null && peer?.isRelay == true) {
                    LaunchedEffect(relayState.error) {
                        android.widget.Toast.makeText(context, relayState.error, android.widget.Toast.LENGTH_LONG).show()
                        relayVm.dismiss()
                    }
                }
                receiptFor?.let { request ->
                    com.talkora.ui.relay.ReceiptSheet(
                        busy = relayState.busy, error = relayState.error,
                        onDismiss = { receiptFor = null; relayVm.dismiss() },
                        onSubmit = { file, transaction, amount, note ->
                            relayVm.submitReceipt(request, file, transaction, amount, note) { receiptFor = null }
                        },
                    )
                }
                topupReceiptFor?.let { topupId ->
                    com.talkora.ui.relay.ReceiptSheet(
                        busy = walletUiState.busy,
                        error = walletUiState.error,
                        subtitle = "Only the Relay team can see it. Stars are added to your wallet only after our team verifies your payment.",
                        onDismiss = { topupReceiptFor = null; walletVm.dismissFeedback() },
                        onSubmit = { file, transaction, amount, note ->
                            walletVm.submitTopupReceipt(topupId, file, transaction, amount, note) { topupReceiptFor = null }
                        },
                    )
                }
                // Who can get a gift here: the other person in a one-to-one chat, or anyone else in a group.
                // Not in channels, the Relay chat, or a chat with someone blocked.
                val giftRecipients = remember(peer, state.summary?.group, state.groupMembers, state.summary?.title, state.peerProfile) {
                    when {
                        state.summary?.channel != null -> emptyList()
                        state.summary?.group != null -> state.groupMembers
                            .filter { !it.id.isRelay }
                            .map { com.talkora.ui.wallet.GiftRecipient(it.id, it.displayName.ifBlank { "@" + it.username }) }
                        peer != null && !peer.isRelay -> listOf(
                            com.talkora.ui.wallet.GiftRecipient(
                                peer,
                                state.summary?.title?.ifBlank { null } ?: state.peerProfile?.displayName ?: "your friend",
                            ),
                        )
                        else -> emptyList()
                    }
                }
                val canGift = giftRecipients.isNotEmpty() && !state.isBlocked
                LaunchedEffect(state.myUserId) { com.talkora.ui.wallet.GiftChecks.me = state.myUserId?.value }
                if (pendingGiftId != null && canGift) {
                    val inGroup = state.summary?.group != null
                    LaunchedEffect(pendingGiftId) { walletVm.refresh() }
                    com.talkora.ui.wallet.GiftPickerSheet(
                        recipients = giftRecipients,
                        balance = walletSummary?.balance ?: relayInfo?.stars ?: 0L,
                        gifts = walletSummary?.gifts.orEmpty(),
                        initialGiftId = pendingGiftId,
                        busy = walletUiState.busy,
                        securingText = walletUiState.securingText,
                        error = walletUiState.error,
                        onDismiss = { pendingGiftId = null; walletVm.dismissFeedback() },
                        onBuyStars = {
                            pendingGiftId = null
                            walletVm.dismissFeedback()
                            showBuyStarsSheet = true
                        },
                        onConfirmSend = { gift, quantity, recipient ->
                            walletVm.sendGift(recipient.id, gift.id, vm.conversationId, null, quantity) { result ->
                                // Sent: the panel closes and the full-screen scene plays over this same chat.
                                // On failure this never runs, so the panel stays open with its error for a retry.
                                pendingGiftId = null
                                val toId = if (inGroup) recipient.id.value else null
                                val toName = if (inGroup) recipient.name else null
                                val message = com.talkora.ui.wallet.RelayGiftMessage.encode(result, null, toId, toName)
                                vm.sendQuick(message)
                                // The sender sees it full screen in this chat straight away.
                                com.talkora.ui.wallet.RelayGiftMessage.parse(message)?.let { sent ->
                                    com.talkora.ui.wallet.GiftReplay.sent(sent, toName)
                                }
                            }
                        },
                    )
                }
                val livePositions by vm.livePositions.collectAsStateWithLifecycle()
                val liveMine by vm.liveSharing.collectAsStateWithLifecycle()
                ChatTheming(look.look) { androidx.compose.runtime.CompositionLocalProvider(
                    com.talkora.ui.conversation.LocalLive provides com.talkora.ui.conversation.LiveUi(livePositions, liveMine, vm::stopLive),
                ) { ConversationScreen(
                    look = look.look,
                    onAcceptRequest = vm::acceptRequest,
                    onDeclineRequest = { vm.declineRequest { navController.popBackStack() } },
                    onBlockRequest = { vm.blockRequest { navController.popBackStack() } },
                    onOpenTheme = { navController.navigate(Routes.chatAppearance(vm.conversationId.value)) },
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onOpenDetails = {
                        navController.navigate(Routes.conversationDetails(vm.conversationId.value))
                    },
                    onDraftChange = vm::onDraftChange,
                    onSend = vm::sendCurrentDraft,
                    onSendWithEffect = vm::sendWithEffect,
                    onLoadOlder = vm::loadOlder,
                    onMarkRead = vm::markLatestRead,
                    onStartReply = vm::startReply,
                    onStartEdit = vm::startEdit,
                    onCancelReplyOrEdit = vm::cancelReplyOrEdit,
                    onToggleSelect = vm::toggleMessageSelection,
                    onClearSelection = vm::clearSelection,
                    onReact = vm::react,
                    onRetry = vm::retryMessage,
                    onCancelSend = vm::cancelSending,
                    onDeleteForMe = vm::deleteForMe,
                    onDeleteForEveryone = vm::deleteForEveryone,
                    onOpenForward = vm::openForwardSheet,
                    onDismissForward = vm::dismissForwardSheet,
                    onForwardTo = vm::forwardTo,
                    onCreateCaptureUri = vm::createCaptureUri,
                    onSendVideoNote = vm::sendVideoNote,
                    onStageMedia = vm::stageMedia,
                    onStageAll = vm::stageAll,
                    onUnstage = vm::unstage,
                    onDismissPendingMedia = vm::dismissPendingMedia,
                    onSendPendingMedia = vm::sendPendingMedia,
                    onSendMediaNow = vm::sendMediaNow,
                    onSendSticker = vm::sendSticker,
                    onSendGif = vm::sendGif,
                    onReplaceDraft = vm::replaceDraft,
                    onSendContact = vm::sendContact,
                    onSendProfile = vm::sendProfile,
                    onLoadEditHistory = vm::editHistory,
                    onOpenOnce = vm::openOnce,
                    onCloseOnce = vm::closeOnce,
                    onOpenMediaViewer = vm::openMediaViewer,
                    onCloseMediaViewer = vm::closeMediaViewer,
                    onSaveMedia = vm::saveMediaToDevice,
                    onDownloadMedia = vm::downloadMedia,
                    onStartRecording = vm::startVoiceRecording,
                    onStopRecording = vm::stopVoiceRecording,
                    onCancelRecording = vm::cancelVoiceRecording,
                    onPreviewRecorded = vm::previewRecordedVoice,
                    onSendRecorded = vm::sendRecordedVoice,
                    onToggleVoicePlay = vm::toggleVoicePlayback,
                    onSeekVoice = vm::seekVoice,
                    onCycleSpeed = vm::cyclePlaybackSpeed,
                    onStartCall = vm::startCall,
                    liveGroupCall = vm.liveGroupCall.collectAsStateWithLifecycle().value,
                    onJoinGroupCall = vm::joinGroupCall,
                    onToggleMute = vm::toggleMute,
                    onTogglePin = vm::togglePin,
                    onReport = vm::reportUser,
                    onDismissFeedback = vm::clearFeedback,
                    extras = com.talkora.ui.conversation.ConversationExtras(
                        friendKnown = standing != null || (peer != null && friendsState.all != null),
                        friendState = standing,
                        onAddFriend = {
                            peer?.let { id ->
                                if (standing == com.talkora.core.contracts.FriendState.INCOMING) friendsVm.answer(id, true)
                                else friendsVm.add(com.talkora.core.contracts.Profile(id, "", state.summary?.title.orEmpty(), "", null))
                            }
                        },
                        onPauseRecording = vm::pauseVoiceRecording,
                        onResumeRecording = vm::resumeVoiceRecording,
                        onSendVoiceNow = vm::sendVoiceNow,
                        onSetDisappearing = vm::setDisappearing,
                        onLocate = vm::locate,
                        onCancelLocate = vm::cancelLocate,
                        onSendPlace = vm::sendPlace,
                        onCancelPlace = vm::cancelPlace,
                        onSendPoll = vm::sendPoll,
                        onDismissLinkPreview = vm::dismissLinkPreview,
                        onClearChat = { remove ->
                            if (peer?.isRelay == true) {
                                context.getSharedPreferences("asked", android.content.Context.MODE_PRIVATE)
                                    .edit().putBoolean("relayIntroSeen", false).apply()
                            }
                            vm.clearChat(remove) { if (remove) navController.popBackStack() }
                        },
                        textScale = textScale,
                        codeChanged = safety.changed,
                        onVerifyCode = { navController.navigate(Routes.conversationSafety(vm.conversationId.value)) },
                        onCodeSeen = safetyVm::dismissChange,
                        relay = relayHooks,
                        onTranslateMessage = vm::translateMessage,
                        onDismissTranslation = vm::dismissTranslation,
                        // The Gift button opens the gift panel right here on the chat screen, with nothing in between.
                        onOpenGifts = if (canGift) ({
                            walletVm.dismissFeedback()
                            pendingGiftId = ""
                        }) else null,
                        onSendLivePlace = vm::sendLivePlace,
                        channelHeader = channelPage?.let { page ->
                            { scrolled, jumpTo ->
                                var open by rememberSaveable(vm.conversationId.value) { mutableStateOf(true) }
                                LaunchedEffect(scrolled) { if (scrolled) open = false }
                                com.talkora.ui.chats.ChannelHeader(
                                    page = page, expanded = open, onToggle = { open = !open },
                                    onOpenPage = { navController.navigate(Routes.conversationDetails(vm.conversationId.value)) },
                                    onEdit = if (page.info.admin) ({ navController.navigate(Routes.channelEdit(vm.conversationId.value)) }) else null,
                                    onOpenAnnouncement = jumpTo,
                                )
                            }
                        },
                        onSwitchMode = if (channelPage?.info?.admin == true || state.summary?.channel?.admin == true) ({
                            myChannelsVm.load()
                            switchingMode = true
                        }) else null,
                        channelHeld = channelPage?.held == true,
                    ),
                ) } }
                if (switchingMode) {
                    com.talkora.ui.profile.SwitchAccountSheet(
                        accounts = hiltViewModel<com.talkora.ui.profile.AccountSwitchViewModel>().accounts.collectAsStateWithLifecycle().value,
                        canAddMore = false, onSwitchTo = {}, onAddAccount = {},
                        onDismiss = { switchingMode = false },
                        modes = com.talkora.ui.profile.switchModes(relayInfo?.admin == true, myChannels),
                        current = com.talkora.ui.profile.AppMode.Channel(
                            com.talkora.core.contracts.ConversationId(vm.conversationId.value),
                            channelPage?.info?.title ?: state.summary?.title.orEmpty(), channelPage?.info?.followers ?: 0,
                        ),
                        onMode = { mode -> switchingMode = false; openMode(mode) },
                        showAccounts = false,
                    )
                }
            }

            composable(
                route = Routes.CONVERSATION_DETAILS,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
            ) { entry ->
                val cid = entry.arguments?.getString("conversationId")
                val owner = remember(entry) {
                    runCatching { navController.getBackStackEntry(Routes.CONVERSATION) }.getOrNull()
                        ?.takeIf { it.arguments?.getString("conversationId") == cid }
                        ?: entry
                }
                val vm: ConversationViewModel = hiltViewModel(owner)
                val state by vm.uiState.collectAsStateWithLifecycle()
                val detailTools: com.talkora.ui.conversation.ChatToolsViewModel = hiltViewModel()
                val detailLocked by detailTools.locked.collectAsStateWithLifecycle()
                val chatsOpen by AppLockState.chatsOpen.collectAsStateWithLifecycle()
                if (detailLocked && !chatsOpen) {
                    com.talkora.ui.components.LockedCover(
                        "This chat is locked",
                        "Unlock to read it.",
                        onUnlocked = { AppLockState.chatsOpen.value = true },
                    )
                    return@composable
                }
                val safetyVm: com.talkora.ui.conversation.SafetyViewModel = hiltViewModel()
                val safety by safetyVm.state.collectAsStateWithLifecycle()
                LaunchedEffect(state.summary?.otherUser) { state.summary?.otherUser?.let(safetyVm::watch) }
                if (state.summary?.group != null) {
                    val groupVm: com.talkora.ui.chats.GroupInfoViewModel = hiltViewModel()
                    LaunchedEffect(Unit) { groupVm.load(com.talkora.core.contracts.ConversationId(vm.conversationId.value)) }
                    com.talkora.ui.chats.GroupInfoScreen(
                        vm = groupVm,
                        onBack = { navController.popBackStack() },
                        onAddPeople = { navController.navigate(Routes.groupAdd(vm.conversationId.value)) },
                        onOpenChat = { cid -> navController.navigate(Routes.conversation(cid.value)) { popUpTo(Routes.HOME) } },
                        onLeft = { navController.popBackStack() },
                    )
                    return@composable
                }
                if (state.summary?.channel != null) {
                    val channelVm: com.talkora.ui.chats.ChannelInfoViewModel = hiltViewModel()
                    LaunchedEffect(Unit) { channelVm.load(com.talkora.core.contracts.ConversationId(vm.conversationId.value)) }
                    com.talkora.ui.chats.ChannelInfoScreen(
                        vm = channelVm,
                        summary = state.summary,
                        onBack = { navController.popBackStack() },
                        onToggleMute = vm::toggleMute,
                        onOpenTheme = { navController.navigate(Routes.chatAppearance(vm.conversationId.value)) },
                        onUnfollowed = { navController.popBackStack(Routes.HOME, inclusive = false) },
                        balance = walletSummary?.balance,
                        onBuyStars = { navController.navigate(Routes.WALLET) },
                        onPaid = walletVm::refresh,
                    )
                    return@composable
                }
                if (state.summary?.otherUser?.isRelay == true) {
                    val relayState by relayVm.state.collectAsStateWithLifecycle()
                    LaunchedEffect(Unit) { relayVm.refresh() }
                    val openRelayChat = {
                        val prev = navController.previousBackStackEntry
                        if (prev?.destination?.route == Routes.CONVERSATION && prev.arguments?.getString("conversationId") == cid) {
                            navController.popBackStack()
                        } else {
                            navController.navigate(Routes.conversation(vm.conversationId.value)) { launchSingleTop = true }
                        }
                    }
                    com.talkora.ui.relay.RelayDetailsScreen(
                        summary = state.summary, info = relayInfo, busy = relayState.busy,
                        error = relayState.error,
                        onDismissError = relayVm::dismiss,
                        onBack = { navController.popBackStack() },
                        onOpenChat = { openRelayChat() },
                        onGetVerified = { relayVm.startVerification { openRelayChat() } },
                        onAnnouncements = { relayVm.setPushes(announcements = it) },
                        onUpdates = { relayVm.setPushes(updates = it) },
                        onTogglePin = vm::togglePin,
                        onToggleMute = vm::toggleMute,
                        onOpenTheme = { navController.navigate(Routes.chatAppearance(vm.conversationId.value)) },
                        onOpenAdmin = { navController.navigate(Routes.RELAY_ADMIN) },
                    )
                    return@composable
                }
                ConversationDetailsScreen(
                    chatLocked = detailLocked,
                    onToggleLock = {
                        com.talkora.ui.components.unlockWithPhone(context, if (detailLocked) "Unlock this chat" else "Lock this chat") { why ->
                            if (why == null) {
                                detailTools.setLocked(!detailLocked)
                                com.talkora.core.contracts.AppLockState.chatsOpen.value = true
                                android.widget.Toast.makeText(
                                    context, if (detailLocked) "Chat unlocked" else "Chat locked. Find it under Locked chats.", android.widget.Toast.LENGTH_LONG,
                                ).show()
                            } else if (why.isNotBlank()) {
                                android.widget.Toast.makeText(context, why, android.widget.Toast.LENGTH_LONG).show()
                            }
                        }
                    },
                    encryption = safety.takeIf { state.summary?.otherUser != null },
                    onOpenEncryption = { navController.navigate(Routes.conversationSafety(vm.conversationId.value)) },
                    onSetNickname = vm::setNickname,
                    onOpenTheme = { navController.navigate(Routes.chatAppearance(vm.conversationId.value)) },
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onAudioCall = { withCallPermission(false) { vm.startCall(video = false) } },
                    onVideoCall = { withCallPermission(true) { vm.startCall(video = true) } },
                    onTogglePin = vm::togglePin,
                    onToggleMute = vm::toggleMute,
                    onToggleArchive = vm::toggleArchive,
                    onToggleBlock = vm::toggleBlock,
                    onReport = { reason -> vm.reportUser(null, reason) },
                    onOpenMedia = vm::openMediaViewer,
                    onCloseMedia = vm::closeMediaViewer,
                    onSaveMedia = vm::saveMediaToDevice,
                    onDownloadMedia = vm::downloadMedia,
                    onDismissFeedback = vm::clearFeedback,
                )
            }

            composable(
                route = Routes.CONVERSATION_SAFETY,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
            ) { entry ->
                val cid = entry.arguments?.getString("conversationId")
                val owner = remember(entry) {
                    runCatching { navController.getBackStackEntry(Routes.CONVERSATION) }.getOrNull()
                        ?.takeIf { it.arguments?.getString("conversationId") == cid }
                        ?: entry
                }
                val vm: ConversationViewModel = hiltViewModel(owner)
                val state by vm.uiState.collectAsStateWithLifecycle()
                com.talkora.ui.conversation.SafetyScreen(
                    name = state.summary?.title ?: state.peerProfile?.displayName ?: "them",
                    other = state.summary?.otherUser,
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                )
            }

            composable(
                route = Routes.CHANNEL_EDIT,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
            ) { entry ->
                val editVm: com.talkora.ui.chats.ChannelPageViewModel = hiltViewModel()
                val cid = entry.arguments?.getString("conversationId").orEmpty()
                LaunchedEffect(cid) { editVm.load(com.talkora.core.contracts.ConversationId(cid)) }
                com.talkora.ui.chats.EditChannelPageScreen(vm = editVm, onBack = { navController.popBackStack() })
            }

            composable(Routes.CHANNELS) {
                com.talkora.ui.chats.ChannelsScreen(
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onOpenChannel = { cid ->
                        myChannelsVm.open(
                            cid,
                            onOpen = { navController.navigate(Routes.conversation(it.value)) { popUpTo(Routes.HOME) } },
                            onError = { Toast.makeText(context, it, Toast.LENGTH_LONG).show() },
                        )
                    },
                    onApply = { navController.navigate(Routes.CHANNEL_APPLY) },
                    balance = walletSummary?.balance,
                    onBuyStars = { navController.navigate(Routes.WALLET) },
                    onPaid = walletVm::refresh,
                )
            }

            composable(Routes.CHANNEL_APPLY) {
                com.talkora.ui.chats.ChannelApplyScreen(
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onSent = { navController.popBackStack() },
                )
            }

            composable(Routes.NEW_GROUP) {
                com.talkora.ui.chats.NewGroupScreen(
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onCreated = { cid -> navController.navigate(Routes.conversation(cid.value)) { popUpTo(Routes.HOME) } },
                )
            }

            composable(
                route = Routes.GROUP_ADD,
                arguments = listOf(navArgument("conversationId") { type = NavType.StringType }),
            ) { entry ->
                val id = com.talkora.core.contracts.ConversationId(entry.arguments?.getString("conversationId").orEmpty())
                val info: com.talkora.ui.chats.GroupInfoViewModel = hiltViewModel()
                LaunchedEffect(id) { info.load(id) }
                val summary by info.summary.collectAsStateWithLifecycle()
                // Until the group is known, nobody shows as pickable (and then flashes away as already in it).
                if (summary == null) {
                    Box(Modifier.fillMaxSize().background(TalkoraTheme.colors.background).statusBarsPadding()) {
                        com.talkora.ui.components.TalkoraLoadingListSkeleton(rows = 6)
                    }
                } else com.talkora.ui.chats.NewGroupScreen(
                    vm = hiltViewModel(),
                    onBack = { navController.popBackStack() },
                    onCreated = {},
                    adding = id,
                    already = summary?.group?.members.orEmpty().toSet(),
                    price = info.join?.price ?: 0,
                )
            }

            composable(Routes.EDIT_PROFILE) {
                val vm: ProfileViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                // The phone number lives here now, not in Settings.
                val phoneVm: com.talkora.ui.phone.PhoneViewModel = hiltViewModel()
                val phoneState by phoneVm.state.collectAsStateWithLifecycle()
                var phoneSheet by remember { mutableStateOf(false) }
                if (phoneSheet) {
                    com.talkora.ui.phone.AddPhoneSheet(
                        state = phoneState,
                        onSave = { draft, done -> phoneVm.save(draft, done) },
                        onDismiss = { phoneSheet = false; phoneVm.clearError() },
                        onTyping = phoneVm::clearError,
                        onDiscoverable = phoneVm::setDiscoverable,
                        onRemove = phoneVm::remove,
                    )
                }
                EditProfileScreen(
                    phoneNumber = phoneState.mine?.let { com.talkora.core.contracts.Phones.pretty(it.e164) },
                    onPhoneClick = ({ phoneSheet = true }).takeIf { phoneState.available },
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onPickPhoto = vm::setPhoto,
                    onRemovePhoto = vm::removePhoto,
                    onPickCoverPhoto = vm::setCoverPhoto,
                    onRemoveCoverPhoto = vm::removeCoverPhoto,
                    onSave = { username, name, bio, links ->
                        vm.updateProfile(name, bio, username, links) { navController.popBackStack() }
                    },
                    onDismissFeedback = vm::clearFeedback,
                    onSetSong = vm::setProfileSong,
                    onSetNameStyle = vm::setNameStyle,
                )
            }

            composable(Routes.SETTINGS_NOTIFICATIONS) {
                val vm: ProfileViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                NotificationSettingsScreen(
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onUpdateSettings = vm::updateSettings,
                    onDismissFeedback = vm::clearFeedback,
                )
            }

            composable(Routes.SETTINGS_PRIVACY) {
                val vm: ProfileViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                PrivacySettingsScreen(
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onUpdateSettings = vm::updateSettings,
                    onOpenBlockedUsers = { navController.navigate(Routes.SETTINGS_BLOCKED) },
                    lockSettings = { AppLockSection(hiltViewModel<LocksViewModel>()) },
                    onDismissFeedback = vm::clearFeedback,
                )
            }

            composable(Routes.SETTINGS_BLOCKED) {
                val vm: ProfileViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                BlockedUsersScreen(
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onUnblock = vm::unblock,
                    onDismissFeedback = vm::clearFeedback,
                )
            }

            composable(Routes.UPDATES) {
                com.talkora.ui.chats.AppUpdatesScreen(vm = hiltViewModel(), onBack = { navController.popBackStack() })
            }
            composable(Routes.PACKS) {
                com.talkora.ui.packs.PacksScreen(vm = hiltViewModel(), onBack = { navController.popBackStack() })
            }

            composable(Routes.RELAY_ADMIN) {
                val adminVm: com.talkora.ui.relay.RelayAdminViewModel = hiltViewModel()
                LaunchedEffect(Unit) { myChannelsVm.load() }
                com.talkora.ui.relay.AdminModeScreen(
                    vm = adminVm,
                    modes = com.talkora.ui.profile.switchModes(relayInfo?.admin == true, myChannels),
                    accounts = hiltViewModel<com.talkora.ui.profile.AccountSwitchViewModel>().accounts.collectAsStateWithLifecycle().value,
                    onMode = { mode -> openMode(mode) },
                    onBack = { navController.popBackStack() },
                )
            }

            composable(Routes.WALLET) {
                com.talkora.ui.wallet.WalletScreen(
                    vm = walletVm,
                    onBack = { navController.popBackStack() },
                    onOpenRelayChat = { cid ->
                        navController.navigate(Routes.conversation(cid.value)) { launchSingleTop = true }
                    },
                    onOpenVerified = {
                        verifiedDialogBadge = null
                        showVerifiedDialog = true
                        relayVm.refresh()
                        walletVm.refresh()
                    },
                    relayConversationId = relayInfo?.conversation,
                    adsVm = adsVm,
                    myUserId = myUserId,
                )
            }

            composable(Routes.SETTINGS_BACKUP) {
                val vm: com.talkora.ui.profile.BackupViewModel = hiltViewModel()
                val status by vm.status.collectAsStateWithLifecycle()
                val busy by vm.busy.collectAsStateWithLifecycle()
                val note by vm.note.collectAsStateWithLifecycle()
                // The backup page itself always shows how things stand now.
                androidx.compose.runtime.LaunchedEffect(Unit) { vm.refresh(force = true) }
                com.talkora.ui.profile.BackupScreen(
                    status = status,
                    busy = busy,
                    note = note,
                    onBack = { navController.popBackStack() },
                    onTurnOn = vm::turnOn,
                    onChangePin = vm::changePin,
                    onBackUpNow = vm::backUpNow,
                    onTurnOff = vm::turnOff,
                    onClearNote = vm::clearNote,
                    auto = vm.auto.collectAsStateWithLifecycle().value,
                    onSetAuto = vm::setAuto,
                    waiting = vm.waiting.collectAsStateWithLifecycle().value,
                    onRestore = vm::restore,
                )
            }

            composable(Routes.SETTINGS_PERMISSIONS) {
                PermissionsScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_STORAGE) {
                com.talkora.ui.profile.StorageScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_PROXY) {
                com.talkora.ui.profile.ProxyScreen(onBack = { navController.popBackStack() })
            }

            composable(Routes.SETTINGS_SECURITY) {
                val vm: ProfileViewModel = hiltViewModel()
                val state by vm.uiState.collectAsStateWithLifecycle()
                AccountSecurityScreen(
                    uiState = state,
                    onBack = { navController.popBackStack() },
                    onLoadPasskeys = vm::loadPasskeys,
                    onAddPasskey = {
                        vm.addPasskey { optionsJson ->
                            com.talkora.ui.auth.PasskeyManager.createPasskey(context, optionsJson)
                        }
                    },
                    onDeletePasskey = vm::deletePasskey,
                    onLoadDevices = vm::loadDevices,
                    onRevokeDevice = vm::revokeDevice,
                    onRequestPasswordCode = vm::requestPasswordChangeCode,
                    onResendPasswordCode = vm::resendPasswordChangeCode,
                    onConfirmPasswordChange = vm::confirmPasswordChange,
                    onCancelPasswordChange = vm::cancelPasswordChange,
                    onSignOut = vm::signOut,
                    onSignOutEverywhere = vm::signOutEverywhere,
                    onDeleteAccount = vm::deleteAccount,
                    onDismissFeedback = vm::clearFeedback,
                    passwordPersonal = com.talkora.core.contracts.PasswordRules.personalWords(
                        state.me?.displayName,
                        state.me?.username,
                        state.email,
                    ),
                )
            }
        }
        }
        }

      }
      if (showVerifiedDialog) {
          LaunchedEffect(Unit) { walletVm.refresh() }
          com.talkora.ui.relay.RelayVerifiedDialog(
              info = relayInfo,
              aboutBadge = verifiedDialogBadge,
              busy = relayUiState.busy || walletUiState.busy,
              error = walletUiState.error ?: relayUiState.error,
              myUserId = myUserId,
              starBalance = walletSummary?.balance ?: relayInfo?.stars ?: 0L,
              verifiedCosts = walletSummary?.verifiedCosts.orEmpty(),
              securingText = walletUiState.securingText,
              onBuyStars = {
                  showVerifiedDialog = false
                  verifiedDialogBadge = null
                  walletVm.dismissFeedback()
                  showBuyStarsSheet = true
              },
              onDismiss = {
                  showVerifiedDialog = false
                  verifiedDialogBadge = null
                  relayVm.dismiss()
                  walletVm.dismissFeedback()
              },
              onClaimTrial = { relayVm.claimTrial() },
              onStartPaidVerification = { months ->
                  walletVm.buyVerifiedWithStars(months) {
                      relayVm.refresh()
                      Toast.makeText(context, "Relay Verified is now active!", Toast.LENGTH_LONG).show()
                  }
              },
              onOpenAppearance = { navController.navigate(Routes.APPEARANCE) },
              onOpenEditProfile = { navController.navigate(Routes.EDIT_PROFILE) },
              onOpenRelayChat = { openRelayChat() },
          )
      }
      if (showBuyStarsSheet) {
          LaunchedEffect(Unit) { walletVm.refresh() }
          com.talkora.ui.wallet.BuyStarsSheet(
              packs = walletSummary?.packs.orEmpty(),
              busy = walletUiState.busy,
              error = walletUiState.error,
              onDismiss = { showBuyStarsSheet = false; walletVm.dismissFeedback() },
              onSelectPack = { pack ->
                  walletVm.startTopup(pack.id) { cid ->
                      showBuyStarsSheet = false
                      navController.navigate(Routes.conversation(cid.value)) { launchSingleTop = true }
                  }
              },
          )
      }
      upsellPerk?.let { perk ->
          com.talkora.ui.relay.VerifiedPerkUpsellSheet(
              perk = perk,
              info = relayInfo,
              busy = relayUiState.busy,
              onDismiss = { upsellPerk = null },
              onGetVerified = {
                  upsellPerk = null
                  if (relayInfo?.trialEligible == true) {
                      relayVm.claimTrial {
                          verifiedDialogBadge = null
                          showVerifiedDialog = true
                      }
                  } else {
                      verifiedDialogBadge = null
                      showVerifiedDialog = true
                      relayVm.refresh()
                      walletVm.refresh()
                  }
              },
              onSeeAllPerks = {
                  upsellPerk = null
                  verifiedDialogBadge = null
                  showVerifiedDialog = true
              },
          )
      }
      if (officialSheetOpen) {
          com.talkora.ui.relay.OfficialAccountSheet(
              onDismiss = { officialSheetOpen = false },
              onOpenRelayChat = { openRelayChat() },
          )
      }
      // Shared from another app (Files, Gallery and others): pick a chat, and it opens with the share ready to send.
      val incomingShare by com.talkora.ui.share.IncomingShares.pending.collectAsStateWithLifecycle()
      incomingShare?.takeIf { !appLocked }?.let { share ->
          val shareVm: com.talkora.ui.share.ShareTargetsViewModel = hiltViewModel()
          val shareTargets by shareVm.targets.collectAsStateWithLifecycle()
          com.talkora.ui.share.ShareToRelaySheet(
              share = share,
              chats = shareTargets,
              onPick = { id ->
                  com.talkora.ui.share.IncomingShares.pick(id)
                  callMinimized = true
                  groupMinimized = true
                  navController.navigate(Routes.conversation(id.value)) { launchSingleTop = true }
              },
              onDismiss = { com.talkora.ui.share.IncomingShares.cancel() },
          )
      }
      }

        AppLockGate(appLocked, overDialogs = activeCall == null && groupCall == null) {
            // Same fingerprint or PIN, so locked chats are open too.
            AppLockState.locked.value = false
            AppLockState.chatsOpen.value = true
        }

        // Full-screen (or minimized banner) Audio/Video Call Overlay
        AnimatedVisibility(
            visible = activeCall != null,
            enter = TalkoraMotion.modalEnter(reducedMotion),
            exit = TalkoraMotion.modalExit(reducedMotion),
        ) {
            activeCall?.let { call ->
                ActiveCallOverlay(
                    call = call,
                    videoSurfaces = callViewModel.videoSurfaces,
                    minimized = callMinimized,
                    onToggleMinimize = { if (callMinimized) callMinimized = false else context.afterUnlock { callMinimized = true } },
                    onAccept = { accept(call) },
                    onDecline = { callViewModel.decline(call.id) },
                    onEnd = { callViewModel.end(call.id) },
                    onToggleMic = callViewModel::toggleMic,
                    // Turning the camera on may be the first time it is needed.
                    onToggleCamera = { if (call.cameraOn) callViewModel.toggleCamera() else withCallPermission(true) { callViewModel.toggleCamera() } },
                    onSwitchCamera = callViewModel::switchCamera,
                    onCycleAudioRoute = callViewModel::cycleAudioRoute,
                    onTurnIntoVideo = { withCallPermission(true) { callViewModel.turnIntoVideo() } },
                    onSendReaction = callViewModel::sendReaction,
                    onStartScreenShare = callViewModel::startScreenShare,
                    onStopScreenShare = callViewModel::stopScreenShare,
                    onToggleNoiseCancelling = callViewModel::toggleNoiseCancelling,
                )
            }
        }

        // A group voice call, over everything while it is open.
        AnimatedVisibility(
            visible = groupShown,
            enter = TalkoraMotion.modalEnter(reducedMotion),
            exit = TalkoraMotion.modalExit(reducedMotion),
        ) {
            groupCall?.let { call ->
                val selfProfile = shellProfileVm.uiState.collectAsStateWithLifecycle().value.me
                com.talkora.ui.calls.GroupCallOverlay(
                    call = call,
                    myName = selfProfile?.displayName?.ifBlank { selfProfile.username } ?: "You",
                    myPhoto = selfProfile?.photo,
                    onMinimize = { context.afterUnlock { groupMinimized = true } },
                    onJoin = { withCallPermission(false) { groupVm.join(call.id) } },
                    onDecline = { groupVm.decline(call.id) },
                    onLeave = groupVm::leave,
                    onToggleMic = groupVm::toggleMic,
                    onCycleAudioRoute = groupVm::cycleAudioRoute,
                    onToggleNoise = groupVm::toggleNoiseCancelling,
                    video = groupVm.video,
                    onToggleCamera = {
                        if (call.cameraOn) groupVm.setCamera(false) else withCallPermission(true) { groupVm.setCamera(true) }
                    },
                    onSwitchCamera = groupVm::switchCamera,
                )
            }
        }
    }
}
