package com.talkora.ui.stories

/**
 * Carries a story's song (title and artist) inside its caption so friends can see it under the
 * poster's name, Instagram style. The music itself is already mixed into the story video.
 *
 * The tag is one line that starts with an invisible marker, so apps that don't know it still
 * show something readable ("🎵 Title · Artist") instead of a code.
 */
internal object StorySongTag {
    private const val MARK = "⁣🎵 " // INVISIBLE SEPARATOR + note
    private const val SEP = " · "

    data class Parsed(val caption: String, val title: String?, val artist: String?)

    fun encode(caption: String, title: String, artist: String): String {
        val cleanTitle = title.oneLine().take(120)
        if (cleanTitle.isEmpty()) return caption
        val cleanArtist = artist.oneLine().take(120)
        val tag = MARK + cleanTitle + if (cleanArtist.isNotEmpty()) SEP + cleanArtist else ""
        return if (caption.isBlank()) tag else caption.trimEnd() + "\n" + tag
    }

    fun parse(text: String): Parsed {
        val at = text.lastIndexOf(MARK)
        if (at < 0 || (at > 0 && text[at - 1] != '\n')) return Parsed(text, null, null)
        val line = text.substring(at + MARK.length)
        if ('\n' in line) return Parsed(text, null, null)
        val title = line.substringBefore(SEP).trim()
        val artist = line.substringAfter(SEP, "").trim()
        if (title.isEmpty()) return Parsed(text, null, null)
        return Parsed(text.substring(0, at).trimEnd(), title, artist.ifEmpty { null })
    }

    private fun String.oneLine() = replace('\n', ' ').replace('\r', ' ').replace(MARK.trim(), "").trim()
}
