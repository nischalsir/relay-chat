package com.talkora.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme

@Composable
fun TalkoraEmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        // A white circle on the grey kit pages, a soft one on plain pages; the icon in the accent, as in the kit.
        Box(
            modifier = Modifier
                .size(72.dp)
                .clip(CircleShape)
                .background(if (LocalGroupedPage.current) colors.groupedCard else colors.accentSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(32.dp),
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.height(20.dp))
            PrimaryPillButton(
                text = actionLabel,
                onClick = onAction,
                modifier = Modifier.width(200.dp),
            )
        }
    }
}

@Composable
fun TalkoraErrorBanner(
    message: String,
    onDismiss: (() -> Unit)? = null,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    Surface(
        shape = RoundedCornerShape(16.dp),
        // Solid, so a chat wallpaper or list behind it never shows through the words.
        color = colors.destructiveSoft.compositeOver(colors.surfaceElevated),
        border = androidx.compose.foundation.BorderStroke(1.dp, colors.destructive.copy(alpha = 0.18f)),
        shadowElevation = 2.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp).heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = TalkoraIcons.AlertCircle,
                contentDescription = null,
                tint = colors.destructive,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = colors.destructive,
                modifier = Modifier.weight(1f),
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text("Retry", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            } else if (onDismiss != null) {
                TextButton(onClick = onDismiss) {
                    Text("OK", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

/** Smooth diagonal shimmer brush that adapts to light/dark theme (or forced dark sheets). */
@Composable
fun rememberShimmerBrush(darkSurface: Boolean = false): Brush {
    val colors = TalkoraTheme.colors
    val isDark = darkSurface || colors.background.luminance() < 0.35f
    val base = if (darkSurface) {
        Color(0xFF23262E)
    } else if (isDark) {
        colors.surfaceSubtle
    } else {
        colors.surfaceSubtle
    }
    val highlight = if (darkSurface) {
        Color(0xFF343946)
    } else if (isDark) {
        colors.surfaceElevated.copy(alpha = 0.95f)
    } else {
        colors.background.copy(alpha = 0.85f)
    }
    val transition = rememberInfiniteTransition(label = "shimmer")
    val translate by transition.animateFloat(
        initialValue = -350f,
        targetValue = 1150f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1150, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerTranslate",
    )
    return Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = Offset(translate, 0f),
        end = Offset(translate + 380f, 220f),
    )
}

@Composable
fun SkeletonBox(
    modifier: Modifier,
    shape: Shape = RoundedCornerShape(8.dp),
    brush: Brush = rememberShimmerBrush(),
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(brush),
    )
}

/** Chat / Call list skeleton with optional horizontal Notes tray strip and trailing icon placeholders. */
@Composable
fun TalkoraLoadingListSkeleton(
    rows: Int = 7,
    modifier: Modifier = Modifier,
    includeNotes: Boolean = false,
    trailingIcon: Boolean = false,
) {
    val brush = rememberShimmerBrush()
    val nameWidths = listOf(0.46f, 0.38f, 0.56f, 0.42f, 0.50f, 0.36f, 0.48f)
    val subWidths = listOf(0.74f, 0.62f, 0.80f, 0.58f, 0.72f, 0.66f, 0.70f)

    Column(modifier = modifier.fillMaxWidth()) {
        if (includeNotes) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                repeat(5) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        SkeletonBox(Modifier.width(56.dp).height(20.dp), RoundedCornerShape(10.dp), brush)
                        Spacer(Modifier.height(4.dp))
                        SkeletonBox(Modifier.size(58.dp), CircleShape, brush)
                        Spacer(Modifier.height(6.dp))
                        SkeletonBox(Modifier.width(44.dp).height(10.dp), RoundedCornerShape(5.dp), brush)
                    }
                }
            }
        }
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            repeat(rows) { i ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeletonBox(Modifier.size(52.dp), CircleShape, brush)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SkeletonBox(
                                Modifier.fillMaxWidth(nameWidths[i % nameWidths.size]).height(14.dp),
                                RoundedCornerShape(7.dp),
                                brush,
                            )
                            Spacer(Modifier.weight(1f))
                            if (!trailingIcon) {
                                SkeletonBox(Modifier.width(34.dp).height(10.dp), RoundedCornerShape(5.dp), brush)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        SkeletonBox(
                            Modifier.fillMaxWidth(subWidths[i % subWidths.size]).height(12.dp),
                            RoundedCornerShape(6.dp),
                            brush,
                        )
                    }
                    if (trailingIcon) {
                        Spacer(Modifier.width(12.dp))
                        SkeletonBox(Modifier.size(34.dp), CircleShape, brush)
                    }
                }
            }
        }
    }
}

/** Realistic alternating incoming/outgoing chat message bubble skeleton for ConversationScreen. */
@Composable
fun ChatThreadSkeleton(
    modifier: Modifier = Modifier,
    bubbleCount: Int = 7,
) {
    val brush = rememberShimmerBrush()
    val widths = listOf(0.62f, 0.48f, 0.72f, 0.40f, 0.66f, 0.54f, 0.58f)
    val heights = listOf(46.dp, 38.dp, 62.dp, 38.dp, 52.dp, 42.dp, 48.dp)

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 14.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
    ) {
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            SkeletonBox(Modifier.width(74.dp).height(22.dp), RoundedCornerShape(11.dp), brush)
        }
        repeat(bubbleCount) { i ->
            val outgoing = i % 3 == 1 || i % 4 == 3
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (outgoing) Arrangement.End else Arrangement.Start,
                verticalAlignment = Alignment.Bottom,
            ) {
                if (!outgoing) {
                    SkeletonBox(Modifier.size(28.dp), CircleShape, brush)
                    Spacer(Modifier.width(8.dp))
                }
                SkeletonBox(
                    modifier = Modifier
                        .fillMaxWidth(widths[i % widths.size])
                        .height(heights[i % heights.size]),
                    shape = RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (outgoing) 18.dp else 6.dp,
                        bottomEnd = if (outgoing) 6.dp else 18.dp,
                    ),
                    brush = brush,
                )
            }
        }
    }
}

/** Friends / Friend Requests skeleton with filter pills and realistic row or request-card layout. */
@Composable
fun FriendsListSkeleton(
    modifier: Modifier = Modifier,
    requestsStyle: Boolean = false,
    rows: Int = 5,
) {
    val brush = rememberShimmerBrush()
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        // Filter pills row
        Row(
            modifier = Modifier.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SkeletonBox(Modifier.width(76.dp).height(32.dp), CircleShape, brush)
            SkeletonBox(Modifier.width(88.dp).height(32.dp), CircleShape, brush)
        }
        Spacer(Modifier.height(6.dp))
        SkeletonBox(Modifier.width(96.dp).height(12.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(10.dp))
        repeat(rows) { i ->
            if (requestsStyle) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    SkeletonBox(Modifier.size(68.dp), CircleShape, brush)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            SkeletonBox(Modifier.fillMaxWidth(0.52f).height(15.dp), RoundedCornerShape(7.dp), brush)
                            Spacer(Modifier.weight(1f))
                            SkeletonBox(Modifier.width(30.dp).height(11.dp), RoundedCornerShape(5.dp), brush)
                        }
                        Spacer(Modifier.height(7.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.42f).height(12.dp), RoundedCornerShape(6.dp), brush)
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SkeletonBox(Modifier.weight(1f).height(36.dp), RoundedCornerShape(10.dp), brush)
                            SkeletonBox(Modifier.weight(1f).height(36.dp), RoundedCornerShape(10.dp), brush)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeletonBox(Modifier.size(48.dp), CircleShape, brush)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonBox(Modifier.fillMaxWidth(if (i % 2 == 0) 0.48f else 0.38f).height(14.dp), RoundedCornerShape(7.dp), brush)
                        Spacer(Modifier.height(7.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.32f).height(11.dp), RoundedCornerShape(5.dp), brush)
                    }
                    SkeletonBox(Modifier.width(72.dp).height(32.dp), CircleShape, brush)
                }
            }
        }
    }
}

/** Cover photo + overlapping avatar + identity + quick tiles + settings rows skeleton (Profile & Friend Details). */
@Composable
fun ProfileDetailsSkeleton(modifier: Modifier = Modifier) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            SkeletonBox(Modifier.fillMaxWidth().height(210.dp), RoundedCornerShape(0.dp), brush)
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 136.dp)
                    .size(102.dp)
                    .clip(CircleShape)
                    .background(TalkoraTheme.colors.background)
                    .padding(4.dp),
            ) {
                SkeletonBox(Modifier.fillMaxSize(), CircleShape, brush)
            }
        }
        Spacer(Modifier.height(14.dp))
        SkeletonBox(Modifier.width(148.dp).height(20.dp), RoundedCornerShape(10.dp), brush)
        Spacer(Modifier.height(8.dp))
        SkeletonBox(Modifier.width(96.dp).height(13.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(10.dp))
        SkeletonBox(Modifier.width(210.dp).height(13.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(22.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(4) {
                SkeletonBox(Modifier.weight(1f).height(64.dp), RoundedCornerShape(16.dp), brush)
            }
        }
        Spacer(Modifier.height(24.dp))
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            repeat(5) { i ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBox(Modifier.size(28.dp), CircleShape, brush)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        SkeletonBox(Modifier.fillMaxWidth(if (i % 2 == 0) 0.50f else 0.40f).height(14.dp), RoundedCornerShape(7.dp), brush)
                        Spacer(Modifier.height(6.dp))
                        SkeletonBox(Modifier.fillMaxWidth(0.72f).height(11.dp), RoundedCornerShape(5.dp), brush)
                    }
                }
            }
        }
    }
}

/** Compact inline shimmer for username/bio/links on Friend Details while profile refreshes on first load. */
@Composable
fun InlineProfileIdentitySkeleton(modifier: Modifier = Modifier) {
    val brush = rememberShimmerBrush()
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(6.dp))
        SkeletonBox(Modifier.width(92.dp).height(13.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(10.dp))
        SkeletonBox(Modifier.width(180.dp).height(12.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SkeletonBox(Modifier.width(92.dp).height(30.dp), CircleShape, brush)
            SkeletonBox(Modifier.width(84.dp).height(30.dp), CircleShape, brush)
        }
    }
}

/** Compact row skeleton for Search, Mentions, Starred, Viewers, Close Friends, and Music Picker. */
@Composable
fun SearchResultsSkeleton(
    rows: Int = 5,
    modifier: Modifier = Modifier,
    avatarSize: androidx.compose.ui.unit.Dp = 46.dp,
    roundedSquareAvatar: Boolean = false,
    darkSurface: Boolean = false,
) {
    val brush = rememberShimmerBrush(darkSurface = darkSurface)
    val avatarShape = if (roundedSquareAvatar) RoundedCornerShape(8.dp) else CircleShape
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        repeat(rows) { i ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeletonBox(Modifier.size(avatarSize), avatarShape, brush)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SkeletonBox(Modifier.fillMaxWidth(if (i % 2 == 0) 0.56f else 0.42f).height(14.dp), RoundedCornerShape(7.dp), brush)
                    Spacer(Modifier.height(7.dp))
                    SkeletonBox(Modifier.fillMaxWidth(if (i % 2 == 0) 0.36f else 0.48f).height(12.dp), RoundedCornerShape(6.dp), brush)
                }
            }
        }
    }
}

/** Grid skeleton for GIF / Sticker / Meme / Media panels. */
@Composable
fun MediaGridSkeleton(
    columns: Int = 2,
    rows: Int = 3,
    modifier: Modifier = Modifier,
) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        repeat(rows) { r ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(columns) { c ->
                    SkeletonBox(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(if ((r + c) % 2 == 0) 1.25f else 0.95f),
                        shape = RoundedCornerShape(12.dp),
                        brush = brush,
                    )
                }
            }
        }
    }
}

/** QR & Verification card skeleton for My QR Code and Encryption Safety Number pages. */
@Composable
fun QrCardSkeleton(modifier: Modifier = Modifier) {
    val brush = rememberShimmerBrush()
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SkeletonBox(Modifier.size(216.dp), RoundedCornerShape(20.dp), brush)
        Spacer(Modifier.height(20.dp))
        SkeletonBox(Modifier.width(170.dp).height(15.dp), RoundedCornerShape(7.dp), brush)
        Spacer(Modifier.height(10.dp))
        SkeletonBox(Modifier.width(230.dp).height(13.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(8.dp))
        SkeletonBox(Modifier.width(200.dp).height(13.dp), RoundedCornerShape(6.dp), brush)
        Spacer(Modifier.height(24.dp))
        SkeletonBox(Modifier.fillMaxWidth().height(48.dp), CircleShape, brush)
    }
}

@Composable
fun PermissionRationaleDialog(
    icon: ImageVector,
    title: String,
    message: String,
    confirmLabel: String = "Allow",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        icon = {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(24.dp),
                )
            }
        },
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
            )
        },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmLabel, color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Not now", color = colors.textSecondary)
            }
        },
    )
}
