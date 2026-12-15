package io.phonegateway.android.sim

import android.content.Context
import android.os.Build
import io.phonegateway.android.core.LIST_BYTES
import io.phonegateway.android.core.commandError
import io.phonegateway.android.telephony.EuiccCard
import io.phonegateway.android.telephony.Subscriptions
import org.json.JSONArray
import org.json.JSONObject

class SimManager(private val context: Context, private val allowSwitch: Boolean) {
    private val subscriptions = Subscriptions(context)

    fun execute(command: JSONObject): JSONObject {
        val action = command.getString("action")
        if (action == "switch" && !allowSwitch)
            return commandError("PERMISSION_DENIED", "远程 SIM 切换未获授权")
        if (action == "slots") return slotList(command.getBoolean("profiles"))
        val slot = command.getLong("slot")
        if (slot !in 0L until subscriptions.slotCount.toLong())
            return commandError("SLOT_UNAVAILABLE", "卡槽编号不存在")
        val index = slot.toInt()
        return when (action) {
            "show" -> slotInfo(subscriptions.slot(index, subscriptions.active()))
            "profiles" -> JSONObject().put("slot", index).put("can_switch", allowSwitch)
                .put("profiles", profiles(EuiccCard(context, index).profiles()))
            "switch" -> JSONObject().put("message",
                EuiccCard(context, index).switchProfile(command.getString("iccid")))
            else -> commandError("UNSUPPORTED", "不支持此 SIM 操作")
        }
    }

    private fun profiles(items: List<EuiccCard.Profile>) = JSONArray().apply {
        for (item in items) put(JSONObject().put("id", item.iccid).put("name", item.label)
            .put("status", if (item.enabled) "active" else "inactive"))
    }

    private fun slotList(includeProfiles: Boolean): JSONObject {
        val slots = JSONArray()
        for (slot in subscriptions.slots(subscriptions.active())) {
            val info = slotInfo(slot)
            if (includeProfiles && slot.ready) {
                val items = EuiccCard(context, slot.index).preview()
                val current = items?.singleOrNull { it.enabled }
                info.put("name", current?.label?.takeUnless { it == current.iccid } ?: slot.systemName)
                if (items != null) info.put("profiles", profiles(items))
            }
            slots.put(info)
        }
        val result = JSONObject().put("slots", slots)
        if (includeProfiles) result.put("can_switch", allowSwitch)
        // Keep the overview usable for large cards. Fetch those profiles individually on selection.
        if (includeProfiles && result.toString().toByteArray().size > LIST_BYTES) {
            for (i in 0 until slots.length()) slots.getJSONObject(i).remove("profiles")
        }
        return result
    }

    private fun slotInfo(slot: Subscriptions.Slot): JSONObject {
        val info = JSONObject().put("slot", slot.index).put("state", slot.state)
        val sub = slot.subscription
        if (sub != null) {
            info.put("subscription_id", sub.subscriptionId)
            info.put("carrier", sub.carrierName?.toString().orEmpty())
            info.put("display_name", slot.systemName)
            info.put("system_embedded", sub.isEmbedded)
            info.put("port_index", if (Build.VERSION.SDK_INT >= 33) sub.portIndex else 0)
        } else if (!subscriptions.readable()) {
            info.put("subscription_details", "需要 READ_PHONE_STATE 权限")
        }
        return info
    }

    companion object {
        fun capabilities(allowSwitch: Boolean): JSONObject {
            val actions = JSONArray(listOf("slots", "overview", "show", "list"))
            if (allowSwitch) actions.put("switch")
            return JSONObject().put("id", "sim").put("name", "SIM").put("actions", actions)
        }
    }
}
