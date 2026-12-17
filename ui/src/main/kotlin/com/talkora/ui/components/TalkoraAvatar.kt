package com.talkora.ui.components

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.isDeletedAccount
import androidx.compose.ui.semantics.contentDescription
import com.talkora.ui.theme.TalkoraTheme
import kotlin.math.abs

private val avatarPalettes = listOf(
    Color(0xFF0084FF) to Color(0xFF38BDF8),
    Color(0xFF6366F1) to Color(0xFF818CF8),
    Color(0xFF10B981) to Color(0xFF34D399),
    Color(0xFFD97706) to Color(0xFFF59E0B),
    Color(0xFFEC4899) to Color(0xFFF472B6),
    Color(0xFF8B5CF6) to Color(0xFFA78BFA),
    Color(0xFF0EA5E9) to Color(0xFF2DD4BF),
    Color(0xFFF97316) to Color(0xFFFB923C),
)

/**
 * Circular user avatar supporting Coil MediaRef or local Uri, backed by a deterministic
 * modern gradient-initials placeholder whenever the photo is null or still loading.
 */
@Composable
fun TalkoraAvatar(
    name: String,
    photo: MediaRef? = null,
    localUri: Uri? = null,
    size: Dp = 52.dp,
    isOnline: Boolean = false,
    modifier: Modifier = Modifier,
    /** Drawn on the photo circle, under the online dot (e.g. the Verified glow ring). */
    ring: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val initials = remember(name) { extractInitials(name) }
    val palette = remember(name) {
        val idx = abs(name.hashCode()) % avatarPalettes.size
        avatarPalettes[idx]
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val fontSize = remember(size, density.fontScale) {
        with(density) { (size * 0.36f).coerceIn(10.dp, 34.dp).toSp() }
    }
    // Relay's own account always shows the app's logo, which ships with the app.
    val deleted = localUri == null && photo?.isDeletedAccount == true
    val model: Any? = localUri?.takeIf { it != Uri.EMPTY }
        ?: if (photo?.path?.contains(com.talkora.core.contracts.RELAY_USER_ID + "/") == true) com.talkora.ui.R.drawable.relay_logo
        else photo?.takeUnless { deleted }

    Box(modifier = modifier.size(size)) {
        if (deleted) {
            BlankPerson(Modifier.fillMaxSize().clip(CircleShape).then(ring), name)
        } else Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(palette.first, palette.second)))
                .then(ring),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = initials,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                fontSize = fontSize,
                maxLines = 1,
                modifier = if (model != null) Modifier.clearAndSetSemantics {} else Modifier,
            )

            if (model != null) {
                AsyncImage(
                    model = model,
                    contentDescription = "$name avatar",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        if (isOnline) {
            val dotSize = (size * 0.26f).coerceIn(9.dp, 16.dp)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(dotSize)
                    .clip(CircleShape)
                    .background(colors.background)
                    .border(2.dp, colors.background, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(dotSize - 3.dp)
                        .clip(CircleShape)
                        .background(colors.online),
                )
            }
        }
    }
}

/** A deleted account: a white head and shoulders on light grey, like Instagram's blank profile photo. */
@Composable
private fun BlankPerson(modifier: Modifier, name: String) {
    androidx.compose.foundation.Canvas(
        modifier.background(Color(0xFFDBDBDB)).clearAndSetSemantics {
            contentDescription = "$name avatar"
        },
    ) {
        val w = size.width
        drawCircle(Color.White, radius = w * 0.2f, center = androidx.compose.ui.geometry.Offset(w / 2f, w * 0.38f))
        drawCircle(Color.White, radius = w * 0.36f, center = androidx.compose.ui.geometry.Offset(w / 2f, w * 1.02f))
    }
}

private fun extractInitials(name: String): String {
    val parts = name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return when {
        parts.isEmpty() -> "?"
        parts.size == 1 -> parts[0].firstCharacters(2).uppercase()
        else -> (parts[0].firstCharacters(1) + parts[1].firstCharacters(1)).uppercase()
    }
}

/** Counts whole characters, so an emoji is never cut in half. */
private fun String.firstCharacters(count: Int): String =
    substring(0, offsetByCodePoints(0, minOf(count, codePointCount(0, length))))
