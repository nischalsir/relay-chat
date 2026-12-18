package com.talkora.ui.chats

import java.time.Duration
import java.time.Instant

/**
 * What a channel's countdown reads at [now]: "2d 04h" over a day, "4h 12m" over an hour, "12m 05s" under that,
 * "Happening now" for the 24 hours from [at], then null (hidden).
 */
fun countdownText(at: Instant, now: Instant): String? {
    if (!now.isBefore(at)) return if (Duration.between(at, now) <= Duration.ofHours(24)) "Happening now" else null
    val left = Duration.between(now, at)
    return when {
        left.toDays() >= 1 -> "%dd %02dh".format(left.toDays(), left.toHoursPart())
        left.toHours() >= 1 -> "%dh %02dm".format(left.toHours(), left.toMinutesPart())
        else -> "%dm %02ds".format(left.toMinutes(), left.toSecondsPart())
    }
}
