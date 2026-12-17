package com.talkora.ui.auth

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil

/** How many code emails have gone to one address, and when the last one went. */
data class ResendState(
    val sends: Int,
    val lastMillis: Long,
) {
    fun encode(): String = "$sends|$lastMillis"

    companion object {
        fun decode(text: String?): ResendState? {
            val parts = text?.split('|') ?: return null
            if (parts.size != 2) return null
            val sends = parts[0].toIntOrNull() ?: return null
            val ms = parts[1].toLongOrNull() ?: return null
            if (sends < 1) return null
            return ResendState(sends, ms)
        }
    }
}

/**
 * Progressive wait before another verification email: 1 min (from sign-up), 5 min, 30 min, 1 h,
 * then local midnight ("Try again tomorrow"). Matches Flutter's ResendSchedule.
 */
object ResendSchedule {
    private val waits = listOf(
        Duration.ofMinutes(1),
        Duration.ofMinutes(5),
        Duration.ofMinutes(30),
        Duration.ofHours(1),
    )

    private const val PREFS = "relay_resend_schedule"

    fun nextAllowedMillis(state: ResendState, zone: ZoneId = ZoneId.systemDefault()): Long {
        val i = state.sends - 1
        val last = Instant.ofEpochMilli(state.lastMillis)
        if (i < waits.size) return last.plus(waits[i]).toEpochMilli()
        val nextDay = last.atZone(zone).toLocalDate().plusDays(1)
        return nextDay.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun canSend(state: ResendState?, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean =
        state == null || nowMillis >= nextAllowedMillis(state, zone)

    fun afterSend(state: ResendState?, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): ResendState {
        if (state == null || state.sends > waits.size || isNewDay(state, nowMillis, zone)) return ResendState(1, nowMillis)
        return ResendState(state.sends + 1, nowMillis)
    }

    private fun isNewDay(state: ResendState, nowMillis: Long, zone: ZoneId): Boolean {
        val lastDay = Instant.ofEpochMilli(state.lastMillis).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
        return today.isAfter(lastDay)
    }

    /** "Resend code (4:59)", "Try again tomorrow", or "Resend code" when allowed. */
    fun label(state: ResendState?, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        if (state == null || canSend(state, nowMillis, zone)) return "Resend code"
        if (state.sends > waits.size) return "Try again tomorrow"
        val remainingSec = ceil((nextAllowedMillis(state, zone) - nowMillis) / 1000.0).toLong().coerceAtLeast(1)
        return "Resend code (${clock(remainingSec)})"
    }

    private fun clock(totalSeconds: Long): String {
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        fun two(n: Long) = n.toString().padStart(2, '0')
        return when {
            h > 0 -> "$h:${two(m)}:${two(s)}"
            m > 0 -> "$m:${two(s)}"
            else -> "${s}s"
        }
    }

    private fun keyFor(email: String, flow: String = "verify") = "${flow}_" + email.trim().lowercase()

    fun loadOrStart(
        context: Context,
        email: String,
        nowMillis: Long = System.currentTimeMillis(),
        flow: String = "verify",
        zone: ZoneId = ZoneId.systemDefault(),
    ): ResendState {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = ResendState.decode(prefs.getString(keyFor(email, flow), null))
        if (existing != null && !isNewDay(existing, nowMillis, zone)) return existing
        val initial = ResendState(1, nowMillis)
        prefs.edit().putString(keyFor(email, flow), initial.encode()).apply()
        return initial
    }

    fun recordSent(
        context: Context,
        email: String,
        current: ResendState?,
        nowMillis: Long = System.currentTimeMillis(),
        flow: String = "verify",
        zone: ZoneId = ZoneId.systemDefault(),
    ): ResendState {
        val next = afterSend(current, nowMillis, zone)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(keyFor(email, flow), next.encode()).apply()
        return next
    }
}
