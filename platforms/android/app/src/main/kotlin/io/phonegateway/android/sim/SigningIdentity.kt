package io.phonegateway.android.sim

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Public APK certificate digests for eUICC access-rule enrollment and diagnostics. */
object SigningIdentity {
    fun describe(context: Context): String {
        val manager = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            manager.getPackageInfo(
                context.packageName,
                PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong())
            )
        } else {
            @Suppress("DEPRECATION")
            manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
        val certificates = info.signingInfo?.apkContentsSigners ?: emptyArray()
        if (certificates.isEmpty()) return "当前 APK 没有可读取的签名证书"
        return buildString {
            appendLine("当前 APK 签名证书（用于卡片访问规则诊断，不是私钥）：")
            certificates.forEachIndexed { index, certificate ->
                appendLine("签名者 ${index + 1}")
                for (algorithm in listOf("SHA-1", "SHA-256")) {
                    val digest = MessageDigest.getInstance(algorithm).digest(certificate.toByteArray())
                    appendLine("$algorithm: " + digest.joinToString(":") { "%02X".format(it) })
                }
            }
        }.trim()
    }
}
