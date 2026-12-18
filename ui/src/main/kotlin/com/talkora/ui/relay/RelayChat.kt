package com.talkora.ui.relay

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.compose.AsyncImage
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.Badge
import com.talkora.core.contracts.Badges
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.Message
import com.talkora.core.contracts.OfficialKind
import com.talkora.core.contracts.OfficialMessage
import com.talkora.core.contracts.RelayInfo
import com.talkora.core.contracts.RelayService
import com.talkora.core.contracts.TopupCard
import com.talkora.core.contracts.UserId
import com.talkora.core.contracts.VerificationCard
import com.talkora.core.contracts.VerificationStage
import com.talkora.core.contracts.WithdrawCard
import com.talkora.ui.components.formatMessageClock
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

// Badges ------------------------------------------------------------------------------------------------------

/** Who has a badge, and a way to ask about the people on screen. */
@androidx.compose.runtime.Immutable
data class BadgeSource(val all: Map<UserId, Badge>, val want: (Collection<UserId>) -> Unit)

val LocalBadges = androidx.compose.runtime.compositionLocalOf { BadgeSource(emptyMap()) {} }

private val VerifiedBlue = Color(0xFF0095F6)
private val OfficialGoldLight = Color(0xFFFFDF6B)
private val OfficialGoldMid = Color(0xFFF59E0B)
private val OfficialGoldDeep = Color(0xFFB45309)

/** Relay's own mark, or the verified tick. Nothing for everyone else. Tappable (about/verified info) only where clickable is set. */
@Composable
fun NameBadge(
    user: UserId?,
    size: Dp = 16.dp,
    modifier: Modifier = Modifier,
    name: String = "",
    username: String? = null,
    photo: MediaRef? = null,
    isMe: Boolean = false,
    // Only the friend details page lets you tap the badge for its info page.
    clickable: Boolean = false,
) {
    if (user == null) return
    val source = LocalBadges.current
    val verifiedCtx = LocalVerified.current
    LaunchedEffect(user) { source.want(listOf(user)) }
    val badge = source.all[user] ?: return
    if (!badge.official && !badge.verified) return
    val tapModifier = if (clickable) {
        modifier
            .clip(CircleShape)
            .clickable {
                verifiedCtx.onTapBadge(
                    BadgeTap(
                        userId = user,
                        name = name,
                        username = username,
                        photo = photo,
                        official = badge.official,
                        isMe = isMe || (verifiedCtx.myUserId != null && verifiedCtx.myUserId == user.value),
                    ),
                )
            }
    } else modifier
    when {
        badge.official -> OfficialMark(size, tapModifier)
        badge.verified -> VerifiedMark(size, tapModifier)
    }
}

@Composable
fun OfficialMark(size: Dp = 16.dp, modifier: Modifier = Modifier) = Seal(size, "Official Relay account", golden = true, modifier = modifier)

@Composable
fun VerifiedMark(size: Dp = 16.dp, modifier: Modifier = Modifier) = Seal(size, "Verified", golden = false, modifier = modifier)

/** The verified seal: an eight-scallop rosette with a crisp white tick — gold for Relay's official account, blue for verified users. */
@Composable
private fun Seal(size: Dp, description: String, golden: Boolean, modifier: Modifier) {
    Canvas(modifier.size(size).semantics { contentDescription = description }) {
        val s = this.size.minDimension
        val outer = s / 2f
        val rosette = Path().apply {
            val steps = 96
            for (i in 0..steps) {
                // Starting straight up puts a scallop at the top, like the familiar badge.
                val t = i * 2f * PI.toFloat() / steps - PI.toFloat() / 2f
                val r = outer * (0.9f + 0.1f * cos(8f * (t + PI.toFloat() / 2f)))
                val x = center.x + r * cos(t)
                val y = center.y + r * sin(t)
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }
        if (golden) {
            val gold = androidx.compose.ui.graphics.Brush.linearGradient(
                colors = listOf(OfficialGoldLight, OfficialGoldMid, OfficialGoldDeep),
                start = androidx.compose.ui.geometry.Offset(0f, 0f),
                end = androidx.compose.ui.geometry.Offset(s, s),
            )
            drawPath(rosette, brush = gold)
            drawPath(rosette, color = OfficialGoldDeep.copy(alpha = 0.45f), style = Stroke(width = s * 0.045f))
        } else {
            drawPath(rosette, VerifiedBlue)
        }
        val tick = Path().apply {
            moveTo(s * 0.3f, s * 0.51f)
            lineTo(s * 0.44f, s * 0.645f)
            lineTo(s * 0.71f, s * 0.375f)
        }
        drawPath(tick, Color.White, style = Stroke(width = s * 0.105f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

// State ---------------------------------------------------------------------------------------------------------

data class RelayUiState(val busy: Boolean = false, val error: String? = null, val notice: String? = null)

@HiltViewModel
class RelayViewModel @Inject constructor(private val relay: RelayService, private val badges: Badges) : ViewModel() {
    val info: StateFlow<RelayInfo?> = relay.info
    val badgeMap: StateFlow<Map<UserId, Badge>> = badges.all
    private val _state = MutableStateFlow(RelayUiState())
    val state: StateFlow<RelayUiState> = _state.asStateFlow()

    fun want(users: Collection<UserId>) = badges.want(users)

    fun refresh() = viewModelScope.launch { relay.refresh() }

    private fun run(notice: String? = null, done: () -> Unit = {}, block: suspend () -> AppResult<Unit>) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = block()
            _state.update {
                when (result) {
                    is AppResult.Success -> it.copy(busy = false, notice = notice)
                    is AppResult.Failure -> it.copy(busy = false, error = result.error.relayMessage())
                }
            }
            if (result is AppResult.Success) done()
        }
    }

    fun claimTrial(done: () -> Unit = {}) = run("Your 1-month free Verified pass is active!", done) { relay.claimTrial() }
    fun startVerification(done: () -> Unit = {}) = run(done = done) { relay.startVerification() }
    fun startVerificationPlan(months: Int, done: () -> Unit = {}) = run(done = done) { relay.startVerificationPlan(months) }
    fun submitReceipt(request: String, file: Uri, transactionId: String, amount: String, note: String, done: () -> Unit) {
        val paid = amount.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            raw.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return _state.update { s -> s.copy(error = "Check the amount.") }
        }
        run("Receipt sent. The Relay team will check it.", done) { relay.submitReceipt(request, file, transactionId, paid, note) }
    }
    fun cancel(request: String) = run("Request cancelled.") { relay.cancelVerification(request) }
    fun setPushes(announcements: Boolean? = null, updates: Boolean? = null) = run { relay.setPushes(announcements, updates) }
    fun dismiss() = _state.update { it.copy(error = null, notice = null) }
}

fun AppError.relayMessage(upload: com.talkora.core.contracts.RelayUpload? = null): String = when (this) {
    is AppError.InvalidInput if field == "notAdmin" -> "Only the Relay team can do that."
    is AppError.InvalidInput if field == "noSection" -> "You don't have access to this section."
    is AppError.InvalidInput if field == "alreadyVerified" -> "Your account is already verified."
    is AppError.InvalidInput if field == "trialAlreadyUsed" || field == "trialUnavailable" -> "The free trial has ended. Get Verified with a plan via Relay chat."
    is AppError.InvalidInput if field == "invalidKey" -> "That isn't a valid key. Paste only the key itself (for NVIDIA it starts with nvapi-)."
    is AppError.InvalidInput if field == "invalidModel" -> "That model name is too long."
    is AppError.InvalidInput if field == "invalidUrl" -> "The address must start with https://"
    is AppError.InvalidInput if field == "settings" -> "Relay didn't accept these settings. Check each field and try again."
    is AppError.UnsupportedType, is AppError.TooLarge -> when (upload) {
        null -> "Send a photo (JPG, PNG or WebP) or a PDF, up to 5 MB."
        com.talkora.core.contracts.RelayUpload.AVATAR -> "Choose a valid photo (JPG, PNG or WebP)."
        com.talkora.core.contracts.RelayUpload.QR -> "Choose an image (JPG, PNG, WebP or GIF), up to 10 MB."
        com.talkora.core.contracts.RelayUpload.ANNOUNCEMENT -> "Choose an image (up to 10 MB) or an MP4 video (up to 50 MB)."
    }
    else -> toUserMessage()
}

// What a tap on a Relay message asks for -------------------------------------------------------------------------

sealed interface RelayAction {
    /** A quick reply: sends these words. */
    data class Say(val text: String) : RelayAction
    data object StartVerification : RelayAction
    data class UploadReceipt(val request: String) : RelayAction
    data class Cancel(val request: String) : RelayAction
    data class UploadTopupReceipt(val topupId: String) : RelayAction
    data class CancelTopup(val topupId: String) : RelayAction
    data class OpenLink(val url: String) : RelayAction
    data class OpenVideo(val ref: MediaRef) : RelayAction
}

/** What the conversation screen needs to know when the chat is with Relay. */
@androidx.compose.runtime.Immutable
data class RelayChatHooks(
    val info: RelayInfo?,
    val loadingVideo: MediaRef? = null,
    val onAction: (RelayAction) -> Unit,
)

// The chat --------------------------------------------------------------------------------------------------------

/** One-time popup explaining how the Official Relay chat works (shown on first open or after clearing/deleting). */
@Composable
fun RelayIntroDialog(onDismiss: () -> Unit) {
    val colors = TalkoraTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceElevated,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OfficialMark(size = 20.dp)
                Text("Official Relay chat", color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
            }
        },
        text = {
            Text(
                "This is Relay's official account with built-in Relay AI and direct access to the Relay team. Unlike your other chats, messages here aren't end-to-end encrypted so Relay AI and the team can read and help you. Your chats with friends and groups stay end-to-end encrypted.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Got it", color = colors.accent, fontWeight = FontWeight.SemiBold)
            }
        },
    )
}

/** Always at the top of the Relay chat: this chat is the one that isn't end-to-end encrypted. */
@Composable
fun RelayBanner(modifier: Modifier = Modifier) {
    val colors = TalkoraTheme.colors
    Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(14.dp), modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "Official Relay chat with Relay AI. Not end-to-end encrypted so Relay AI and the team can assist you. Your other chats stay private.",
                style = MaterialTheme.typography.labelSmall, color = colors.textSecondary,
            )
        }
    }
}

/** Replies in the support chat all come from "Relay Support"; who actually answered is shown under the message. */
private fun isSupportReply(m: OfficialMessage) = m.kind == OfficialKind.AUTO || m.kind == OfficialKind.AI || m.kind == OfficialKind.ADMIN

/** Who answered a support reply, shown small under it. */
internal fun answeredBy(kind: OfficialKind): String? = when (kind) {
    OfficialKind.AI -> "AI"
    OfficialKind.ADMIN -> "Support team"
    OfficialKind.AUTO -> "Automated reply"
    else -> null
}

private fun labelOf(m: OfficialMessage): String = when (m.kind) {
    OfficialKind.AUTO, OfficialKind.AI, OfficialKind.ADMIN -> "Relay Support"
    OfficialKind.ANNOUNCEMENT -> when (m.announcement?.category) {
        "release" -> "App update"
        "maintenance" -> "Maintenance"
        "security" -> "Security notice"
        "policy" -> "Policy update"
        "feature" -> "New feature"
        "event" -> "Event"
        else -> "Announcement"
    }
    OfficialKind.SYSTEM -> "Relay"
    OfficialKind.VERIFICATION -> "Verification"
    OfficialKind.TOPUP -> "Stars Top-up"
    OfficialKind.WITHDRAW -> "eSewa Payout"
}

/** A message from Relay: always on the left, labelled with who or what wrote it. */
@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun OfficialBubble(
    message: Message,
    official: OfficialMessage,
    info: RelayInfo?,
    /** The newest message in the chat: only its quick replies still make sense. */
    latest: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onAction: (RelayAction) -> Unit,
    onReactionClick: (String) -> Unit = {},
    loadingVideo: MediaRef? = null,
    text: @Composable (String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val announcement = official.kind == OfficialKind.ANNOUNCEMENT
    var bigImage by remember { mutableStateOf<Pair<MediaRef, Boolean>?>(null) }
    val outlineBorder = BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f))
    val outlineColors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent)
    Column(
        Modifier.fillMaxWidth()
            .background(if (selected) colors.accent.copy(alpha = 0.12f) else Color.Transparent)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp),
            color = colors.bubbleIncoming,
            modifier = Modifier
                .widthIn(max = 320.dp)
                .then(if (announcement) Modifier.border(1.dp, colors.accent.copy(alpha = 0.35f), RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp)) else Modifier)
                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 18.dp))
                .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OfficialMark(14.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        labelOf(official),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (official.announcement?.pinned == true) {
                        Spacer(Modifier.width(6.dp))
                        Icon(TalkoraIcons.PinFilled, contentDescription = "Pinned", tint = colors.accent, modifier = Modifier.size(12.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                official.announcement?.image?.let { ref ->
                    AsyncImage(
                        model = ref, contentDescription = "Announcement picture", contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp))
                            .combinedClickable(onClick = { bigImage = ref to false }, onLongClick = onLongClick),
                    )
                    Spacer(Modifier.height(8.dp))
                }
                official.title?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = colors.bubbleIncomingText)
                    Spacer(Modifier.height(4.dp))
                }
                if (official.text.isNotBlank()) text(official.text)
                GuideStepsPart(official.steps)
                if (official.phoneAsk) {
                    // Relay asks for a phone number: type it here, or reply with it.
                    val phoneVm: com.talkora.ui.phone.PhoneViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
                    val phoneState by phoneVm.state.collectAsStateWithLifecycle()
                    com.talkora.ui.phone.PhoneAskPart(
                        state = phoneState,
                        onSave = { draft, done -> phoneVm.save(draft, done) },
                        onTyping = phoneVm::clearError,
                        // Once the chat has moved on (say, the number was sent as a reply), the box goes.
                        canType = latest,
                    )
                }
                official.announcement?.video?.let { ref ->
                    val loadingThis = loadingVideo == ref
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { onAction(RelayAction.OpenVideo(ref)) },
                        enabled = loadingVideo == null,
                        shape = CircleShape,
                        colors = outlineColors,
                        border = outlineBorder,
                    ) {
                        if (loadingThis) {
                            CircularProgressIndicator(strokeWidth = 2.dp, color = colors.accent, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Loading…")
                        } else {
                            Icon(TalkoraIcons.Play, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Play video")
                        }
                    }
                }
                official.announcement?.link?.let { url ->
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { onAction(RelayAction.OpenLink(url)) },
                        shape = CircleShape,
                        colors = outlineColors,
                        border = outlineBorder,
                    ) {
                        Text(if (official.announcement?.category == "release") "Download" else "Open ${Uri.parse(url).host ?: "link"}", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                official.verification?.let { card ->
                    VerificationPart(card, info, onAction, onImage = { bigImage = it to true }, onLongClick = onLongClick)
                }
                official.topup?.let { card ->
                    TopupPart(card, info, onAction, onImage = { bigImage = it to true }, onLongClick = onLongClick)
                }
                official.withdraw?.let { card ->
                    WithdrawPart(card, onImage = { bigImage = it to true }, onLongClick = onLongClick)
                }
                official.ticket?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("Ticket #$it", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                }
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val by = if (isSupportReply(official)) answeredBy(official.kind) else null
                    if (by != null) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = (if (official.kind == OfficialKind.AI) Color(0xFF7C3AED) else colors.accent).copy(alpha = 0.12f),
                        ) {
                            Text(
                                by,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (official.kind == OfficialKind.AI) Color(0xFF7C3AED) else colors.accent,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    Text(message.sentAt.formatMessageClock(), style = MaterialTheme.typography.labelSmall, color = colors.bubbleIncomingTime)
                }
            }
        }
        if (message.reactions.isNotEmpty()) {
            val total = message.reactions.values.sumOf { it.size }
            val emojis = message.reactions.entries.sortedByDescending { it.value.size }.take(3).map { it.key }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(1.dp),
                modifier = Modifier
                    .padding(horizontal = 10.dp)
                    .offset(y = (-7).dp)
                    .clip(CircleShape)
                    .background(colors.surfaceElevated)
                    .border(2.dp, colors.background, CircleShape)
                    .clickable { onReactionClick(emojis.first()) }
                    .semantics { contentDescription = "Reactions: " + emojis.joinToString(" ") + if (total > 1) ", $total" else "" }
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                emojis.forEach { Text(text = it, fontSize = 17.sp) }
                if (total > 1) {
                    Text(
                        text = total.toString(),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(start = 3.dp),
                    )
                }
            }
        }
        if (latest && official.chips.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.widthIn(max = 340.dp)) {
                official.chips.forEach { chip ->
                    Surface(
                        onClick = { onAction(RelayAction.Say(chip)) },
                        // The outline belongs to the Surface, not the modifier: a tappable Surface reserves a 48dp touch
                        // area, and a modifier border would be drawn around that instead of around the pill.
                        shape = RoundedCornerShape(50), color = colors.surfaceElevated,
                        border = BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f)),
                    ) {
                        Text(chip, style = MaterialTheme.typography.labelLarge, color = colors.accent, modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp))
                    }
                }
            }
        }
    }
    bigImage?.let { (ref, isQr) ->
        Dialog(onDismissRequest = { bigImage = null }) {
            Surface(shape = RoundedCornerShape(16.dp), color = if (isQr) Color.White else colors.surfaceElevated) {
                Box {
                    AsyncImage(
                        model = ref,
                        contentDescription = if (isQr) "Payment QR code" else "Announcement picture",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().padding(if (isQr) 12.dp else 8.dp).clickable { bigImage = null },
                    )
                    IconButton(
                        onClick = { bigImage = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f))
                            .size(34.dp),
                    ) {
                        Icon(TalkoraIcons.Close, contentDescription = "Close", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VerificationPart(
    card: VerificationCard,
    info: RelayInfo?,
    onAction: (RelayAction) -> Unit,
    onImage: (MediaRef) -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var confirmCancel by remember { mutableStateOf<String?>(null) }
    val req = card.request
    val current = req != null && info?.request?.id == req
    val open = current && info.request?.status in setOf("awaiting_payment", "needs_more")
    when (card.stage) {
        VerificationStage.PAYMENT, VerificationStage.MORE -> {
            if (card.fee != null) {
                Spacer(Modifier.height(10.dp))
                Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Fee", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        Text("${card.currency.orEmpty()} ${card.fee}".trim(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
                        card.method?.let { Text("Pay with $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
                        card.note?.let { Spacer(Modifier.height(4.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary) }
                    }
                }
            }
            if (card.requirements.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Requirements", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                card.requirements.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = colors.bubbleIncomingText) }
            }
            card.qr?.let { qr ->
                Spacer(Modifier.height(10.dp))
                Surface(color = Color.White, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    AsyncImage(
                        model = qr, contentDescription = "Payment QR code", contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp)
                            .combinedClickable(onClick = { onImage(qr) }, onLongClick = onLongClick),
                    )
                }
                Text("Tap the code to make it bigger.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
            if (open) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onAction(RelayAction.UploadReceipt(req)) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Upload receipt")
                }
                TextButton(onClick = { confirmCancel = req }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel request", color = colors.textSecondary)
                }
            }
        }
        VerificationStage.RECEIVED, VerificationStage.PENDING -> StagePill("Waiting for review", colors.textSecondary)
        VerificationStage.APPROVED -> Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            VerifiedMark(18.dp)
            Spacer(Modifier.width(6.dp))
            Text("Verified", style = MaterialTheme.typography.labelLarge, color = VerifiedBlue, fontWeight = FontWeight.SemiBold)
        }
        VerificationStage.REJECTED -> {
            StagePill("Not approved", colors.destructive)
            card.reason?.let { Text("Reason: $it", style = MaterialTheme.typography.bodySmall, color = colors.bubbleIncomingText, modifier = Modifier.padding(top = 4.dp)) }
        }
        VerificationStage.CANCELLED -> StagePill("Cancelled", colors.textSecondary)
        VerificationStage.REMOVED -> StagePill("Badge removed", colors.textSecondary)
    }
    confirmCancel?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmCancel = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Cancel verification request?", color = colors.textPrimary) },
            text = { Text("You can start a new verification request anytime.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { confirmCancel = null; onAction(RelayAction.Cancel(id)) }) {
                    Text("Cancel request", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = null }) {
                    Text("Keep", color = colors.textSecondary)
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopupPart(
    card: TopupCard,
    info: RelayInfo?,
    onAction: (RelayAction) -> Unit,
    onImage: (MediaRef) -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    var confirmCancel by remember { mutableStateOf<String?>(null) }
    val req = card.request
    val current = req != null && info?.openTopup?.id == req
    val open = current && info?.openTopup?.status in setOf("awaiting_payment", "needs_more")
    when (card.stage) {
        VerificationStage.PAYMENT, VerificationStage.MORE -> {
            if (card.fee != null || card.stars > 0L) {
                Spacer(Modifier.height(10.dp))
                Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text("Star pack", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                        Text(
                            text = buildString {
                                if (card.stars > 0L) append("${card.stars} ★ Stars")
                                if (card.fee != null) {
                                    if (isNotEmpty()) append(" · ")
                                    append("${card.currency.orEmpty()} ${card.fee}".trim())
                                }
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.textPrimary,
                        )
                        card.method?.let { Text("Pay with $it", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary) }
                        card.note?.let { Spacer(Modifier.height(4.dp)); Text(it, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary) }
                    }
                }
            }
            if (card.requirements.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("Payment steps", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                card.requirements.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = colors.bubbleIncomingText) }
            }
            card.qr?.let { qr ->
                Spacer(Modifier.height(10.dp))
                Surface(color = Color.White, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    AsyncImage(
                        model = qr, contentDescription = "Payment QR code", contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp)
                            .combinedClickable(onClick = { onImage(qr) }, onLongClick = onLongClick),
                    )
                }
                Text("Tap the code to make it bigger.", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            }
            if (open) {
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = { onAction(RelayAction.UploadTopupReceipt(req)) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Upload payment screenshot")
                }
                TextButton(onClick = { confirmCancel = req }, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel top-up", color = colors.textSecondary)
                }
            }
        }
        VerificationStage.RECEIVED, VerificationStage.PENDING -> StagePill("Waiting for payment review", colors.textSecondary)
        VerificationStage.APPROVED -> StagePill(
            text = if (card.stars > 0L) "+${card.stars} ★ added to wallet" else "Stars added",
            color = Color(0xFF10B981),
        )
        VerificationStage.REJECTED -> {
            StagePill("Not approved", colors.destructive)
            card.reason?.let { Text("Reason: $it", style = MaterialTheme.typography.bodySmall, color = colors.bubbleIncomingText, modifier = Modifier.padding(top = 4.dp)) }
        }
        VerificationStage.CANCELLED -> StagePill("Cancelled", colors.textSecondary)
        VerificationStage.REMOVED -> StagePill("Closed", colors.textSecondary)
    }
    confirmCancel?.let { id ->
        AlertDialog(
            onDismissRequest = { confirmCancel = null },
            containerColor = colors.surfaceElevated,
            title = { Text("Cancel Star top-up?", color = colors.textPrimary) },
            text = { Text("You can buy Stars again anytime from your Wallet.", color = colors.textSecondary) },
            confirmButton = {
                TextButton(onClick = { confirmCancel = null; onAction(RelayAction.CancelTopup(id)) }) {
                    Text("Cancel top-up", color = colors.destructive, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = null }) {
                    Text("Keep", color = colors.textSecondary)
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun WithdrawPart(
    card: WithdrawCard,
    onImage: (MediaRef) -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val esewaGreen = Color(0xFF60BB46)
    val currency = card.currency.ifBlank { "NPR" }
    fun fmtMoney(amount: Double?): String {
        val v = amount ?: 0.0
        return "$currency ${if (v % 1.0 == 0.0) v.toLong().toString() else "%.2f".format(java.util.Locale.US, v)}"
    }
    fun feeLabel(base: String, fee: Double): String {
        if (card.gross <= 0.0 || fee <= 0.0) return base
        val pct = kotlin.math.round((fee * 100.0 / card.gross) * 100.0) / 100.0
        val pctStr = if (pct.isFinite() && pct % 1.0 == 0.0) {
            "${pct.toLong()}%"
        } else {
            "%.2f".format(java.util.Locale.US, pct).trimEnd('0').trimEnd('.') + "%"
        }
        return "$base ($pctStr)"
    }

    when (card.stage) {
        VerificationStage.APPROVED -> {
            Spacer(Modifier.height(10.dp))
            Surface(
                color = colors.surfaceElevated,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, esewaGreen.copy(alpha = 0.55f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "Relay Payout Bill",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        Surface(shape = CircleShape, color = esewaGreen.copy(alpha = 0.16f)) {
                            Text(
                                text = "Paid · ${card.method}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = esewaGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    card.billNo?.let {
                        Text("Bill #$it", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                    WithdrawFeeLine("Stars redeemed", "${card.stars} ★", colors.textPrimary)
                    if (card.gross > 0.0) WithdrawFeeLine("Gross amount", fmtMoney(card.gross), colors.textPrimary)
                    if (card.txFee > 0.0) WithdrawFeeLine("Transaction fee", "-${fmtMoney(card.txFee)}", colors.textSecondary)
                    if (card.taxAmount > 0.0) WithdrawFeeLine(feeLabel("Tax", card.taxAmount), "-${fmtMoney(card.taxAmount)}", colors.textSecondary)
                    if (card.platformFee > 0.0) WithdrawFeeLine(feeLabel("Platform fee", card.platformFee), "-${fmtMoney(card.platformFee)}", colors.textSecondary)
                    if (card.netAmount > 0.0) {
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Net paid to ${card.method}",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = fmtMoney(card.netAmount),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = esewaGreen,
                            )
                        }
                    }
                    card.esewaRef?.let {
                        Text("eSewa Ref: $it", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                    }
                }
            }
        }
        VerificationStage.PENDING, VerificationStage.RECEIVED -> {
            card.qr?.let { qr ->
                Spacer(Modifier.height(10.dp))
                Surface(color = Color.White, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    AsyncImage(
                        model = qr,
                        contentDescription = "Your eSewa QR",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 180.dp)
                            .padding(8.dp)
                            .combinedClickable(onClick = { onImage(qr) }, onLongClick = onLongClick),
                    )
                }
            }
            if (card.stars > 0L && card.netAmount > 0.0) {
                Spacer(Modifier.height(8.dp))
                Surface(color = colors.surfaceSubtle, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        WithdrawFeeLine("Stars withdrawn", "${card.stars} ★", colors.textPrimary)
                        if (card.txFee > 0.0) WithdrawFeeLine("Transaction fee", "-${fmtMoney(card.txFee)}", colors.textSecondary)
                        if (card.taxAmount > 0.0) WithdrawFeeLine(feeLabel("Tax", card.taxAmount), "-${fmtMoney(card.taxAmount)}", colors.textSecondary)
                        if (card.platformFee > 0.0) WithdrawFeeLine(feeLabel("Platform fee", card.platformFee), "-${fmtMoney(card.platformFee)}", colors.textSecondary)
                        WithdrawFeeLine("Net to ${card.method}", fmtMoney(card.netAmount), esewaGreen, bold = true)
                    }
                }
            }
            StagePill("Processing ${card.method} payout", Color(0xFFF59E0B))
        }
        VerificationStage.REJECTED -> {
            StagePill("Refunded to wallet", colors.destructive)
            card.reason?.let {
                Text("Reason: $it", style = MaterialTheme.typography.bodySmall, color = colors.bubbleIncomingText, modifier = Modifier.padding(top = 4.dp))
            }
        }
        else -> StagePill("eSewa Payout", colors.textSecondary)
    }
}

@Composable
private fun WithdrawFeeLine(label: String, value: String, valueColor: Color, bold: Boolean = false) {
    val colors = TalkoraTheme.colors
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textSecondary, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.labelSmall, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium, color = valueColor)
    }
}

@Composable
private fun StagePill(text: String, color: Color) {
    Spacer(Modifier.height(8.dp))
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.12f)) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = color, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/** A pinned announcement, shown above the Relay chat. */
@Composable
fun RelayPinnedBar(text: String, onOpen: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(onClick = onOpen, color = colors.surfaceSubtle, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 6.dp)) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.PinFilled, contentDescription = null, tint = colors.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("Pinned announcement", style = MaterialTheme.typography.labelSmall, color = colors.accent)
                Text(text, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// Sending the receipt ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiptSheet(
    busy: Boolean,
    error: String?,
    subtitle: String = "Only the Relay team can see it. Someone checks every receipt by hand before you're verified.",
    onDismiss: () -> Unit,
    onSubmit: (Uri, String, String, String) -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    var transaction by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { if (it != null) file = it }
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) file = it }
    val isPdf = file?.let { context.contentResolver.getType(it) == "application/pdf" } == true
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = colors.groupedBackground, shape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 38.dp, topEnd = 38.dp)) {
        androidx.compose.runtime.CompositionLocalProvider(com.talkora.ui.components.LocalGroupedPage provides true) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp),
        ) {
            Text("Send your receipt", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall, color = colors.textSecondary,
            )
            Spacer(Modifier.height(14.dp))
            if (file != null) {
                Surface(shape = RoundedCornerShape(12.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
                    if (isPdf) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(TalkoraIcons.Document, contentDescription = null, tint = colors.textPrimary)
                            Spacer(Modifier.width(10.dp))
                            Text("PDF receipt chosen", color = colors.textPrimary)
                        }
                    } else {
                        AsyncImage(model = file, contentDescription = "Receipt", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp))
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            val outlineColors = ButtonDefaults.outlinedButtonColors(contentColor = colors.accent)
            val outlineBorder = BorderStroke(1.dp, colors.accent.copy(alpha = 0.5f))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !busy, shape = CircleShape, colors = outlineColors, border = outlineBorder,
                ) {
                    Text(if (file == null) "Choose screenshot" else "Change")
                }
                OutlinedButton(
                    onClick = { pickPdf.launch(arrayOf("application/pdf")) },
                    enabled = !busy, shape = CircleShape, colors = outlineColors, border = outlineBorder,
                ) { Text("PDF") }
            }
            Spacer(Modifier.height(12.dp))
            // The app's own fields, with room between them.
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                com.talkora.ui.components.SoftPillTextField(
                    transaction, { transaction = it.take(64) }, placeholder = "Transaction ID (optional)", enabled = !busy, cornerRadius = 18.dp,
                )
                com.talkora.ui.components.SoftPillTextField(
                    amount, { amount = it.filter { c -> c.isDigit() || c == '.' }.take(12) }, placeholder = "Amount paid (optional)", enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), cornerRadius = 18.dp,
                )
                com.talkora.ui.components.SoftPillTextField(
                    note, { note = it.take(500) }, placeholder = "Note (optional)", enabled = !busy, singleLine = false, maxLines = 3, cornerRadius = 18.dp,
                )
            }
            error?.let { Text(it, color = colors.destructive, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = { file?.let { onSubmit(it, transaction, amount, note) } }, enabled = file != null && !busy,
                shape = CircleShape, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                colors = ButtonDefaults.buttonColors(containerColor = colors.accent, contentColor = colors.onAccent),
            ) {
                if (busy) CircularProgressIndicator(strokeWidth = 2.dp, color = colors.onAccent, modifier = Modifier.size(20.dp)) else Text("Send receipt")
            }
        }
    }
    }
}
