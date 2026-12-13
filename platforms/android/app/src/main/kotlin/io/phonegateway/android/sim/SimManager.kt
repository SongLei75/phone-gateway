package io.phonegateway.android.sim

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

/** Minimal SIM command module. No brand-specific provider or NekokoLPA dependency. */
class SimManager(private val context: Context) {
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)

    fun execute(command: JSONObject): JSONObject = synchronized(simLock) {
        val action = command.getString("action")
        if (action == "slots") return@synchronized JSONObject().put("slots", slotList())
        val slot = command.getLong("slot")
        require(slot in 0L until telephony.phoneCount.toLong()) { "卡槽编号不存在" }
        val index = slot.toInt()
        when (action) {
            "show" -> slotInfo(index, activeSubscriptions())
            "profiles" -> {
                val profiles = JSONArray()
                EuiccCard(context, index).profiles().forEach {
                    profiles.put(JSONObject().put("id", it.iccid).put("name", it.label)
                        .put("status", if (it.enabled) "active" else "inactive"))
                }
                JSONObject().put("slot", index).put("profiles", profiles)
            }
            "switch" -> JSONObject().put("message",
                EuiccCard(context, index).switchProfile(command.getString("iccid")))
            else -> error("UNSUPPORTED")
        }
    }

    private fun canReadPhone() =
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    private fun activeSubscriptions() =
        if (canReadPhone()) subscriptions.activeSubscriptionInfoList.orEmpty() else null

    private fun slotList(): JSONArray {
        val result = JSONArray()
        val active = activeSubscriptions()
        for (slot in 0 until telephony.phoneCount) result.put(slotInfo(slot, active))
        return result
    }

    private fun slotInfo(slot: Int, active: List<SubscriptionInfo>?): JSONObject {
        val state = telephony.getSimState(slot)
        val info = JSONObject()
            .put("slot", slot)
            .put("state", when (state) {
                TelephonyManager.SIM_STATE_ABSENT -> "ABSENT"
                TelephonyManager.SIM_STATE_READY -> "READY"
                10 -> "LOADED" // Android internal loaded state; constant is hidden from public SDK
                TelephonyManager.SIM_STATE_PIN_REQUIRED -> "PIN_REQUIRED"
                else -> "UNKNOWN($state)"
            })
        if (active != null) {
            val sub = active.firstOrNull { it.simSlotIndex == slot }
            if (sub != null) {
                info.put("subscription_id", sub.subscriptionId)
                info.put("carrier", sub.carrierName.toString())
                info.put("display_name", sub.displayName.toString())
                // Android often reports removable eUICCs as non-embedded ordinary SIMs.
                info.put("system_embedded", sub.isEmbedded)
                info.put("port_index", if (android.os.Build.VERSION.SDK_INT >= 33) sub.portIndex else 0)
            }
        } else {
            info.put("subscription_details", "需要 READ_PHONE_STATE 权限")
        }
        return info
    }

    companion object {
        private val simLock = Any()
    }
}
