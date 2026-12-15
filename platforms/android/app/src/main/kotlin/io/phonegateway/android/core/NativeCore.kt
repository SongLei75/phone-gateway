package io.phonegateway.android.core

/** JNI boundary: Android UI/services stay in Kotlin, protocol and verification stay in Rust. */
object NativeCore {
    init {
        System.loadLibrary("phone_gateway_core")
    }

    external fun inspect(contentType: String, raw: String, commandKeyHex: String, nowSeconds: Long): String
    external fun sealResult(commandKeyHex: String, id: String, result: String): String?
    external fun parseLocal(command: String): String
}
