package com.talkora.ui.ads

import com.talkora.core.contracts.AdRewardKind
import com.talkora.core.contracts.AdSettings
import com.talkora.core.contracts.AdStatus
import com.talkora.core.contracts.AdUnitIds
import com.talkora.core.contracts.NativeAdPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

class AdsRulesTest {
    private val now = Instant.parse("2026-12-20T12:00:00Z")
    private val today = LocalDate.of(2026, 12, 20)
    private val fourDaysAgo = now.minus(4, ChronoUnit.DAYS)

    private fun enabledStatus(
        adsDone: Int = 6,
        adsNeeded: Int = 10,
        verifiedDays: Int = 7,
        adsLeftToday: Int = 3,
        adsEnabled: Boolean = true,
        rewardedVerifiedEnabled: Boolean = true,
        accountCreatedAt: Instant? = fourDaysAgo,
    ) = AdStatus(
        settings = AdSettings(
            adsEnabled = adsEnabled,
            rewardedVerifiedEnabled = rewardedVerifiedEnabled,
            adsPerReward = adsNeeded,
            verifiedDaysPerReward = verifiedDays,
        ),
        adsDone = adsDone,
        adsNeeded = adsNeeded,
        verifiedDays = verifiedDays,
        adsLeftToday = adsLeftToday,
        accountCreatedAt = accountCreatedAt,
        loaded = true,
    )

    @Test
    fun `popup shows when all rules pass and uses exact live numbers`() {
        val status = enabledStatus(adsDone = 6, adsNeeded = 10, verifiedDays = 7, adsLeftToday = 3)
        assertTrue(
            shouldShowVerifiedAdPopup(
                status = status,
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertEquals("Get Relay Verified free", VERIFIED_AD_POPUP_TITLE)
        assertEquals(
            "Watch 10 short ads to get 7 days of Verified. You've watched 6.",
            verifiedAdPopupMessage(status),
        )
    }

    @Test
    fun `popup never shows when ads are off or daily limit reached`() {
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(adsEnabled = false),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(rewardedVerifiedEnabled = false),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(adsLeftToday = 0),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
    }

    @Test
    fun `popup never offers ads when Google has none to give`() {
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = false,
            ),
        )
    }

    @Test
    fun `popup never shows during a user's first 3 days or when account age is unknown`() {
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(accountCreatedAt = null),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(accountCreatedAt = now.minus(71, ChronoUnit.HOURS)),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertTrue(
            shouldShowVerifiedAdPopup(
                status = enabledStatus(accountCreatedAt = now.minus(72, ChronoUnit.HOURS)),
                now = now,
                today = today,
                lastShownDay = null,
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
    }

    @Test
    fun `popup shows at most once per day`() {
        val status = enabledStatus()
        assertFalse(
            shouldShowVerifiedAdPopup(
                status = status,
                now = now,
                today = today,
                lastShownDay = today.toString(),
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
        assertTrue(
            shouldShowVerifiedAdPopup(
                status = status,
                now = now,
                today = today,
                lastShownDay = today.minusDays(1).toString(),
                openedFromNotification = false,
                inCall = false,
                appLocked = false,
                adReady = true,
            ),
        )
    }

    @Test
    fun `popup never shows when opened from notification, during a call, while locked, or before loaded`() {
        val status = enabledStatus()
        assertFalse(shouldShowVerifiedAdPopup(status, now, today, null, openedFromNotification = true, inCall = false, appLocked = false, adReady = true))
        assertFalse(shouldShowVerifiedAdPopup(status, now, today, null, openedFromNotification = false, inCall = true, appLocked = false, adReady = true))
        assertFalse(shouldShowVerifiedAdPopup(status, now, today, null, openedFromNotification = false, inCall = false, appLocked = true, adReady = true))
        assertFalse(shouldShowVerifiedAdPopup(status.copy(loaded = false), now, today, null, openedFromNotification = false, inCall = false, appLocked = false, adReady = true))
    }

    @Test
    fun `release build never uses Google test ad units`() {
        val releaseWithTestUnits = AdUnitIds(
            rewardedVerified = "ca-app-pub-3940256099942544/5224354917",
            rewardedAi = "ca-app-pub-3940256099942544/5224354917",
            nativeStories = "ca-app-pub-3940256099942544/2247696110",
            nativeChannels = "ca-app-pub-3940256099942544/2247696110",
            enabledInBuild = true,
            isDebug = false,
        )
        assertNull(releaseWithTestUnits.safeRewardedId(AdRewardKind.VERIFIED))
        assertNull(releaseWithTestUnits.safeRewardedId(AdRewardKind.AI))
        assertNull(releaseWithTestUnits.safeNativeId(NativeAdPlacement.STORIES))
        assertNull(releaseWithTestUnits.safeNativeId(NativeAdPlacement.CHANNELS))

        val releaseWithRealUnits = releaseWithTestUnits.copy(
            rewardedVerified = "ca-app-pub-1234567890123456/1111111111",
            nativeStories = "ca-app-pub-1234567890123456/2222222222",
        )
        assertNotNull(releaseWithRealUnits.safeRewardedId(AdRewardKind.VERIFIED))
        assertNotNull(releaseWithRealUnits.safeNativeId(NativeAdPlacement.STORIES))

        val debugWithTestUnits = releaseWithTestUnits.copy(isDebug = true)
        assertNotNull(debugWithTestUnits.safeRewardedId(AdRewardKind.VERIFIED))
        assertNotNull(debugWithTestUnits.safeNativeId(NativeAdPlacement.STORIES))
    }

    @Test
    fun `default AdSettings keeps ads and channel ads off`() {
        val defaults = AdSettings()
        assertFalse(defaults.adsEnabled)
        assertFalse(defaults.nativeChannelsEnabled)
        assertEquals(10, defaults.adsPerReward)
        assertEquals(7, defaults.verifiedDaysPerReward)
        assertEquals(5, defaults.dailyVerifiedAdCap)
    }
}
