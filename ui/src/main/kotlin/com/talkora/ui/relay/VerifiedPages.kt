package com.talkora.ui.relay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.launch
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talkora.core.contracts.RelayInfo
import com.talkora.ui.components.TalkoraAvatar
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val VerifiedAccent = Color(0xFF0095F6)
private val VerifiedDateFmt = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.getDefault())

private fun formatMonthlyFee(info: RelayInfo?): String {
    val fee = info?.fee ?: return "Monthly plan"
    val currency = info.currency.ifBlank { "NPR" }
    val amount = if (fee % 1.0 == 0.0) fee.toLong().toString() else fee.toString()
    return "$currency $amount/month"
}

/** Paid Relay Verified plans. Prices match private.relay_plan_fee on the server. */
enum class VerifiedPlan(val months: Int, val label: String, val discountPercent: Int) {
    MONTH(1, "1 month", 0),
    QUARTER(3, "3 months", 15),
    YEAR(12, "1 year", 30);

    /** Total price for the plan; 3 months and 1 year are rounded like the server does. */
    fun price(monthlyFee: Double): Double =
        if (months == 1) monthlyFee else Math.round(monthlyFee * months * (100 - discountPercent) / 100.0).toDouble()
}

private fun money(currency: String, amount: Double): String =
    "$currency ${if (amount % 1.0 == 0.0) amount.toLong().toString() else "%.2f".format(Locale.US, amount)}"

/** One card in the plan carousel: a paid plan, or the free trial someone is on now. */
private sealed interface PlanCard {
    data class Paid(val plan: VerifiedPlan) : PlanCard
    data object Trial : PlanCard
}

/**
 * The plans as a swipeable carousel of rectangular cards, each with its own button.
 * For a Verified person the card of their current plan comes first in view, with a grey "Current plan" button;
 * the others add time (it stacks on the days left) or upgrade to a longer plan.
 */
@Composable
private fun VerifiedPlanCarousel(
    info: RelayInfo?,
    verified: Boolean,
    busy: Boolean,
    onChoose: (VerifiedPlan) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val fee = info?.fee
    val currency = info?.currency?.ifBlank { null } ?: "NPR"
    val current: VerifiedPlan? = if (verified) VerifiedPlan.entries.firstOrNull { it.months == info?.planMonths } else null
    val onTrial = verified && info?.planMonths == null && info?.trialUsed == true
    val cards: List<PlanCard> = buildList {
        if (onTrial) add(PlanCard.Trial)
        VerifiedPlan.entries.forEach { add(PlanCard.Paid(it)) }
    }
    val start = when {
        onTrial -> 0
        current != null -> cards.indexOf(PlanCard.Paid(current))
        else -> 0
    }
    val pager = rememberPagerState(initialPage = start) { cards.size }
    val scope = rememberCoroutineScope()
    Column(modifier = modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        HorizontalPager(
            state = pager,
            contentPadding = PaddingValues(horizontal = 40.dp),
            pageSpacing = 12.dp,
            modifier = Modifier.fillMaxWidth(),
        ) { page ->
            val card = cards[page]
            val plan = (card as? PlanCard.Paid)?.plan
            val isCurrent = card == PlanCard.Trial || (plan != null && plan == current)
            // Cards beside the one in view sit a little smaller and lighter.
            val away = kotlin.math.abs((pager.currentPage - page) + pager.currentPageOffsetFraction).coerceIn(0f, 1f)
            Surface(
                onClick = { scope.launch { pager.animateScrollToPage(page) } },
                shape = RoundedCornerShape(12.dp),
                color = if (isCurrent) VerifiedAccent.copy(alpha = 0.08f) else colors.surfaceElevated,
                border = BorderStroke(if (isCurrent) 1.5.dp else 0.75.dp, if (isCurrent) VerifiedAccent else colors.divider),
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val scale = 1f - 0.06f * away
                        scaleX = scale
                        scaleY = scale
                        alpha = 1f - 0.35f * away
                    },
            ) {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = plan?.label ?: "Free trial",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        when {
                            isCurrent -> PlanTag("Current", VerifiedAccent)
                            plan == VerifiedPlan.YEAR -> PlanTag("Best value", VerifiedAccent)
                            plan != null && plan.discountPercent > 0 -> PlanTag("Save ${plan.discountPercent}%", Color(0xFF10B981))
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Text(
                        text = when {
                            plan == null -> "Free"
                            fee == null -> "—"
                            else -> money(currency, plan.price(fee))
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary,
                    )
                    Text(
                        text = when {
                            plan == null -> "Your first month on us"
                            fee == null -> " "
                            plan.months == 1 -> "Paid once · no auto-charge"
                            else -> "${money(currency, plan.price(fee) / plan.months)}/month · save ${plan.discountPercent}%"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(14.dp))
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(TalkoraIcons.Check, null, tint = VerifiedAccent, modifier = Modifier.size(16.dp))
                        Text(
                            text = when (plan) {
                                null -> "All Verified perks while it lasts"
                                VerifiedPlan.MONTH -> "30 days of every Verified perk"
                                VerifiedPlan.QUARTER -> "90 days of every Verified perk"
                                VerifiedPlan.YEAR -> "365 days of every Verified perk"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textPrimary,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = { if (plan != null && !isCurrent) onChoose(plan) },
                        enabled = !busy && !isCurrent,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = VerifiedAccent,
                            contentColor = Color.White,
                            disabledContainerColor = if (isCurrent) colors.surfaceSubtle else VerifiedAccent.copy(alpha = 0.5f),
                            disabledContentColor = if (isCurrent) colors.textSecondary else Color.White.copy(alpha = 0.8f),
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                    ) {
                        Text(
                            text = when {
                                isCurrent -> "Current plan"
                                plan == null -> ""
                                !verified -> "Get ${plan.label}"
                                onTrial || (current != null && plan.months > current.months) -> "Upgrade to ${plan.label}"
                                else -> "Add ${plan.label}"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier.padding(top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            cards.indices.forEach { index ->
                val on = index == pager.currentPage
                Box(
                    Modifier
                        .height(6.dp)
                        .width(if (on) 18.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (on) VerifiedAccent else colors.divider),
                )
            }
        }
    }
}

@Composable
private fun PlanTag(text: String, tint: Color) {
    Surface(shape = CircleShape, color = tint.copy(alpha = 0.16f)) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = tint,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private fun formatDate(instant: Instant?): String? =
    instant?.atZone(ZoneId.systemDefault())?.toLocalDate()?.format(VerifiedDateFmt)

private data class PerkGroup(
    val title: String,
    val badgeColor: Color,
    val icon: ImageVector,
    val items: List<Pair<ImageVector, VerifiedPerk>>,
)

private val perkGroups = listOf(
    PerkGroup(
        title = "Profile & Identity",
        badgeColor = Color(0xFF0095F6),
        icon = TalkoraIcons.PersonCircle,
        items = listOf(
            TalkoraIcons.PersonCircle to VerifiedPerk.GLOW_RING,
            TalkoraIcons.Edit to VerifiedPerk.LONGER_BIO,
            TalkoraIcons.Refresh to VerifiedPerk.FASTER_USERNAME,
        ),
    ),
    PerkGroup(
        title = "Chats & Customization",
        badgeColor = Color(0xFF8B5CF6),
        icon = TalkoraIcons.Image,
        items = listOf(
            TalkoraIcons.Image to VerifiedPerk.EXCLUSIVE_THEMES,
            TalkoraIcons.Camera to VerifiedPerk.CUSTOM_WALLPAPERS,
            TalkoraIcons.Sticker to VerifiedPerk.CUSTOM_REACTIONS,
            TalkoraIcons.Star to VerifiedPerk.MESSAGE_EFFECTS,
            TalkoraIcons.Settings to VerifiedPerk.CUSTOM_APP_ICON,
            TalkoraIcons.PinFilled to VerifiedPerk.PIN_MORE_CHATS,
        ),
    ),
    PerkGroup(
        title = "Stories & Notes",
        badgeColor = Color(0xFF10B981),
        icon = TalkoraIcons.Star,
        items = listOf(
            TalkoraIcons.Video to VerifiedPerk.LONGER_STORIES,
            TalkoraIcons.Edit to VerifiedPerk.EXTENDED_NOTES,
            TalkoraIcons.Search to VerifiedPerk.STORY_VIEWER_SEARCH,
            TalkoraIcons.Refresh to VerifiedPerk.STORY_INSIGHTS,
        ),
    ),
    PerkGroup(
        title = "Power Tools & Support",
        badgeColor = Color(0xFFF59E0B),
        icon = TalkoraIcons.Shield,
        items = listOf(
            TalkoraIcons.ChatBubbleActive to VerifiedPerk.UNLIMITED_AI,
            TalkoraIcons.Image to VerifiedPerk.HD_MEDIA_DEFAULT,
            TalkoraIcons.Clock to VerifiedPerk.UNLIMITED_SCHEDULED,
            TalkoraIcons.Check to VerifiedPerk.PRIORITY_SUPPORT,
        ),
    ),
)

/**
 * Full-screen Relay Verified hub opened when tapping any Verified badge or "Relay Verified" in Settings:
 * - Unverified viewers see the Meta One–inspired showcase with grouped perk cards and "Try free for 1 month" / "Get Verified".
 * - Verified viewers see the dedicated "You're Verified" page with expiry countdown, Renew (+1 month), and live perk controls.
 */
@Composable
fun RelayVerifiedDialog(
    info: RelayInfo?,
    aboutBadge: BadgeTap?,
    busy: Boolean,
    error: String?,
    myUserId: String?,
    onDismiss: () -> Unit,
    onClaimTrial: () -> Unit,
    onStartPaidVerification: (months: Int) -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenEditProfile: () -> Unit,
    onOpenRelayChat: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        if (info?.verified == true) {
            YouAreVerifiedPage(
                info = info,
                aboutBadge = aboutBadge,
                busy = busy,
                error = error,
                myUserId = myUserId,
                onDismiss = onDismiss,
                onRenew = onStartPaidVerification,
                onOpenAppearance = onOpenAppearance,
                onOpenEditProfile = onOpenEditProfile,
                onOpenRelayChat = onOpenRelayChat,
            )
        } else {
            UnverifiedShowcasePage(
                info = info,
                aboutBadge = aboutBadge,
                busy = busy,
                error = error,
                onDismiss = onDismiss,
                onClaimTrial = onClaimTrial,
                onStartPaidVerification = onStartPaidVerification,
            )
        }
    }
}

@Composable
private fun UnverifiedShowcasePage(
    info: RelayInfo?,
    aboutBadge: BadgeTap?,
    busy: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onClaimTrial: () -> Unit,
    onStartPaidVerification: (months: Int) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val trialEligible = info?.trialEligible == true
    val feeLabel = formatMonthlyFee(info)
    var expandedPerk by remember { mutableStateOf<VerifiedPerk?>(null) }
    val currency = info?.currency?.ifBlank { null } ?: "NPR"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        // Subtle atmospheric glow at the top (Meta One aesthetic)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            VerifiedAccent.copy(alpha = if (colors.isDark) 0.24f else 0.14f),
                            Color(0xFF8B5CF6).copy(alpha = if (colors.isDark) 0.10f else 0.05f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // Top bar with circular close button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceElevated.copy(alpha = 0.85f),
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                if (trialEligible) {
                    Surface(
                        shape = CircleShape,
                        color = VerifiedAccent.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, VerifiedAccent.copy(alpha = 0.45f)),
                    ) {
                        Text(
                            text = "1 month free",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = VerifiedAccent,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // "About this verified account" card when opened from a friend's badge
                if (aboutBadge != null && !aboutBadge.isMe && !aboutBadge.official) {
                    AboutVerifiedAccountBanner(aboutBadge)
                    Spacer(Modifier.height(18.dp))
                }

                // Hero title: Relay Verified
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = buildAnnotatedString {
                            withStyle(SpanStyle(color = colors.textPrimary, fontWeight = FontWeight.Bold)) {
                                append("Relay ")
                            }
                            withStyle(SpanStyle(color = VerifiedAccent, fontWeight = FontWeight.Bold)) {
                                append("Verified")
                            }
                        },
                        fontSize = 30.sp,
                        letterSpacing = (-0.5).sp,
                    )
                    VerifiedMark(size = 26.dp)
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Express yourself in new ways.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary.copy(alpha = 0.9f),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = if (trialEligible) "Free for 1 month · Then from $feeLabel" else "From $feeLabel · 1 month, 3 months or 1 year",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.destructiveSoft,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = error,
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.destructive,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }

                Spacer(Modifier.height(20.dp))

                // Meta One–style grouped perk cards
                perkGroups.forEach { group ->
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceElevated,
                        border = BorderStroke(0.75.dp, colors.divider),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(vertical = 4.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(26.dp)
                                        .clip(CircleShape)
                                        .background(group.badgeColor.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(group.icon, null, tint = group.badgeColor, modifier = Modifier.size(15.dp))
                                }
                                Text(
                                    text = group.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                )
                            }
                            HorizontalDivider(color = colors.divider.copy(alpha = 0.7f))
                            group.items.forEachIndexed { idx, (icon, perk) ->
                                val isExpanded = expandedPerk == perk
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedPerk = if (isExpanded) null else perk }
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        Icon(icon, null, tint = colors.textPrimary.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = perk.title,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Medium,
                                                color = colors.textPrimary,
                                            )
                                            Text(
                                                text = perk.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textSecondary,
                                            )
                                        }
                                        Icon(
                                            imageVector = TalkoraIcons.ChevronRight,
                                            contentDescription = null,
                                            tint = colors.textSecondary,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    }
                                    AnimatedVisibility(visible = isExpanded) {
                                        Text(
                                            text = perk.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSecondary,
                                            modifier = Modifier.padding(start = 34.dp, top = 6.dp),
                                        )
                                    }
                                }
                                if (idx < group.items.lastIndex) {
                                    HorizontalDivider(
                                        color = colors.divider.copy(alpha = 0.45f),
                                        modifier = Modifier.padding(start = 50.dp),
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                }

                Spacer(Modifier.height(8.dp))
            }

            // Sticky bottom CTA bar (Meta One style)
            Surface(
                color = colors.background,
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    HorizontalDivider(color = colors.divider.copy(alpha = 0.6f), modifier = Modifier.padding(bottom = 10.dp))
                    if (trialEligible) {
                        Text(
                            text = "Try Relay Verified free for 1 full month — no payment required today. " +
                                "Afterwards, pick 1 month, 3 months or 1 year and pay in Relay chat.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSecondary,
                            textAlign = TextAlign.Center,
                        )
                    } else {
                        VerifiedPlanCarousel(info = info, verified = false, busy = busy, onChoose = { onStartPaidVerification(it.months) })
                    }
                    Spacer(Modifier.height(10.dp))
                    if (trialEligible) Button(
                        onClick = onClaimTrial,
                        enabled = !busy,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = VerifiedAccent, contentColor = Color.White),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(50.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
                        } else {
                            Text(
                                text = when {
                                    trialEligible -> "Try free for 1 month"
                                    else -> "Get Verified"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = if (trialEligible) "No auto-charge · Instant activation" else "One-time payment in Relay chat · No auto-charge",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun YouAreVerifiedPage(
    info: RelayInfo,
    aboutBadge: BadgeTap?,
    busy: Boolean,
    error: String?,
    myUserId: String?,
    onDismiss: () -> Unit,
    onRenew: (months: Int) -> Unit,
    onOpenAppearance: () -> Unit,
    onOpenEditProfile: () -> Unit,
    onOpenRelayChat: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val hdDefault by VerifiedPrefs.hdDefault.collectAsStateWithLifecycle()
    val quickReactions by VerifiedPrefs.quickReactions.collectAsStateWithLifecycle()
    val currentIcon by VerifiedPrefs.appIcon.collectAsStateWithLifecycle()
    var editingReactions by remember { mutableStateOf(false) }
    var showingMentions by remember { mutableStateOf(false) }
    var choosingRing by remember { mutableStateOf(false) }

    val daysLeft = remember(info.verifiedUntil) {
        info.verifiedUntil?.let { until ->
            Duration.between(Instant.now(), until).toDays().coerceAtLeast(0L)
        }
    }
    val progressFraction = remember(daysLeft) {
        daysLeft?.let { (it.toFloat() / 30f).coerceIn(0.03f, 1f) } ?: 1f
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            VerifiedAccent.copy(alpha = if (colors.isDark) 0.28f else 0.16f),
                            Color(0xFF10B981).copy(alpha = if (colors.isDark) 0.10f else 0.05f),
                            Color.Transparent,
                        ),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = colors.surfaceElevated.copy(alpha = 0.85f),
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(TalkoraIcons.Close, contentDescription = "Close", tint = colors.textPrimary, modifier = Modifier.size(18.dp))
                    }
                }
                Spacer(Modifier.weight(1f))
                Surface(
                    shape = CircleShape,
                    color = Color(0xFF10B981).copy(alpha = 0.16f),
                ) {
                    Text(
                        text = "Active",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF10B981),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (aboutBadge != null && !aboutBadge.isMe && !aboutBadge.official) {
                    AboutVerifiedAccountBanner(aboutBadge)
                    Spacer(Modifier.height(16.dp))
                }

                VerifiedMark(size = 56.dp)
                Spacer(Modifier.height(12.dp))
                Text(
                    text = "You're Verified",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "All Relay Verified perks are unlocked on your account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )

                if (error != null) {
                    Spacer(Modifier.height(12.dp))
                    Surface(shape = RoundedCornerShape(14.dp), color = colors.destructiveSoft, modifier = Modifier.fillMaxWidth()) {
                        Text(error, style = MaterialTheme.typography.bodySmall, color = colors.destructive, modifier = Modifier.padding(12.dp))
                    }
                }

                Spacer(Modifier.height(18.dp))

                // Membership status + Renew card
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        daysLeft == null -> "Relay Verified"
                                        daysLeft == 0L -> "Ends today"
                                        daysLeft == 1L -> "1 day remaining"
                                        else -> "$daysLeft days remaining"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textPrimary,
                                )
                                formatDate(info.verifiedUntil)?.let { endDate ->
                                    Text(
                                        text = "Active until $endDate",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSecondary,
                                    )
                                }
                            }
                        }
                        if (daysLeft != null) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { progressFraction },
                                color = VerifiedAccent,
                                trackColor = colors.surfaceSubtle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(CircleShape),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))

                // Current plan and the others, each with its own button. Extra time stacks on the days left.
                Text(
                    text = "Your plan",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = "Swipe to see other plans. Extra time adds on top of your remaining days.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 10.dp),
                )
                VerifiedPlanCarousel(info = info, verified = true, busy = busy, onChoose = { onRenew(it.months) })

                Spacer(Modifier.height(18.dp))

                // Interactive Verified Perks Controls
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Text(
                            text = "Your Verified Controls",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )

                        // 1. Custom App Icon selector
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("App icon", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                RelayAppIcon.entries.forEach { icon ->
                                    val selected = currentIcon == icon
                                    Column(
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .clickable { VerifiedPrefs.setAppIcon(context, icon) }
                                            .padding(vertical = 4.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(44.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(icon.previewColor)
                                                .then(
                                                    if (selected) Modifier.border(2.5.dp, VerifiedAccent, RoundedCornerShape(12.dp))
                                                    else Modifier,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text("R", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                        }
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            text = icon.label,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) VerifiedAccent else colors.textSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))

                        // 2. HD Media Auto-Default toggle
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("HD media by default", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                                Text("Always send photos & videos in HD", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                            }
                            Switch(
                                checked = hdDefault,
                                onCheckedChange = { VerifiedPrefs.setHdDefault(context, myUserId, it) },
                                colors = SwitchDefaults.colors(checkedTrackColor = VerifiedAccent, checkedThumbColor = Color.White),
                            )
                        }

                        HorizontalDivider(color = colors.divider.copy(alpha = 0.6f))

                        // 3. Custom Quick Reactions
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { editingReactions = true }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Quick reactions", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
                                Text(quickReactions.joinToString("  "), fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp))
                            }
                            Text("Edit", style = MaterialTheme.typography.labelLarge, color = VerifiedAccent, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Quick shortcuts to unlocked perks
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        PerkActionRow("Profile ring colour", "Choose the glow around your photo", TalkoraIcons.Edit, onClick = {
                            choosingRing = true
                        })
                        PerkActionRow("Your mentions", "Friends who @mentioned you in chats and stories", TalkoraIcons.Refresh, onClick = {
                            showingMentions = true
                        })
                        PerkActionRow("Exclusive themes & photo wallpapers", "Customize your chats", TalkoraIcons.Image, onClick = {
                            onDismiss()
                            onOpenAppearance()
                        })
                        HorizontalDivider(color = colors.divider.copy(alpha = 0.5f), modifier = Modifier.padding(start = 52.dp))
                        PerkActionRow("300-char bio & 3-day username changes", "Edit your profile", TalkoraIcons.Edit, onClick = {
                            onDismiss()
                            onOpenEditProfile()
                        })
                        HorizontalDivider(color = colors.divider.copy(alpha = 0.5f), modifier = Modifier.padding(start = 52.dp))
                        PerkActionRow("Priority Relay support", "Message the Relay team", TalkoraIcons.Shield, onClick = {
                            onDismiss()
                            onOpenRelayChat()
                        })
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Full unlocked checklist
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = colors.surfaceElevated,
                    border = BorderStroke(0.75.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Also included with your pass",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        listOf(
                            VerifiedPerk.PIN_MORE_CHATS,
                            VerifiedPerk.LONGER_STORIES,
                            VerifiedPerk.EXTENDED_NOTES,
                            VerifiedPerk.STORY_VIEWER_SEARCH,
                            VerifiedPerk.UNLIMITED_SCHEDULED,
                        ).forEach { perk ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(TalkoraIcons.Check, null, tint = Color(0xFF10B981), modifier = Modifier.size(16.dp))
                                Column {
                                    Text(perk.title, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, fontWeight = FontWeight.Medium)
                                    Text(perk.subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showingMentions) {
        MentionsSheet(onDismiss = { showingMentions = false })
    }
    if (choosingRing) {
        RingColorSheet(onDismiss = { choosingRing = false })
    }
    if (editingReactions) {
        QuickReactionEditorDialog(
            initial = quickReactions,
            onDismiss = { editingReactions = false },
            onSave = { updated ->
                VerifiedPrefs.setQuickReactions(context, myUserId, updated)
                editingReactions = false
            },
        )
    }
}

@Composable
private fun AboutVerifiedAccountBanner(tap: BadgeTap) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = colors.surfaceElevated,
        border = BorderStroke(1.dp, VerifiedAccent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TalkoraAvatar(name = tap.name.ifBlank { "Verified" }, photo = tap.photo, size = 44.dp)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = tap.name.ifBlank { "Verified account" },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    VerifiedMark(size = 15.dp)
                }
                Text(
                    text = buildString {
                        if (!tap.username.isNullOrBlank()) append("@${tap.username} · ")
                        append("Verified on Relay")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
        }
    }
}

@Composable
private fun PerkActionRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(icon, null, tint = VerifiedAccent, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = colors.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Icon(TalkoraIcons.ChevronRight, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
    }
}

/** Bottom warning sheet shown whenever an unverified user taps a Verified-only perk. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VerifiedPerkUpsellSheet(
    perk: VerifiedPerk,
    info: RelayInfo?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onGetVerified: () -> Unit,
    onSeeAllPerks: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val trialEligible = info?.trialEligible == true
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp)
                .padding(bottom = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            VerifiedMark(size = 44.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = perk.title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = perk.detail,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = onGetVerified,
                enabled = !busy,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = VerifiedAccent, contentColor = Color.White),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                if (busy) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Text(
                        text = if (trialEligible) "Try free for 1 month" else "Get Verified",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            TextButton(onClick = onSeeAllPerks) {
                Text(
                    text = "See all Verified perks",
                    color = VerifiedAccent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** Shown when tapping Relay's gold Official account rosette. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OfficialAccountSheet(
    onDismiss: () -> Unit,
    onOpenRelayChat: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OfficialMark(size = 48.dp)
            Spacer(Modifier.height(12.dp))
            Text(
                text = "Official Relay Account",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "This gold badge identifies the authentic Relay account for app announcements, verification, and direct support from the Relay team.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(18.dp))
            Button(
                onClick = {
                    onDismiss()
                    onOpenRelayChat()
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Text("Open Relay chat", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickReactionEditorDialog(
    initial: List<String>,
    onDismiss: () -> Unit,
    onSave: (List<String>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    var slots by remember(initial) { mutableStateOf(initial.take(6).ifEmpty { VerifiedPrefs.defaultReactions }) }
    var activeSlot by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = { Text("Customize quick reactions", color = colors.textPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = "Tap a slot, then pick an emoji below.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    slots.forEachIndexed { index, emoji ->
                        val selected = index == activeSlot
                        Surface(
                            onClick = { activeSlot = index },
                            shape = CircleShape,
                            color = if (selected) VerifiedAccent.copy(alpha = 0.18f) else colors.surfaceSubtle,
                            border = if (selected) BorderStroke(1.5.dp, VerifiedAccent) else null,
                            modifier = Modifier.size(42.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 20.sp) }
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VerifiedPrefs.reactionPalette.forEach { emoji ->
                        Surface(
                            onClick = {
                                val next = slots.toMutableList()
                                next[activeSlot] = emoji
                                slots = next
                                activeSlot = (activeSlot + 1) % 6
                            },
                            shape = CircleShape,
                            color = colors.surfaceSubtle,
                            modifier = Modifier.size(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 19.sp) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(slots) }) {
                Text("Save", color = VerifiedAccent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = { slots = VerifiedPrefs.defaultReactions }) {
                Text("Reset", color = colors.textSecondary)
            }
        },
    )
}
