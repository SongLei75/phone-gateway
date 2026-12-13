package io.phonegateway.android

import android.content.Context
import io.phonegateway.android.sim.SimManager
import org.json.JSONObject
import org.json.JSONArray

/** The core parses once. Only Android supplies device data and user authorization. */
class CommandExecutor(private val context: Context) {
    fun execute(cmd: JSONObject, allowSwitch: Boolean): JSONObject = try {
        val action = cmd.getString("action")
        if (action == "switch" && !allowSwitch) failure("远程 SIM 切换未获授权")
        else when (action) {
            "capabilities" -> JSONObject().put("modules", JSONArray().put(
                JSONObject().put("id", "sim").put("name", "SIM / eSIM")))
            else -> SimManager(context).execute(cmd)
        }.put("outcome", "ok")
    } catch (e: Exception) {
        failure(e.message ?: "设备执行失败")
    }

    companion object {
        fun failure(message: String) = JSONObject().put("outcome", "error").put("message", message)

        fun label(action: String) = when (action) {
            "capabilities" -> "查询设备能力"
            "slots" -> "查询卡槽"
            "show" -> "查询订阅"
            "profiles" -> "查询运营商配置"
            "switch" -> "切换 SIM"
            else -> "远程命令"
        }
    }
}
