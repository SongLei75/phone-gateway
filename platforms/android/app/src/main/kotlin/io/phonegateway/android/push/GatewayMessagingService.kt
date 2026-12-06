package io.phonegateway.android.push

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.push.NotificationPublisher
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.background.CommandWorker
import io.phonegateway.android.background.TokenSyncWorker
import org.json.JSONObject

class GatewayMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        val settings = SettingsStore(this)
        if (settings.deviceKey.isNotEmpty()) TokenSyncWorker.schedule(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val settings = SettingsStore(this)
        if (!settings.backgroundEnabled) return
        val contentType = message.data["gateway_content_type"] ?: return
        val raw = message.data["gateway_content"] ?: return
        if (raw.toByteArray().size > 2800) return
        if (contentType == "application/json" &&
            runCatching { JSONObject(raw).optString("type") == "command" }.getOrDefault(false)
        ) {
            if (!settings.remoteCommands) return
            val checked = runCatching {
                JSONObject(NativeCore.inspect(contentType, raw, settings.commandKey, System.currentTimeMillis() / 1000))
            }.getOrNull()
            if (checked?.optString("kind") != "command") {
                settings.addHistory("拒绝远程命令", checked?.optString("message") ?: "无效消息")
                return
            }
            CommandWorker.schedule(this, contentType, raw)
            return
        }
        val value = runCatching {
            JSONObject(NativeCore.inspect(contentType, raw, "", System.currentTimeMillis() / 1000))
        }.getOrNull() ?: return
        if (value.optString("kind") == "notification") {
            NotificationPublisher.show(
                this, value.optString("title", "Phone Gateway"),
                value.optString("body", "")
            )
            settings.addHistory("收到通知", "已收到")
        }
    }
}
