package com.talkora.ui.relay

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.core.contracts.RelayInfo
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant

/** Where someone stands with Relay Verified, read from their account. */
internal enum class VerifiedStanding {
    /** On the free month. */
    TRIAL,

    /** On a paid 1, 3 or 12 month plan. */
    PAID,

    /** Not Verified (never, or the plan ended), or a badge the Relay team granted. */
    NONE,
}

internal fun verifiedStanding(info: RelayInfo?): VerifiedStanding = when {
    info?.verified != true -> VerifiedStanding.NONE
    VerifiedPlan.entries.any { it.months == info.planMonths } -> VerifiedStanding.PAID
    info.planMonths == null && info.trialUsed -> VerifiedStanding.TRIAL
    else -> VerifiedStanding.NONE
}

private fun currentPlan(info: RelayInfo?): VerifiedPlan? =
    if (verifiedStanding(info) == VerifiedStanding.PAID) VerifiedPlan.entries.first { it.months == info?.planMonths } else null

/** The button on the days-left card: Subscribe, or Upgrade on a paid plan (Extend when there's nothing longer). */
internal fun planButtonLabel(info: RelayInfo?): String {
    val current = currentPlan(info) ?: return "Subscribe"
    return if (VerifiedPlan.entries.any { it.months > current.months }) "Upgrade" else "Extend"
}

internal enum class PlanAction { SUBSCRIBE, UPGRADE, ADD_TIME, CURRENT }

internal data class PlanOption(val plan: VerifiedPlan, val action: PlanAction)

/** Every plan and what choosing it does. A paid plan shows as current, never as an upgrade to itself. */
internal fun planOptions(info: RelayInfo?): List<PlanOption> {
    val current = currentPlan(info)
    return VerifiedPlan.entries.map { plan ->
        PlanOption(
            plan = plan,
            action = when {
                current == null -> PlanAction.SUBSCRIBE
                plan == current -> PlanAction.CURRENT
                plan.months > current.months -> PlanAction.UPGRADE
                else -> PlanAction.ADD_TIME
            },
        )
    }
}

/** The plan picked when the sheet opens: the next upgrade, else the best-value year, else the first one on offer. */
internal fun defaultPlan(options: List<PlanOption>): VerifiedPlan? =
    options.firstOrNull { it.action == PlanAction.UPGRADE }?.plan
        ?: options.firstOrNull { it.action == PlanAction.SUBSCRIBE && it.plan == VerifiedPlan.YEAR }?.plan
        ?: options.firstOrNull { it.action != PlanAction.CURRENT }?.plan

internal fun ctaLabel(option: PlanOption): String = when (option.action) {
    PlanAction.SUBSCRIBE -> "Subscribe · ${option.plan.label}"
    PlanAction.UPGRADE -> "Upgrade to ${option.plan.label}"
    PlanAction.ADD_TIME -> "Add ${option.plan.label}"
    PlanAction.CURRENT -> "Current plan"
}

private fun VerifiedPlan.days(): Int = when (this) {
    VerifiedPlan.MONTH -> 30
    VerifiedPlan.QUARTER -> 90
    VerifiedPlan.YEAR -> 365
}

private fun VerifiedPlan.period(): String = when (this) {
    VerifiedPlan.MONTH -> "/month"
    VerifiedPlan.QUARTER -> "/3 months"
    VerifiedPlan.YEAR -> "/year"
}

private val SaveGreen = Color(0xFF10B981)

/**
 * Picking a Relay Verified plan, from the bottom of the Verified page. Plan cards follow the pricing-card look
 * (glowing border on the chosen one, "What you will get" list, pill button) in Relay's own colours.
 * Choosing calls [onChoose], the existing paid flow: it opens the Relay chat with the payment details.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VerifiedPlanSheet(
    info: RelayInfo?,
    busy: Boolean,
    error: String?,
    starBalance: Long = info?.stars ?: 0L,
    verifiedCosts: Map<Int, Long> = emptyMap(),
    securingText: String? = null,
    onBuyStars: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onChoose: (months: Int) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val standing = verifiedStanding(info)
    val options = remember(info?.verified, info?.planMonths, info?.trialUsed) { planOptions(info) }
    val isExtendingTopPlan = standing == VerifiedStanding.PAID && options.none { it.action == PlanAction.UPGRADE }
    var selected by rememberSaveable(options) { mutableStateOf(defaultPlan(options)) }
    val chosen = options.firstOrNull { it.plan == selected }
    fun starsFor(plan: VerifiedPlan): Long =
        verifiedCosts[plan.months] ?: when (plan) {
            VerifiedPlan.MONTH -> 100L
            VerifiedPlan.QUARTER -> 250L
            VerifiedPlan.YEAR -> 850L
        }
    val chosenStars = chosen?.let { starsFor(it.plan) } ?: 0L
    val canAfford = starBalance >= chosenStars
    val deficit = (chosenStars - starBalance).coerceAtLeast(0L)
    val daysLeft = info?.verifiedUntil?.let { Duration.between(Instant.now(), it).toDays().coerceAtLeast(0L) }
    val isBusy by rememberUpdatedState(busy)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !isBusy },
    )
    val scope = rememberCoroutineScope()
    val close: () -> Unit = {
        if (!isBusy) {
            scope.launch { sheetState.hide() }.invokeOnCompletion { if (!sheetState.isVisible) onDismiss() }
        }
    }

    val listState = rememberScrollState()
    val density = LocalDensity.current
    ModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        sheetState = sheetState,
        // The sheet is about as tall as the screen. Letting the plan list's scroll also drag the sheet made
        // it bounce up and down on every swipe down; only the handle and header close it now.
        sheetGesturesEnabled = false,
        containerColor = colors.groupedBackground,
        scrimColor = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.32f),
        shape = RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
        dragHandle = null,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            // Pull the handle or the header down to close.
            Column(
                Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var pulled = 0f
                        detectVerticalDragGestures(
                            onDragStart = { pulled = 0f },
                            onDragEnd = { if (pulled > with(density) { 72.dp.toPx() }) close() },
                        ) { change, dragAmount ->
                            change.consume()
                            pulled = (pulled + dragAmount).coerceAtLeast(0f)
                        }
                    },
            ) {
            BottomSheetDefaults.DragHandle(color = colors.divider, modifier = Modifier.align(Alignment.CenterHorizontally))
            // The kit's sheet bar: glass close, the title centred, the Star balance in a glass pill.
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(44.dp)) {
                com.talkora.ui.components.SoftCircleIconButton(
                    icon = TalkoraIcons.Close, contentDescription = "Close", onClick = close, enabled = !busy,
                    modifier = Modifier.align(Alignment.CenterStart),
                )
                Text(
                    text = when {
                        standing != VerifiedStanding.PAID -> "Choose your plan"
                        options.any { it.action == PlanAction.UPGRADE } -> "Upgrade your plan"
                        else -> "Add more time"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.textPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
                Surface(
                    onClick = { if (!busy) onBuyStars?.invoke() },
                    shape = CircleShape,
                    color = colors.glass,
                    border = androidx.compose.foundation.BorderStroke(0.5.dp, colors.glassBorder),
                    modifier = Modifier.align(Alignment.CenterEnd).height(44.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("★", fontSize = 15.sp, color = Color(0xFFF59E0B))
                        Text("$starBalance", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = colors.textPrimary)
                    }
                }
            }
            Text(
                text = when (standing) {
                    VerifiedStanding.TRIAL -> "Keep your badge after the free month. The plan adds on top of your trial days."
                    VerifiedStanding.PAID -> daysLeft?.let { "Extra time adds on top of your $it days left." }
                        ?: "Extra time adds on top of your current plan."
                    VerifiedStanding.NONE -> "Every plan unlocks all Relay Verified perks."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 10.dp),
            )
            }

            if (error != null) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.destructiveSoft,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                        .padding(top = 12.dp),
                ) {
                    Text(error, style = MaterialTheme.typography.bodySmall, color = colors.destructive, modifier = Modifier.padding(12.dp))
                }
            }

            Box(Modifier.weight(1f, fill = false)) {
                // No stretch overscroll: at the top or bottom the list simply stops.
                CompositionLocalProvider(LocalOverscrollFactory provides null) {
                    com.talkora.ui.components.GroupedPage {
                    Column(
                        modifier = Modifier
                            .verticalScroll(listState)
                            .padding(horizontal = 16.dp)
                            .padding(top = 18.dp, bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(22.dp),
                    ) {
                        com.talkora.ui.components.SettingsSectionCard(title = "Plans") {
                            options.forEachIndexed { i, option ->
                                PlanOptionCard(
                                    option = option,
                                    selected = option.plan == selected,
                                    stars = starsFor(option.plan),
                                    enabled = !busy,
                                    allowExtendCurrent = isExtendingTopPlan,
                                    showDivider = i < options.lastIndex,
                                    onSelect = { selected = option.plan },
                                )
                            }
                        }
                        chosen?.takeIf { it.action != PlanAction.CURRENT || isExtendingTopPlan }?.let { option ->
                            com.talkora.ui.components.SettingsSectionCard(title = "What you get") {
                                val first = if (option.action == PlanAction.ADD_TIME || (option.action == PlanAction.CURRENT && isExtendingTopPlan)) {
                                    "${option.plan.days()} more days on top of your plan"
                                } else {
                                    "${option.plan.days()} days of every Verified perk"
                                }
                                val perks = listOf(
                                    first,
                                    "Blue badge and your own profile ring colour",
                                    "Unlimited Relay AI",
                                    "Gradient name styles",
                                    "Exclusive chat themes, app icons and Verified-only packs",
                                    "Your own notification sounds",
                                    "Edit messages for 1 hour, HD photos and videos by default",
                                )
                                perks.forEachIndexed { i, perk -> CheckLine(perk, showDivider = i < perks.lastIndex) }
                            }
                        }
                    }
                    }
                }
                // While more plans sit below, fade them out above the button instead of cutting them off under it.
                if (listState.canScrollForward) {
                    Box(
                        Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(36.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, colors.groupedBackground))),
                    )
                }
            }
            if (listState.canScrollForward) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.divider.copy(alpha = 0.6f)))
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp)
                    .padding(top = 12.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val actionable = chosen != null && (chosen.action != PlanAction.CURRENT || isExtendingTopPlan)
                if (actionable && !canAfford && onBuyStars != null) {
                    com.talkora.ui.components.KitPillButton(
                        text = "Buy Stars · Need $deficit ★ more",
                        onClick = onBuyStars,
                        enabled = !busy,
                        container = Color(0xFFF59E0B),
                        content = Color(0xFF1A1200),
                    )
                } else {
                    com.talkora.ui.components.KitPillButton(
                        text = if (busy) securingText ?: "Working…" else chosen?.let {
                            when {
                                it.action == PlanAction.CURRENT && isExtendingTopPlan -> "Add ${it.plan.label} · $chosenStars ★"
                                it.action == PlanAction.CURRENT -> ctaLabel(it)
                                else -> "${ctaLabel(it)} · $chosenStars ★"
                            }
                        } ?: "Choose a plan",
                        onClick = { chosen?.let { onChoose(it.plan.months) } },
                        enabled = !busy && actionable && canAfford,
                        loading = busy && securingText == null,
                        container = VerifiedAccent,
                        content = Color.White,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Paid instantly with Relay Stars · No screenshot needed · No auto-charge",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSecondary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** One plan as a row of the kit's list: the round tick, the plan and its tag, the monthly line, and the price. */
@Composable
private fun PlanOptionCard(
    option: PlanOption,
    selected: Boolean,
    stars: Long,
    enabled: Boolean,
    allowExtendCurrent: Boolean,
    showDivider: Boolean,
    onSelect: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val plan = option.plan
    val isCurrent = option.action == PlanAction.CURRENT
    val canSelect = !isCurrent || allowExtendCurrent
    val line = colors.surfaceBorder
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = if (canSelect) 1f else 0.6f }
            .selectable(selected = selected, enabled = enabled && canSelect, role = Role.RadioButton, onClick = onSelect)
            .then(if (showDivider) Modifier.drawBehind {
                drawLine(line, Offset(56.dp.toPx(), size.height), Offset(size.width, size.height), 0.5.dp.toPx())
            } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.talkora.ui.components.IosCheck(selected)
        Spacer(Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(plan.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                when {
                    isCurrent -> com.talkora.ui.components.KitTag("Current plan", SaveGreen)
                    plan == VerifiedPlan.YEAR -> com.talkora.ui.components.KitTag("Best value", VerifiedAccent)
                    plan.discountPercent > 0 -> com.talkora.ui.components.KitTag("Save ${plan.discountPercent}%", SaveGreen)
                }
            }
            Text(
                text = when {
                    plan.months == 1 -> "Instant with Stars · no auto-charge"
                    else -> "${stars / plan.months} ★ a month"
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                "$stars ★",
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) VerifiedAccent else colors.textPrimary,
            )
            Text(plan.period().removePrefix("/"), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
        }
    }
}

@Composable
private fun CheckLine(text: String, showDivider: Boolean) {
    val colors = TalkoraTheme.colors
    val line = colors.surfaceBorder
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (showDivider) Modifier.drawBehind {
                drawLine(line, Offset(52.dp.toPx(), size.height), Offset(size.width, size.height), 0.5.dp.toPx())
            } else Modifier)
            .padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Icon(TalkoraIcons.Check, contentDescription = null, tint = VerifiedAccent, modifier = Modifier.size(22.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
    }
}

/** "What you will get" between two thin lines that fade in towards a small dot. */
@Composable
private fun WhatYouGetDivider() {
    val colors = TalkoraTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GlowLine(towardsEnd = true, modifier = Modifier.weight(1f))
        Text(
            text = "WHAT YOU WILL GET",
            style = MaterialTheme.typography.labelSmall,
            letterSpacing = 2.sp,
            color = colors.textSecondary,
        )
        GlowLine(towardsEnd = false, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun GlowLine(towardsEnd: Boolean, modifier: Modifier = Modifier) {
    Canvas(modifier.height(6.dp)) {
        val y = size.height / 2f
        val faded = VerifiedAccent.copy(alpha = 0f)
        val strong = VerifiedAccent.copy(alpha = 0.7f)
        drawLine(
            brush = Brush.horizontalGradient(if (towardsEnd) listOf(faded, strong) else listOf(strong, faded)),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = 1.dp.toPx(),
        )
        val dotX = if (towardsEnd) size.width - 8.dp.toPx() else 8.dp.toPx()
        drawCircle(VerifiedAccent, radius = 2.dp.toPx(), center = Offset(dotX, y))
    }
}
