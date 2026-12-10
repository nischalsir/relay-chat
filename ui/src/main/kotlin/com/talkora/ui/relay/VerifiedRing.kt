package com.talkora.ui.relay

import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Badges
import com.talkora.core.contracts.UserId
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The glow ring colours a verified person can pick. The id is what the server keeps. */
enum class RingStyle(val id: String, val label: String, val colors: List<Color>) {
    BLUE("blue", "Relay blue", listOf(Color(0xFF0095F6), Color(0xFF6DD5FA), Color(0xFF8B5CF6), Color(0xFF0095F6))),
    GOLD("gold", "Gold", listOf(Color(0xFFFFC107), Color(0xFFFFE082), Color(0xFFFF8F00), Color(0xFFFFC107))),
    ROSE("rose", "Rose", listOf(Color(0xFFFF4D8D), Color(0xFFFFB3CF), Color(0xFFC2185B), Color(0xFFFF4D8D))),
    EMERALD("emerald", "Emerald", listOf(Color(0xFF10B981), Color(0xFF6EE7B7), Color(0xFF047857), Color(0xFF10B981))),
    SUNSET("sunset", "Sunset", listOf(Color(0xFFFF7A18), Color(0xFFFFD200), Color(0xFFE1306C), Color(0xFFFF7A18))),
    VIOLET("violet", "Violet", listOf(Color(0xFF8B5CF6), Color(0xFFD8B4FE), Color(0xFF6D28D9), Color(0xFF8B5CF6))),
    RAINBOW(
        "rainbow", "Rainbow",
        listOf(Color(0xFFFF3B30), Color(0xFFFF9500), Color(0xFFFFCC00), Color(0xFF34C759), Color(0xFF0A84FF), Color(0xFFAF52DE), Color(0xFFFF3B30)),
    ),
    MONO("mono", "Silver", listOf(Color(0xFFE5E7EB), Color(0xFF9CA3AF), Color(0xFFF9FAFB), Color(0xFFE5E7EB))),
    ;

    companion object {
        fun of(id: String?): RingStyle = entries.firstOrNull { it.id == id } ?: BLUE
    }
}

/**
 * The Verified glow ring perk: a slowly turning gradient ring, in the colour the person chose, drawn over the
 * edge of a verified user's avatar. Draws nothing (and costs nothing) for everyone else.
 */
@Composable
fun verifiedRing(user: UserId?, width: Dp = 2.5.dp): Modifier {
    if (user == null) return Modifier
    val source = LocalBadges.current
    LaunchedEffect(user) { source.want(listOf(user)) }
    val badge = source.all[user]
    if (badge == null || !badge.verified || badge.official) return Modifier
    return Modifier.then(glowRing(width, RingStyle.of(badge.ring)))
}

/** My own ring, in my chosen colour (for my profile, where I already know I'm verified). */
@Composable
fun myRing(width: Dp = 3.dp): Modifier {
    val me = LocalVerified.current.myUserId?.let(::UserId)
    val source = LocalBadges.current
    if (me != null) LaunchedEffect(me) { source.want(listOf(me)) }
    return glowRing(width, RingStyle.of(me?.let { source.all[it]?.ring }))
}

@Composable
fun glowRing(width: Dp = 2.5.dp, style: RingStyle = RingStyle.BLUE): Modifier {
    val transition = rememberInfiniteTransition(label = "verifiedRing")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 4_000, easing = LinearEasing), RepeatMode.Restart),
        label = "verifiedRingAngle",
    )
    val brush = remember(style) { Brush.sweepGradient(style.colors) }
    return Modifier.drawWithContent {
        drawContent()
        val stroke = width.toPx()
        rotate(angle) {
            drawCircle(brush = brush, radius = size.minDimension / 2f - stroke / 2f, style = Stroke(stroke))
        }
    }
}

@HiltViewModel
class RingViewModel @Inject constructor(private val badges: Badges) : ViewModel() {
    suspend fun save(me: UserId, style: RingStyle): AppResult<Unit> = badges.setMyRing(me, style.id)
}

/** Pick the glow ring colour everyone sees around my photo. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RingColorSheet(onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val vm: RingViewModel = hiltViewModel()
    val scope = rememberCoroutineScope()
    val me = LocalVerified.current.myUserId?.let(::UserId)
    val source = LocalBadges.current
    var chosen by remember { mutableStateOf(RingStyle.of(me?.let { source.all[it]?.ring })) }
    var saving by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Profile ring colour", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Text(
                "Everyone sees this glowing ring around your photo.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(20.dp))
            RingStyle.entries.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    row.forEach { style ->
                        val on = style == chosen
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(MaterialTheme.shapes.medium)
                                .clickable(enabled = !saving) {
                                    if (me == null || style == chosen) return@clickable
                                    val before = chosen
                                    chosen = style
                                    saving = true
                                    scope.launch {
                                        val done = vm.save(me, style)
                                        saving = false
                                        if (done !is AppResult.Success) {
                                            chosen = before
                                            Toast.makeText(context, "Couldn't save your ring colour. Try again.", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                                .padding(8.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(58.dp)
                                    .then(if (on) Modifier.border(2.dp, colors.textPrimary, CircleShape) else Modifier)
                                    .padding(5.dp)
                                    .then(glowRing(4.dp, style))
                                    .padding(7.dp)
                                    .clip(CircleShape)
                                    .background(colors.surfaceSubtle),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                style.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (on) colors.textPrimary else colors.textSecondary,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
    }
}
