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

    fun register(url: String, secret: String) {
        val base = url.trim().trimEnd('/')
        val client = GatewayClient(base)
        val token = currentToken()
        settings.saveRegistration(base, client.register(secret, token), token)
    }

    fun rotate() {
        val token = currentToken()
        val connection = settings.connection()
        val client = GatewayClient(connection)
        // The server requires the exact current destination when rotating credentials.
        // Sync first so a recently changed FCM token cannot make rotation fail.
        client.updateToken(token)
        val credentials = client.rotate(token)
        settings.saveRegistration(connection.url, credentials, token, rotation = true)
    }

    fun sync(force: Boolean = false) {
        val id = settings.registration
        try {
            val token = currentToken()
            val connection = settings.connection()
            if (!force && !settings.routeError && token == settings.lastFcmToken) return
            if (connection.registration != id) return
            GatewayClient(connection).updateToken(token)
            settings.recordSync(id, token)
        } catch (e: Exception) {
            settings.recordSync(id, null)
            throw e
        }
    }

    private fun currentToken(): String {
        check(FirebaseApp.getApps(appContext).isNotEmpty()) {
            "缺少 Firebase 配置：请在 app/google-services.json 中配置自己的 Firebase Android 应用"
        }
        return Tasks.await(FirebaseMessaging.getInstance().token, 20, TimeUnit.SECONDS)
    }
}
