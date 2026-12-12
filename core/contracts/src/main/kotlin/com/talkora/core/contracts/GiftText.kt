package com.talkora.core.contracts

import java.util.Locale

/**
 * Plain words for a gift or old Star sticker message. The message itself is code
 * ("[[RELAY_GIFT]]{...}"), so anything that shows message text outside the chat
 * (notifications above all) runs it through [readable] first. The tx id never shows.
 */
object GiftText {
    private const val GIFT = "[[RELAY_GIFT]]"
    private const val STAR_STICKER = "[[RELAY_STAR_STICKER:"

    /** Words for [raw] if it is a gift or Star sticker message, otherwise null. */
    fun readable(raw: String): String? {
        val text = raw.trim()
        if (text.startsWith(STAR_STICKER)) return "✨ Sent you a sticker"
        if (!text.startsWith(GIFT)) return null
        val json = text.removePrefix(GIFT)
        val name = field(json, "name")?.trim().orEmpty()
        if (name.isEmpty()) return "🎁 Sent you a gift"
        val emoji = field(json, "emoji")?.trim()?.ifEmpty { null } ?: "🎁"
        val stars = Regex("\"stars\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toLongOrNull()
        val note = field(json, "note")?.trim()?.take(120)?.ifEmpty { null }
        val qty = Regex("\"qty\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 99) ?: 1
        // In a group, gifts from 2.6 say who they were for.
        val toName = field(json, "toName")?.trim()?.take(60)?.ifEmpty { null }
        return buildString {
            append(if (toName != null) "Sent " else "Sent you ").append(name)
            if (qty > 1) append(" ×").append(qty)
            append(' ').append(emoji)
            if (toName != null) append(" to ").append(toName)
            if (stars != null && stars > 0) append(" · ").append(stars(stars))
            if (note != null) append(": ").append(note)
        }
    }

    /** "1 Star", "5,000 Stars". */
    fun stars(count: Long): String =
        String.format(Locale.US, "%,d", count) + if (count == 1L) " Star" else " Stars"

    private fun field(json: String, key: String): String? {
        val match = Regex("\"" + Regex.escape(key) + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(json) ?: return null
        return unescape(match.groupValues[1])
    }

    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { out.append(c); i++; continue }
            when (val n = s[i + 1]) {
                'n' -> out.append(' ')
                't' -> out.append(' ')
                'r' -> {}
                'b', 'f' -> {}
                'u' -> {
                    val code = s.substring(i + 2, minOf(i + 6, s.length)).toIntOrNull(16)
                    if (code != null && i + 6 <= s.length) { out.append(code.toChar()); i += 6; continue }
                    out.append('u')
                }
                else -> out.append(n)
            }
            i += 2
        }
        return out.toString()
    }
}
