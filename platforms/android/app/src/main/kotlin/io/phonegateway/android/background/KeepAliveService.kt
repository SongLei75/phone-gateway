package io.phonegateway.android.background

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import io.phonegateway.android.push.NotificationPublisher
import io.phonegateway.android.core.SettingsStore

/** Optional, user-started foreground service. FCM works without it. */
class KeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val settings = SettingsStore(this)
        if (!settings.keepAlive || !settings.backgroundEnabled) {
            stopSelf()
            return START_NOT_STICKY
        }
        val note = NotificationPublisher.create(
            this, "Phone Gateway 后台运行中", "用户主动启用的常驻通知，可在应用内关闭", true
        )
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NotificationPublisher.ONGOING_ID, note,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NotificationPublisher.ONGOING_ID, note)
        }
        return START_STICKY
    }
}
