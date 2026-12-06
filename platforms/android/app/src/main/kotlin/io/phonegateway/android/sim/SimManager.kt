package io.phonegateway.android.sim

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import org.json.JSONArray
import org.json.JSONObject

/** Minimal SIM command module. No brand-specific provider or NekokoLPA dependency. */
class SimManager(private val context: Context) {
    private val telephony = context.getSystemService(TelephonyManager::class.java)
    private val subscriptions = context.getSystemService(SubscriptionManager::class.java)

    fun execute(args: List<String>, allowSwitch: Boolean): String = synchronized(simLock) {
        when {
            args == listOf("list") -> slotList().toString(2)
            args.size == 2 && args[1] == "show" -> slotInfo(slot(args[0])).toString(2)
            args.size == 2 && args[1] == "list" -> {
                val slot = slot(args[0])
                val list = EuiccCard(context, slot).profiles()
                val json = JSONArray()
                list.forEach {
                    json.put(JSONObject().put("id", it.iccid).put("name", it.label)
                        .put("enabled", it.enabled))
                }
                JSONObject().put("slot", slot).put("profiles", json).toString(2)
            }
            args.size == 3 && args[1] == "switch" -> {
                check(allowSwitch) { "SIM 切换未被用户授权，请在设置中启用" }
                val slot = slot(args[0])
                EuiccCard(context, slot).switchProfile(args[2])
            }
            else -> "支持：/sim list；/sim <slot> show；/sim <slot> list；/sim <slot> switch <iccid>"
        }
    }

    private fun slot(raw: String): Int {
        val id = raw.toIntOrNull() ?: error("卡槽编号无效")
        require(id in 0 until telephony.phoneCount) { "卡槽编号不存在" }
        return id
    }

    private fun canReadPhone() =
        context.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED

    private fun slotList(): JSONArray {
        val result = JSONArray()
        for (slot in 0 until telephony.phoneCount) result.put(slotInfo(slot))
        return result
    }

    private fun slotInfo(slot: Int): JSONObject {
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
        if (canReadPhone()) {
            val sub = subscriptions.activeSubscriptionInfoList?.firstOrNull { it.simSlotIndex == slot }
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
