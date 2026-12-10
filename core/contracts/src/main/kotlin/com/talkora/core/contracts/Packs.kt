package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow
import java.io.File

/** What a content pack holds. */
enum class PackKind(val label: String) { STICKERS("Stickers"), WALLPAPERS("Wallpapers"), THEMES("Chat themes") }

/** One chat theme in a pack. Colours are 0xFFRRGGBB. */
data class PackTheme(val id: String, val name: String, val from: Long, val to: Long, val text: Long)

/** A sticker or wallpaper picture in a pack: where it is in Relay's storage, and its size in bytes. */
data class PackFile(val path: String, val size: Long)

/**
 * Stickers, wallpapers or chat themes the Relay team publishes. Phones download them inside the app, with no
 * app update, and a pack on the phone updates itself when a new [version] comes out.
 */
data class ContentPack(
    val id: String,
    val kind: PackKind,
    val name: String,
    val description: String,
    val verifiedOnly: Boolean,
    val version: Int,
    /** Download size in bytes. */
    val size: Long,
    val files: List<PackFile> = emptyList(),
    val themes: List<PackTheme> = emptyList(),
    /** Admins only: whether people can see it. */
    val published: Boolean = true,
    /** The festival this pack belongs to (christmas, newyear, nepalinewyear, dashain), or null. */
    val occasion: String? = null,
    /** The festival's name, for showing its packs together as one bundle (Christmas, Dashain), or null. */
    val bundle: String? = null,
    /** Where the bundle goes in lists: festivals in the Relay team's order. */
    val bundleOrder: Int = 0,
)

/** A festival's packs shown together: one download for its stickers, wallpapers and chat themes. */
data class PackBundle(val key: String, val name: String, val packs: List<ContentPack>)

/** Packs of one festival together, in the Relay team's order; packs of no festival each stand alone. */
fun bundlesOf(packs: List<ContentPack>): Pair<List<PackBundle>, List<ContentPack>> {
    val grouped = packs.filter { it.occasion != null }.groupBy { it.occasion!! }
        .map { (key, list) ->
            PackBundle(key, list.firstNotNullOfOrNull { it.bundle } ?: key.replaceFirstChar(Char::uppercase), list.sortedBy { it.kind.ordinal })
        }
        .sortedBy { b -> b.packs.minOf { it.bundleOrder } }
    return grouped to packs.filter { it.occasion == null }
}

/**
 * A festival the Relay team switches on and off. On publishes its packs, sends its greeting to everyone in the
 * Relay chat (once a year), and sets its event app icon if it has one. Off hides its packs again.
 */
data class Occasion(
    val id: String,
    val name: String,
    val title: String,
    val body: String,
    val icon: String?,
    val live: Boolean,
    /** When the greeting last went out, epoch millis, or null if never. */
    val greetedAt: Long?,
    val packs: Int,
    /** The festival's next day, epoch millis: its greeting goes out by itself then. Null until it's set. */
    val nextAt: Long? = null,
    /** Comes back on the same date every year (Christmas, New Year), so the day moves on by itself. */
    val yearly: Boolean = false,
    /** Greets everyone by itself on [nextAt]. */
    val auto: Boolean = true,
)

/** A pack on this phone: its pictures, in the pack's order. */
data class InstalledPack(val pack: ContentPack, val files: List<File>)

interface ContentPacks {
    /** Published packs. Empty until loaded. */
    val catalog: StateFlow<List<ContentPack>>
    /** Packs on this phone, newest download first. */
    val installed: StateFlow<List<InstalledPack>>
    /** Pack id to how much has downloaded, 0..1. */
    val downloading: StateFlow<Map<String, Float>>
    /** The app icon the Relay team set for an event (christmas, newyear, festival), or null. */
    val eventIcon: StateFlow<String?>

    /**
     * Loads the list of packs, at most every few hours unless [force]. Packs on this phone update themselves to
     * the newest version, and ones the Relay team took down are removed. The event icon is checked every time.
     */
    suspend fun refresh(force: Boolean = false): AppResult<Unit>
    suspend fun download(id: String): AppResult<Unit>
    suspend fun remove(id: String)
}
