package com.talkora.ui.auth

import android.content.Context

/**
 * The welcome screen shows once per install. Clearing the app's data or reinstalling shows it again
 * (app backup is off, so the flag never comes back from a backup). After that, signing out goes straight to Sign in.
 */
object WelcomePrefs {
    private const val FILE = "welcome"
    private const val SEEN = "seen"

    fun seen(context: Context): Boolean =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(SEEN, false)

    fun markSeen(context: Context) {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(SEEN, false)) prefs.edit().putBoolean(SEEN, true).apply()
    }
}
