package io.phonegateway.android.transport

import android.content.Context
import io.phonegateway.android.core.SettingsStore
import java.io.ByteArrayOutputStream
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

/** Personalize a generic iOS workflow and sign it. Never modify PG Server behavior. */
class ShortcutExporter(private val context: Context, private val settings: SettingsStore) {
    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;")
        .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private fun replaceOnce(input: String, marker: String, value: String): String {
        require(input.indexOf(marker) >= 0 && input.indexOf(marker) == input.lastIndexOf(marker)) {
            "快捷指令模板不完整：$marker"
        }
        return input.replace(marker, value)
    }

    class Export(val bytes: ByteArray, val credential: SettingsStore.Shortcut)

    fun sign(): Export {
        check(settings.backgroundEnabled && settings.remoteCommands && !settings.routeError) {
            "请先完成设备连接并允许远程命令"
        }
        val server = settings.gatewayUrl
        val sender = settings.senderKey
        require(Regex("pgs_[0-9a-f]{64}").matches(sender)) { "请先更新设备凭据" }
        GatewayClient(server)
        val credential = settings.prepareShortcut()
        val html = replaceOnce(asset("pg-control.html"), "__PG_SHORTCUT_KEY__", credential.key)
        val personalized = replaceOnce(
            replaceOnce(
                replaceOnce(asset("pg-control.plist"), "__PG_HTML_TEXT__", xml(html)),
                "__PG_GATEWAY_URL__", xml(server)
            ), "__PG_SENDER_KEY__", sender
        ).toByteArray(Charsets.UTF_8)

        // The signing service sees the complete workflow, including device and command credentials.
        // Signing happens only after the user explicitly consents in the Android UI.
        for (attempt in 1..3) {
            if (Thread.interrupted()) throw InterruptedException()
            val conn = URL("https://sign.shortcuty.app/api/v1/sign")
                .openConnection() as HttpsURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15000
            conn.readTimeout = 45000
            conn.instanceFollowRedirects = false
            val boundary = "pg-shortcut-${java.util.UUID.randomUUID()}"
            val prefix = ("--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"file\"; filename=\"PG-Control.shortcut\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n").toByteArray(Charsets.UTF_8)
            val suffix = "\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8)
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            conn.setFixedLengthStreamingMode(prefix.size + personalized.size + suffix.size)
            conn.doOutput = true
            try {
                conn.outputStream.use {
                    it.write(prefix)
                    it.write(personalized)
                    it.write(suffix)
                }
                val status = conn.responseCode
                if (status == 502 || status == 503 || status == 504) {
                    if (attempt == 3) error("快捷指令签名服务连续返回 HTTP $status，共尝试 3 次")
                } else {
                    check(status == 200) { "快捷指令签名失败：HTTP $status" }
                    val digest = conn.getHeaderField("X-Shortcut-Input-SHA256")
                    if (!digest.isNullOrBlank()) {
                        val actual = MessageDigest.getInstance("SHA-256").digest(personalized)
                            .joinToString("") { "%02x".format(it) }
                        check(actual.equals(digest, ignoreCase = true)) { "签名服务的输入校验不一致" }
                    }
                    val output = ByteArrayOutputStream()
                    conn.inputStream.use { stream ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            val count = stream.read(buffer)
                            if (count == -1) break
                            check(output.size() + count <= 2_000_000) { "签名文件异常过大" }
                            output.write(buffer, 0, count)
                        }
                    }
                    val signed = output.toByteArray()
                    check(signed.size > 32 && signed.copyOfRange(0, 4).contentEquals("AEA1".toByteArray())) {
                        "签名服务未返回可识别的 Apple 快捷指令"
                    }
                    return Export(signed, credential)
                }
            } finally {
                conn.disconnect()
            }
            Thread.sleep(attempt * 1_000L)
        }
        error("签名服务不可用")
    }
}
