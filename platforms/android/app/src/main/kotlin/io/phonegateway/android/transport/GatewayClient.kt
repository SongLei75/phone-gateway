package io.phonegateway.android.transport

import io.phonegateway.android.core.SettingsStore
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/** Bind address and credentials once. A pending operation never follows a settings change. */
class GatewayClient(private val base: String, private val key: String = "") {
    constructor(connection: SettingsStore.Connection) : this(connection.url, connection.key)

    init {
        val uri = URI(base)
        require(uri.scheme == "https" && !uri.host.isNullOrBlank() && uri.userInfo == null &&
            uri.rawQuery == null && uri.rawFragment == null) { "请填写有效的 HTTPS 网关地址" }
    }

    private fun request(path: String, method: String, body: JSONObject, secret: String? = null): Pair<Int, String> {
        val connection = URL("$base$path").openConnection() as HttpURLConnection
        return try {
            with(connection) {
                requestMethod = method
                connectTimeout = 9000
                readTimeout = 12000
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                if (secret != null) setRequestProperty("X-Registration-Secret", secret)
                else {
                    require(key.matches(Regex("pg_[0-9a-f]{64}"))) { "设备尚未注册" }
                    setRequestProperty("Authorization", "Bearer $key")
                }
                doOutput = true
                outputStream.use { it.write(body.toString().toByteArray()) }
                val status = responseCode
                val stream = if (status in 200..299) inputStream else errorStream
                status to stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            }
        } finally {
            connection.disconnect()
        }
    }

    fun register(secret: String, token: String): JSONObject {
        require(secret.isNotBlank() && token.isNotBlank()) { "请输入注册凭证" }
        val (status, response) = request("/devices", "POST", destination(token), secret)
        check(status == 201) { "设备注册失败（HTTP $status）" }
        return JSONObject(response)
    }

    fun rotate(token: String): JSONObject {
        val (status, response) = request("/devices/rotate", "POST", destination(token))
        check(status == 200) { "凭据更新失败（HTTP $status），请检查推送路由或重新注册" }
        return JSONObject(response)
    }

    private fun destination(token: String) = JSONObject().put("platform", "fcm").put("token", token)

    fun updateToken(token: String) {
        val (status, _) = request("/devices", "PUT", destination(token))
        check(status == 204) { "路由同步失败（HTTP $status）" }
    }

    fun sendTestNotification() {
        val message = JSONObject().put("title", "Phone Gateway").put("body", "推送检查成功，设备已收到消息")
        val (status, _) = request("/push", "POST", message)
        check(status == 202) { "网关未受理推送（HTTP $status）" }
    }

    fun sendResult(commandId: String, result: String) =
        request("/commands/$commandId/result", "POST", JSONObject().put("result", result)).first
}
