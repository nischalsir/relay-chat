package com.talkora.ui.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.VideoOptions
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.ServerSideVerificationOptions
import com.talkora.core.contracts.AdRewardKind
import com.talkora.core.contracts.AdStatus
import com.talkora.core.contracts.AdUnitIds
import com.talkora.core.contracts.NativeAdPlacement
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class RewardedLoadState {
    IDLE,
    LOADING,
    READY,
    NO_AD,
    OFFLINE,
}

sealed interface RewardedAdOutcome {
    data object Rewarded : RewardedAdOutcome
    data object DismissedEarly : RewardedAdOutcome
    data object Offline : RewardedAdOutcome
    data object NoAd : RewardedAdOutcome
    data class Failed(val message: String) : RewardedAdOutcome
}

@Immutable
data class AdsUiContext(
    val status: AdStatus = AdStatus(),
    val engine: AdMobEngine? = null,
    val myUserId: String? = null,
    val onWatchAiAd: (() -> Unit)? = null,
)

val LocalAds = compositionLocalOf { AdsUiContext() }

/**
 * Manages Google Mobile Ads SDK initialization, Rewarded Ad loading/showing with Server-Side Verification (SSV),
 * and a slot-keyed NativeAd pool for Stories and Channels.
 */
@Singleton
class AdMobEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val units: AdUnitIds,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val initialized = AtomicBoolean(false)
    private val sdkReady = MutableStateFlow(false)

    private val rewardedCache = mutableMapOf<AdRewardKind, RewardedAd>()
    private val rewardedLoading = mutableSetOf<AdRewardKind>()
    private val _rewardedState = MutableStateFlow<Map<AdRewardKind, RewardedLoadState>>(emptyMap())
    val rewardedLoadState: StateFlow<Map<AdRewardKind, RewardedLoadState>> = _rewardedState.asStateFlow()

    private data class NativeSlotKey(val placement: NativeAdPlacement, val slot: Int)
    private val nativeSlots = MutableStateFlow<Map<NativeSlotKey, NativeAd>>(emptyMap())
    private val nativeLoading = mutableSetOf<NativeSlotKey>()
    private val _publicNativeSlots = MutableStateFlow<Map<Pair<NativeAdPlacement, Int>, NativeAd>>(emptyMap())
    val nativeAdsFlow: StateFlow<Map<Pair<NativeAdPlacement, Int>, NativeAd>> = _publicNativeSlots.asStateFlow()

    val isEnabledInBuild: Boolean get() = units.enabledInBuild

    fun isOnline(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** Waits a moment for an ad to finish loading: true once one is ready to watch, false when there is none. */
    suspend fun awaitRewardedReady(kind: AdRewardKind, timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        rewardedLoadState.first { it[kind] == RewardedLoadState.READY }
        true
    } ?: false

    fun hasSafeUnit(kind: AdRewardKind): Boolean = units.safeRewardedId(kind) != null

    /** Starts Google's ad library, only once an ad is wanted: with ads off in Relay Admin it never runs. */
    private fun initialize() {
        if (!units.enabledInBuild) return
        if (!initialized.compareAndSet(false, true)) return
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                MobileAds.initialize(context) {
                    sdkReady.value = true
                }
            }
        }
    }

    fun preloadRewarded(kind: AdRewardKind) {
        val unitId = units.safeRewardedId(kind) ?: run {
            _rewardedState.update { it + (kind to RewardedLoadState.NO_AD) }
            return
        }
        if (!isOnline()) {
            _rewardedState.update { it + (kind to RewardedLoadState.OFFLINE) }
            return
        }
        initialize()
        scope.launch {
            if (rewardedCache.containsKey(kind)) {
                _rewardedState.update { it + (kind to RewardedLoadState.READY) }
                return@launch
            }
            if (!rewardedLoading.add(kind)) return@launch
            _rewardedState.update { it + (kind to RewardedLoadState.LOADING) }
            RewardedAd.load(
                context,
                unitId,
                AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedLoading.remove(kind)
                        rewardedCache[kind] = ad
                        _rewardedState.update { it + (kind to RewardedLoadState.READY) }
                    }

                    override fun onAdFailedToLoad(error: LoadAdError) {
                        rewardedLoading.remove(kind)
                        val state = if (!isOnline()) RewardedLoadState.OFFLINE else RewardedLoadState.NO_AD
                        _rewardedState.update { it + (kind to state) }
                    }
                },
            )
        }
    }

    suspend fun showRewarded(
        activity: Activity,
        kind: AdRewardKind,
        userId: String,
    ): RewardedAdOutcome = withContext(Dispatchers.Main.immediate) {
        if (!isOnline()) {
            _rewardedState.update { it + (kind to RewardedLoadState.OFFLINE) }
            return@withContext RewardedAdOutcome.Offline
        }
        val unitId = units.safeRewardedId(kind)
            ?: return@withContext RewardedAdOutcome.NoAd
        initialize()

        val ad = rewardedCache.remove(kind) ?: run {
            _rewardedState.update { it + (kind to RewardedLoadState.LOADING) }
            loadRewardedOnce(unitId)
        } ?: run {
            val offline = !isOnline()
            _rewardedState.update { it + (kind to if (offline) RewardedLoadState.OFFLINE else RewardedLoadState.NO_AD) }
            return@withContext if (offline) RewardedAdOutcome.Offline else RewardedAdOutcome.NoAd
        }

        val ssv = ServerSideVerificationOptions.Builder()
            .setUserId(userId)
            .setCustomData(kind.customData)
            .build()
        ad.setServerSideVerificationOptions(ssv)

        val outcome = suspendCancellableCoroutine<RewardedAdOutcome> { cont ->
            var earned = false
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdFailedToShowFullScreenContent(error: AdError) {
                    if (cont.isActive) cont.resume(RewardedAdOutcome.Failed("Could not show ad. Please try again."))
                }

                override fun onAdDismissedFullScreenContent() {
                    if (cont.isActive) {
                        cont.resume(if (earned) RewardedAdOutcome.Rewarded else RewardedAdOutcome.DismissedEarly)
                    }
                }
            }
            ad.show(activity) {
                earned = true
            }
        }
        _rewardedState.update { it + (kind to RewardedLoadState.IDLE) }
        preloadRewarded(kind)
        outcome
    }

    private suspend fun loadRewardedOnce(unitId: String): RewardedAd? = suspendCancellableCoroutine { cont ->
        RewardedAd.load(
            context,
            unitId,
            AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    if (cont.isActive) cont.resume(ad)
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    if (cont.isActive) cont.resume(null)
                }
            },
        )
    }

    fun nativeAdFor(placement: NativeAdPlacement, slot: Int): NativeAd? =
        nativeSlots.value[NativeSlotKey(placement, slot)]

    fun ensureNativeAd(placement: NativeAdPlacement, slot: Int) {
        val unitId = units.safeNativeId(placement) ?: return
        if (!isOnline()) return
        initialize()
        val key = NativeSlotKey(placement, slot)
        scope.launch {
            if (nativeSlots.value.containsKey(key) || !nativeLoading.add(key)) return@launch
            val options = NativeAdOptions.Builder()
                .setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT)
                .setVideoOptions(VideoOptions.Builder().setStartMuted(true).build())
                .build()
            val loader = AdLoader.Builder(context, unitId)
                .forNativeAd { nativeAd ->
                    nativeLoading.remove(key)
                    val previous = nativeSlots.value[key]
                    nativeSlots.update { it + (key to nativeAd) }
                    _publicNativeSlots.update { it + ((placement to slot) to nativeAd) }
                    previous?.destroy()
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        nativeLoading.remove(key)
                    }
                })
                .withNativeAdOptions(options)
                .build()
            loader.loadAd(AdRequest.Builder().build())
        }
    }

    fun clearNativeAds(placement: NativeAdPlacement? = null) {
        scope.launch {
            val toDestroy = mutableListOf<NativeAd>()
            nativeSlots.update { map ->
                if (placement == null) {
                    toDestroy += map.values
                    emptyMap()
                } else {
                    map.filter { (k, v) ->
                        if (k.placement == placement) {
                            toDestroy += v
                            false
                        } else true
                    }
                }
            }
            _publicNativeSlots.update { map ->
                if (placement == null) emptyMap()
                else map.filterKeys { it.first != placement }
            }
            toDestroy.forEach { runCatching { it.destroy() } }
        }
    }
}

tailrec fun findActivity(context: Context): Activity? = when (context) {
    is Activity -> context
    is ContextWrapper -> findActivity(context.baseContext)
    else -> null
}
