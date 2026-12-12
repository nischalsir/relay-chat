package com.talkora.ui.wallet

import androidx.compose.ui.graphics.Color

/**
 * A gift's tier, from its price. The server works out the same tier in gift_catalog (migration v73); this copy only
 * decides how big the animation is and how the badge looks.
 */
enum class GiftTier(val key: String, val label: String, val from: Long, val to: Long, val color: Color) {
    BASIC("basic", "Basic", 1, 50, Color(0xFF94A3B8)),
    STANDARD("standard", "Standard", 51, 250, Color(0xFF22C55E)),
    SPECIAL("special", "Special", 251, 750, Color(0xFF3B82F6)),
    PREMIUM("premium", "Premium", 751, 1_500, Color(0xFFA855F7)),
    LEGENDARY("legendary", "Legendary", 1_501, 3_000, Color(0xFFF59E0B)),
    ULTRA("ultra", "Ultra", 3_001, 5_000, Color(0xFFEF4444));

    /** Every gift plays full screen; this is how big its effects are there, 0 (Basic, Standard) to 3 (Ultra). */
    val effectLevel: Int get() = when (this) {
        BASIC, STANDARD -> 0
        SPECIAL, PREMIUM -> 1
        LEGENDARY -> 2
        ULTRA -> 3
    }

    companion object {
        fun of(stars: Long): GiftTier = entries.lastOrNull { stars >= it.from } ?: BASIC

        /** The server's tier when it sent one, otherwise worked out from the price. */
        fun of(key: String?, stars: Long): GiftTier = entries.firstOrNull { it.key == key } ?: of(stars)
    }
}

/** The seven gift categories, in the order the filter shows them. */
enum class GiftCategory(val key: String, val label: String) {
    LOVE("love", "Love"),
    NATURE("nature", "Nature"),
    ANIMALS("animals", "Animals"),
    CELEBRATION("celebration", "Celebration"),
    LUXURY("luxury", "Luxury"),
    FANTASY("fantasy", "Fantasy"),
    SPECIAL("special", "Special");

    companion object {
        fun of(key: String?): GiftCategory? = entries.firstOrNull { it.key == key }
    }
}

/** The category of a catalogue gift: the server's, else this app's own list. */
fun com.talkora.core.contracts.GiftItem.categoryOrNull(): GiftCategory? =
    GiftCategory.of(category) ?: RelayGifts.byId(id)?.category

fun com.talkora.core.contracts.GiftItem.tierOf(): GiftTier = GiftTier.of(tier, stars)
