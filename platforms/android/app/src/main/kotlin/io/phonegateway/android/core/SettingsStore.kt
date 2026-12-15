package io.phonegateway.android.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.phonegateway.android.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Non-secret preferences and Android Keystore-backed encrypted local credentials. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("gateway_settings", Context.MODE_PRIVATE)

    val gatewayUrl: String get() = prefs.getString("gateway_url", "").orEmpty()
    val registration: String get() = prefs.getString("registration", "").orEmpty()
    val registered get() = prefs.contains("secure_device_key")
    val hasSender get() = prefs.contains("secure_sender_key")
    val senderKey get() = readSecret("sender_key").orEmpty()
    val hasShortcut get() = prefs.contains("secure_shortcut_key")
    val lastReply get() = prefs.getLong("last_reply", 0)
    val lastReceived get() = prefs.getLong("last_received", 0)
    val routeError get() = prefs.getBoolean("route_error", false)

    fun received() = prefs.edit().putLong("last_received", System.currentTimeMillis()).apply()
    val replyTiming get() = prefs.getString("reply_timing", null)
    fun replied(delay: Long, duration: Long) = prefs.edit()
        .putString("reply_timing", "回执调度 ${delay}ms · 回报 ${duration}ms")
        .putLong("last_reply", System.currentTimeMillis()).apply()

    data class Connection(val url: String, val key: String, val registration: String)
    fun connection() = synchronized(credentialsLock) { Connection(gatewayUrl, deviceKey, registration) }

    fun saveRegistration(url: String, credentials: JSONObject, token: String, rotation: Boolean = false) =
        synchronized(credentialsLock) {
        val key = credentials.getString("device_key")
        val sender = credentials.getString("sender_key")
        check(sender.matches(Regex("pgs_[0-9a-f]{64}"))) { "发送凭据无效" }
        check(key.matches(Regex("pg_[0-9a-f]{64}"))) { "设备凭据无效" }
        val edit = prefs.edit().putString("gateway_url", url)
            .putString("secure_device_key", encrypt(key))
            .putString("secure_sender_key", encrypt(sender))
            .putString("secure_last_fcm_token", encrypt(token))
            .putString("registration", java.util.UUID.randomUUID().toString())
            .remove("route_error").remove("last_received").remove("last_reply").remove("reply_timing")
        if (registered) {
            edit.remove("secure_shortcut_key").remove("secure_command_key")
            if (!rotation) edit.putBoolean("commands", false).putBoolean("switch", false).remove("sms")
        }
        check(edit.commit()) { "无法保存设备注册信息" }
    }

    fun recordSync(id: String, token: String?) = synchronized(credentialsLock) {
        if (id != registration) return@synchronized
        val edit = prefs.edit().putBoolean("route_error", token == null)
        if (token != null) edit.putString("secure_last_fcm_token", encrypt(token))
        check(edit.commit())
    }

    var backgroundEnabled: Boolean
        get() = prefs.getBoolean("background", true)
        set(value) { prefs.edit().putBoolean("background", value).apply() }

    var autoStart: Boolean
        get() = prefs.getBoolean("autostart", true)
        set(value) { prefs.edit().putBoolean("autostart", value).apply() }

    var keepAlive: Boolean
        get() = prefs.getBoolean("keepalive", false)
        set(value) { prefs.edit().putBoolean("keepalive", value).apply() }

    var remoteCommands: Boolean
        get() = prefs.getBoolean("commands", false)
        set(value) { prefs.edit().putBoolean("commands", value).apply() }

    var allowSimSwitch: Boolean
        get() = prefs.getBoolean("switch", false)
        set(value) { prefs.edit().putBoolean("switch", value).apply() }

    val deviceKey get() = readSecret("device_key").orEmpty()
    val lastFcmToken get() = readSecret("last_fcm_token").orEmpty()

    fun verificationKey(id: String): String = when {
        id.startsWith("sc-") -> readSecret("shortcut_key").orEmpty()
        BuildConfig.USE_DEVICE_KEY_FOR_COMMANDS -> senderKey.removePrefix("pgs_")
        else -> readSecret("command_key").orEmpty()
    }

    fun commandKey() = if (BuildConfig.USE_DEVICE_KEY_FOR_COMMANDS) senderKey.removePrefix("pgs_")
        else getOrCreate("command_key")

    var smsActions: Set<String>
        get() = prefs.getStringSet("sms", emptySet()).orEmpty()
        set(value) { prefs.edit().putStringSet("sms", value).apply() }

    // A first export becomes usable only after saving. Never restore a revoked key.
    class Shortcut(val key: String, val registration: String, val previous: String?)

    fun prepareShortcut(): Shortcut = synchronized(credentialsLock) {
        val old = readSecret("shortcut_key")
        Shortcut(old ?: randomKey(), registration, old)
    }

    fun activateShortcut(export: Shortcut) = synchronized(credentialsLock) {
        check(registration == export.registration && export.previous == readSecret("shortcut_key")) {
            "凭据已更换，请重新导出"
        }
        if (export.previous == null)
            check(prefs.edit().putString("secure_shortcut_key", encrypt(export.key)).commit()) { "无法启用快捷指令" }
    }

    private fun randomKey(): String = ByteArray(32).also { SecureRandom().nextBytes(it) }
        .joinToString("") { "%02x".format(it) }

    private fun getOrCreate(name: String): String = synchronized(credentialsLock) {
        readSecret(name)?.let { return it }
        val value = randomKey()
        check(prefs.edit().putString("secure_$name", encrypt(value)).commit())
        value
    }

    fun revokeShortcutKey() = synchronized(credentialsLock) {
        check(prefs.edit().remove("secure_shortcut_key").commit()) { "未能撤销快捷指令" }
    }

    private fun key(createIfMissing: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey("phone_gateway_secrets", null) as? SecretKey)?.let { return it }
        check(createIfMissing) { "Android Keystore 加密密钥不存在，拒绝替换已有凭据" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    "phone_gateway_secrets",
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build()
            )
            generateKey()
        }
    }

    private fun encrypt(value: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(createIfMissing = true))
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun decrypt(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(createIfMissing = false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
    }

    /** Encrypt in the existing Android Keystore before persisting reply WorkManager data. */
    fun sealReply(result: String): String = encrypt(result)

    fun openReply(sealed: String): String = decrypt(sealed)

    private fun readSecret(name: String): String? =
        prefs.getString("secure_$name", null)?.let {
            try { decrypt(it) } catch (e: Exception) {
                throw IllegalStateException("无法解密本机凭据，已保留原数据", e)
            }
        }

    /** Persist a replay identifier for longer than the accepted 180-second signature window. */
    fun rememberCommand(id: String): Boolean {
        synchronized(processedLock) {
            val now = System.currentTimeMillis()
            val old = JSONArray(prefs.getString("processed_commands", "[]") ?: "[]")
            val fresh = JSONArray()
            for (i in 0 until old.length()) {
                val item = old.optJSONObject(i) ?: continue
                val at = item.optLong("at")
                if (at > now || now - at < 600_000L) {
                    if (item.optString("id") == id) return false
                    fresh.put(item)
                }
            }
            // Fail closed rather than evicting an identifier still inside the replay window.
            if (fresh.length() >= 4096) return false
            fresh.put(JSONObject().put("id", id).put("at", now))
            return prefs.edit().putString("processed_commands", fresh.toString()).commit()
        }
    }

    companion object {
        private val credentialsLock = Any()
        private val processedLock = Any()
    }
}
