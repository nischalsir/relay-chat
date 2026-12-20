package com.talkora.core.data

import com.talkora.core.contracts.AdSettings
import com.talkora.core.contracts.AdStatus
import com.talkora.core.contracts.AdsRepository
import com.talkora.core.contracts.AppError
import com.talkora.core.contracts.AppResult
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime

internal class SupabaseAdsRepository(
    private val client: SupabaseClient,
    private val account: Account,
) : AdsRepository {
    private val _status = MutableStateFlow(AdStatus())
    override val status: StateFlow<AdStatus> = _status.asStateFlow()

    fun clear() {
        _status.value = AdStatus()
    }

    override suspend fun refresh(): AppResult<AdStatus> {
        val who = account.userId ?: return fail(AppError.NotSignedIn)
        return attempt {
            client.awaitSession()
            val res = client.postgrest.rpc("ad_status")
            val parsed = parseStatus(res.data)
            if (account.userId == who) _status.value = parsed
            parsed
        }
    }

    override suspend fun adminSaveSettings(settings: AdSettings): AppResult<AdStatus> = attempt {
        client.awaitSession()
        val payload = buildJsonObject {
            put("adsEnabled", settings.adsEnabled)
            put("rewardedVerifiedEnabled", settings.rewardedVerifiedEnabled)
            put("rewardedAiEnabled", settings.rewardedAiEnabled)
            put("nativeStoriesEnabled", settings.nativeStoriesEnabled)
            put("nativeChannelsEnabled", settings.nativeChannelsEnabled)
            put("adsPerReward", settings.adsPerReward)
            put("verifiedDaysPerReward", settings.verifiedDaysPerReward)
            put("dailyVerifiedAdCap", settings.dailyVerifiedAdCap)
            put("aiDailyFreeLimit", settings.aiDailyFreeLimit)
            put("aiBonusPerAd", settings.aiBonusPerAd)
            put("dailyAiAdCap", settings.dailyAiAdCap)
            put("storyAdInterval", settings.storyAdInterval)
            put("channelAdInterval", settings.channelAdInterval)
        }
        val res = client.postgrest.rpc(
            "relay_admin_save_ad_settings",
            buildJsonObject { put("p_data", payload) },
        )
        parseStatus(res.data).also { _status.value = it }
    }

    private fun parseStatus(raw: String): AdStatus {
        val o = raw.takeIf { it.isNotBlank() && it != "null" }
            ?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: return AdStatus()
        val adsNeeded = o.int("adsNeeded", o.int("adsPerReward", 10)).coerceIn(1, 50)
        val verifiedDays = o.int("verifiedDays", o.int("verifiedDaysPerReward", 7)).coerceIn(1, 90)
        val dailyCap = o.int("dailyVerifiedAdCap", 5).coerceIn(1, 50)
        val settings = AdSettings(
            adsEnabled = o.bool("adsEnabled", false),
            rewardedVerifiedEnabled = o.bool("rewardedVerifiedEnabled", true),
            rewardedAiEnabled = o.bool("rewardedAiEnabled", true),
            nativeStoriesEnabled = o.bool("nativeStoriesEnabled", true),
            nativeChannelsEnabled = o.bool("nativeChannelsEnabled", false),
            adsPerReward = adsNeeded,
            verifiedDaysPerReward = verifiedDays,
            dailyVerifiedAdCap = dailyCap,
            aiDailyFreeLimit = o.int("aiDailyFreeLimit", 10).coerceIn(0, 500),
            aiBonusPerAd = o.int("aiBonusPerAd", 5).coerceIn(1, 50),
            dailyAiAdCap = o.int("dailyAiAdCap", 3).coerceIn(1, 20),
            storyAdInterval = o.int("storyAdInterval", 3).coerceIn(1, 15),
            channelAdInterval = o.int("channelAdInterval", 5).coerceIn(2, 25),
        )
        return AdStatus(
            settings = settings,
            adsDone = o.int("adsDone", 0).coerceAtLeast(0),
            adsNeeded = adsNeeded,
            verifiedDays = verifiedDays,
            adsLeftToday = o.int("adsLeftToday", dailyCap).coerceAtLeast(0),
            verifiedAdsToday = o.int("verifiedAdsToday", 0).coerceAtLeast(0),
            verifiedUntil = o.time("verifiedUntil"),
            accountCreatedAt = o.time("accountCreatedAt"),
            aiAdsToday = o.int("aiAdsToday", 0).coerceAtLeast(0),
            aiAdsRemainingToday = o.int("aiAdsRemainingToday", settings.dailyAiAdCap).coerceAtLeast(0),
            aiBonusToday = o.int("aiBonusToday", 0).coerceAtLeast(0),
            aiUsedToday = o.int("aiUsedToday", 0).coerceAtLeast(0),
            aiLimitReached = o.bool("aiLimitReached", false),
            loaded = true,
        )
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

    private fun JsonObject.bool(key: String, default: Boolean): Boolean =
        str(key)?.toBooleanStrictOrNull() ?: default

    private fun JsonObject.int(key: String, default: Int): Int =
        str(key)?.toIntOrNull() ?: str(key)?.toDoubleOrNull()?.toInt() ?: default

    private fun JsonObject.time(key: String): Instant? = str(key)?.let {
        runCatching { Instant.parse(it) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull()
            ?: runCatching {
                OffsetDateTime.parse(
                    it.replace(' ', 'T').let { s -> if (Regex("[+-]\\d\\d$").containsMatchIn(s)) "$s:00" else s },
                ).toInstant()
            }.getOrNull()
    }
}
