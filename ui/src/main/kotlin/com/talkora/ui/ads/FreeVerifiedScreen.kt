package com.talkora.ui.ads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.AdRewardKind
import com.talkora.core.contracts.AdStatus
import com.talkora.ui.components.GroupedCardShape
import com.talkora.ui.components.GroupedPage
import com.talkora.ui.components.KitInfoRow
import com.talkora.ui.components.SettingsRow
import com.talkora.ui.components.SettingsSectionCard
import com.talkora.ui.components.SkeletonBox
import com.talkora.ui.components.SoftCircleIconButton
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.relay.VerifiedAccent
import com.talkora.ui.relay.VerifiedMark
import com.talkora.ui.theme.TalkoraTheme
import java.util.Locale

private val Earned = Color(0xFF10B981)

/** Settings → Free Verified: the ads watched so far, the button for the next one, and the invite as another way. */
@Composable
fun FreeVerifiedScreen(
    onBack: () -> Unit,
    onOpenVerified: () -> Unit,
    onInvite: () -> Unit,
    adsVm: AdsViewModel? = null,
    myUserId: String? = null,
) {
    val colors = TalkoraTheme.colors
    val verified = LocalVerified.current
    val context = LocalContext.current
    val adStatus = adsVm?.status?.collectAsStateWithLifecycle()?.value ?: LocalAds.current.status
    val rewardUi = adsVm?.rewardUi?.collectAsStateWithLifecycle()?.value ?: RewardedAdUiState()
    val loadStates = adsVm?.loadStates?.collectAsStateWithLifecycle()?.value ?: emptyMap()
    val loadState = loadStates[AdRewardKind.VERIFIED] ?: RewardedLoadState.IDLE

    LaunchedEffect(Unit) {
        adsVm?.refresh()
        adsVm?.preloadForUser()
    }

    val adsEnabled = adStatus.settings.adsEnabled && adStatus.settings.rewardedVerifiedEnabled
    val isOffline = rewardUi.offline || loadState == RewardedLoadState.OFFLINE
    val isLoadingAd = rewardUi.busy || loadState == RewardedLoadState.LOADING
    val noAd = rewardUi.noAdAvailable || loadState == RewardedLoadState.NO_AD
    val verifiedUntil = adStatus.verifiedUntil ?: verified.info?.verifiedUntil
    val verifiedUntilText = remember(verifiedUntil, verified.isVerified) {
        when {
            verifiedUntil != null -> {
                val fmt = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
                "Until ${fmt.format(verifiedUntil.atZone(java.time.ZoneId.systemDefault()))}"
            }
            verified.isVerified -> "Active"
            else -> "Not active"
        }
    }

    GroupedPage {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Box(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)) {
                SubScreenTopBar(title = "Free Verified", onBack = onBack, trailing = {
                    Box(contentAlignment = Alignment.Center) {
                        SoftCircleIconButton(
                            icon = TalkoraIcons.Refresh,
                            contentDescription = "Refresh",
                            onClick = { if (!rewardUi.refreshing) adsVm?.refresh() },
                        )
                        if (rewardUi.refreshing) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(44.dp))
                        }
                    }
                })
            }

            if (!adStatus.loaded && rewardUi.refreshing) {
                FreeVerifiedSkeleton(Modifier.fillMaxSize())
                return@Column
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                item(key = "hero") {
                    FreeVerifiedHeroCard(
                        status = adStatus,
                        adsEnabled = adsEnabled,
                        isOffline = isOffline,
                        isLoadingAd = isLoadingAd,
                        isVerifying = rewardUi.verifying,
                        noAd = noAd,
                        onWatchAd = {
                            val act = findActivity(context)
                            val uid = myUserId ?: verified.myUserId
                            if (act != null && !uid.isNullOrBlank()) {
                                adsVm?.watchRewardedAd(act, AdRewardKind.VERIFIED, uid)
                            }
                        },
                        onRetry = {
                            adsVm?.dismissFeedback()
                            adsVm?.refresh()
                        },
                    )
                }

                if (rewardUi.error != null) {
                    item(key = "err") {
                        TalkoraErrorBanner(
                            message = rewardUi.error,
                            onDismiss = { adsVm?.dismissFeedback() },
                        )
                    }
                }
                if (rewardUi.message != null) {
                    item(key = "notice") {
                        Surface(
                            onClick = { adsVm?.dismissFeedback() },
                            shape = GroupedCardShape,
                            color = colors.accentSoft,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = rewardUi.message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.accent,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                }

                item(key = "details") {
                    SettingsSectionCard(title = "Status") {
                        KitInfoRow(
                            "Progress",
                            "${adStatus.adsDone} of ${adStatus.adsNeeded} ads watched",
                            bold = true,
                        )
                        KitInfoRow(
                            "Ads left today",
                            "${adStatus.adsLeftToday} of ${adStatus.settings.dailyVerifiedAdCap}",
                        )
                        KitInfoRow(
                            "Reward",
                            "${adStatus.verifiedDays} days of Verified",
                        )
                        KitInfoRow(
                            "Verified ends",
                            verifiedUntilText,
                            valueColor = if (verifiedUntil != null || verified.isVerified) Earned else colors.textSecondary,
                            showDivider = false,
                        )
                    }
                }

                item(key = "invite") {
                    SettingsSectionCard(title = "Another way") {
                        SettingsRow(
                            icon = TalkoraIcons.PersonAdd,
                            title = "Invite a friend",
                            subtitle = "When they join with your link, you both get 3 days of Verified.",
                            onClick = onInvite,
                        )
                    }
                }

                item(key = "perks_link") {
                    SettingsSectionCard {
                        SettingsRow(
                            icon = TalkoraIcons.Verified,
                            title = "See Relay Verified perks",
                            value = if (verified.isVerified) "Active" else null,
                            onClick = onOpenVerified,
                            tone = VerifiedAccent,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FreeVerifiedHeroCard(
    status: AdStatus,
    adsEnabled: Boolean,
    isOffline: Boolean,
    isLoadingAd: Boolean,
    isVerifying: Boolean,
    noAd: Boolean,
    onWatchAd: () -> Unit,
    onRetry: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val needed = status.adsNeeded.coerceAtLeast(1)
    val done = status.adsDone.coerceIn(0, needed)
    val fraction = (done.toFloat() / needed.toFloat()).coerceIn(0f, 1f)

    Surface(
        shape = GroupedCardShape,
        color = colors.groupedCard,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                VerifiedMark(size = 32.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Get Relay Verified free",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "Watch $needed short ads to get ${status.verifiedDays} days of Verified.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "$done of $needed ads watched",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = "${status.adsLeftToday} left today",
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(CircleShape)
                        .background(colors.surfaceBorder),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(colors.accent, Earned))),
                    )
                }
            }

            when {
                isOffline -> {
                    Text(
                        text = "You're offline. Connect to the internet to watch ads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    OutlinedButton(
                        onClick = onRetry,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Retry", fontWeight = FontWeight.SemiBold)
                    }
                }
                !status.loaded -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("Loading progress…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                }
                !adsEnabled -> {
                    Text(
                        text = "Ads aren't available yet. You can still get days by inviting a friend.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                status.adsLeftToday <= 0 -> {
                    Button(
                        onClick = {},
                        enabled = false,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Daily limit reached — come back tomorrow", fontWeight = FontWeight.Medium)
                    }
                }
                noAd && !isLoadingAd -> {
                    Text(
                        text = "No ad is available right now.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                    Button(
                        onClick = onWatchAd,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Try again", fontWeight = FontWeight.SemiBold)
                    }
                }
                else -> {
                    Button(
                        onClick = onWatchAd,
                        enabled = !isLoadingAd,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (isLoadingAd) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.onAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (isVerifying) "Verifying reward…" else "Loading ad…",
                                fontWeight = FontWeight.SemiBold,
                            )
                        } else {
                            Text("Watch ad", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FreeVerifiedSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SkeletonBox(Modifier.fillMaxWidth().height(210.dp), shape = RoundedCornerShape(26.dp))
        SkeletonBox(Modifier.fillMaxWidth().height(150.dp), shape = RoundedCornerShape(20.dp))
    }
}
