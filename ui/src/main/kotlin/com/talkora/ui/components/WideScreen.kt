package com.talkora.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** The widest a screen is drawn: wider than a big phone, narrow enough that lines and buttons stay easy to read. */
val ReadableWidth = 720.dp

/**
 * On a tablet or an unfolded phone, keeps a screen to a column in the middle instead of stretching it from edge to
 * edge. On a phone it changes nothing.
 */
fun Modifier.readableWidth(): Modifier = fillMaxWidth().wrapContentWidth(Alignment.CenterHorizontally).widthIn(max = ReadableWidth)

/** Around the column on a tablet: a shade deeper than the app's background, so the column reads as one panel. */
@androidx.compose.runtime.Composable
fun wideBackdrop(): androidx.compose.ui.graphics.Color {
    val background = com.talkora.ui.theme.TalkoraTheme.colors.background
    // A phone is narrower than the column: nothing shows around it, so nothing is drawn.
    if (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <= ReadableWidth.value) return androidx.compose.ui.graphics.Color.Transparent
    return if (background.luminance() > 0.5f) androidx.compose.ui.graphics.Color(0xFFE9ECF2)
    else androidx.compose.ui.graphics.Color(0xFF050607)
}
