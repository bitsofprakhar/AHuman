package com.ahuman.assistant.notification

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.ahuman.assistant.AHumanApplication
import com.ahuman.assistant.diagnostics.ListenerRebinder
import com.ahuman.assistant.model.normalizeConversationTitle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Observes posted/removed notifications. Only personal WhatsApp
 * (com.whatsapp) notifications are inspected; everything else is ignored
 * immediately. Callbacks return without blocking; work is dispatched to a
 * background scope and never logs message content.
 *
 * Connection state is reported to [com.ahuman.assistant.diagnostics.ListenerStatusStore]
 * strictly from real service callbacks:
 *  - onListenerConnected  -> connected
 *  - any posted callback  -> connected (a callback proves the service is bound)
 *  - onListenerDisconnected / onDestroy -> disconnected
 */
class WhatsAppNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun appOrNull(): AHumanApplication? = application as? AHumanApplication

    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = appOrNull() ?: return
        // The system only binds this service while notification access is
        // granted, so this callback is the source of truth for "connected".
        app.container.listenerStatus.onConnected()
        scope.launch {
            runCatching { refreshActiveHints(app) }
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        val app = appOrNull() ?: return
        app.container.listenerStatus.onDisconnected()
        if (isNotificationAccessGranted(app)) {
            // Transient system unbind while access is still granted: ask the
            // system to rebind (rate-limited, safe to call from here).
            ListenerRebinder.requestRebindIfNeeded(app)
        } else {
            // Access revoked: no listener will deliver callbacks, so any open
            // reply sessions must be invalidated immediately.
            app.container.coordinator.invalidateAllForAccessRevoked()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        // Fast path: ignore non-WhatsApp packages before doing any work.
        if (sbn.packageName != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) return
        val app = appOrNull() ?: return
        // A real posted callback proves the listener is currently bound.
        app.container.listenerStatus.onCallback()
        scope.launch {
            try {
                app.container.activeHints.put(hintFrom(sbn))
                app.container.notificationCoordinator.onNotificationPosted(sbn)
            } catch (_: Throwable) {
                // Never crash the system-bound listener; never log content.
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName != WhatsAppNotificationExtractor.WHATSAPP_PACKAGE) return
        val app = appOrNull() ?: return
        scope.launch {
            try {
                app.container.activeHints.remove(sbn.key)
                app.container.notificationCoordinator.onNotificationRemoved(sbn)
            } catch (_: Throwable) {
                // ignore
            }
        }
    }

    override fun onDestroy() {
        runCatching { appOrNull()?.container?.listenerStatus?.onDisconnected() }
        scope.cancel()
        super.onDestroy()
    }

    private fun refreshActiveHints(app: AHumanApplication) {
        val active = try {
            activeNotifications
        } catch (_: Throwable) {
            null
        } ?: return
        val hints = active
            .filter { it.packageName == WhatsAppNotificationExtractor.WHATSAPP_PACKAGE }
            .map(::hintFrom)
        app.container.activeHints.replaceAll(hints)
    }

    private fun hintFrom(sbn: StatusBarNotification): ActiveConversationHint {
        val notification: Notification = sbn.notification
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val rawTitle = style?.conversationTitle?.toString()
            ?: notification.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        return ActiveConversationHint(
            notificationKey = sbn.key,
            shortcutId = notification.shortcutId?.takeIf { it.isNotBlank() },
            normalizedTitle = rawTitle?.takeIf { it.isNotBlank() }?.let(::normalizeConversationTitle),
        )
    }

    companion object {
        fun isNotificationAccessGranted(context: Context): Boolean =
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        @Suppress("unused")
        fun componentName(context: Context): ComponentName =
            ComponentName(context, WhatsAppNotificationListenerService::class.java)
    }
}
