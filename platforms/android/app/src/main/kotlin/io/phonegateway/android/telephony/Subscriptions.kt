package io.phonegateway.android.telephony

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/** A logical slot can exist without an active subscription. Never guess between two subscriptions. */
internal class Subscriptions(private val context: Context) {
    private val phone = context.getSystemService(TelephonyManager::class.java)

    @Suppress("DEPRECATION")
    val slotCount: Int get() = if (Build.VERSION.SDK_INT >= 30) phone.activeModemCount else phone.phoneCount

    fun readable() = context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) ==
        PackageManager.PERMISSION_GRANTED

    /** Null means permission unavailable. An empty list means no visible active subscriptions. */
    fun active(): List<SubscriptionInfo>? {
        if (!readable()) return null
        return context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
    }

    data class Slot(val index: Int, val state: String, val subscription: SubscriptionInfo?) {
        val ready get() = state == "READY" || state == "LOADED"
        val systemName get() = subscription?.displayName?.toString().orEmpty().trim()
            .ifBlank { subscription?.carrierName?.toString().orEmpty().trim() }
    }

    fun slots(active: List<SubscriptionInfo>?) = (0 until slotCount).map { slot(it, active) }

    fun slot(index: Int, active: List<SubscriptionInfo>?): Slot {
        val state = when (val value = phone.getSimState(index)) {
            TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
            TelephonyManager.SIM_STATE_READY -> "READY"
            10 -> "LOADED" // Hidden on some Android SDKs.
            TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN_REQUIRED"
            else -> "UNKNOWN($value)"
        }
        return Slot(index, state, active?.singleOrNull { it.simSlotIndex == index && it.subscriptionId >= 0 })
    }
}
