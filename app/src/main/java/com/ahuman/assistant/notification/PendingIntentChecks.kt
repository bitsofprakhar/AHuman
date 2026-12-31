package com.ahuman.assistant.notification

import android.app.PendingIntent
import android.os.Build

/**
 * PendingIntent mutability inspection shared by action verification and
 * dispatch. PendingIntent.isImmutable() exists only from API 31; before that,
 * mutable reply intents were the platform norm and are accepted.
 */
object PendingIntentChecks {
    fun isKnownImmutable(pi: PendingIntent): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        return pi.isImmutable
    }
}
