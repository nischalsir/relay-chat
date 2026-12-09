package com.talkora.core.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * When each chat was pinned on this account, so the chat pinned last sits at the top of the pins.
 * Kept per account in "pin_times_<user>", which settings sync carries across reinstalls.
 */
internal class PinTimes(private val context: Context) {
    private fun prefs(userId: String): SharedPreferences =
        context.getSharedPreferences("pin_times_$userId", Context.MODE_PRIVATE)

    fun observe(userId: String): Flow<Map<String, Long>> = callbackFlow {
        val prefs = prefs(userId)
        fun read() = prefs.all.mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
        trySend(read())
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(read()) }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.distinctUntilChanged()

    fun set(userId: String, conversationId: String, pinned: Boolean, now: Long = System.currentTimeMillis()) {
        prefs(userId).edit().apply { if (pinned) putLong(conversationId, now) else remove(conversationId) }.apply()
    }
}

/** Pinned chats first, the one pinned last on top; then everything by its newest message. */
internal fun <T> pinOrder(pinned: (T) -> Boolean, id: (T) -> String, newest: (T) -> Long, pinTimes: Map<String, Long>): Comparator<T> =
    compareByDescending<T> { pinned(it) }
        .thenByDescending { if (pinned(it)) pinTimes[id(it)] ?: 0L else 0L }
        .thenByDescending { newest(it) }
