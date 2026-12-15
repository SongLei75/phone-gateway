package io.phonegateway.android

import android.content.Context
import io.phonegateway.android.core.commandError
import io.phonegateway.android.sim.SimManager
import io.phonegateway.android.sms.SmsCommands
import org.json.JSONArray
import org.json.JSONObject

/** Core owns the grammar. Module dispatch and device authorization belong here. */
class CommandExecutor(private val context: Context) {
    class Access(val allowSwitch: Boolean, val sms: Set<String>)

    fun execute(cmd: JSONObject, access: Access): JSONObject {
        val module = cmd.getString("module")
        return try {
            val result = when (module) {
                "capabilities" -> {
                    val modules = JSONArray().put(SimManager.capabilities(access.allowSwitch))
                    SmsCommands(context, access.sms).capabilities()?.let { modules.put(it) }
                    JSONObject().put("modules", modules)
                }
                "sim" -> SimManager(context, access.allowSwitch).execute(cmd)
                "sms" -> SmsCommands(context, access.sms).execute(cmd)
                else -> return commandError("UNSUPPORTED", "不支持此命令模块")
            }
            if (!result.has("outcome")) result.put("outcome", "ok")
            result
        } catch (e: SecurityException) {
            commandError("PERMISSION_DENIED", if (module == "sim") e.message ?: "无权访问卡片" else "请检查系统权限")
        } catch (e: Exception) {
            // System exception strings may contain phone numbers or message text.
            if (module == "sms") commandError("SMS_UNAVAILABLE", "短信操作未确认，请检查权限及手机状态")
            else commandError("DEVICE_ERROR", e.message ?: "设备执行失败")
        }
    }

    companion object {
        fun label(cmd: JSONObject?) = when (cmd?.optString("module")) {
            "capabilities" -> "查询设备能力"
            "sim" -> when (cmd.optString("action")) {
                "slots" -> "查询卡槽"
                "show" -> "查询订阅"
                "profiles" -> "查询运营商配置"
                "switch" -> "切换 SIM"
                else -> "SIM"
            }
            "sms" -> when (cmd.optString("action")) {
                "slots" -> "查询短信卡槽"
                "list" -> "读取短信"
                "send" -> "发送短信"
                else -> "短信"
            }
            else -> "远程命令"
        }
    }
}
