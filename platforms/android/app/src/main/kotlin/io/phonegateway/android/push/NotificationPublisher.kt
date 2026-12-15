package io.phonegateway.android.push

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import io.phonegateway.android.ui.MainActivity

object NotificationPublisher {
    const val ONGOING_ID = 1001
    const val SMS_READ_ID = 1003
    private const val CHANNEL = "phone_gateway_messages"
    private const val ONGOING_CHANNEL = "phone_gateway_service"

    fun init(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Phone Gateway 消息", NotificationManager.IMPORTANCE_DEFAULT)
        )
        manager.createNotificationChannel(
            NotificationChannel(ONGOING_CHANNEL, "Phone Gateway 后台", NotificationManager.IMPORTANCE_LOW)
        )
    }

    fun create(context: Context, title: String, body: String, ongoing: Boolean = false, grouped: Boolean = false): Notification {
        init(context)
        val intent = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(context, if (ongoing) ONGOING_CHANNEL else CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title.take(80))
            .setContentText(body.take(220))
            .setStyle(Notification.BigTextStyle().bigText(body.take(1500)))
            .setContentIntent(intent)
            .setOnlyAlertOnce(grouped)
            .setOngoing(ongoing)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setAutoCancel(!ongoing)
            .build()
    }

    fun show(context: Context, title: String, body: String, grouped: Boolean = false, notificationId: Int? = null) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        context.getSystemService(NotificationManager::class.java)
            .notify(notificationId ?: if (grouped) 1002 else (System.nanoTime() and 0x7FFFFFFF).toInt(),
                create(context, title, body, grouped = grouped))
    }
}
