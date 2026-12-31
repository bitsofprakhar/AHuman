package com.ahuman.assistant.diagnostics

import android.content.ComponentName
import android.content.Context
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import com.ahuman.assistant.notification.ActiveConversationHint
import com.ahuman.assistant.notification.WhatsAppNotificationListenerService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/** Connection state reported by the real NotificationListenerService callbacks. */
data class ListenerStatus(
    val connected: Boolean = false,
    val connectedAtMs: Long = 0L,
    val lastCallbackAtMs: Long = 0L,
    val disconnectedAtMs: Long = 0L,
)

/**
 * Source of truth for listener connection state. Updated ONLY from
 * WhatsAppNotificationListenerService callbacks (connected / disconnected /
 * destroy / posted) and app reset. Never set optimistically by the UI.
 */
class ListenerStatusStore(private val clock: () -> Long = System::currentTimeMillis) {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    private val _status = MutableStateFlow(ListenerStatus())
    val status: StateFlow<ListenerStatus> = _status.asStateFlow()

    @Synchronized
    fun onConnected() {
        val now = clock()
        _status.value = _status.value.copy(
            connected = true,
            connectedAtMs = now,
            lastCallbackAtMs = now,
        )
        _connected.value = true
    }

    /**
     * Called when a real listener callback (e.g. a posted notification) is
     * received. Receiving a callback proves the service is bound, so this
     * promotes the state to connected if a previous disconnect was stale.
     */
    @Synchronized
    fun onCallback() {
        val now = clock()
        val current = _status.value
        _status.value = current.copy(
            connected = true,
            connectedAtMs = if (current.connected) current.connectedAtMs else now,
            lastCallbackAtMs = now,
        )
        _connected.value = true
    }

    @Synchronized
    fun onDisconnected() {
        val now = clock()
        _status.value = _status.value.copy(connected = false, disconnectedAtMs = now)
        _connected.value = false
    }
}

/**
 * Safe, rate-limited listener rebind. NotificationListenerService.requestRebind
 * is the supported way to ask the system to bind the listener again when it
 * is not currently connected.
 */
object ListenerRebinder {
    const val MIN_INTERVAL_MS = 3_000L

    @Volatile
    private var lastRequestElapsedMs: Long = Long.MIN_VALUE / 2

    fun requestRebindIfNeeded(
        context: Context,
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
        force: Boolean = false,
    ): Boolean {
        val appContext = context.applicationContext
        if (!WhatsAppNotificationListenerService.isNotificationAccessGranted(appContext)) return false
        synchronized(this) {
            if (!force && nowElapsedMs - lastRequestElapsedMs < MIN_INTERVAL_MS) return false
            lastRequestElapsedMs = nowElapsedMs
        }
        return try {
            NotificationListenerService.requestRebind(
                ComponentName(appContext, WhatsAppNotificationListenerService::class.java),
            )
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Test hook. */
    internal fun resetThrottle() {
        lastRequestElapsedMs = Long.MIN_VALUE / 2
    }
}

/**
 * Snapshot of the WhatsApp notifications the system currently considers
 * active, used purely for identity-ambiguity checks (never persisted).
 */
class ActiveConversationHints {
    private val hints = ConcurrentHashMap<String, ActiveConversationHint>()

    fun replaceAll(newHints: List<ActiveConversationHint>) {
        hints.clear()
        for (hint in newHints) hints[hint.notificationKey] = hint
    }

    fun put(hint: ActiveConversationHint) {
        hints[hint.notificationKey] = hint
    }

    fun remove(notificationKey: String) {
        hints.remove(notificationKey)
    }

    fun clear() {
        hints.clear()
    }

    fun snapshot(): List<ActiveConversationHint> = hints.values.toList()
}
