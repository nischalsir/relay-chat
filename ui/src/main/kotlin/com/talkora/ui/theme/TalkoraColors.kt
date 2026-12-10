package com.talkora.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Exact design tokens extracted from the Talkora visual reference (d7ee638f3450a9afe694e41c333ec3cc.webp),
 * paired with a faithful dark-mode companion palette.
 */
@Immutable
data class TalkoraColors(
    val background: Color,
    val surfaceSubtle: Color,
    val surfaceElevated: Color,
    val surfaceFloatingNav: Color,
    val surfaceBorder: Color,
    val accent: Color,
    val accentSoft: Color,
    val onAccent: Color,
    val online: Color,
    val destructive: Color,
    val destructiveSoft: Color,
    val warning: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val bubbleIncoming: Color,
    val bubbleIncomingText: Color,
    val bubbleIncomingTime: Color,
    val bubbleOutgoing: Color,
    val bubbleOutgoingText: Color,
    val bubbleOutgoingMeta: Color,
    val dashedBorder: Color,
    val divider: Color,
    /** The grey page under grouped cards (settings, info pages). */
    val groupedBackground: Color,
    /** A card on [groupedBackground]. */
    val groupedCard: Color,
    /** A switch that is on. */
    val toggleOn: Color,
    /** The kit's liquid-glass fill for floating buttons, bars and tabs. */
    val glass: Color,
    /** The hairline edge of a glass piece. */
    val glassBorder: Color,
    /** The selected segment inside a glass bar. */
    val glassSelection: Color,
    val isDark: Boolean,
)

val TalkoraLightColors = TalkoraColors(
    background = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF4F5F7),
    surfaceElevated = Color(0xFFFFFFFF),
    surfaceFloatingNav = Color(0xF5F4F5F7),
    surfaceBorder = Color(0xFFEAECEF),
    accent = Color(0xFF006EE6),
    accentSoft = Color(0x1A006EE6),
    onAccent = Color(0xFFFFFFFF),
    online = Color(0xFF15803D),
    destructive = Color(0xFFD92D20),
    destructiveSoft = Color(0x1AD92D20),
    warning = Color(0xFFF59E0B),
    textPrimary = Color(0xFF111318),
    textSecondary = Color(0xFF4B5563),
    textMuted = Color(0xFF667080),
    bubbleIncoming = Color(0xFFF4F5F7),
    bubbleIncomingText = Color(0xFF141619),
    bubbleIncomingTime = Color(0xFF5F6877),
    bubbleOutgoing = Color(0xFF0072EB),
    bubbleOutgoingText = Color(0xFFFFFFFF),
    bubbleOutgoingMeta = Color(0xF2FFFFFF),
    dashedBorder = Color(0xFFB8BDC7),
    divider = Color(0xFFF0F1F4),
    groupedBackground = Color(0xFFF2F2F7),
    groupedCard = Color(0xFFFFFFFF),
    toggleOn = Color(0xFF34C759),
    glass = Color(0xF2F7F7F7),
    glassBorder = Color(0x14000000),
    glassSelection = Color(0xFFE6E6E9),
    isDark = false,
)

val TalkoraDarkColors = TalkoraColors(
    background = Color(0xFF0D0F12),
    surfaceSubtle = Color(0xFF1A1D23),
    surfaceElevated = Color(0xFF232730),
    surfaceFloatingNav = Color(0xF21A1D23),
    surfaceBorder = Color(0xFF2C313C),
    accent = Color(0xFF0A84FF),
    accentSoft = Color(0x260A84FF),
    onAccent = Color(0xFFFFFFFF),
    online = Color(0xFF30D158),
    destructive = Color(0xFFFF453A),
    destructiveSoft = Color(0x26FF453A),
    warning = Color(0xFFFFB340),
    textPrimary = Color(0xFFF5F6F8),
    textSecondary = Color(0xFFB4BAC5),
    textMuted = Color(0xFF949CAA),
    bubbleIncoming = Color(0xFF1A1D23),
    bubbleIncomingText = Color(0xFFF5F6F8),
    bubbleIncomingTime = Color(0xFFA3AAB6),
    bubbleOutgoing = Color(0xFF0A84FF),
    bubbleOutgoingText = Color(0xFFFFFFFF),
    bubbleOutgoingMeta = Color(0xF2FFFFFF),
    dashedBorder = Color(0xFF4B5563),
    divider = Color(0xFF1F232B),
    groupedBackground = Color(0xFF0D0F12),
    groupedCard = Color(0xFF1C1F26),
    toggleOn = Color(0xFF30D158),
    glass = Color(0xF0202329),
    glassBorder = Color(0x1AFFFFFF),
    glassSelection = Color(0x24FFFFFF),
    isDark = true,
)
