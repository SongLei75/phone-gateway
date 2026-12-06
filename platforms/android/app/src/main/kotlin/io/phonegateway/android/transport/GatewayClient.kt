package io.phonegateway.android.transport

import io.phonegateway.android.core.SettingsStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Uses only the existing Gateway API; never assumes the server stores results. */
class GatewayClient(private val settings: SettingsStore) {
    private fun connection(path: String, method: String): HttpURLConnection {
        val base = settings.gatewayUrl
        require(base.startsWith("https://") && URL(base).host.isNotBlank()) {
            "Gateway 地址必须是 HTTPS"
        }
        return (URL("$base$path").openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 9000
            readTimeout = 12000
            setRequestProperty("Content-Type", "application/json")
            instanceFollowRedirects = false
        }
    }

    private fun HttpURLConnection.send(body: JSONObject): Pair<Int, String> {
        doOutput = true
        outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val status = responseCode
        val stream = if (status in 200..299) inputStream else errorStream
        val result = stream?.bufferedReader()?.use { it.readText() } ?: ""
        disconnect()
        return status to result
    }

    fun register(registrationSecret: String, token: String): String {
        require(registrationSecret.isNotBlank() && token.isNotBlank()) { "注册凭证或 FCM Token 为空" }
        val connection = connection("/devices", "POST")
        connection.setRequestProperty("X-Registration-Secret", registrationSecret)
        val (status, response) = connection.send(JSONObject().put("platform", "fcm").put("token", token))
        check(status == 201) { "Gateway 注册失败：HTTP $status" }
        val key = JSONObject(response).getString("device_key")
        settings.deviceKey = key
        settings.lastFcmToken = token
        return key
    }

    fun updateToken(token: String) {
        val key = settings.deviceKey
        require(key.startsWith("pg_")) { "设备尚未注册" }
        val (status, _) = connection("/devices/$key", "PUT")
            .send(JSONObject().put("platform", "fcm").put("token", token))
        check(status == 204) { "Gateway 更新 Token 失败：HTTP $status" }
        settings.lastFcmToken = token
    }

    /** End-to-end push check using this device's existing registration; no key export. */
    fun sendTestNotification() {
        val key = settings.deviceKey
        require(key.startsWith("pg_")) { "设备尚未注册" }
        val connection = connection("/push", "POST")
        connection.setRequestProperty("Authorization", "Bearer $key")
        val message = JSONObject()
            .put("title", "Phone Gateway 推送自测")
            .put("body", "PG Server 已通过系统推送渠道发送测试消息")
        val (status, _) = connection.send(message)
        check(status == 202) { "推送自测未被服务端受理：HTTP $status" }
    }

    fun sendResult(commandId: String, result: String) {
        val replyKey = settings.replyKey
        if (replyKey.isBlank()) return
        val connection = connection("/push", "POST")
        connection.setRequestProperty("Authorization", "Bearer $replyKey")
        val message = JSONObject().put("type", "notification")
            .put("title", "Phone Gateway 命令结果")
            .put("body", "$commandId: $result".take(1700))
        val (status, _) = connection.send(message)
        check(status == 202) { "结果推送失败：HTTP $status" }
    }
}
