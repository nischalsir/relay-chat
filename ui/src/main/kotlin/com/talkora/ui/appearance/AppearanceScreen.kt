package com.talkora.ui.appearance

import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.unit.sp
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.AppearanceRepository
import com.talkora.core.contracts.ChatLook
import com.talkora.core.contracts.ConversationId
import com.talkora.core.contracts.ConversationRepository
import com.talkora.ui.components.TalkoraErrorBanner
import com.talkora.ui.components.toUserMessage
import com.talkora.ui.icons.TalkoraIcons
import com.talkora.ui.profile.SubScreenTopBar
import com.talkora.ui.theme.Bounce
import com.talkora.ui.theme.ChatBackdropView
import com.talkora.ui.theme.ChatBackdrops
import com.talkora.ui.theme.ChatTheming
import com.talkora.ui.theme.ChatThemes
import com.talkora.ui.theme.LocalChatTheme
import com.talkora.ui.theme.TalkoraTheme
import com.talkora.ui.theme.chatBubble
import com.talkora.ui.theme.popOn
import com.talkora.ui.theme.pressScale
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppearanceUiState(
    /** What is shown now. */
    val look: ChatLook = ChatLook(ChatThemes.default.id, ChatBackdrops.DEFAULT),
    /** Null for the default look. */
    val chatName: String? = null,
    /** This chat has its own. */
    val own: Boolean = false,
    val error: String? = null,
)

/** One chat's look when there is a conversationId, otherwise the default for all chats. */
@HiltViewModel
class AppearanceViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val appearance: AppearanceRepository,
    conversations: ConversationRepository,
) : ViewModel() {
    private val id = savedStateHandle.get<String>("conversationId")?.let(::ConversationId)
    private val error = MutableStateFlow<String?>(null)

    val uiState: StateFlow<AppearanceUiState> = combine(
        appearance.observeDefault(),
        id?.let(appearance::observe) ?: flowOf(null),
        id?.let(conversations::observe) ?: flowOf(null),
        error,
    ) { general, own, chat, problem ->
        AppearanceUiState(
            look = own ?: general ?: ChatLook(ChatThemes.default.id, ChatBackdrops.DEFAULT),
            chatName = chat?.title ?: id?.let { "this chat" },
            own = own != null,
            error = problem,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppearanceUiState())

    val textScale = appearance.textScale
    fun setTextScale(scale: Float) = appearance.setTextScale(scale)
    val general = id == null

    fun theme(theme: String) = change(uiState.value.look.copy(theme = theme))

    fun background(background: String) = change(uiState.value.look.copy(background = background))

    fun photo(source: Uri) {
        viewModelScope.launch {
            when (val photo = appearance.importPhoto(source)) {
                is AppResult.Success -> background(photo.value)
                is AppResult.Failure -> error.value = "That picture could not be used."
            }
        }
    }

    fun useDefault() {
        viewModelScope.launch { id?.let { appearance.set(it, null) } }
    }

    fun dismissError() {
        error.value = null
    }

    private fun change(look: ChatLook) {
        viewModelScope.launch { if (id == null) appearance.setDefault(look) else appearance.set(id, look) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AppearanceScreen(
    uiState: AppearanceUiState,
    onBack: () -> Unit,
    onTheme: (String) -> Unit,
    onBackground: (String) -> Unit,
    onPhoto: (Uri) -> Unit,
    onUseDefault: () -> Unit,
    onDismissError: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    val verified = com.talkora.ui.relay.LocalVerified.current
    val vm: AppearanceViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()
    val textScale by vm.textScale.collectAsStateWithLifecycle()
    val currentIcon by com.talkora.ui.relay.VerifiedPrefs.appIcon.collectAsStateWithLifecycle()
    val hdDefault by com.talkora.ui.relay.VerifiedPrefs.hdDefault.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { it?.let(onPhoto) }
    var tab by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableIntStateOf(0) }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        val compactHeight = maxHeight < 560.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp)
                .padding(top = 14.dp),
        ) {
            SubScreenTopBar(title = uiState.chatName?.let { "Theme for $it" } ?: "Chat theme", onBack = onBack)
            Spacer(Modifier.height(14.dp))
            if (!compactHeight) {
                Preview(uiState.look, textScale)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(top = if (compactHeight) 0.dp else 18.dp, bottom = 24.dp),
            ) {
                if (compactHeight) {
                    Preview(uiState.look, textScale)
                    Spacer(Modifier.height(18.dp))
                }
                uiState.error?.let {
                    TalkoraErrorBanner(message = it, onDismiss = onDismissError)
                    Spacer(Modifier.height(12.dp))
                }
                ThemeTabs(tab) { tab = it }
                Spacer(Modifier.height(16.dp))
                if (tab == 0) {
                    // Bubble colours: round swatches, four to a row.
                    Rows(ChatThemes.all, 4) { theme, modifier ->
                        val chosen = theme.id == uiState.look.theme
                        val locked = theme.verifiedOnly && !verified.isVerified
                        val resolved = theme.resolve(colors.isDark)
                        Swatch(theme.name, chosen, locked, resolved.text, Brush.verticalGradient(listOf(resolved.to, resolved.from)), theme.id, modifier) {
                            if (locked) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.EXCLUSIVE_THEMES)
                            else onTheme(theme.id)
                        }
                    }
                } else {
                    // Wallpapers by category, each sliding sideways.
                    val photo = uiState.look.background.startsWith(ChatBackdrops.PHOTO)
                    val photoLocked = !verified.isVerified
                    Heading("Basic")
                    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        item(key = "none") {
                            Tile("Plain", uiState.look.background == ChatBackdrops.NONE, { onBackground(ChatBackdrops.NONE) }, Modifier.width(WALL_TILE)) {
                                Box(Modifier.fillMaxSize().background(colors.background))
                            }
                        }
                        item(key = "photo") {
                            Tile("Your photo", photo, {
                                if (photoLocked) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.CUSTOM_WALLPAPERS)
                                else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }, Modifier.width(WALL_TILE)) {
                                if (photo) ChatBackdropView(uiState.look.background, Modifier.fillMaxSize())
                                else Box(Modifier.fillMaxSize().background(colors.surfaceSubtle))
                                Icon(
                                    TalkoraIcons.Image, contentDescription = null, tint = if (photo) Color.White else colors.textPrimary,
                                    modifier = Modifier.align(Alignment.Center).size(24.dp),
                                )
                                if (photoLocked) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(6.dp)
                                            .size(18.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.45f)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        com.talkora.ui.relay.VerifiedMark(size = 13.dp)
                                    }
                                }
                            }
                        }
                    }
                    ChatBackdrops.categories().forEach { (title, backdrops) ->
                        Spacer(Modifier.height(18.dp))
                        Heading(title)
                        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(backdrops.size, key = { backdrops[it].id }) { i ->
                                val backdrop = backdrops[i]
                                Tile(backdrop.name, backdrop.id == uiState.look.background, { onBackground(backdrop.id) }, Modifier.width(WALL_TILE)) {
                                    Box(Modifier.fillMaxSize().background(colors.background))
                                    ChatBackdropView(backdrop.id, Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
                if (vm.general) {
                    Spacer(Modifier.height(24.dp))
                    TextSizeChooser(vm = vm, scale = textScale)
                    Heading("App icon")
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        com.talkora.ui.relay.RelayAppIcon.entries.forEach { icon ->
                            val selected = currentIcon == icon
                            val locked = icon.verifiedOnly && !verified.isVerified
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        if (locked) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.CUSTOM_APP_ICON)
                                        else com.talkora.ui.relay.VerifiedPrefs.setAppIcon(context, icon)
                                    }
                                    .padding(vertical = 4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(icon.previewColor)
                                        .then(if (selected) Modifier.border(2.5.dp, colors.accent, RoundedCornerShape(14.dp)) else Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("R", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                                    if (locked) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(3.dp)
                                                .size(15.dp)
                                                .clip(CircleShape)
                                                .background(Color.Black.copy(alpha = 0.5f)),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            com.talkora.ui.relay.VerifiedMark(size = 11.dp)
                                        }
                                    }
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = icon.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (selected) colors.accent else colors.textSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(20.dp))
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = colors.surfaceElevated,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!verified.isVerified) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.HD_MEDIA_DEFAULT)
                                        else com.talkora.ui.relay.VerifiedPrefs.setHdDefault(context, verified.myUserId, !hdDefault)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("HD media by default", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                        if (!verified.isVerified) com.talkora.ui.relay.VerifiedMark(size = 14.dp)
                                    }
                                    Text("Always send photos & videos in HD", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                                androidx.compose.material3.Switch(
                                    checked = verified.isVerified && hdDefault,
                                    onCheckedChange = {
                                        if (!verified.isVerified) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.HD_MEDIA_DEFAULT)
                                        else com.talkora.ui.relay.VerifiedPrefs.setHdDefault(context, verified.myUserId, it)
                                    },
                                )
                            }
                            androidx.compose.material3.HorizontalDivider(color = colors.divider.copy(alpha = 0.5f))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (!verified.isVerified) verified.onRequirePerk(com.talkora.ui.relay.VerifiedPerk.CUSTOM_REACTIONS)
                                        else verified.onOpenVerifiedPage()
                                    }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Custom quick reactions", style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                                        if (!verified.isVerified) com.talkora.ui.relay.VerifiedMark(size = 14.dp)
                                    }
                                    Text("Choose your 6 quick-reaction emojis", style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                                }
                                Icon(TalkoraIcons.ChevronRight, null, tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
                if (uiState.chatName != null && uiState.own) {
                    Spacer(Modifier.height(20.dp))
                    val interaction = remember { MutableInteractionSource() }
                    Surface(
                        onClick = onUseDefault,
                        interactionSource = interaction,
                        shape = CircleShape,
                        color = colors.surfaceSubtle,
                        modifier = Modifier.fillMaxWidth().pressScale(interaction),
                    ) {
                        Text(
                            "Use my default theme here",
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 15.dp),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "Only you see this. It stays on this phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

private val WALL_TILE = 92.dp

/** Chat bubble | Wallpaper. */
@Composable
private fun ThemeTabs(selected: Int, onSelect: (Int) -> Unit) {
    val colors = TalkoraTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(colors.surfaceSubtle)
            .padding(4.dp),
    ) {
        listOf("Chat bubble", "Wallpaper").forEachIndexed { i, label ->
            val on = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (on) colors.surfaceElevated else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp)
                    .semantics { this.selected = on },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) colors.textPrimary else colors.textSecondary,
                )
            }
        }
    }
}

/** A round colour swatch for bubble colours. */
@Composable
private fun Swatch(
    name: String, chosen: Boolean, locked: Boolean, checkTint: Color, fill: Brush, id: String,
    modifier: Modifier, onClick: () -> Unit,
) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val ring by animateDpAsState(if (chosen) 3.dp else 0.dp, Bounce.soft(), label = "swatchRing")
    Column(
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = chosen },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth(0.82f)
                .pressScale(interaction, pressedScale = 0.9f)
                .aspectRatio(1f)
                .border(BorderStroke(ring, colors.textPrimary), CircleShape)
                .padding(if (chosen) 5.dp else 0.dp)
                .clip(CircleShape)
                .background(fill),
        ) {
            if (chosen) {
                Icon(TalkoraIcons.Check, contentDescription = null, tint = checkTint, modifier = Modifier.align(Alignment.Center).size(20.dp).popOn(id))
            } else if (locked) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.35f)),
                    contentAlignment = Alignment.Center,
                ) {
                    com.talkora.ui.relay.VerifiedMark(size = 14.dp)
                }
            }
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            color = if (chosen) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Heading(text: String) = Text(
    text = text,
    style = MaterialTheme.typography.labelLarge,
    fontWeight = FontWeight.SemiBold,
    color = TalkoraTheme.colors.textSecondary,
    modifier = Modifier.padding(start = 4.dp, bottom = 10.dp),
)

@Composable
private fun <T> Rows(items: List<T>, columns: Int, tile: @Composable (T, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { tile(it, Modifier.weight(1f)) }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(
    name: String, chosen: Boolean, onClick: () -> Unit, modifier: Modifier,
    content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val colors = TalkoraTheme.colors
    val interaction = remember { MutableInteractionSource() }
    val ring by animateDpAsState(if (chosen) 3.dp else 1.dp, Bounce.soft(), label = "ring")
    Column(
        modifier = modifier
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .semantics(mergeDescendants = true) { selected = chosen },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .pressScale(interaction, pressedScale = 0.9f)
                .aspectRatio(1f)
                .clip(RoundedCornerShape(20.dp)),
        ) {
            content()
            Box(
                Modifier
                    .fillMaxSize()
                    .border(BorderStroke(ring, if (chosen) colors.textPrimary else colors.surfaceBorder), RoundedCornerShape(20.dp)),
            )
        }
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            color = if (chosen) colors.textPrimary else colors.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** The real thing, small. */
@Composable
private fun Preview(look: ChatLook, textScale: Float) {
    val colors = TalkoraTheme.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    ChatTheming(look) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, colors.surfaceBorder),
            color = colors.background,
            modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp),
        ) {
            Box(Modifier.clip(RoundedCornerShape(24.dp))) {
                Crossfade(look.background, animationSpec = tween(320), label = "backdrop", modifier = Modifier.matchParentSize()) {
                    ChatBackdropView(it, Modifier.fillMaxSize())
                }
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                        density.density,
                        density.fontScale * textScale,
                    ),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
                    ) {
                        Bubble("Is this the new look?", false, Modifier)
                        Bubble("It is. Pick what feels like you.", true, Modifier.align(Alignment.End).popOn(look.theme, from = 0.86f, onFirst = false))
                        Bubble("Nice ✨", false, Modifier)
                    }
                }
            }
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean, modifier: Modifier) {
    val colors = TalkoraTheme.colors
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier
            .widthIn(max = 260.dp)
            .then(if (mine) Modifier.chatBubble(LocalChatTheme.current, shape) else Modifier.clip(shape).background(colors.bubbleIncoming))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(
            text, style = MaterialTheme.typography.bodyLarge,
            color = if (mine) colors.bubbleOutgoingText else colors.bubbleIncomingText,
        )
    }
}

@Composable
private fun TextSizeChooser(vm: AppearanceViewModel, scale: Float) {
    if (!vm.general) return
    val colors = TalkoraTheme.colors
    Heading("Text size")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(0.9f to "Small", 1f to "Default", 1.15f to "Large", 1.3f to "Largest").forEach { (value, label) ->
            val on = kotlin.math.abs(scale - value) < 0.01f
            Surface(
                onClick = { vm.setTextScale(value) },
                shape = RoundedCornerShape(14.dp),
                color = if (on) colors.accent else colors.surfaceSubtle,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                ) {
                    Text(
                        "Aa",
                        fontSize = (15 * value).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (on) colors.onAccent else colors.textPrimary,
                        maxLines = 1,
                    )
                    Text(
                        label,
                        fontSize = 11.sp,
                        color = if (on) colors.onAccent else colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}
