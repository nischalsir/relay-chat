package com.talkora.core.data.e2e

import java.security.MessageDigest

/**
 * The safety number two people compare, worked out as Signal does: each person's half is SHA-512 run 5200 times over
 * their phones' identity keys and their account, read as six 5-digit groups. The halves are put in order, so both
 * phones show the same 60 digits. Any key added, replaced or removed on either side changes it.
 */
internal object SafetyMath {
    private const val VERSION: Byte = 1
    private const val ROUNDS = 5200
    private const val PREFIX = "relay-safety:1:"

    fun half(user: String, keys: List<ByteArray>): String {
        val all = keys.sortedWith(::compareBytes).fold(ByteArray(0)) { a, k -> a + k }
        val sha = MessageDigest.getInstance("SHA-512")
        var hash = sha.digest(byteArrayOf(0, VERSION) + all + user.toByteArray())
        repeat(ROUNDS) { hash = sha.digest(hash + all) }
        return (0 until 6).joinToString("") { group(hash, it * 5) }
    }

    fun number(me: String, mine: List<ByteArray>, other: String, theirs: List<ByteArray>): String {
        val a = half(me, mine)
        val b = half(other, theirs)
        return if (a <= b) a + b else b + a
    }

    /** What the QR code holds. */
    fun qr(number: String) = PREFIX + number

    /** The number in a scanned code, or null if it is not a safety code. */
    fun fromQr(text: String): String? = text.trim().removePrefix(PREFIX).takeIf { text.trim().startsWith(PREFIX) && it.length == 60 && it.all(Char::isDigit) }

    private fun group(hash: ByteArray, at: Int): String {
        var value = 0L
        for (i in 0 until 5) value = (value shl 8) or (hash[at + i].toLong() and 0xff)
        return "%05d".format(value % 100_000)
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val d = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
