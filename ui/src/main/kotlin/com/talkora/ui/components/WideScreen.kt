package com.talkora.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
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

/** From this width (a tablet held sideways, an unfolded phone) the chat list stays on the left and what it opens shows on the right. */
val TwoPaneMinWidth = 840.dp

/** The chat list's width beside an open chat: as wide as a big phone. */
val ListPaneWidth = 380.dp

/** Whether the screen is wide enough for the list and what it opens side by side. */
@androidx.compose.runtime.Composable
fun isTwoPane(): Boolean = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp >= TwoPaneMinWidth.value

/**
 * What the chat list opens things with. Beside the list, whatever was open on the right is closed first, so the right
 * side always shows the one thing picked last and Back goes straight back to the list's empty state.
 */
class PaneNavigator(private val nav: androidx.navigation.NavHostController, private val twoPane: Boolean, private val home: String) {
    fun navigate(route: String) {
        if (!twoPane) return nav.navigate(route)
        nav.navigate(route) {
            popUpTo(home)
            launchSingleTop = true
        }
    }
}

/** The right side of a wide screen before anything is opened. */
@androidx.compose.runtime.Composable
fun EmptyPane(modifier: Modifier = Modifier) {
    val colors = com.talkora.ui.theme.TalkoraTheme.colors
    androidx.compose.foundation.layout.Box(
        modifier.fillMaxSize().background(colors.groupedBackground),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.layout.Column(horizontalAlignment = Alignment.CenterHorizontally) {
            androidx.compose.foundation.Image(
                painter = androidx.compose.ui.res.painterResource(com.talkora.ui.R.drawable.relay_logo),
                contentDescription = null,
                modifier = Modifier.size(72.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(20.dp)),
            )
            androidx.compose.foundation.layout.Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Text(
                "Pick a chat to start",
                color = colors.textPrimary,
                style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            )
            androidx.compose.foundation.layout.Spacer(Modifier.height(4.dp))
            androidx.compose.material3.Text(
                "Chats, friends and settings you open show here.",
                color = colors.textSecondary,
                style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

/** A whole screen kept to the middle column on a tablet, with the backdrop around it; on a phone, just the screen. */
@androidx.compose.runtime.Composable
fun ReadableColumn(content: @androidx.compose.runtime.Composable () -> Unit) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(wideBackdrop())) {
        androidx.compose.foundation.layout.Box(
            Modifier.readableWidth().fillMaxHeight(),
        ) { content() }
    }
}
