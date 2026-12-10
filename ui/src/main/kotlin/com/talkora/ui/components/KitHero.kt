package com.talkora.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.pressScale

/**
 * The kit's coloured hero (from its gift info sheet): a gradient card with 26 corners, a soft pattern of
 * light dots, and its content centred in white. Used by the wallet, the Stars sheet and Relay Verified.
 */
@Composable
fun KitHeroCard(
    colors: List<Color>,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val brush = remember(colors) { Brush.linearGradient(colors) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(GroupedCardShape)
            .background(brush)
            .drawBehind {
                // A few faint dots, like the kit's patterned hero.
                val dot = Color.White.copy(alpha = 0.10f)
                val step = 34.dp.toPx()
                var y = step / 2
                var row = 0
                while (y < size.height) {
                    var x = if (row % 2 == 0) step / 2 else step
                    while (x < size.width) {
                        drawCircle(dot, radius = 2.2.dp.toPx(), center = Offset(x, y))
                        x += step
                    }
                    y += step; row++
                }
            }
            .padding(horizontal = 16.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        content = content,
    )
}

/** A round glowing badge for the hero's artwork. */
@Composable
fun HeroArt(size: androidx.compose.ui.unit.Dp = 84.dp, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.38f), Color.White.copy(alpha = 0.06f))))
            .border(1.dp, Color.White.copy(alpha = 0.30f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** The hero's big white title and the softer line under it. */
@Composable
fun HeroTitle(title: String, subtitle: String? = null, big: Boolean = false) {
    Text(
        title,
        fontSize = if (big) 40.sp else 24.sp,
        lineHeight = if (big) 44.sp else 28.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 12.dp),
    )
    if (subtitle != null) Text(
        subtitle,
        style = MaterialTheme.typography.bodyMedium,
        color = Color.White.copy(alpha = 0.82f),
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 2.dp),
    )
}

/** The kit's glass tiles on the hero (transfer / wear / sell): an icon over a short word. */
@Composable
fun HeroActionTile(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .pressScale(interaction, 0.94f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White.copy(alpha = 0.18f))
            .border(0.5.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(16.dp))
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .heightIn(min = 62.dp)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A row of the kit's info table: the name on the left, the value on the right, a hairline under it. */
@Composable
fun KitInfoRow(label: String, value: String, valueColor: Color? = null, showDivider: Boolean = true, bold: Boolean = false) {
    val colors = TalkoraTheme.colors
    val line = colors.surfaceBorder
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (showDivider) Modifier.drawBehind {
                drawLine(line, Offset(16.dp.toPx(), size.height), Offset(size.width, size.height), 0.5.dp.toPx())
            } else Modifier)
            .heightIn(min = 46.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            color = valueColor ?: colors.textPrimary,
        )
    }
}

/** A small rounded tag, as the kit's "0,5%" rarity marks: tinted fill, tinted words. */
@Composable
fun KitTag(text: String, tint: Color, modifier: Modifier = Modifier) {
    Surface(shape = CircleShape, color = tint.copy(alpha = 0.15f), modifier = modifier) {
        Text(
            text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = tint,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.5.dp),
        )
    }
}

/** The kit's full-width 50-high blue pill at the bottom of a sheet. */
@Composable
fun KitPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    container: Color = TalkoraTheme.colors.accent,
    content: Color = TalkoraTheme.colors.onAccent,
) {
    val interaction = remember { MutableInteractionSource() }
    Surface(
        onClick = onClick,
        enabled = enabled && !loading,
        interactionSource = interaction,
        shape = CircleShape,
        color = if (enabled) container else container.copy(alpha = 0.45f),
        modifier = modifier.fillMaxWidth().height(50.dp).pressScale(interaction, 0.97f),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (loading) androidx.compose.material3.CircularProgressIndicator(strokeWidth = 2.dp, color = content, modifier = Modifier.size(20.dp))
            else Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
