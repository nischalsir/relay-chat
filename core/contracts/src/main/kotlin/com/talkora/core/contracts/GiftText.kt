package com.talkora.core.contracts

/**
 * Gifts and Star stickers are gone, but old chats still hold their messages, which are code ("[[RELAY_GIFT]]{...}").
 * Anything that shows message text turns them into words here first.
 */
object GiftText {
    private const val GIFT = "[[RELAY_GIFT]]"
    private const val STAR_STICKER = "[[RELAY_STAR_STICKER:"

    /** For a notification, from the person who got it: "Sent you Rose 🌹". Null when [raw] isn't a gift or Star sticker. */
    fun readable(raw: String): String? = words(raw, "🎁 Sent you a gift", "✨ Sent you a sticker") { name, toName ->
        if (toName != null) "Sent $name to $toName" else "Sent you $name"
    }

    /** One line for the chat itself, the same whoever sent it: "Gift: Rose 🌹". Null when [raw] isn't a gift or Star sticker. */
    fun line(raw: String): String? = words(raw, "🎁 Gift", "✨ Sticker") { name, toName ->
        if (toName != null) "Gift to $toName: $name" else "Gift: $name"
    }

    private fun words(raw: String, gift: String, sticker: String, say: (name: String, toName: String?) -> String): String? {
        val text = raw.trim()
        if (text.startsWith(STAR_STICKER)) return sticker
        if (!text.startsWith(GIFT)) return null
        val json = text.removePrefix(GIFT)
        val name = field(json, "name")?.trim().orEmpty()
        if (name.isEmpty()) return gift
        val emoji = field(json, "emoji")?.trim()?.ifEmpty { null } ?: "🎁"
        val note = field(json, "note")?.trim()?.take(120)?.ifEmpty { null }
        val qty = Regex("\"qty\"\\s*:\\s*(\\d+)").find(json)?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 99) ?: 1
        // In a group, gifts from 2.6 say who they were for.
        val toName = field(json, "toName")?.trim()?.take(60)?.ifEmpty { null }
        return say(if (qty > 1) "$name ×$qty $emoji" else "$name $emoji", toName) + if (note != null) ": $note" else ""
    }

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
