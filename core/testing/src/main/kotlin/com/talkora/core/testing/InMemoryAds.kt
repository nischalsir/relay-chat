package com.talkora.core.testing

import com.talkora.core.contracts.AdSettings
import com.talkora.core.contracts.AdStatus
import com.talkora.core.contracts.AdsRepository
import com.talkora.core.contracts.AppResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.Instant
import java.time.temporal.ChronoUnit

class InMemoryAds(
    initial: AdStatus = AdStatus(
        settings = AdSettings(adsEnabled = false),
        accountCreatedAt = Instant.now().minus(10, ChronoUnit.DAYS),
        loaded = true,
    ),
) : AdsRepository {
    private val _status = MutableStateFlow(initial)
    override val status: StateFlow<AdStatus> = _status.asStateFlow()

    override suspend fun refresh(): AppResult<AdStatus> = AppResult.Success(_status.value)

    override suspend fun adminSaveSettings(settings: AdSettings): AppResult<AdStatus> {
        _status.update {
            it.copy(
                settings = settings,
                adsNeeded = settings.adsPerReward,
                verifiedDays = settings.verifiedDaysPerReward,
                adsLeftToday = (settings.dailyVerifiedAdCap - it.verifiedAdsToday).coerceAtLeast(0),
                aiAdsRemainingToday = (settings.dailyAiAdCap - it.aiAdsToday).coerceAtLeast(0),
                loaded = true,
            )
        }
        return AppResult.Success(_status.value)
    }
}
