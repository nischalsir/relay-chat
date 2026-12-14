package com.talkora.ui.chats

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Chats I marked as unread to come back to. Only on this phone and only for me: nobody is told, and the messages'
 * read receipts are not touched. A mark goes when the chat is opened or when I mark it read again.
 */
object ChatUnreadMarks {
    private const val IDS = "ids"

    private val marks = MutableStateFlow<Set<String>>(emptySet())
    private var loadedScope: String? = null

    private fun prefs(context: Context, userScope: String) =
        context.getSharedPreferences("unread_marks_${userScope.ifBlank { "default" }}", Context.MODE_PRIVATE)

    @Synchronized
    private fun ensure(context: Context, userScope: String) {
        if (loadedScope == userScope) return
        marks.value = prefs(context, userScope).getStringSet(IDS, null)?.toSet().orEmpty()
        loadedScope = userScope
    }

    fun observe(context: Context, userScope: String): StateFlow<Set<String>> {
        ensure(context.applicationContext, userScope)
        return marks.asStateFlow()
    }

    fun mark(context: Context, userScope: String, chatId: String) = change(context, userScope) { it + chatId }

    fun clear(context: Context, userScope: String, chatId: String) = change(context, userScope) { it - chatId }

    @Synchronized
    private fun change(context: Context, userScope: String, transform: (Set<String>) -> Set<String>) {
        ensure(context.applicationContext, userScope)
        val next = transform(marks.value)
        if (next == marks.value) return
        marks.value = next
        prefs(context.applicationContext, userScope).edit().putStringSet(IDS, next).apply()
    }
}
