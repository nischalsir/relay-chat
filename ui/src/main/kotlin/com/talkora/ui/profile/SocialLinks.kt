package com.talkora.ui.profile

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.SocialKind
import com.talkora.core.contracts.SocialLink
import com.talkora.ui.components.SoftPillTextField
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.ChatBackdropView
import com.talkora.ui.theme.TalkoraTheme

/**
 * A cover photo that stays sharp at the top and melts into the page at the bottom (no hard edge),
 * with a light shade at the top so the status bar and buttons stay readable.
 */
@Composable
fun FadedCover(
    cover: MediaRef?,
    height: Dp,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val page = TalkoraTheme.colors.background
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height),
    ) {
        // The picture stops just short of the bottom (which is solid page colour anyway),
        // so it can never peek out as a thin line under the fade.
        val picture = Modifier
            .fillMaxSize()
            .padding(bottom = 2.dp)
            .clipToBounds()
        if (cover != null) {
            AsyncImage(
                model = cover,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = picture,
            )
        } else {
            ChatBackdropView("doodles", picture)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.30f),
                        0.28f to Color.Transparent,
                        0.42f to Color.Transparent,
                        0.60f to page.copy(alpha = 0.28f),
                        0.76f to page.copy(alpha = 0.68f),
                        0.88f to page.copy(alpha = 0.92f),
                        // Solid for the last few rows, so no edge line shows where the cover ends.
                        0.95f to page,
                        1f to page,
                    ),
                ),
        )
    }
}

/** Limits and clean-up for social links; the server checks the same rules. */
object SocialLinkRules {
    const val MAX = 5
    private val handle = Regex("^[A-Za-z0-9._-]{1,60}$")
    private val webLink = Regex("^https?://[^\\s/?#]+\\S*$", RegexOption.IGNORE_CASE)

    fun placeholder(kind: SocialKind) = when (kind) {
        SocialKind.INSTAGRAM -> "Instagram username"
        SocialKind.FACEBOOK -> "Facebook username"
        SocialKind.OTHER -> "https://your-link.com"
    }

    fun problem(kind: SocialKind) = when (kind) {
        SocialKind.INSTAGRAM -> "Enter your Instagram username or profile link."
        SocialKind.FACEBOOK -> "Enter your Facebook username. For a profile.php link, pick Other and paste the full link."
        SocialKind.OTHER -> "Enter a web link, like https://example.com"
    }

    /** What is saved for [raw], or null when it can't be used. Accepts pasted profile links and @names. */
    fun normalize(kind: SocialKind, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return when (kind) {
            SocialKind.INSTAGRAM -> username(text, listOf("instagram.com/", "instagr.am/"))
            SocialKind.FACEBOOK -> username(text, listOf("facebook.com/", "fb.com/"))
                ?.takeUnless { it.equals("profile.php", ignoreCase = true) }
            SocialKind.OTHER -> {
                val withScheme = if (text.contains("://")) text else "https://$text"
                withScheme.takeIf { it.length <= 200 && webLink.matches(it) && it.substringAfter("://").contains('.') }
            }
        }
    }

    private fun username(text: String, hosts: List<String>): String? {
        val lower = text.lowercase()
        val at = hosts.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull()
        val name = if (at != null) {
            text.substring(at).substringAfter('/').substringBefore('?').substringBefore('#').trim('/').substringBefore('/')
        } else {
            text
        }.removePrefix("@")
        return name.takeIf { handle.matches(it) }
    }

    fun url(link: SocialLink): String = when (link.kind) {
        SocialKind.INSTAGRAM -> "https://instagram.com/${link.value}"
        SocialKind.FACEBOOK -> "https://facebook.com/${link.value}"
        SocialKind.OTHER -> link.value
    }

    /** Recognizes the platform behind a link (even when saved under [SocialKind.OTHER]). */
    fun platform(link: SocialLink): SocialPlatform = when (link.kind) {
        SocialKind.INSTAGRAM -> SocialPlatform.INSTAGRAM
        SocialKind.FACEBOOK -> SocialPlatform.FACEBOOK
        SocialKind.OTHER -> platformForUrl(link.value)
    }

    /** Display label shown on profile chips: platform name, never the username or URL path. */
    fun shown(link: SocialLink): String = platform(link).label

    private fun platformForUrl(raw: String): SocialPlatform {
        val host = raw
            .trim()
            .substringAfter("://", raw.trim())
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .lowercase()
            .removePrefix("www.")
            .removePrefix("m.")
            .removePrefix("mobile.")
        return when {
            matchesHost(host, "instagram.com", "instagr.am") -> SocialPlatform.INSTAGRAM
            matchesHost(host, "facebook.com", "fb.com", "fb.me") -> SocialPlatform.FACEBOOK
            matchesHost(host, "wa.me", "whatsapp.com") -> SocialPlatform.WHATSAPP
            matchesHost(host, "x.com", "twitter.com") -> SocialPlatform.X
            matchesHost(host, "tiktok.com") -> SocialPlatform.TIKTOK
            matchesHost(host, "youtube.com", "youtu.be") -> SocialPlatform.YOUTUBE
            matchesHost(host, "snapchat.com") -> SocialPlatform.SNAPCHAT
            matchesHost(host, "t.me", "telegram.me", "telegram.org") -> SocialPlatform.TELEGRAM
            matchesHost(host, "linkedin.com", "lnkd.in") -> SocialPlatform.LINKEDIN
            matchesHost(host, "github.com") -> SocialPlatform.GITHUB
            matchesHost(host, "spotify.com") -> SocialPlatform.SPOTIFY
            matchesHost(host, "threads.net", "threads.com") -> SocialPlatform.THREADS
            matchesHost(host, "discord.gg", "discord.com", "discordapp.com") -> SocialPlatform.DISCORD
            matchesHost(host, "reddit.com", "redd.it") -> SocialPlatform.REDDIT
            matchesHost(host, "pinterest.com", "pin.it") -> SocialPlatform.PINTEREST
            matchesHost(host, "twitch.tv") -> SocialPlatform.TWITCH
            else -> SocialPlatform.WEBSITE
        }
    }

    private fun matchesHost(host: String, vararg domains: String): Boolean =
        domains.any { domain -> host == domain || host.endsWith(".$domain") }
}

enum class SocialPlatform(val label: String) {
    INSTAGRAM("Instagram"),
    FACEBOOK("Facebook"),
    WHATSAPP("WhatsApp"),
    X("X"),
    TIKTOK("TikTok"),
    YOUTUBE("YouTube"),
    SNAPCHAT("Snapchat"),
    TELEGRAM("Telegram"),
    LINKEDIN("LinkedIn"),
    GITHUB("GitHub"),
    SPOTIFY("Spotify"),
    THREADS("Threads"),
    DISCORD("Discord"),
    REDDIT("Reddit"),
    PINTEREST("Pinterest"),
    TWITCH("Twitch"),
    WEBSITE("Website"),
}

/** Keeps half-typed links across rotation. */
internal val SocialDraftsSaver = Saver<List<SocialLink>, ArrayList<String>>(
    save = { list -> ArrayList(list.flatMap { listOf(it.kind.key, it.value) }) },
    restore = { flat ->
        flat.chunked(2).mapNotNull { (k, v) -> SocialKind.fromKey(k)?.let { SocialLink(it, v) } }
    },
)

@Composable
internal fun SocialLinksEditor(
    links: List<SocialLink>,
    errors: Map<Int, String>,
    onChange: (List<SocialLink>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "Social links",
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 6.dp, bottom = 2.dp),
        )
        Text(
            text = "Friends see these on your About page.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
        )
        links.forEachIndexed { index, link ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                SocialKindPicker(
                    kind = link.kind,
                    onPick = { kind -> onChange(links.toMutableList().also { it[index] = link.copy(kind = kind) }) },
                )
                Spacer(Modifier.size(8.dp))
                SoftPillTextField(
                    value = link.value,
                    onValueChange = { text ->
                        onChange(links.toMutableList().also { it[index] = link.copy(value = text.take(200)) })
                    },
                    placeholder = SocialLinkRules.placeholder(link.kind),
                    isError = errors.containsKey(index),
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    onClick = { onChange(links.toMutableList().also { it.removeAt(index) }) },
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        imageVector = TalkoraIcons.Close,
                        contentDescription = "Remove link",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            errors[index]?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.destructive,
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
        }
        if (links.size < SocialLinkRules.MAX) {
            TextButton(onClick = {
                val next = SocialKind.entries.firstOrNull { k -> k != SocialKind.OTHER && links.none { it.kind == k } }
                    ?: SocialKind.OTHER
                onChange(links + SocialLink(next, ""))
            }) {
                Icon(
                    imageVector = TalkoraIcons.Plus,
                    contentDescription = null,
                    tint = colors.accent,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.size(6.dp))
                Text("Add link", color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun SocialKindPicker(kind: SocialKind, onPick: (SocialKind) -> Unit) {
    val colors = TalkoraTheme.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(26.dp),
            color = colors.surfaceSubtle,
            modifier = Modifier.heightIn(min = 54.dp),
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 54.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = socialIcon(kind),
                    contentDescription = kind.label,
                    tint = socialTint(kind),
                    modifier = Modifier.size(20.dp),
                )
                Icon(
                    imageVector = TalkoraIcons.ChevronRight,
                    contentDescription = null,
                    tint = colors.textSecondary,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = 90f },
                )
            }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            containerColor = colors.surfaceElevated,
        ) {
            SocialKind.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.label, color = colors.textPrimary) },
                    leadingIcon = {
                        Icon(socialIcon(option), contentDescription = null, tint = socialTint(option), modifier = Modifier.size(20.dp))
                    },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

/** The person's links as tappable chips, for their About page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SocialLinksRow(links: List<SocialLink>, modifier: Modifier = Modifier) {
    if (links.isEmpty()) return
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        links.forEach { link ->
            Surface(
                onClick = {
                    val url = SocialLinkRules.url(link)
                    // Only web links are ever opened.
                    if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE),
                            )
                        }
                    }
                },
                shape = CircleShape,
                color = colors.surfaceSubtle,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val platform = SocialLinkRules.platform(link)
                    Icon(
                        imageVector = platformIcon(platform),
                        contentDescription = platform.label,
                        tint = platformTint(platform),
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = SocialLinkRules.shown(link),
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 200.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun socialTint(kind: SocialKind): Color = when (kind) {
    SocialKind.INSTAGRAM -> Color(0xFFE1306C)
    SocialKind.FACEBOOK -> Color(0xFF1877F2)
    SocialKind.OTHER -> TalkoraTheme.colors.accent
}

private fun socialIcon(kind: SocialKind): ImageVector = when (kind) {
    SocialKind.INSTAGRAM -> InstagramGlyph
    SocialKind.FACEBOOK -> FacebookGlyph
    SocialKind.OTHER -> WebGlyph
}

@Composable
private fun platformTint(platform: SocialPlatform): Color = when (platform) {
    SocialPlatform.INSTAGRAM -> Color(0xFFE1306C)
    SocialPlatform.FACEBOOK -> Color(0xFF1877F2)
    SocialPlatform.WHATSAPP -> Color(0xFF25D366)
    SocialPlatform.X -> TalkoraTheme.colors.textPrimary
    SocialPlatform.TIKTOK -> TalkoraTheme.colors.textPrimary
    SocialPlatform.YOUTUBE -> Color(0xFFFF0000)
    SocialPlatform.SNAPCHAT -> Color(0xFFEAB308)
    SocialPlatform.TELEGRAM -> Color(0xFF229ED9)
    SocialPlatform.LINKEDIN -> Color(0xFF0A66C2)
    SocialPlatform.GITHUB -> TalkoraTheme.colors.textPrimary
    SocialPlatform.SPOTIFY -> Color(0xFF1DB954)
    SocialPlatform.THREADS -> TalkoraTheme.colors.textPrimary
    SocialPlatform.DISCORD -> Color(0xFF5865F2)
    SocialPlatform.REDDIT -> Color(0xFFFF4500)
    SocialPlatform.PINTEREST -> Color(0xFFE60023)
    SocialPlatform.TWITCH -> Color(0xFF9146FF)
    SocialPlatform.WEBSITE -> TalkoraTheme.colors.accent
}

private fun platformIcon(platform: SocialPlatform): ImageVector = when (platform) {
    SocialPlatform.INSTAGRAM -> InstagramGlyph
    SocialPlatform.FACEBOOK -> FacebookGlyph
    SocialPlatform.WHATSAPP -> WhatsAppGlyph
    SocialPlatform.X -> XGlyph
    SocialPlatform.YOUTUBE -> YouTubeGlyph
    SocialPlatform.TELEGRAM -> TelegramGlyph
    SocialPlatform.TIKTOK -> TikTokGlyph
    else -> WebGlyph
}

private fun glyph(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply(block).build()

private fun ImageVector.Builder.line(body: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) = path(
    stroke = SolidColor(Color.Black),
    strokeLineWidth = 1.8f,
    strokeLineCap = StrokeCap.Round,
    strokeLineJoin = StrokeJoin.Round,
    pathBuilder = body,
)

private val InstagramGlyph: ImageVector by lazy {
    glyph("Instagram") {
        line {
            moveTo(8f, 3f); lineTo(16f, 3f)
            arcTo(5f, 5f, 0f, false, true, 21f, 8f); lineTo(21f, 16f)
            arcTo(5f, 5f, 0f, false, true, 16f, 21f); lineTo(8f, 21f)
            arcTo(5f, 5f, 0f, false, true, 3f, 16f); lineTo(3f, 8f)
            arcTo(5f, 5f, 0f, false, true, 8f, 3f); close()
            moveTo(16f, 12f)
            arcTo(4f, 4f, 0f, true, true, 8f, 12f)
            arcTo(4f, 4f, 0f, true, true, 16f, 12f); close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(18.2f, 6.6f)
            arcTo(1.1f, 1.1f, 0f, true, true, 16f, 6.6f)
            arcTo(1.1f, 1.1f, 0f, true, true, 18.2f, 6.6f); close()
        }
    }
}

private val FacebookGlyph: ImageVector by lazy {
    glyph("Facebook") {
        line {
            moveTo(21f, 12f)
            arcTo(9f, 9f, 0f, true, true, 3f, 12f)
            arcTo(9f, 9f, 0f, true, true, 21f, 12f); close()
            moveTo(15.2f, 7.8f); lineTo(13.9f, 7.8f)
            curveTo(12.6f, 7.8f, 12f, 8.5f, 12f, 9.8f); lineTo(12f, 20.8f)
            moveTo(9.6f, 12.8f); lineTo(14.8f, 12.8f)
        }
    }
}

private val WebGlyph: ImageVector by lazy {
    glyph("Link") {
        line {
            moveTo(21f, 12f)
            arcTo(9f, 9f, 0f, true, true, 3f, 12f)
            arcTo(9f, 9f, 0f, true, true, 21f, 12f); close()
            moveTo(3.5f, 12f); lineTo(20.5f, 12f)
            moveTo(12f, 3f)
            curveTo(9.3f, 6f, 9.3f, 18f, 12f, 21f)
            curveTo(14.7f, 18f, 14.7f, 6f, 12f, 3f)
        }
    }
}

private val WhatsAppGlyph: ImageVector by lazy {
    glyph("WhatsApp") {
        line {
            moveTo(20.5f, 11.7f)
            arcTo(8.5f, 8.5f, 0f, true, true, 7.6f, 19f)
            lineTo(3.6f, 20.4f)
            lineTo(5f, 16.4f)
            arcTo(8.5f, 8.5f, 0f, false, true, 20.5f, 11.7f)
            close()
        }
        line {
            moveTo(9.4f, 8.8f)
            curveTo(9.1f, 9.5f, 9.2f, 10.8f, 10.6f, 12.6f)
            curveTo(12f, 14.2f, 13.7f, 14.9f, 14.8f, 14.8f)
            curveTo(15.3f, 14.7f, 15.8f, 14.1f, 16f, 13.6f)
            lineTo(14.5f, 12.7f)
            lineTo(13.7f, 13.3f)
            curveTo(13.1f, 13.1f, 11.9f, 12.1f, 11.4f, 11.2f)
            lineTo(11.9f, 10.3f)
            lineTo(11f, 8.7f)
            close()
        }
    }
}

private val XGlyph: ImageVector by lazy {
    glyph("X") {
        line {
            moveTo(4.5f, 4.5f); lineTo(19.5f, 19.5f)
            moveTo(19.5f, 4.5f); lineTo(4.5f, 19.5f)
        }
    }
}

private val YouTubeGlyph: ImageVector by lazy {
    glyph("YouTube") {
        line {
            moveTo(6f, 5.5f); lineTo(18f, 5.5f)
            curveTo(20f, 5.5f, 21f, 6.8f, 21f, 9f); lineTo(21f, 15f)
            curveTo(21f, 17.2f, 20f, 18.5f, 18f, 18.5f); lineTo(6f, 18.5f)
            curveTo(4f, 18.5f, 3f, 17.2f, 3f, 15f); lineTo(3f, 9f)
            curveTo(3f, 6.8f, 4f, 5.5f, 6f, 5.5f); close()
        }
        path(fill = SolidColor(Color.Black)) {
            moveTo(10f, 9.2f); lineTo(15.5f, 12f); lineTo(10f, 14.8f); close()
        }
    }
}

private val TelegramGlyph: ImageVector by lazy {
    glyph("Telegram") {
        line {
            moveTo(20.5f, 4.8f); lineTo(3.5f, 11.5f); lineTo(9.8f, 13.7f); lineTo(17.5f, 7.8f)
            moveTo(9.8f, 13.7f); lineTo(16.8f, 19.2f); lineTo(20.5f, 4.8f)
            moveTo(9.8f, 13.7f); lineTo(10.4f, 18.4f); lineTo(12.8f, 16.2f)
        }
    }
}

private val TikTokGlyph: ImageVector by lazy {
    glyph("TikTok") {
        line {
            moveTo(14f, 4f); lineTo(14f, 15.2f)
            arcTo(3.6f, 3.6f, 0f, true, true, 10.4f, 11.6f)
            moveTo(14f, 4f)
            curveTo(14.5f, 6.8f, 16.5f, 8.6f, 19.5f, 9f)
        }
    }
}
