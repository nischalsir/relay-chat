package com.talkora.ui.stories

import androidx.compose.ui.graphics.Color

/** Background colours for a note, like Instagram's. [code] is the one letter kept with the note. */
internal enum class NoteColor(val code: Char, val label: String, val bg: Color, val text: Color) {
    PLAIN('0', "Default", Color.Unspecified, Color.Unspecified),
    BLUE('b', "Blue", Color(0xFF0095F6), Color.White),
    PINK('p', "Pink", Color(0xFFE1306C), Color.White),
    PURPLE('v', "Purple", Color(0xFF8B5CF6), Color.White),
    GREEN('g', "Green", Color(0xFF16A34A), Color.White),
    ORANGE('o', "Orange", Color(0xFFF97316), Color.White),
    YELLOW('y', "Yellow", Color(0xFFFFD54F), Color(0xFF1A1A1A)),
    RED('r', "Red", Color(0xFFEF4444), Color.White),
    BLACK('k', "Black", Color(0xFF111111), Color.White),
    ;

    companion object {
        fun of(code: Char?): NoteColor = entries.firstOrNull { it.code == code } ?: PLAIN
    }
}

/**
 * A note's colour rides at the very end of its text as an invisible separator plus one letter, so the server
 * and older app versions need no change (older apps just show the text).
 */
internal object NoteStyle {
    private const val TAG = '⁣'
    /** Characters the colour takes from the note's length limit. */
    const val TAG_LENGTH = 2

    private fun tagged(stored: String) = stored.length >= TAG_LENGTH && stored[stored.length - TAG_LENGTH] == TAG

    fun encode(text: String, color: NoteColor): String = if (color == NoteColor.PLAIN) text else text + TAG + color.code

    fun color(stored: String): NoteColor = if (tagged(stored)) NoteColor.of(stored.last()) else NoteColor.PLAIN

    fun text(stored: String): String = if (tagged(stored)) stored.dropLast(TAG_LENGTH) else stored
}
