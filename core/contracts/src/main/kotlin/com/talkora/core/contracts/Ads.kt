package com.talkora.core.contracts

import kotlinx.coroutines.flow.StateFlow
import java.time.Instant

/** Which reward a user is watching a Rewarded Ad to earn. */
enum class AdRewardKind(val customData: String) {
    VERIFIED("verified"),
    AI("ai"),
}

/** Allowed placement slots for Native Ads (never private chats or chat list). */
enum class NativeAdPlacement {
    STORIES,
    CHANNELS,
}

/** AdMob ad unit IDs configured at build time from local.properties. */
data class AdUnitIds(
    val rewardedVerified: String = "",
    val rewardedAi: String = "",
    val nativeStories: String = "",
    val nativeChannels: String = "",
    val enabledInBuild: Boolean = false,
    val isDebug: Boolean = false,
) {
    fun safeRewardedId(kind: AdRewardKind): String? = sanitize(
        when (kind) {
            AdRewardKind.VERIFIED -> rewardedVerified
            AdRewardKind.AI -> rewardedAi
        },
    )

    fun safeNativeId(placement: NativeAdPlacement): String? = sanitize(
        when (placement) {
            NativeAdPlacement.STORIES -> nativeStories
            NativeAdPlacement.CHANNELS -> nativeChannels
        },
    )

    private fun sanitize(raw: String): String? {
        if (!enabledInBuild) return null
        val clean = raw.trim()
        if (clean.isBlank()) return null
        if (!isDebug && isGoogleTestAdUnit(clean)) return null
        return clean
    }

    companion object {
        private const val GOOGLE_TEST_PUBLISHER = "3940256099942544"
        private val GOOGLE_TEST_SUFFIXES = setOf(
            "5224354917",
            "1712485313",
            "5354046379",
            "6978759866",
            "2247696110",
            "1044960115",
            "6300978111",
            "1033173712",
        )

        fun isGoogleTestAdUnit(unitId: String): Boolean {
            val clean = unitId.trim()
            if (clean.contains(GOOGLE_TEST_PUBLISHER)) return true
            val suffix = clean.substringAfterLast('/')
            return suffix in GOOGLE_TEST_SUFFIXES
        }
    }
}

/** Editable server-wide ad settings (managed from Relay Admin -> Settings). */
data class AdSettings(
    val adsEnabled: Boolean = false,
    val rewardedVerifiedEnabled: Boolean = true,
    val rewardedAiEnabled: Boolean = true,
    val nativeStoriesEnabled: Boolean = true,
    val nativeChannelsEnabled: Boolean = false,
    val adsPerReward: Int = 10,
    val verifiedDaysPerReward: Int = 7,
    val dailyVerifiedAdCap: Int = 5,
    val aiDailyFreeLimit: Int = 10,
    val aiBonusPerAd: Int = 5,
    val dailyAiAdCap: Int = 3,
    val storyAdInterval: Int = 3,
    val channelAdInterval: Int = 5,
)

/** Live server ad config + today's rewarded ad progress for the signed-in user. */
data class AdStatus(
    val settings: AdSettings = AdSettings(),
    val adsDone: Int = 0,
    val adsNeeded: Int = 10,
    val verifiedDays: Int = 7,
    val adsLeftToday: Int = 5,
    val verifiedAdsToday: Int = 0,
    val verifiedUntil: Instant? = null,
    val accountCreatedAt: Instant? = null,
    val aiAdsToday: Int = 0,
    val aiAdsRemainingToday: Int = 3,
    val aiBonusToday: Int = 0,
    val aiUsedToday: Int = 0,
    val aiLimitReached: Boolean = false,
    val loaded: Boolean = false,
) {
    val canWatchVerifiedAd: Boolean
        get() = settings.adsEnabled && settings.rewardedVerifiedEnabled && adsLeftToday > 0

    val canWatchAiAd: Boolean
        get() = settings.adsEnabled && settings.rewardedAiEnabled && aiAdsRemainingToday > 0

    fun nativeEnabled(placement: NativeAdPlacement): Boolean =
        settings.adsEnabled && when (placement) {
            NativeAdPlacement.STORIES -> settings.nativeStoriesEnabled
            NativeAdPlacement.CHANNELS -> settings.nativeChannelsEnabled
        }
}

/** Server-backed ad configuration, rewarded-ad progress, and admin settings updates. */
interface AdsRepository {
    val status: StateFlow<AdStatus>
    suspend fun refresh(): AppResult<AdStatus>
    suspend fun adminSaveSettings(settings: AdSettings): AppResult<AdStatus>
}
