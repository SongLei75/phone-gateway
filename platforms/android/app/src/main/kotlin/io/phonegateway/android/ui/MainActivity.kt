package io.phonegateway.android.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PersistableBundle
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.phonegateway.android.BuildConfig
import io.phonegateway.android.CommandExecutor
import io.phonegateway.android.background.KeepAliveService
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.push.FcmRegistration
import io.phonegateway.android.push.NotificationPublisher
import io.phonegateway.android.sim.SigningIdentity
import io.phonegateway.android.transport.GatewayClient
import org.json.JSONObject

/** Native settings and local command console; never executes commands from intents. */
class MainActivity : Activity() {
    private lateinit var settings: SettingsStore
    private lateinit var status: TextView
    private lateinit var output: TextView
    private lateinit var gatewayInput: EditText
    private lateinit var registrationInput: EditText
    private lateinit var replyInput: EditText
    private lateinit var commandInput: EditText
    private var switchCheckbox: CheckBox? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsStore(this)
        NotificationPublisher.init(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(34, 28, 34, 50)
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(root)
        }
        setContentView(scroll)

        heading(root, "Phone Gateway", 23f)
        status = heading(root, "", 14f)
        refreshStatus()

        buildConnectionSection(root)
        buildSecuritySection(root)
        buildCommandSection(root)

        if (settings.keepAlive && settings.backgroundEnabled) startServiceFromUser()
    }

    private fun buildConnectionSection(root: LinearLayout) {
        heading(root, "网关连接", 19f)
        gatewayInput = field(root, "https://gateway.example.com", settings.gatewayUrl)
        registrationInput = field(root, "注册准入密钥（仅注册时使用）", "", password = true)
        replyInput = field(root, "回复设备密钥（可选，推送执行结果）", settings.replyKey, password = true)

        button(root, "保存连接设置") {
            val base = gatewayInput.text.toString().trim().trimEnd('/')
            if (!base.startsWith("https://") || base.length < 12) {
                output.text = "请填写有效的 HTTPS Gateway 地址"
                return@button
            }
            settings.gatewayUrl = base
            settings.replyKey = replyInput.text.toString().trim()
            refreshStatus()
            output.text = "连接设置已保存"
        }
        button(root, "注册 FCM 设备") {
            val registrationSecret = registrationInput.text.toString()
            runNetwork {
                val result = FcmRegistration(this@MainActivity, settings).register(registrationSecret)
                runOnUiThread { registrationInput.text.clear() }
                result
            }
        }
        button(root, "发送端到端测试通知") {
            runNetwork {
                GatewayClient(settings).sendTestNotification()
                "PG Server 已受理测试通知，请检查本机通知与最近记录"
            }
        }
        button(root, "更新 FCM Token / 路由") {
            runNetwork { FcmRegistration(this@MainActivity, settings).updateToken() }
        }
        button(root, "复制设备密钥") { copy("设备密钥") { settings.deviceKey } }
        val commandKeyLabel = if (BuildConfig.USE_DEVICE_KEY_FOR_COMMANDS) {
            "复制命令验证密钥（复用设备密钥）"
        } else {
            "复制命令签名密钥"
        }
        button(root, commandKeyLabel) { copy("命令验证密钥") { settings.commandKey } }
        button(root, "查看应用签名证书") {
            output.text = try {
                SigningIdentity.describe(this)
            } catch (e: Exception) {
                "读取签名证书失败：${e.message}"
            }
        }
    }

    private fun buildSecuritySection(root: LinearLayout) {
        heading(root, "接收与安全", 19f)
        check(root, "允许后台接收与执行", settings.backgroundEnabled) {
            settings.backgroundEnabled = it
            if (!it) stopService(Intent(this, KeepAliveService::class.java))
            else if (settings.keepAlive) startServiceFromUser()
            refreshStatus()
        }
        check(root, "开机后恢复推送路由同步", settings.autoStart) { settings.autoStart = it }
        check(root, "增强保活（前台服务及常驻通知）", settings.keepAlive) {
            settings.keepAlive = it
            if (it && settings.backgroundEnabled) startServiceFromUser()
            else stopService(Intent(this, KeepAliveService::class.java))
        }
        check(root, "允许签名的远程命令", settings.remoteCommands) { settings.remoteCommands = it }
        switchCheckbox = check(root, "允许远程 SIM 切换（高风险）", settings.allowSimSwitch) { checked ->
            if (!checked) {
                settings.allowSimSwitch = false
                return@check
            }
            AlertDialog.Builder(this)
                .setTitle("确认远程切卡权限")
                .setMessage("切换运营商配置可能导致移动网络中断。只有正确签名的命令可触发，但前提是你已安全保存密钥。")
                .setPositiveButton("授权") { _, _ -> settings.allowSimSwitch = true }
                .setNegativeButton("取消") { _, _ ->
                    settings.allowSimSwitch = false
                    switchingChecked(false)
                }.show()
        }

        button(root, "申请通知与电话状态权限") {
            val needed = mutableListOf<String>()
            if (android.os.Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) needed += Manifest.permission.POST_NOTIFICATIONS
            if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
                needed += Manifest.permission.READ_PHONE_STATE
            }
            if (needed.isEmpty()) output.text = "权限已具备"
            else requestPermissions(needed.toTypedArray(), 100)
        }
        button(root, "打开系统电池优化设置") {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
        button(root, "发送本地通知") {
            NotificationPublisher.show(this, "Phone Gateway", "本地通知显示检查")
            output.text = "已请求 Android 显示通知（请检查通知权限）"
        }
    }

    private fun buildCommandSection(root: LinearLayout) {
        heading(root, "本地命令控制台", 19f)
        commandInput = field(root, "例如 /sim list", "/sim list")
        button(root, "本地执行（无需远程签名）") {
            val raw = commandInput.text.toString().trim()
            val parsed = JSONObject(NativeCore.parseLocal(raw))
            if (parsed.optString("kind") != "command") {
                output.text = "命令错误：${parsed.optString("message", "无法解析")}"
                return@button
            }
            val args = parsed.getJSONArray("args")
            val switching = parsed.optString("name") == "sim" &&
                args.length() >= 2 && args.optString(1) == "switch"
            if (switching) {
                AlertDialog.Builder(this)
                    .setTitle("确认切换 SIM")
                    .setMessage("将向实体卡发起配置切换，可能导致当前号码暂时失去服务。确定执行？")
                    .setPositiveButton("执行") { _, _ -> executeLocal(raw, true) }
                    .setNegativeButton("取消", null).show()
            } else executeLocal(raw, false)
        }
        output = heading(root, "尚未执行命令", 14f)
        heading(root, "最近记录", 18f)
        val history = heading(root, settings.recentHistory().ifBlank { "暂无记录" }, 13f)
        button(root, "刷新记录") {
            history.text = settings.recentHistory().ifBlank { "暂无记录" }
            refreshStatus()
        }
    }

    private fun switchingChecked(value: Boolean) {
        switchCheckbox?.isChecked = value
    }

    private fun refreshStatus() {
        val firebase = try {
            com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()
        } catch (_: Exception) {
            false
        }
        val deviceStatus = try {
            if (settings.deviceKey.isNotBlank()) "已注册" else "未注册"
        } catch (_: Exception) {
            "密钥异常"
        }
        status.text = "FCM: ${if (firebase) "已配置" else "待配置"} | Gateway: $deviceStatus | 后台: ${if (settings.backgroundEnabled) "开" else "关"}"
    }

    private fun heading(root: LinearLayout, label: String, size: Float): TextView {
        val view = TextView(this).apply {
            text = label
            textSize = size
            setPadding(0, 20, 0, 10)
            setTextIsSelectable(true)
        }
        root.addView(view)
        return view
    }

    private fun field(root: LinearLayout, hintText: String, current: String, password: Boolean = false): EditText {
        val edit = EditText(this).apply {
            hint = hintText
            setText(current)
            setSingleLine(true)
            inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        root.addView(edit, LinearLayout.LayoutParams(-1, -2))
        return edit
    }

    private fun button(root: LinearLayout, label: String, onClick: () -> Unit): Button {
        val button = Button(this).apply { text = label; setOnClickListener { onClick() } }
        root.addView(button, LinearLayout.LayoutParams(-1, -2))
        return button
    }

    private fun check(root: LinearLayout, label: String, checked: Boolean, listener: (Boolean) -> Unit): CheckBox {
        val checkbox = CheckBox(this).apply {
            text = label
            isChecked = checked
            setOnCheckedChangeListener { _, state -> listener(state) }
        }
        root.addView(checkbox)
        return checkbox
    }

    private fun startServiceFromUser() {
        try {
            startForegroundService(Intent(this, KeepAliveService::class.java))
        } catch (e: Exception) {
            outputOrStatus("无法启动前台服务：${e.message}")
        }
    }

    private fun copy(label: String, valueProvider: () -> String) {
        val value = try {
            valueProvider()
        } catch (e: Exception) {
            outputOrStatus("$label 读取失败：${e.message}")
            return
        }
        if (value.isBlank()) {
            output.text = "$label 还没有创建"
            return
        }
        val clip = ClipData.newPlainText(label, value)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        (getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
        output.text = "$label 已复制，请勿公开或写入仓库"
    }

    private fun executeLocal(raw: String, switchConfirmed: Boolean) {
        runNetwork {
            val command = JSONObject(NativeCore.parseLocal(raw))
            check(command.optString("kind") == "command") { command.optString("message", "命令解析失败") }
            val args = command.getJSONArray("args")
            val tokens = (0 until args.length()).map(args::getString)
            CommandExecutor(this@MainActivity).execute(
                command.getString("name"), tokens, switchConfirmed
            ).also { result -> settings.addHistory("本地命令 $raw", result) }
        }
    }

    private fun runNetwork(work: () -> String) {
        output.text = "处理中…"
        Thread {
            val result = try {
                work()
            } catch (e: Exception) {
                "失败：${e.message ?: e.javaClass.simpleName}"
            }
            runOnUiThread {
                output.text = result
                refreshStatus()
            }
        }.start()
    }

    private fun outputOrStatus(message: String) {
        if (::output.isInitialized) output.text = message
        else status.text = message
    }
}
