package com.talkora.ui.ads

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talkora.core.contracts.AdRewardKind
import com.talkora.core.contracts.AdStatus
import com.talkora.core.contracts.AdsRepository
import com.talkora.core.contracts.AppResult
import com.talkora.core.contracts.RelayService
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RewardedAdUiState(
    val refreshing: Boolean = false,
    val busy: Boolean = false,
    val verifying: Boolean = false,
    val offline: Boolean = false,
    val noAdAvailable: Boolean = false,
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class AdsViewModel @Inject constructor(
    private val ads: AdsRepository,
    private val relay: RelayService,
    val engine: AdMobEngine,
) : ViewModel() {
    val status: StateFlow<AdStatus> = ads.status
    val loadStates: StateFlow<Map<AdRewardKind, RewardedLoadState>> = engine.rewardedLoadState

    private val _rewardUi = MutableStateFlow(RewardedAdUiState())
    val rewardUi: StateFlow<RewardedAdUiState> = _rewardUi.asStateFlow()

    fun refresh() {
        val online = engine.isOnline()
        _rewardUi.update { it.copy(refreshing = true, offline = !online) }
        viewModelScope.launch {
            val res = ads.refresh()
            val stillOnline = engine.isOnline()
            _rewardUi.update {
                when (res) {
                    is AppResult.Success -> it.copy(refreshing = false, offline = !stillOnline)
                    is AppResult.Failure -> it.copy(
                        refreshing = false,
                        offline = !stillOnline,
                        error = if (!stillOnline) "You're offline. Connect to the internet to check progress and watch ads." else null,
                    )
                }
            }
            if (res is AppResult.Success) preloadForUser()
        }
    }

    fun preloadForUser() {
        val s = status.value
        if (!s.settings.adsEnabled) return
        if (!engine.isOnline()) {
            _rewardUi.update { it.copy(offline = true) }
            return
        }
        _rewardUi.update { it.copy(offline = false) }
        if (s.canWatchVerifiedAd) engine.preloadRewarded(AdRewardKind.VERIFIED)
        if (s.canWatchAiAd) engine.preloadRewarded(AdRewardKind.AI)
    }

    fun dismissFeedback() = _rewardUi.update {
        it.copy(message = null, error = null, noAdAvailable = false)
    }

    fun watchRewardedAd(
        activity: Activity,
        kind: AdRewardKind,
        userId: String,
        onComplete: (message: String?, error: String?) -> Unit = { _, _ -> },
    ) {
        if (_rewardUi.value.busy) return
        if (!engine.isOnline()) {
            val msg = "You're offline. Connect to the internet to watch an ad."
            _rewardUi.update { it.copy(offline = true, noAdAvailable = false, error = msg) }
            onComplete(null, msg)
            return
        }
        val before = status.value
        if (kind == AdRewardKind.VERIFIED && !before.canWatchVerifiedAd) {
            val msg = if (!before.settings.adsEnabled || !before.settings.rewardedVerifiedEnabled) {
                "Rewarded ads are currently off."
            } else {
                "You've reached today's ad limit. Come back tomorrow."
            }
            _rewardUi.update { it.copy(error = msg) }
            onComplete(null, msg)
            return
        }
        if (kind == AdRewardKind.AI && !before.canWatchAiAd) {
            val msg = if (!before.settings.adsEnabled || !before.settings.rewardedAiEnabled) {
                "Rewarded AI ads are currently off."
            } else {
                "You've reached today's bonus AI ad limit."
            }
            _rewardUi.update { it.copy(error = msg) }
            onComplete(null, msg)
            return
        }

        _rewardUi.update { it.copy(busy = true, verifying = false, offline = false, noAdAvailable = false, error = null, message = null) }
        viewModelScope.launch {
            when (val outcome = engine.showRewarded(activity, kind, userId)) {
                is RewardedAdOutcome.Rewarded -> {
                    _rewardUi.update { it.copy(verifying = true) }
                    // Poll briefly for Google's SSV callback to verify and credit the reward server-side.
                    var credited = false
                    var latest = before
                    repeat(6) { attempt ->
                        delay(if (attempt == 0) 1_200L else 1_500L)
                        ads.refresh()
                        latest = status.value
                        val changed = when (kind) {
                            AdRewardKind.VERIFIED -> latest.verifiedAdsToday > before.verifiedAdsToday ||
                                latest.adsDone != before.adsDone ||
                                latest.verifiedUntil != before.verifiedUntil
                            AdRewardKind.AI -> latest.aiAdsToday > before.aiAdsToday
                        }
                        if (changed) {
                            credited = true
                            return@repeat
                        }
                    }
                    if (kind == AdRewardKind.VERIFIED) relay.refresh()
                    val msg = when {
                        kind == AdRewardKind.VERIFIED && credited -> {
                            val unlocked = latest.verifiedUntil != before.verifiedUntil ||
                                (before.adsDone + 1 >= latest.adsNeeded && latest.adsDone < before.adsDone)
                            if (unlocked) {
                                "Relay Verified extended by ${latest.verifiedDays} days!"
                            } else {
                                "${latest.adsDone} of ${latest.adsNeeded} ads watched."
                            }
                        }
                        kind == AdRewardKind.AI && credited -> {
                            "+${latest.settings.aiBonusPerAd} extra Relay AI messages unlocked for today."
                        }
                        else -> "Ad finished. Your progress updates once Google verifies it."
                    }
                    _rewardUi.update { it.copy(busy = false, verifying = false, message = msg) }
                    onComplete(msg, null)
                }
                RewardedAdOutcome.DismissedEarly -> {
                    val err = "Watch the full ad to count toward your reward."
                    _rewardUi.update { it.copy(busy = false, verifying = false, error = err) }
                    onComplete(null, err)
                }
                RewardedAdOutcome.Offline -> {
                    val err = "You're offline. Connect to the internet and try again."
                    _rewardUi.update { it.copy(busy = false, verifying = false, offline = true, error = err) }
                    onComplete(null, err)
                }
                RewardedAdOutcome.NoAd -> {
                    val err = "No ad is available right now. Please try again in a minute."
                    _rewardUi.update { it.copy(busy = false, verifying = false, noAdAvailable = true, error = err) }
                    onComplete(null, err)
                }
                is RewardedAdOutcome.Failed -> {
                    _rewardUi.update { it.copy(busy = false, verifying = false, error = outcome.message) }
                    onComplete(null, outcome.message)
                }
            }
        }
    }
}
