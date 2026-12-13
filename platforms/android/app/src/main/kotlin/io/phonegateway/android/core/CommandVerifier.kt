package io.phonegateway.android.core

import org.json.JSONObject

/** The signed ID selects one key. Only an authenticated payload may claim a request. */
object CommandVerifier {
    fun inspect(id: String, raw: String, settings: SettingsStore): JSONObject? {
        val key = settings.verificationKey(id)
        if (key.isEmpty()) return null
        val parsed = JSONObject(NativeCore.inspect("application/json", raw, key, System.currentTimeMillis() / 1000))
        return parsed.takeIf { it.optString("id") == id && it.optString("kind") in setOf("command", "rejected") }
    }
}
