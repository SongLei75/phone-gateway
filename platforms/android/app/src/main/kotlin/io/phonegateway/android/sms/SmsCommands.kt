package io.phonegateway.android.sms

import android.content.Context
import android.os.Build
import android.telephony.SubscriptionInfo
import android.telephony.SubscriptionManager
import io.phonegateway.android.core.commandError
import io.phonegateway.android.telephony.Subscriptions
import org.json.JSONArray
import org.json.JSONObject

class SmsCommands(private val context: Context, private val grants: Set<String>) {
    private val subscriptions = Subscriptions(context)
    private val access = SmsAccess(context)

    private fun actions() = buildSet {
        if ("list" in grants && access.missing("list").isEmpty()) add("list")
        if ("send" in grants && access.missing("send").isEmpty() && access.supportsSending()) {
            add("slots")
            add("send")
        }
    }

    fun capabilities(): JSONObject? = actions().takeIf { it.isNotEmpty() }?.let {
        JSONObject().put("id", "sms").put("name", "SMS").put("actions", JSONArray(it))
    }

    fun execute(command: JSONObject): JSONObject {
        val action = command.getString("action")
        if (action !in actions()) {
            if (action !in setOf("list", "slots", "send") || (action != "list" && !access.supportsSending()))
                return commandError("UNSUPPORTED", "设备不支持此短信操作")
            return commandError("PERMISSION_DENIED", "未授权此短信操作，请检查设备开关和系统权限")
        }
        val active = subscriptions.active().orEmpty()
        if (action == "list") {
            val cursor = if (command.isNull("cursor")) null else command.getString("cursor")
            return SmsInbox(context).list(command.getInt("count"), cursor, active)
        }
        if (action == "slots") {
            val slots = JSONArray()
            for (slot in subscriptions.slots(active)) {
                val sub = slot.subscription
                // During a profile refresh, OMAPI may already show a different subscription.
                slots.put(JSONObject().put("slot", slot.index).put("state", slot.state)
                    .put("subscription_id", sub?.subscriptionId ?: JSONObject.NULL)
                    .put("name", slot.systemName)
                    .put("can_send", slot.ready && sub != null && supportsSms(sub)))
            }
            return JSONObject().put("slots", slots)
        }
        val target = command.getJSONObject("target")
        val index = target.getInt("slot")
        if (index !in 0 until subscriptions.slotCount) return commandError("SLOT_UNAVAILABLE", "卡槽不存在")
        val slot = subscriptions.slot(index, active)
        val sub = slot.subscription ?: return commandError("SLOT_UNAVAILABLE", "卡槽没有唯一有效的订阅")
        if (!target.isNull("subscription_id") && sub.subscriptionId != target.getInt("subscription_id"))
            return commandError("SUBSCRIPTION_CHANGED", "该卡槽的订阅已改变，请重新选择")
        if (!slot.ready || !supportsSms(sub)) return commandError("SLOT_UNAVAILABLE", "此卡不能发送短信")
        return SmsSender(context).send(sub.subscriptionId, command.getString("number"), command.getString("body"))
    }

    private fun supportsSms(sub: SubscriptionInfo) = Build.VERSION.SDK_INT < 35 ||
        SubscriptionManager.SERVICE_CAPABILITY_SMS in sub.serviceCapabilities
}
