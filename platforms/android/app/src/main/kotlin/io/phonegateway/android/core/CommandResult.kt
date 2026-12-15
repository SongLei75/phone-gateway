package io.phonegateway.android.core

import org.json.JSONObject

// Reserve space for outcome, the authenticated envelope and its Base64 encoding.
private const val MAX_RESULT_BYTES = 6500
private const val MAX_SEALED_PLAINTEXT = (MAX_RESULT_BYTES - 4) / 4 * 3 - 12 - 16
internal const val LIST_BYTES = MAX_SEALED_PLAINTEXT - 32

internal fun commandError(code: String, message: String): JSONObject =
    JSONObject().put("outcome", "error").put("code", code).put("message", message)

// Check the final wire budget before sealing so even an oversized result gets an encrypted error.
internal fun fitsReply(result: String, sealed: Boolean): Boolean {
    val bytes = result.toByteArray().size
    if (sealed) return bytes <= MAX_SEALED_PLAINTEXT
    return bytes <= MAX_RESULT_BYTES &&
        JSONObject().put("result", result).toString().toByteArray().size <= 7800
}
