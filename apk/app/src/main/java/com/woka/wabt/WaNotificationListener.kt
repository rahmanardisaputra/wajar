package com.woka.wabt

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class WaNotificationListener : NotificationListenerService() {

    override fun onCreate() {
        super.onCreate()
        WaNotificationStore.init(applicationContext)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        WaNotificationStore.init(applicationContext)
        WaNotificationStore.setListenerConnected(true)
        BridgeService.addLog("Akses Notifikasi terhubung")
        try {
            activeNotifications?.forEach { sbn ->
                WaNotificationStore.onNotificationPosted(sbn, notifyPush = false)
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
            WaNotificationStore.init(applicationContext)
            WaNotificationStore.onNotificationPosted(sbn, notifyPush = true)
        }
    }
}
