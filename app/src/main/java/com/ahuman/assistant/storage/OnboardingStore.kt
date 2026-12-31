package com.ahuman.assistant.storage

import android.content.Context

/**
 * Single non-sensitive onboarding flag stored in a private preferences file.
 * Contains no personal data, no contact information and no message content.
 */
object OnboardingStore {
    private const val PREFS = "ahuman_onboarding"
    private const val KEY_WELCOME_DONE = "welcome_completed"

    fun isWelcomeCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_WELCOME_DONE, false)

    fun setWelcomeCompleted(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WELCOME_DONE, true)
            .apply()
    }

    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
