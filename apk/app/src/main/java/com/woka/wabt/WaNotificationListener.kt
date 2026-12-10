package com.woka.wabt

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class WaNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        WaNotificationStore.setListenerConnected(true)
        BridgeService.addLog("Akses Notifikasi terhubung")
        try {
            activeNotifications?.forEach { sbn ->
                WaNotificationStore.onNotificationPosted(sbn)
            }
        } catch (_: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        WaNotificationStore.setListenerConnected(false)
        BridgeService.addLog("Akses Notifikasi terputus")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn != null) {
            WaNotificationStore.onNotificationPosted(sbn)
        }
    }
}
