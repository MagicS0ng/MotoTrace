package com.mototrace.app.service

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.mototrace.app.MotoTraceApp

/**
 * Privacy-minimal NotificationListenerService token required by Android's MediaSessionManager
 * to read active media playback metadata (song title / artist) across third-party music apps.
 *
 * Never inspects, stores, or processes notification text or chat messages.
 */
class MotoMediaNotificationListenerService : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        (application as? MotoTraceApp)?.mediaPlaybackMonitor?.onListenerServiceConnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // Intentional no-op: MotoTrace never reads notification content.
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // Intentional no-op.
    }
}
