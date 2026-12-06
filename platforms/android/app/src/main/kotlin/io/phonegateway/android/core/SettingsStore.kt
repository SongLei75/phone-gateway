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

    var gatewayUrl: String
        get() = prefs.getString("gateway_url", "") ?: ""
        set(value) { prefs.edit().putString("gateway_url", value.trimEnd('/')).apply() }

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

    var deviceKey: String
        get() = readSecret("device_key").orEmpty()
        set(value) = writeSecret("device_key", value)

    var replyKey: String
        get() = readSecret("reply_key").orEmpty()
        set(value) = writeSecret("reply_key", value)

    var lastFcmToken: String
        get() = readSecret("last_fcm_token").orEmpty()
        set(value) = writeSecret("last_fcm_token", value)

    val commandKey: String
        get() {
            if (BuildConfig.USE_DEVICE_KEY_FOR_COMMANDS) {
                return deviceKey.removePrefix("pg_")
                    .takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: ""
            }
            val existing = readSecret("command_key")
            if (existing != null) return existing
            check(!prefs.contains("secure_command_key")) {
                "已保存的命令签名密钥无法解密；原数据未修改，拒绝自动生成新密钥。请检查 Android Keystore 状态。"
            }
            val bytes = ByteArray(32)
            SecureRandom().nextBytes(bytes)
            val key = bytes.joinToString("") { "%02x".format(it) }
            writeSecret("command_key", key)
            return key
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

    private fun readSecret(name: String): String? {
        val stored = try {
            prefs.getString("secure_$name", null)
        } catch (_: Exception) {
            return null
        } ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(createIfMissing = false), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.doFinal(bytes.copyOfRange(12, bytes.size)).toString(Charsets.UTF_8)
        } catch (_: Exception) {
            // Keep unreadable ciphertext intact; commandKey checks presence before generating.
            null
        }
    }

    private fun writeSecret(name: String, value: String) {
        if (value.isBlank()) {
            prefs.edit().remove("secure_$name").commit()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(createIfMissing = true))
        val bytes = cipher.iv + cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        check(prefs.edit().putString("secure_$name", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit())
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

    fun addHistory(label: String, result: String) {
        synchronized(processedLock) {
            val old = JSONArray(prefs.getString("history", "[]") ?: "[]")
            val safeResult = result.replace(Regex("[0-9]{14,}"), "[标识已隐藏]")
            val safeLabel = label.replace(Regex("[0-9]{14,}"), "[标识已隐藏]")
            val next = JSONArray()
            next.put(JSONObject().put("at", System.currentTimeMillis()).put("label", safeLabel.take(80)).put("result", safeResult.take(350)))
            for (i in 0 until minOf(29, old.length())) next.put(old.getJSONObject(i))
            prefs.edit().putString("history", next.toString()).apply()
        }
    }

    fun recentHistory(): String {
        val items = JSONArray(prefs.getString("history", "[]") ?: "[]")
        return (0 until items.length()).joinToString("\n") {
            val item = items.getJSONObject(it)
            "${item.optString("label")}：${item.optString("result")}"
        }
    }

    companion object {
        private val processedLock = Any()
    }
}
