package com.talkora.ui.profile

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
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
    val page = com.talkora.ui.components.pageBackground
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

/**
 * The platforms someone can link. Instagram and Facebook are stored by username; the others are stored as a
 * web link (server kind "other"), and the platform is read back from the link's address. Older app versions
 * show those as plain web links, and the server needs no change.
 */
enum class SocialPlatform(
    val label: String,
    val kind: SocialKind,
    internal val hosts: List<String>,
    val placeholder: String,
    val problem: String,
) {
    INSTAGRAM("Instagram", SocialKind.INSTAGRAM, listOf("instagram.com", "instagr.am"), "Instagram username", "Enter your Instagram username or profile link."),
    FACEBOOK("Facebook", SocialKind.FACEBOOK, listOf("facebook.com", "fb.com"), "Facebook username", "Enter your Facebook username. For a profile.php link, choose Website and paste the full link."),
    WHATSAPP("WhatsApp", SocialKind.OTHER, listOf("wa.me", "whatsapp.com"), "Phone number or wa.me link", "Enter your WhatsApp phone number (with country code) or wa.me link."),
    TIKTOK("TikTok", SocialKind.OTHER, listOf("tiktok.com"), "@username", "Enter your TikTok username or profile link."),
    X("X", SocialKind.OTHER, listOf("x.com", "twitter.com"), "@username", "Enter your X username or profile link."),
    YOUTUBE("YouTube", SocialKind.OTHER, listOf("youtube.com"), "@handle or channel link", "Enter your YouTube handle (like @name) or channel link."),
    LINKEDIN("LinkedIn", SocialKind.OTHER, listOf("linkedin.com"), "Profile link or name", "Enter your LinkedIn profile link, like linkedin.com/in/your-name."),
    GITHUB("GitHub", SocialKind.OTHER, listOf("github.com"), "GitHub username", "Enter your GitHub username or profile link."),
    WEBSITE("Website", SocialKind.OTHER, emptyList(), "https://your-site.com", "Enter a web link, like https://example.com"),
}

/** One link being edited: the chosen platform and what was typed. */
data class SocialDraft(val platform: SocialPlatform, val text: String)

/** The links ready to save, and a message for each draft (by position) that can't be saved. */
data class SocialCheck(val links: List<SocialLink>, val errors: Map<Int, String>)

/** Limits and clean-up for social links. The server checks the stored forms too. */
object SocialLinkRules {
    /** Most links one person can have. Enforced here, in the editor and in ProfileViewModel. */
    const val MAX = 2
    private val handle = Regex("^[A-Za-z0-9._-]{1,60}$")
    private val webLink = Regex("^https?://[^\\s/?#]+\\S*$", RegexOption.IGNORE_CASE)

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
                val authority = withScheme.substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
                withScheme.takeIf {
                    it.length <= 200 &&
                        webLink.matches(it) &&
                        !authority.contains('@') &&
                        authority.contains('.')
                }
            }
        }
    }

    /** The link to save for [raw] typed under [platform], or null when it doesn't fit that platform. */
    fun normalize(platform: SocialPlatform, raw: String): SocialLink? = when (platform) {
        SocialPlatform.INSTAGRAM, SocialPlatform.FACEBOOK, SocialPlatform.WEBSITE ->
            normalize(platform.kind, raw)?.let { SocialLink(platform.kind, it) }
        else -> profileUrl(platform, raw)?.takeIf { it.length <= 200 }?.let { SocialLink(SocialKind.OTHER, it) }
    }

    private fun profileUrl(platform: SocialPlatform, raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val isLink = text.contains("://") || text.contains('/')
        val path = if (isLink) {
            val host = hostOf(text) ?: return null
            if (!belongsTo(host, platform)) return null
            segments(text)
        } else {
            listOf(text)
        }
        val first = path.firstOrNull() ?: return null
        fun name(s: String?) = s?.removePrefix("@")?.takeIf { handle.matches(it) }
        return when (platform) {
            SocialPlatform.WHATSAPP -> {
                val digits = first.filter { it.isDigit() }
                if (digits.length in 7..15) "https://wa.me/$digits"
                else if (isLink) normalize(SocialKind.OTHER, text) else null
            }
            SocialPlatform.TIKTOK -> name(first)?.let { "https://www.tiktok.com/@$it" }
            SocialPlatform.X -> name(first)?.let { "https://x.com/$it" }
            SocialPlatform.GITHUB -> name(first)?.let { "https://github.com/$it" }
            SocialPlatform.LINKEDIN -> when {
                !isLink -> name(first)?.let { "https://www.linkedin.com/in/$it" }
                first == "in" || first == "company" -> name(path.getOrNull(1))?.let { "https://www.linkedin.com/$first/$it" }
                else -> null
            }
            SocialPlatform.YOUTUBE -> when {
                first.startsWith("@") || !isLink -> name(first)?.let { "https://www.youtube.com/@$it" }
                first == "channel" || first == "c" || first == "user" -> name(path.getOrNull(1))?.let { "https://www.youtube.com/$first/$it" }
                else -> null
            }
            else -> null
        }
    }

    /** Which platform a saved link is. Web links on a known site count as that site. */
    fun platformOf(link: SocialLink): SocialPlatform = when (link.kind) {
        SocialKind.INSTAGRAM -> SocialPlatform.INSTAGRAM
        SocialKind.FACEBOOK -> SocialPlatform.FACEBOOK
        SocialKind.OTHER -> hostOf(link.value)?.let { host ->
            SocialPlatform.entries.firstOrNull { it.hosts.isNotEmpty() && belongsTo(host, it) }
        } ?: SocialPlatform.WEBSITE
    }

    /** A saved link as it shows in the editor; normalising it again gives the same link. */
    fun draft(link: SocialLink): SocialDraft {
        val platform = platformOf(link)
        return when {
            link.kind != SocialKind.OTHER -> SocialDraft(platform, link.value)
            // A full Facebook or Instagram link (like profile.php) is edited as a website.
            platform == SocialPlatform.INSTAGRAM || platform == SocialPlatform.FACEBOOK -> SocialDraft(SocialPlatform.WEBSITE, link.value)
            else -> SocialDraft(platform, handleOf(link, platform) ?: link.value)
        }
    }

    /** The short name for a profile link in its usual form ("@name"), or null. */
    private fun handleOf(link: SocialLink, platform: SocialPlatform): String? {
        val parts = segments(link.value)
        val short = when (platform) {
            SocialPlatform.TIKTOK, SocialPlatform.YOUTUBE -> parts.singleOrNull()?.takeIf { it.startsWith("@") }
            SocialPlatform.X -> parts.singleOrNull()?.let { "@$it" }
            SocialPlatform.GITHUB -> parts.singleOrNull()
            SocialPlatform.LINKEDIN -> parts.takeIf { it.size == 2 && it[0] == "in" }?.get(1)
            else -> null
        } ?: return null
        return short.takeIf { normalize(platform, it) == link }
    }

    /** Checks every draft: blank ones are left out, each platform once, and at most [MAX] links. */
    fun check(drafts: List<SocialDraft>): SocialCheck {
        val links = mutableListOf<SocialLink>()
        val seen = mutableSetOf<SocialPlatform>()
        val errors = mutableMapOf<Int, String>()
        drafts.forEachIndexed { index, draft ->
            if (draft.text.isBlank()) return@forEachIndexed
            val link = normalize(draft.platform, draft.text)
            if (link == null) {
                errors[index] = draft.platform.problem
                return@forEachIndexed
            }
            val platform = platformOf(link)
            when {
                platform in seen -> errors[index] = "You already added ${platform.label}."
                links.size >= MAX -> errors[index] = "You can add up to $MAX links. Remove one to keep this."
                else -> {
                    seen += platform
                    links += link
                }
            }
        }
        return SocialCheck(links, errors)
    }

    /** True when [links] can be saved as they are: at most [MAX], no platform twice. */
    fun allowed(links: List<SocialLink>): Boolean =
        links.size <= MAX && links.map(::platformOf).distinct().size == links.size

    private fun hostOf(text: String): String? {
        val trimmed = text.trim()
        val rest = if (trimmed.contains("://")) trimmed.substringAfter("://") else trimmed
        val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.contains('@')) return null
        val host = authority.substringBefore(':').lowercase()
        return host.takeIf { it.contains('.') }
    }

    private fun belongsTo(host: String, platform: SocialPlatform) =
        platform.hosts.any { host == it || host.endsWith(".$it") }

    private fun segments(text: String): List<String> {
        val trimmed = text.trim()
        val rest = if (trimmed.contains("://")) trimmed.substringAfter("://") else trimmed
        return rest.substringAfter('/', "").substringBefore('?').substringBefore('#').split('/').filter { it.isNotEmpty() }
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

    fun shown(link: SocialLink): String = when (link.kind) {
        SocialKind.INSTAGRAM -> "@${link.value}"
        SocialKind.FACEBOOK -> link.value
        SocialKind.OTHER -> handleOf(link, platformOf(link))
            ?: link.value.substringAfter("://").removePrefix("www.").trimEnd('/')
    }

    /** Display label shown on profile / friend details chips: platform name, never the username. */
    fun chipLabel(link: SocialLink): String = platformOf(link).label
}

/** Keeps half-typed links across rotation. */
internal val SocialDraftsSaver = Saver<List<SocialDraft>, ArrayList<String>>(
    save = { list -> ArrayList(list.flatMap { listOf(it.platform.name, it.text) }) },
    restore = { flat ->
        flat.chunked(2).mapNotNull { (p, t) ->
            SocialPlatform.entries.firstOrNull { it.name == p }?.let { SocialDraft(it, t) }
        }
    },
)

/**
 * Up to [SocialLinkRules.MAX] links. Each has its brand tile outside the field, the platform name (tap to
 * change it) and a remove button. Add opens a sheet of platforms; ones already used can't be picked.
 */
@Composable
internal fun SocialLinksEditor(
    drafts: List<SocialDraft>,
    errors: Map<Int, String>,
    onChange: (List<SocialDraft>) -> Unit,
) {
    val colors = TalkoraTheme.colors
    // null: closed; -1: adding a link; otherwise the link whose platform is being changed.
    var picking by rememberSaveable { mutableStateOf<Int?>(null) }
    val full = drafts.size >= SocialLinkRules.MAX

    Column(modifier = Modifier.fillMaxWidth().animateContentSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "Social links",
                style = MaterialTheme.typography.labelMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = 6.dp).weight(1f),
            )
            Text(
                text = "${drafts.size.coerceAtMost(99)}/${SocialLinkRules.MAX}",
                style = MaterialTheme.typography.labelMedium,
                color = if (drafts.size > SocialLinkRules.MAX) colors.destructive else colors.textMuted,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        Text(
            text = "Friends see these on your About page.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textMuted,
            modifier = Modifier.padding(start = 6.dp, top = 2.dp, bottom = 12.dp),
        )

        drafts.forEachIndexed { index, draft ->
            SocialLinkRow(
                draft = draft,
                error = errors[index],
                onPickPlatform = { picking = index },
                onText = { text -> onChange(drafts.toMutableList().also { it[index] = draft.copy(text = text.take(200)) }) },
                onRemove = { onChange(drafts.toMutableList().also { it.removeAt(index) }) },
            )
            Spacer(Modifier.height(14.dp))
        }

        if (drafts.size > SocialLinkRules.MAX) {
            Text(
                text = "You can keep up to ${SocialLinkRules.MAX} links. Remove ${drafts.size - SocialLinkRules.MAX} to save.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.destructive,
                modifier = Modifier.padding(start = 6.dp, bottom = 8.dp),
            )
        }

        AnimatedVisibility(visible = !full, enter = fadeIn(), exit = fadeOut()) {
            AddSocialLinkButton(onClick = { picking = -1 })
        }
        AnimatedVisibility(visible = full && drafts.size == SocialLinkRules.MAX, enter = fadeIn(), exit = fadeOut()) {
            Text(
                text = "That's the most links you can add. Remove one to add another.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            )
        }
    }

    picking?.let { which ->
        val current = drafts.getOrNull(which)?.platform
        SocialPlatformSheet(
            taken = drafts.mapIndexedNotNull { i, d -> d.platform.takeIf { i != which } }.toSet(),
            current = current,
            onDismiss = { picking = null },
            onPick = { platform ->
                picking = null
                if (which == -1) {
                    if (drafts.size < SocialLinkRules.MAX && drafts.none { it.platform == platform }) {
                        onChange(drafts + SocialDraft(platform, ""))
                    }
                } else if (which in drafts.indices) {
                    onChange(drafts.toMutableList().also { it[which] = it[which].copy(platform = platform) })
                }
            },
        )
    }
}

@Composable
private fun SocialLinkRow(
    draft: SocialDraft,
    error: String?,
    onPickPlatform: () -> Unit,
    onText: (String) -> Unit,
    onRemove: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 2.dp),
        ) {
            Surface(onClick = onPickPlatform, shape = CircleShape, color = Color.Transparent) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    Text(
                        text = draft.platform.label,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textPrimary,
                    )
                    Icon(
                        imageVector = TalkoraIcons.ChevronRight,
                        contentDescription = "Change platform",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = 90f },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = TalkoraIcons.Trash,
                    contentDescription = "Remove ${draft.platform.label}",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(17.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Surface(
                onClick = onPickPlatform,
                shape = RoundedCornerShape(15.dp),
                color = Color.Transparent,
            ) {
                SocialBrandTile(draft.platform, size = 48.dp)
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                SoftPillTextField(
                    value = draft.text,
                    onValueChange = onText,
                    placeholder = draft.platform.placeholder,
                    isError = error != null,
                    supportingText = null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
                )
            }
        }
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = colors.destructive,
                modifier = Modifier.padding(start = 66.dp, top = 4.dp),
            )
        }
    }
}

@Composable
private fun AddSocialLinkButton(onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(54.dp),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawRoundRect(
                color = colors.dashedBorder,
                cornerRadius = CornerRadius(27.dp.toPx(), 27.dp.toPx()),
                style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 10f), 0f)),
            )
        }
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Transparent,
            modifier = Modifier.fillMaxSize(),
        ) {
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxSize(),
            ) {
                Icon(TalkoraIcons.Plus, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Add social link", color = colors.accent, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

/** A grid of platforms to pick from. Ones already used by another link are dimmed and can't be picked. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SocialPlatformSheet(
    taken: Set<SocialPlatform>,
    current: SocialPlatform?,
    onDismiss: () -> Unit,
    onPick: (SocialPlatform) -> Unit,
) {
    val colors = TalkoraTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.groupedBackground,
        shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text(
                text = if (current == null) "Add a social link" else "Change platform",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Text(
                text = "Pick where people can find you. Each platform can be added once.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.padding(top = 2.dp, bottom = 18.dp),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SocialPlatform.entries.chunked(4).forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItems.forEach { platform ->
                            val usable = platform !in taken
                            val selected = platform == current
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .alpha(if (usable) 1f else 0.35f),
                            ) {
                                Surface(
                                    onClick = { onPick(platform) },
                                    enabled = usable,
                                    shape = RoundedCornerShape(18.dp),
                                    color = if (selected) colors.accentSoft else Color.Transparent,
                                ) {
                                    SocialBrandTile(platform, size = 54.dp, modifier = Modifier.padding(4.dp))
                                }
                                Text(
                                    text = if (usable) platform.label else "Added",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) colors.accent else colors.textPrimary,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                        repeat(4 - rowItems.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
    }
}

/** The person's links as tappable chips, for their About page. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SocialLinksRow(
    links: List<SocialLink>,
    modifier: Modifier = Modifier,
    /** Goes first in the same row, such as the profile song pill, so the pills sit side by side. */
    leading: (@Composable () -> Unit)? = null,
) {
    if (links.isEmpty() && leading == null) return
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        leading?.invoke()
        links.forEach { link ->
            val platform = SocialLinkRules.platformOf(link)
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
                border = BorderStroke(0.75.dp, colors.divider.copy(alpha = 0.65f)),
            ) {
                Row(
                    modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    SocialBrandTile(platform, size = 22.dp)
                    Text(
                        text = SocialLinkRules.chipLabel(link),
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
