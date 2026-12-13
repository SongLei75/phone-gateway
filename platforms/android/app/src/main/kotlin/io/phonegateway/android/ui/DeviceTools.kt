package io.phonegateway.android.ui

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.widget.EditText
import io.phonegateway.android.BuildConfig
import io.phonegateway.android.CommandExecutor
import io.phonegateway.android.core.ActivityHistory
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.push.FcmRegistration
import io.phonegateway.android.sim.SigningIdentity
import io.phonegateway.android.transport.ShortcutExporter
import org.json.JSONObject

internal class DeviceTools(private val activity: MainActivity, private val settings: SettingsStore) {
    var pendingShortcut = activity.lastNonConfigurationInstance as? ByteArray
        private set

    fun credentials() {
        val options = mutableListOf("复制发送 Token", if (BuildConfig.USE_DEVICE_KEY_FOR_COMMANDS)
            "复制命令密钥（开发版复用发送 Token）" else "复制主命令密钥")
        options.add("重置全部访问凭据")
        if (settings.hasShortcut) options.add("撤销全部快捷指令")
        AlertDialog.Builder(activity).setTitle("访问凭据 · 仅交给可信发送端")
            .setItems(options.toTypedArray()) { _, i ->
                if (i == 2) rotate()
                else if (i == 3) activity.confirm("撤销所有快捷指令？",
                    "已导出的指令将无法执行命令。发送 Token 仍能投递和查询。若凭据已泄露，请重置全部访问凭据。") {
                    activity.runTask("正在撤销", { settings.revokeShortcutKey() }) { activity.toast("已撤销") }
                } else activity.runTask("正在读取凭据", {
                    if (i == 0) settings.senderKey else settings.commandKey()
                }) { copy(options[i], it) }
            }.show()
    }

    fun rotate() = activity.confirm("重置全部访问凭据？",
        "所有旧 Token、命令密钥和快捷指令都会失效。待发回执会停止，设备权限保持不变。如果更新中断，可能需要重新注册。") {
        activity.runTask("正在更新凭据", { FcmRegistration(activity, settings).rotate() }) {
            activity.toast("已更新，请重新导出快捷指令")
        }
    }

    private fun copy(label: String, value: String) {
        val clip = ClipData.newPlainText(label, value)
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
        activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
        activity.toast("凭据已复制，请勿公开")
    }

    fun export() = activity.confirm("导出含凭据的快捷指令",
        "文件包含 PG 发送 Token 和独立命令密钥。第三方 Shortcuty 将收到完整文件并签名，Apple 也可能接收副本。持有者可投递、查询结果并执行已授权命令，无法管理设备或代发回执。仅在信任这些服务时确认上传。") {
        activity.runTask("正在签名，临时网关错误最多重试两次", { ShortcutExporter(activity, settings).sign() }, cancellable = true) {
            pendingShortcut = it
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "PG-Control.shortcut")
            try {
                activity.startActivityForResult(intent, SAVE)
            } catch (_: Exception) {
                pendingShortcut = null
                activity.notice("无法保存", "请检查系统文件选择器是否可用")
            }
        }
    }

    fun save(code: Int, uri: Uri?) {
        val bytes = pendingShortcut
        pendingShortcut = null
        if (code != Activity.RESULT_OK || uri == null) return
        if (bytes == null) return activity.notice("导出中断", "请重新生成快捷指令")
        activity.runTask("正在保存", {
            activity.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("无法写入所选位置")
        }) { activity.notice("快捷指令已保存", "请通过可信渠道传给 iPhone 并导入。") }
    }

    fun diagnostics() {
        AlertDialog.Builder(activity).setTitle("诊断工具")
            .setItems(arrayOf("重新同步推送路由", "查看签名证书", "本地命令")) { _, item ->
                when (item) {
                    0 -> activity.runTask("正在同步", { FcmRegistration(activity, settings).sync(true) }) {
                        activity.toast("路由已同步")
                    }
                    1 -> activity.notice("应用签名证书", SigningIdentity.describe(activity))
                    2 -> localCommand()
                }
            }.show()
    }

    private fun localCommand() {
        val input = EditText(activity).apply { setText("/sim slots"); isSingleLine = true }
        AlertDialog.Builder(activity).setTitle("本地命令").setView(input).setNegativeButton("取消", null)
            .setPositiveButton("执行") { _, _ ->
                val parsed = JSONObject(NativeCore.parseLocal(input.text.toString().trim()))
                val cmd = parsed.optJSONObject("command")
                    ?: return@setPositiveButton activity.notice("命令无效", parsed.optString("message"))
                val action = cmd.getString("action")
                val label = CommandExecutor.label(action)
                fun execute() = activity.runTask("正在执行", {
                    val result = CommandExecutor(activity).execute(cmd, action == "switch")
                    ActivityHistory(activity).add("本地 · $label", result.optString("message", "执行完成"))
                    result.toString(2)
                }) { activity.notice(label, it) }
                if (action == "switch") activity.confirm("本地切换 SIM？", "切换可能暂时中断移动网络。", ::execute)
                else execute()
            }.show()
    }

    companion object { const val SAVE = 1042 }
}
