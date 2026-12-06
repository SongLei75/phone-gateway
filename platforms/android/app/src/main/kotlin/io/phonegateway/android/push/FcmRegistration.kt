package io.phonegateway.android.push

import android.content.Context
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.transport.GatewayClient
import java.util.concurrent.TimeUnit

/** Coordinates FCM token acquisition with the existing Gateway device APIs. */
class FcmRegistration(context: Context, private val settings: SettingsStore) {
    private val appContext = context.applicationContext

    fun register(registrationSecret: String): String {
        check(settings.gatewayUrl.startsWith("https://")) { "请先保存 Gateway 地址" }
        GatewayClient(settings).register(registrationSecret, currentToken())
        return "设备注册成功，设备密钥已加密存储"
    }

    fun updateToken(): String {
        GatewayClient(settings).updateToken(currentToken())
        return "设备路由更新成功"
    }

    private fun currentToken(): String {
        check(FirebaseApp.getApps(appContext).isNotEmpty()) {
            "缺少 Firebase 配置：请在 app/google-services.json 中配置自己的 Firebase Android 应用"
        }
        return Tasks.await(FirebaseMessaging.getInstance().token, 20, TimeUnit.SECONDS)
    }
}
