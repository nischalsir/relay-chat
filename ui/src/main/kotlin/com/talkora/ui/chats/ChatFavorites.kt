package com.talkora.ui.chats

import android.content.Context

/**
 * Favorite chats, kept apart from pins: a pin keeps a chat at the top of the list, a favorite puts it in the
 * Favorites tab. Stored per account in "favorites_<user>", which settings sync carries to the account.
 */
object ChatFavoritesStore {
    private const val IDS = "ids"
    private const val SEEDED = "seeded"

    private fun prefs(context: Context, userScope: String) =
        context.getSharedPreferences("favorites_${userScope.ifBlank { "default" }}", Context.MODE_PRIVATE)

    fun load(context: Context, userScope: String): Set<String> =
        prefs(context, userScope).getStringSet(IDS, null)?.toSet().orEmpty()

    fun toggle(context: Context, userScope: String, chatId: String): Set<String> {
        val next = load(context, userScope).let { if (chatId in it) it - chatId else it + chatId }
        prefs(context, userScope).edit().putStringSet(IDS, next).putBoolean(SEEDED, true).apply()
        return next
    }

    /**
     * Before this, Favorites showed the pinned chats. The first time, the pinned chats become favorites so the tab
     * doesn't empty out after the update.
     */
    fun seedOnce(context: Context, userScope: String, pinnedIds: Set<String>): Set<String>? {
        val store = prefs(context, userScope)
        if (store.getBoolean(SEEDED, false)) return null
        val next = load(context, userScope) + pinnedIds
        store.edit().putStringSet(IDS, next).putBoolean(SEEDED, true).apply()
        return next
    }
}
