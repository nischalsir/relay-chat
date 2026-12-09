package com.talkora.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.talkora.core.contracts.PasswordRules
import com.talkora.ui.theme.TalkoraMotion
import com.talkora.ui.theme.TalkoraTheme

/**
 * Live password rules under a new-password field: a strength bar and a tick for each rule met.
 * Once every rule is met the list folds away; the green "Strong password" bar stays.
 */
@Composable
fun PasswordChecklist(password: String, personal: List<String>, modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    val broken = remember(password, personal) { PasswordRules.broken(password, personal) }
    val allMet = broken.isEmpty()
    AnimatedVisibility(visible = password.isNotEmpty(), modifier = modifier) {
        val met = PasswordRules.Rule.entries.size - broken.size
        val fraction = met.toFloat() / PasswordRules.Rule.entries.size
        val (label, tint) = when {
            allMet -> "Strong password" to Color(0xFF22C55E)
            fraction >= 0.6f -> "Almost there" to Color(0xFFF59E0B)
            else -> "Weak password" to colors.destructive
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LinearProgressIndicator(
                    progress = { fraction },
                    color = tint,
                    trackColor = colors.surfaceSubtle,
                    modifier = Modifier.weight(1f).height(5.dp).clip(RoundedCornerShape(50)),
                )
                Spacer(Modifier.width(10.dp))
                Text(label, style = MaterialTheme.typography.labelSmall, color = tint, fontWeight = FontWeight.SemiBold)
            }
            AnimatedVisibility(
                visible = !allMet,
                enter = expandVertically(
                    animationSpec = tween(TalkoraMotion.EMPHASIZED_MS, easing = TalkoraMotion.EaseOut),
                    expandFrom = Alignment.Top,
                ) + fadeIn(tween(TalkoraMotion.FAST_MS)),
                exit = shrinkVertically(
                    animationSpec = tween(TalkoraMotion.EMPHASIZED_MS, easing = TalkoraMotion.EaseOut),
                    shrinkTowards = Alignment.Top,
                ) + fadeOut(tween(TalkoraMotion.FAST_MS)),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    PasswordRules.Rule.entries.forEach { rule ->
                        val ok = rule !in broken
                        Text(
                            (if (ok) "✓  " else "•  ") + rule.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (ok) Color(0xFF22C55E) else colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}
