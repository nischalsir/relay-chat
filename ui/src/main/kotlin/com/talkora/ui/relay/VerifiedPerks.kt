package com.talkora.ui.relay

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.graphics.Color
import com.talkora.core.contracts.MediaRef
import com.talkora.core.contracts.RelayInfo
import com.talkora.core.contracts.UserId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Every perk unlocked by an active Relay Verified pass. */
enum class VerifiedPerk(
    val title: String,
    val subtitle: String,
    val detail: String,
) {
    EXCLUSIVE_THEMES(
        title = "Exclusive chat themes",
        subtitle = "18+ rich gradient bubble styles",
        detail = "Unlock Midnight, Gold, Ember, Sunset, Indigo, Berry, and more custom gradient bubble themes across all chats.",
    ),
    CUSTOM_WALLPAPERS(
        title = "Custom photo wallpapers",
        subtitle = "Use any gallery photo behind chats",
        detail = "Set your favourite photos from your gallery as personalized chat backgrounds.",
    ),
    CUSTOM_REACTIONS(
        title = "Custom quick reactions",
        subtitle = "Personalize your 6 reaction emojis",
        detail = "Choose your own 6 quick-reaction emojis for message reactions and double-tap replies.",
    ),
    CUSTOM_APP_ICON(
        title = "Custom app icons",
        subtitle = "Personalize Relay on your home screen",
        detail = "Switch your Relay launcher icon between Classic, Midnight, Emerald, Gold, and Rose.",
    ),
    PIN_MORE_CHATS(
        title = "Pin up to 10 chats",
        subtitle = "Keep more chats at the top (free: 3)",
        detail = "Pin up to 10 important direct or group conversations at the top of your inbox.",
    ),
    LONGER_STORIES(
        title = "60-second video stories",
        subtitle = "Share longer moments (free: 30s)",
        detail = "Trim and share video stories up to a full 60 seconds long instead of 30 seconds.",
    ),
    EXTENDED_NOTES(
        title = "120-character notes",
        subtitle = "Double note length & Verified glow",
        detail = "Write 24-hour status notes up to 120 characters with a subtle Verified ring around your thought bubble.",
    ),
    STORY_VIEWER_SEARCH(
        title = "Search story viewers",
        subtitle = "Find viewers & filter reactions",
        detail = "Instantly search your story viewer list by name and filter people who reacted.",
    ),
    HD_MEDIA_DEFAULT(
        title = "HD media by default",
        subtitle = "Always send crisp photos & videos",
        detail = "Automatically turn on HD quality whenever you share photos or videos without toggling every time.",
    ),
    UNLIMITED_SCHEDULED(
        title = "Unlimited scheduled messages",
        subtitle = "Schedule messages freely (free: 2)",
        detail = "Queue as many scheduled messages as you need across all your chats.",
    ),
    LONGER_BIO(
        title = "300-character bio",
        subtitle = "More room to express yourself",
        detail = "Expand your profile bio from 160 characters up to 300 characters.",
    ),
    FASTER_USERNAME(
        title = "3-day username changes",
        subtitle = "Shorter cooldown (free: 15 days)",
        detail = "Update your @username every 3 days instead of waiting 15 days between changes.",
    ),
    PRIORITY_SUPPORT(
        title = "Priority Relay support",
        subtitle = "Highlighted in the Relay team inbox",
        detail = "Messages you send to the official Relay chat are marked as Verified priority for faster review.",
    ),
    GLOW_RING(
        title = "Verified glow ring",
        subtitle = "Animated blue ring around your photo",
        detail = "Everyone sees a slowly turning blue gradient ring around your profile photo in chats, friends and your profile.",
    ),
    STORY_INSIGHTS(
        title = "Story replays & mentions",
        subtitle = "See who rewatched and who mentioned you",
        detail = "On your own stories, see how many times each friend watched again. Plus a list of chats where friends mentioned you.",
    ),
    MESSAGE_EFFECTS(
        title = "Message effects",
        subtitle = "Send with confetti, hearts, fireworks…",
        detail = "Long-press send to add a full-screen effect that plays when your friend opens the message. Anyone can see effects; only Verified can send them.",
    ),
    TRADING_CARDS(
        title = "Premium profile cards",
        subtitle = "12 Premium card designs, 6 of them holographic",
        detail = "Dress your shareable profile card in any Premium trading-card design: Code, Gold, Silver, the Ember, Tide and Grove collector cards, and the Rainbow, Gold, Aurora, Crystal, Neon and Opal holographic cards. Your public card link shows it too.",
    ),
    PREMIUM_PACKS(
        title = "Verified-only packs",
        subtitle = "Extra sticker, wallpaper & theme packs",
        detail = "Download the sticker, wallpaper and chat-theme packs the Relay team makes only for Verified members, from Profile → Packs.",
    ),
    LONGER_EDITS(
        title = "Edit messages for 1 hour",
        subtitle = "More time to fix a typo (free: 15 min)",
        detail = "Change a message you sent for up to an hour afterwards instead of 15 minutes.",
    ),
    CUSTOM_SOUNDS(
        title = "Your own notification sounds",
        subtitle = "Any sound from your phone",
        detail = "Pick any audio file on your phone as the notification sound for messages, or for one chat.",
    ),
    NAME_STYLES(
        title = "Name styles",
        subtitle = "Gradient colours on your name",
        detail = "Show your display name in a gradient style on your profile, in chats and on your profile card.",
    ),
}

/** Launcher icon presets backed by `<activity-alias>` entries in app/AndroidManifest.xml. */
enum class RelayAppIcon(
    val id: String,
    val label: String,
    val aliasClass: String,
    val previewColor: Color,
    val verifiedOnly: Boolean,
    /** Set for everyone by the Relay team for an event, from Relay admin; never offered in the icon picker. */
    val event: Boolean = false,
) {
    CLASSIC("classic", "Classic", "com.talkora.app.MainActivityClassic", Color(0xFF007AFF), false),
    MIDNIGHT("midnight", "Midnight", "com.talkora.app.MainActivityMidnight", Color(0xFF141824), true),
    EMERALD("emerald", "Emerald", "com.talkora.app.MainActivityEmerald", Color(0xFF10B981), true),
    GOLD("gold", "Gold", "com.talkora.app.MainActivityGold", Color(0xFFF59E0B), true),
    ROSE("rose", "Rose", "com.talkora.app.MainActivityRose", Color(0xFFEC4899), true),
    CHRISTMAS("christmas", "Christmas", "com.talkora.app.MainActivityChristmas", Color(0xFF1F8A4C), false, event = true),
    NEW_YEAR("newyear", "New Year", "com.talkora.app.MainActivityNewYear", Color(0xFF2B1F6E), false, event = true),
    FESTIVAL("festival", "Dashain & Tihar", "com.talkora.app.MainActivityFestival", Color(0xFFFF9F1C), false, event = true),
    ;

    companion object {
        /** Someone's own choice: never an event icon. */
        fun of(id: String?): RelayAppIcon = entries.firstOrNull { it.id == id && !it.event } ?: CLASSIC
        val choices: List<RelayAppIcon> get() = entries.filter { !it.event }
        val events: List<RelayAppIcon> get() = entries.filter { it.event }
    }
}

/** Account-scoped local preferences for Verified perks (HD default, custom quick reactions, custom app icon). */
object VerifiedPrefs {
    private const val PREFS = "relay_verified_prefs"
    private const val KEY_HD = "hd_default"
    private const val KEY_REACTIONS = "quick_reactions"
    private const val KEY_ICON = "app_icon"
    private const val KEY_EVENT = "event_icon"

    val defaultReactions = listOf("❤️", "😂", "😮", "😢", "😡", "👍")
    val reactionPalette = listOf(
        "❤️", "😂", "😮", "😢", "😡", "👍",
        "🔥", "👏", "🎉", "🙏", "💯", "😍",
        "🤯", "😭", "💀", "✨", "🤝", "🥰",
        "😎", "👀", "⚡", "🫶", "🫡", "🥳",
    )

    private val _hdDefault = MutableStateFlow(false)
    val hdDefault: StateFlow<Boolean> = _hdDefault.asStateFlow()

    private val _quickReactions = MutableStateFlow(defaultReactions)
    val quickReactions: StateFlow<List<String>> = _quickReactions.asStateFlow()

    private val _appIcon = MutableStateFlow(RelayAppIcon.CLASSIC)
    val appIcon: StateFlow<RelayAppIcon> = _appIcon.asStateFlow()

    @Volatile
    private var loadedScope: String? = null

    fun load(context: Context, userId: String?) {
        val scope = userId ?: "default"
        if (loadedScope == scope) return
        loadedScope = scope
        val p = context.applicationContext.getSharedPreferences("${PREFS}_$scope", Context.MODE_PRIVATE)
        _hdDefault.value = p.getBoolean(KEY_HD, false)
        val saved = p.getString(KEY_REACTIONS, null)
            ?.split('|')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.take(6)
        _quickReactions.value = if (saved != null && saved.size == 6) saved else defaultReactions
        val iconPrefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val icon = RelayAppIcon.of(iconPrefs.getString(KEY_ICON, null))
        _appIcon.value = icon
        // After settings come back on a fresh install, the launcher still shows the default icon: switch it.
        if (icon != RelayAppIcon.CLASSIC) {
            val app = context.applicationContext
            val shown = runCatching {
                app.packageManager.getComponentEnabledSetting(ComponentName(app.packageName, icon.aliasClass))
            }.getOrNull()
            if (shown != null && shown != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) setAppIcon(context, icon)
        }
    }

    fun setHdDefault(context: Context, userId: String?, enabled: Boolean) {
        val scope = userId ?: "default"
        context.applicationContext.getSharedPreferences("${PREFS}_$scope", Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_HD, enabled).apply()
        _hdDefault.value = enabled
    }

    fun setQuickReactions(context: Context, userId: String?, emojis: List<String>) {
        if (emojis.size != 6) return
        val scope = userId ?: "default"
        context.applicationContext.getSharedPreferences("${PREFS}_$scope", Context.MODE_PRIVATE)
            .edit().putString(KEY_REACTIONS, emojis.joinToString("|")).apply()
        _quickReactions.value = emojis
    }

    /** Switches the enabled launcher activity/alias. Safe no-op in preview/test builds where aliases don't exist. */
    fun setAppIcon(context: Context, icon: RelayAppIcon): Boolean {
        val app = context.applicationContext
        val ok = switchAlias(app, icon)
        if (ok) {
            // Their own choice wins over an event icon.
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_ICON, icon.id).remove(KEY_EVENT).apply()
            _appIcon.value = icon
        }
        return ok
    }

    /**
     * The Relay team's event icon ([eventId] christmas, newyear or festival; null when there's no event). It
     * replaces only the normal icon: someone who chose their own keeps it. When the event ends, the normal one
     * comes back. Nothing happens when it's already showing.
     */
    fun applyEvent(context: Context, eventId: String?) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val event = RelayAppIcon.events.firstOrNull { it.id == eventId }
        val showing = prefs.getString(KEY_EVENT, null)
        val own = RelayAppIcon.of(prefs.getString(KEY_ICON, null))
        val wanted = if (own == RelayAppIcon.CLASSIC) event else null
        if (wanted?.id == showing) return
        if (switchAlias(app, wanted ?: own)) {
            prefs.edit().apply { if (wanted == null) remove(KEY_EVENT) else putString(KEY_EVENT, wanted.id) }.apply()
        }
    }

    private fun switchAlias(app: Context, icon: RelayAppIcon): Boolean {
        val pm = app.packageManager
        val pkg = app.packageName
        val ok = runCatching {
            // Enable the target first so the launcher never briefly loses every icon.
            val target = ComponentName(pkg, icon.aliasClass)
            pm.setComponentEnabledSetting(
                target,
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                PackageManager.DONT_KILL_APP,
            )
            RelayAppIcon.entries.forEach { other ->
                if (other != icon) {
                    runCatching {
                        pm.setComponentEnabledSetting(
                            ComponentName(pkg, other.aliasClass),
                            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                            PackageManager.DONT_KILL_APP,
                        )
                    }
                }
            }
            true
        }.getOrDefault(false)
        return ok
    }
}

/** Info passed when a user taps any Verified or Official badge anywhere in the app. */
@Immutable
data class BadgeTap(
    val userId: UserId,
    val name: String = "",
    val username: String? = null,
    val photo: MediaRef? = null,
    val official: Boolean = false,
    val isMe: Boolean = false,
)

/** App-wide verified state and callbacks provided at the authenticated shell root. */
@Immutable
data class VerifiedContext(
    val isVerified: Boolean = false,
    val info: RelayInfo? = null,
    val myUserId: String? = null,
    val onTapBadge: (BadgeTap) -> Unit = {},
    val onRequirePerk: (VerifiedPerk) -> Unit = {},
    val onOpenVerifiedPage: () -> Unit = {},
)

val LocalVerified = compositionLocalOf { VerifiedContext() }
