package com.talkora.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalTalkoraColors = staticCompositionLocalOf { TalkoraLightColors }

object TalkoraTheme {
    val colors: TalkoraColors
        @Composable
        @ReadOnlyComposable
        get() = LocalTalkoraColors.current
}

@Composable
fun TalkoraTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) TalkoraDarkColors else TalkoraLightColors
    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            secondary = colors.surfaceSubtle,
            onSecondary = colors.textPrimary,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.background,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceSubtle,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.surfaceBorder,
            error = colors.destructive,
            onError = colors.onAccent,
        )
    } else {
        lightColorScheme(
            primary = colors.accent,
            onPrimary = colors.onAccent,
            secondary = colors.surfaceSubtle,
            onSecondary = colors.textPrimary,
            background = colors.background,
            onBackground = colors.textPrimary,
            surface = colors.background,
            onSurface = colors.textPrimary,
            surfaceVariant = colors.surfaceSubtle,
            onSurfaceVariant = colors.textSecondary,
            outline = colors.surfaceBorder,
            error = colors.destructive,
            onError = colors.onAccent,
        )
    }

    CompositionLocalProvider(LocalTalkoraColors provides colors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TalkoraTypography,
            content = content,
        )
    }
}
