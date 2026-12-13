package io.phonegateway.android.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.phonegateway.android.background.CommandWorker
import io.phonegateway.android.background.TokenSyncWorker
import io.phonegateway.android.core.ActivityHistory
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.core.SettingsStore
import org.json.JSONObject

class GatewayMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        if (SettingsStore(this).registered) TokenSyncWorker.schedule(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val settings = SettingsStore(this)
        if (!settings.backgroundEnabled || !settings.registered) return
        val type = message.data["gateway_content_type"] ?: return
        val raw = message.data["gateway_content"] ?: return
        val id = message.data["gateway_request_id"]
        if (id != null) {
            if (settings.remoteCommands && type == "application/json" && raw.toByteArray().size <= 2800) {
                CommandWorker.schedule(this, settings.registration, id, raw, message.sentTime)
            }
            return
        }
        val value = JSONObject(NativeCore.inspect(type, raw, "", System.currentTimeMillis() / 1000))
        if (value.optString("kind") == "notification") {
            settings.received()
            ActivityHistory(this).add("收到推送", "已接收")
            NotificationPublisher.show(this, value.getString("title"), value.getString("body"))
        }
    }
}
