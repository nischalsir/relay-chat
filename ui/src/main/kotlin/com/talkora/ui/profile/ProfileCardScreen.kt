package com.talkora.ui.profile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.ProfileRepository
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.relay.LocalVerified
import com.talkora.ui.relay.VerifiedPerk
import com.talkora.ui.theme.TalkoraTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

/** Saves the card design and the public-page switch. Shows the choice at once and undoes it if saving fails. */
@HiltViewModel
class ProfileCardViewModel @Inject constructor(
    private val profiles: ProfileRepository,
) : ViewModel() {
    var pendingDesign by mutableStateOf<CardDesign?>(null)
        private set
    var pendingPublic by mutableStateOf<Boolean?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    /** [design] null keeps the saved one (a lapsed Verified design stays saved for when they renew). */
    fun save(design: CardDesign?, public: Boolean) {
        if (design != null) pendingDesign = design
        pendingPublic = public
        val effectiveDesign = pendingDesign
        val effectivePublic = pendingPublic ?: public
        problem = null
        saving = true
        job?.cancel()
        job = viewModelScope.launch {
            when (val result = profiles.setProfileCard(effectiveDesign?.key, effectivePublic)) {
                is AppResult.Success -> Unit
                is AppResult.Failure -> problem = result.error.toUserMessage()
            }
            pendingDesign = null
            pendingPublic = null
            saving = false
        }
    }

    fun clearProblem() {
        problem = null
    }
}

/** "My QR code": the person's trading card, its designs, and ways to share it. */
@Composable
fun MyCodeScreen(
    name: String,
    username: String,
    photo: MediaRef?,
    cardDesign: String,
    cardPublic: Boolean,
    onBack: () -> Unit,
    onScan: () -> Unit,
    vm: ProfileCardViewModel = hiltViewModel(),
) {
    val colors = TalkoraTheme.colors
    val context = LocalContext.current
    val verified = LocalVerified.current
    val scope = rememberCoroutineScope()

    val saved = vm.pendingDesign ?: CardDesigns.fromKey(cardDesign)
    val public = vm.pendingPublic ?: cardPublic
    val shown = CardDesigns.shown(saved, verified.isVerified)
    val link = Invite.webLink(username)
    val face = CardFace(name.ifBlank { username }, username, photo, verified.isVerified, link)
    val qr = remember(link) { qrBitmap(link, 600).asImageBitmap() }
    val layer = rememberGraphicsLayer()
    var exporting by remember { mutableStateOf(false) }
    // A locked design tapped in the gallery: shown on the big card to try it, never saved or shared.
    var previewing by remember { mutableStateOf<CardDesign?>(null) }
    var filter by remember { mutableStateOf(DesignFilter.ALL) }

    fun withCardImage(action: suspend (Bitmap) -> Unit) {
        if (previewing != null) {
            Toast.makeText(context, "This is a preview. Get Relay Verified to use this design.", Toast.LENGTH_SHORT).show()
            return
        }
        if (exporting) return
        exporting = true
        scope.launch {
            try {
                action(cardImage(layer))
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                Toast.makeText(context, "Couldn't make the card image. Try again.", Toast.LENGTH_SHORT).show()
            } finally {
                exporting = false
            }
        }
    }

    com.talkora.ui.components.GroupedPage {
        val scroll = rememberScrollState()
        val density = androidx.compose.ui.platform.LocalDensity.current
        // The card sits above the page and shrinks as the page scrolls, down to [CARD_SMALLEST] of its size,
        // so it stays in view while picking a design. The page starts below the full-size card.
        var headHeight by remember { mutableIntStateOf(0) }
        var cardHeight by remember { mutableIntStateOf(0) }
        Box(Modifier.fillMaxSize().background(colors.groupedBackground)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(scroll)
                .padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.height(with(density) { (headHeight + cardHeight).toDp() }))
            previewing?.let { design ->
                Spacer(Modifier.height(16.dp))
                PreviewNotice(
                    design,
                    onUnlock = { verified.onRequirePerk(VerifiedPerk.TRADING_CARDS) },
                    onClose = { previewing = null },
                )
            }
            if (shown != saved && previewing == null) {
                Spacer(Modifier.height(16.dp))
                LapsedNotice(saved, onRenew = { verified.onRequirePerk(VerifiedPerk.TRADING_CARDS) })
            }
            vm.problem?.let { problem ->
                Spacer(Modifier.height(12.dp))
                Text(
                    problem,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.destructive,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Spacer(Modifier.height(22.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CardAction(TalkoraIcons.Forward, "Share card", busy = exporting, modifier = Modifier.weight(1f)) {
                    withCardImage { bitmap -> shareCard(context, bitmap, username, link) }
                }
                CardAction(TalkoraIcons.Copy, "Copy link", modifier = Modifier.weight(1f)) {
                    copyLink(context, link)
                    val note = if (public) "Link copied" else "Link copied. Turn on Public card so it shows your card."
                    Toast.makeText(context, note, Toast.LENGTH_SHORT).show()
                }
                CardAction(TalkoraIcons.Download, "Save image", busy = exporting, modifier = Modifier.weight(1f)) {
                    withCardImage { bitmap ->
                        val ok = saveCard(context, bitmap, username)
                        Toast.makeText(context, if (ok) "Card saved to Pictures/Relay" else "Couldn't save the card", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            Spacer(Modifier.height(26.dp))
            SectionTitle("Card design")
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DesignFilter.entries.forEach { f ->
                    val on = f == filter
                    Surface(
                        onClick = { filter = f },
                        shape = CircleShape,
                        color = if (on) colors.accent else colors.surfaceSubtle,
                        modifier = Modifier.semantics { role = Role.Tab; selected = on },
                    ) {
                        Text(
                            "${f.label} · ${CardDesign.entries.count(f.includes)}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (on) colors.onAccent else colors.textPrimary,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            val showing = CardDesign.entries.filter(filter.includes)
            LazyRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(showing, key = { it.key }) { design ->
                    val locked = CardDesigns.locked(design, verified.isVerified)
                    DesignChoice(
                        design = design,
                        face = face,
                        qr = qr,
                        selected = design == (previewing ?: saved),
                        locked = locked,
                        modifier = Modifier.width(104.dp),
                        onClick = {
                            if (locked) {
                                previewing = design
                            } else {
                                previewing = null
                                if (design != saved) vm.save(design, public)
                            }
                        },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                "Mint, Bloom and Pop are free. The other ${CardDesign.entries.count { it.premium }}, including the " +
                    "${CardDesign.entries.count { it.holo }} holographic cards, come with Relay Verified. Tap a locked card to preview it.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                modifier = Modifier.fillMaxWidth(),
            )

            Spacer(Modifier.height(22.dp))
            Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Public card", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Spacer(Modifier.height(2.dp))
                        Text(
                            if (public) {
                                "Anyone with your link sees this card: your photo, name and @username."
                            } else {
                                "Off: your link only shows @$username. Turn on to show this card on the web."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    com.talkora.ui.components.IosSwitch(checked = public, onCheckedChange = { vm.save(null, it) })
                }
            }

            Spacer(Modifier.height(18.dp))
            Text(
                "Friends scan your card in Relay (Settings → My QR code → Scan a code), or open the link, to add you.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(16.dp))
            Surface(
                onClick = onScan,
                shape = RoundedCornerShape(24.dp),
                color = colors.accent,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("Scan a code", style = MaterialTheme.typography.titleSmall, color = colors.onAccent)
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Column(
            Modifier
                .fillMaxWidth()
                .background(colors.groupedBackground)
                .statusBarsPadding()
                .padding(horizontal = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.onSizeChanged { headHeight = it.height }.padding(top = 6.dp)) {
                SubScreenTopBar(title = "My QR code", onBack = onBack)
                Spacer(Modifier.height(20.dp))
            }
            TiltingCard(
                Modifier
                    .fillMaxWidth(0.84f)
                    .widthIn(max = 360.dp)
                    // Scroll is read while laying out, so scrolling only re-measures this box.
                    .layout { measurable, constraints ->
                        val card = measurable.measure(constraints)
                        val full = card.height
                        val taken = scroll.value.coerceIn(0, (full * (1f - CARD_SMALLEST)).toInt())
                        val scale = if (full > 0) (full - taken) / full.toFloat() else 1f
                        layout(card.width, full - taken) {
                            card.placeWithLayer(0, 0) {
                                scaleX = scale
                                scaleY = scale
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0f)
                            }
                        }
                    }
                    .onSizeChanged { cardHeight = it.height },
            ) {
                TradingCard(
                    design = previewing ?: shown,
                    face = face,
                    qr = qr,
                    animated = true,
                    // Recorded so Share and Save draw exactly what is on screen.
                    modifier = Modifier.drawWithContent {
                        layer.record { this@drawWithContent.drawContent() }
                        drawLayer(layer)
                    },
                )
            }
        }
        }
    }
}

/** How small the card gets while scrolling the page, as a share of its full size. */
private const val CARD_SMALLEST = 0.42f

/** Leans toward the finger while dragged, and springs back flat. */
@Composable
private fun TiltingCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val tiltX = remember { Animatable(0f) }
    val tiltY = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Box(
        modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragEnd = {
                        scope.launch { tiltX.animateTo(0f, spring(dampingRatio = 0.45f)) }
                        scope.launch { tiltY.animateTo(0f, spring(dampingRatio = 0.45f)) }
                    },
                    onDragCancel = {
                        scope.launch { tiltX.animateTo(0f) }
                        scope.launch { tiltY.animateTo(0f) }
                    },
                ) { change, drag ->
                    change.consume()
                    scope.launch { tiltY.snapTo((tiltY.value + drag.x / 12f).coerceIn(-14f, 14f)) }
                    scope.launch { tiltX.snapTo((tiltX.value - drag.y / 12f).coerceIn(-14f, 14f)) }
                }
            }
            .graphicsLayer {
                rotationX = tiltX.value
                rotationY = tiltY.value
                cameraDistance = 14f * density
            },
    ) { content() }
}

@Composable
private fun LapsedNotice(saved: CardDesign, onRenew: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(18.dp), color = colors.accentSoft, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                "${saved.label} is a Verified design. Your card shows Mint until you renew.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            Surface(onClick = onRenew, shape = CircleShape, color = colors.accent) {
                Text(
                    "Renew",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onAccent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = TalkoraTheme.colors.textPrimary,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun CardAction(icon: ImageVector, label: String, modifier: Modifier = Modifier, busy: Boolean = false, onClick: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(
        onClick = onClick,
        enabled = !busy,
        shape = RoundedCornerShape(16.dp),
        color = colors.groupedCard,
        modifier = modifier.height(72.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (busy) {
                CircularProgressIndicator(color = colors.accent, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.height(6.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = colors.accent)
        }
    }
}

@Composable
private fun DesignChoice(
    design: CardDesign,
    face: CardFace,
    qr: ImageBitmap,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = TalkoraTheme.colors
    val shape = RoundedCornerShape(14.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.semantics {
            role = Role.RadioButton
            this.selected = selected
            contentDescription = design.label + (if (design.holo) ", holographic" else "") +
                (if (design.premium) ", Premium" else ", Free") + if (locked) ", locked, tap to preview" else ""
        },
    ) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = colors.background,
            border = BorderStroke(if (selected) 2.5.dp else 1.dp, if (selected) colors.accent else colors.surfaceBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.padding(5.dp)) {
                TradingCard(design, face, qr, Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)))
                if (locked) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(colors.background.copy(alpha = 0.92f))
                            .border(1.dp, colors.surfaceBorder, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) { Icon(TalkoraIcons.Lock, contentDescription = null, tint = colors.textPrimary, modifier = Modifier.size(12.dp)) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            design.label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
        )
        Spacer(Modifier.height(3.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            DesignTag(if (design.premium) "Premium" else "Free", if (design.premium) colors.accent else Color(0xFF16A34A))
            if (design.holo) DesignTag("Holo", null)
        }
    }
}

// ---- Card image: share, save, copy ----------------------------------------------------------------

private suspend fun cardImage(layer: GraphicsLayer): Bitmap {
    val image = layer.toImageBitmap().asAndroidBitmap()
    // Hardware bitmaps cannot be compressed on every version; make a plain copy.
    return if (Build.VERSION.SDK_INT >= 26 && image.config == Bitmap.Config.HARDWARE) {
        image.copy(Bitmap.Config.ARGB_8888, false)
    } else {
        image
    }
}

private fun cardFileName(username: String) = "relay-card-$username.png"

private suspend fun shareCard(context: Context, bitmap: Bitmap, username: String, link: String) {
    val file = withContext(Dispatchers.IO) {
        val folder = File(context.cacheDir, "shared").apply { mkdirs() }
        File(folder, cardFileName(username)).also { out -> out.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("image/png")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_TEXT, "Add me on Relay (@$username): $link")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = ClipData.newRawUri(null, uri)
    context.startActivity(Intent.createChooser(send, "Share your Relay card"))
}

/** Into Pictures/Relay; on Android 9 and older, into the app's own pictures folder (no permission needed). */
private suspend fun saveCard(context: Context, bitmap: Bitmap, username: String): Boolean = withContext(Dispatchers.IO) {
    try {
        val name = cardFileName(username)
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
                put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Relay")
            }
            val target = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("no target")
            (context.contentResolver.openOutputStream(target) ?: throw IOException("no stream")).use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        } else {
            val folder = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: throw IOException("no storage")
            File(folder, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        true
    } catch (e: IOException) {
        false
    } catch (e: SecurityException) {
        false
    }
}

private fun copyLink(context: Context, link: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("Relay card link", link))
}

/** The gallery's filters. */
private enum class DesignFilter(val label: String, val includes: (CardDesign) -> Boolean) {
    ALL("All", { true }),
    FREE("Free", { !it.premium }),
    PREMIUM("Premium", { it.premium }),
    HOLO("Holographic", { it.holo }),
}

/** A small label under a design: Free, Premium, or a rainbow Holo. */
@Composable
private fun DesignTag(text: String, color: Color?) {
    val holo = Brush.linearGradient(listOf(Color(0xFFFF6B8B), Color(0xFFFFD36B), Color(0xFF6BE4FF), Color(0xFFB98BFF)))
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .then(if (color != null) Modifier.background(color.copy(alpha = 0.14f)) else Modifier.background(holo))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text(text, fontSize = 9.sp, fontWeight = FontWeight.Bold, color = color ?: Color(0xFF1A1A2E))
    }
}

/** Shown while a locked design is on the big card. */
@Composable
private fun PreviewNotice(design: CardDesign, onUnlock: () -> Unit, onClose: () -> Unit) {
    val colors = TalkoraTheme.colors
    Surface(shape = RoundedCornerShape(18.dp), color = colors.surfaceSubtle, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Text(
                "Previewing ${design.label}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = colors.textPrimary,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                (if (design.holo) "A holographic Premium design. " else "A Premium design. ") + "Get Relay Verified to use it and share it.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                com.talkora.ui.components.KitPillButton("Unlock with Verified", onClick = onUnlock)
                androidx.compose.material3.TextButton(onClick = onClose) { Text("Back to my card", color = colors.textSecondary) }
            }
        }
    }
}
