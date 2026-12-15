package io.phonegateway.android.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.TelephonyManager

/** System requirements shared by the settings screen, capability discovery and dispatch. */
internal class SmsAccess(private val context: Context) {
    fun missing(action: String): List<String> {
        val required = when (action) {
            "list" -> listOf(Manifest.permission.READ_SMS)
            "send" -> listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.SEND_SMS)
            else -> error("Unknown SMS permission")
        }
        return required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
    }

    @Suppress("DEPRECATION")
    fun supportsSending(): Boolean {
        val phone = context.getSystemService(TelephonyManager::class.java) ?: return false
        return if (Build.VERSION.SDK_INT >= 35) phone.isDeviceSmsCapable else phone.isSmsCapable
    }
}
