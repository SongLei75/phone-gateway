package io.phonegateway.android.ui

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import com.google.firebase.FirebaseApp
import io.phonegateway.android.R
import io.phonegateway.android.background.KeepAliveService
import io.phonegateway.android.background.TokenSyncWorker
import io.phonegateway.android.core.ActivityHistory
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.push.FcmRegistration
import io.phonegateway.android.push.NotificationPublisher
import io.phonegateway.android.sms.SmsAccess
import io.phonegateway.android.transport.GatewayClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity(), SharedPreferences.OnSharedPreferenceChangeListener {
    private val settings by lazy { SettingsStore(this) }
    private val smsAccess by lazy { SmsAccess(this) }
    private val history by lazy { ActivityHistory(this) }
    private val prefs by lazy { getSharedPreferences("gateway_settings", MODE_PRIVATE) }
    private val ui by lazy { GatewayViews(this) }
    private val tools by lazy { DeviceTools(this, settings) }
    private enum class Page { HOME, SETUP, OPTIONS, HISTORY }
    private var page = Page.HOME
    private var task: Thread? = null
    private var progress: AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        if (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK !=
            android.content.res.Configuration.UI_MODE_NIGHT_YES) setTheme(android.R.style.Theme_Material_Light_NoActionBar)
        super.onCreate(savedInstanceState)
        NotificationPublisher.init(this)
        setContentView(ui.scroll)
        if (savedInstanceState == null && settings.registered && settings.backgroundEnabled) {
            TokenSyncWorker.schedule(this)
            if (settings.keepAlive) service()
        }
        show(if (settings.registered) Page.HOME else Page.SETUP)
    }

    override fun onStart() {
        super.onStart()
        prefs.registerOnSharedPreferenceChangeListener(this)
        if (page != Page.SETUP) render()
    }

    override fun onStop() {
        prefs.unregisterOnSharedPreferenceChangeListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        task?.interrupt()
        progress?.dismiss()
        super.onDestroy()
    }

    override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
        if (page != Page.SETUP && key in setOf("history", "last_reply", "last_received", "route_error")) render()
    }

    @Deprecated("Native back navigation")
    override fun onBackPressed() {
        if (page == Page.HOME || !settings.registered) finish() else show(Page.HOME)
    }

    private fun show(next: Page) {
        page = next
        render()
        ui.scroll.scrollTo(0, 0)
    }

    private fun render(): Unit = with(ui) {
        content.removeAllViews()
        if (page != Page.HOME && settings.registered) action(content, "‹  返回首页") { show(Page.HOME) }
        when (page) {
            Page.HOME -> home()
            Page.SETUP -> setup()
            Page.OPTIONS -> options()
            Page.HISTORY -> activities(true)
        }
    }

    private fun setup() = with(ui) {
        title("连接设备")
        val form = card()
        if (FirebaseApp.getApps(this@MainActivity).isEmpty()) {
            text(form, "此安装包缺少 Firebase 配置，请使用配置过推送的安装包。", tint = warning)
            return@with
        }
        val url = field(form, "HTTPS 网关地址", settings.gatewayUrl)
        url.hint = "https://gateway.example.com"
        val secret = field(form, "注册凭证", secret = true)
        text(form, "注册凭证只在本次连接时使用。", 13, muted)
        action(form, "连接设备", true) {
            val address = url.text.toString()
            val password = secret.text.toString()
            fun connect() = runTask("正在连接网关", {
                FcmRegistration(this@MainActivity, settings).register(address, password)
            }) {
                secret.text.clear()
                show(Page.HOME)
                enableRemote()
            }
            if (settings.registered) confirm("重新注册设备？",
                "成功后将替换本机凭据，旧快捷指令失效，待发回执将停止。原网关上的注册不会被删除。", ::connect)
            else connect()
        }
    }

    private fun readiness() = when {
        FirebaseApp.getApps(this).isEmpty() -> "缺少推送配置"
        !settings.hasSender -> "需要更新访问凭据"
        !settings.backgroundEnabled -> "已暂停接收"
        settings.routeError -> "推送路由异常"
        !settings.remoteCommands -> "待授权远程命令"
        else -> null
    }

    private fun home() = with(ui) {
        title("Phone Gateway").apply {
            val logo = getDrawable(R.drawable.ic_gateway)?.apply { setBounds(0, 0, dp(34), dp(34)) }
            setCompoundDrawables(logo, null, null, null)
            compoundDrawablePadding = dp(12)
        }
        val status = card(hero)
        val reason = readiness()
        text(status, "●  ${reason ?: "设备已就绪"}", 21, if (reason == null) mint else Color.rgb(255, 212, 154), true)
        text(status, settings.gatewayUrl, 14, Color.WHITE)
        text(status, "最近接收  ${time(settings.lastReceived)}     回报成功  ${time(settings.lastReply)}", 13, mint)
        if (!settings.hasSender)
            action(status, "更新访问凭据", tint = Color.WHITE) { tools.rotate() }
        else if (!settings.remoteCommands && settings.backgroundEnabled)
            action(status, "允许远程命令", tint = Color.WHITE) { enableRemote() }
        else if (!settings.backgroundEnabled)
            action(status, "恢复接收", tint = Color.WHITE) { background(true) }
        else action(status, "检查连接", tint = Color.WHITE) { checkConnection() }

        val sender = card()
        text(sender, "发送端", 18, bold = true)
        text(sender, "在 iPhone 导入后即可查看功能和操作设备。", 14, muted)
        action(sender, "导出 iOS 快捷指令", true) {
            val issue = readiness()
            if (issue != null) notice("暂时无法导出", issue) else tools.export()
        }
        action(sender, "管理访问凭据   ›") { if (settings.hasSender) tools.credentials() else tools.rotate() }

        val device = card()
        text(device, "设备与权限", 18, bold = true)
        text(device, "远程 SIM 切换${if (settings.allowSimSwitch) "已授权" else "已关闭"}", 14, muted)
        if (settings.smsActions.isNotEmpty()) text(device, "远程短信 · " + smsScope(), 14, muted)
        action(device, "后台运行与设备设置   ›") { show(Page.OPTIONS) }
        activities(false)
    }

    private fun time(at: Long): String {
        if (at == 0L) return "暂无"
        val age = System.currentTimeMillis() - at
        if (age in 0L..59_999L) return "刚刚"
        return SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(at))
    }

    private fun activities(all: Boolean) = with(ui) {
        if (all) title("活动记录")
        val list = card()
        if (!all) text(list, "最近活动", 18, bold = true)
        val rows = history.recent(if (all) 30 else 2)
        if (all && rows.isNotEmpty()) action(list, "清空记录", tint = warning) {
            confirm("清空活动记录？", "仅删除这台设备上的显示记录，待发回执和凭据不受影响。") { history.clear() }
        }
        if (rows.isEmpty()) text(list, "还没有活动记录", 14, muted)
        val format = SimpleDateFormat(if (all) "MM-dd HH:mm" else "HH:mm", Locale.getDefault())
        for (row in rows) {
            val label = row.label.replace(Regex(" [a-zA-Z0-9._-]{8,}$"), "").take(24)
            val detail = if (row.detail.trimStart().firstOrNull() in listOf('{', '[')) "已返回查询结果" else row.detail
            text(list, "${format.format(Date(row.at))}    $label", 15, bold = true)
            text(list, if (all) detail else detail.substringBefore(" · ").take(32), 13, muted)
                .maxLines = if (all) 4 else 1
        }
        if (!all) action(list, "查看全部   ›") { show(Page.HISTORY) }
    }

    private fun options() = with(ui) {
        title("设备设置")
        val controls = card()
        toggle(controls, "后台接收", settings.backgroundEnabled, ::background)
        toggle(controls, "允许远程命令", settings.remoteCommands) {
            if (it) enableRemote() else { settings.remoteCommands = false; render() }
        }
        toggle(controls, "允许远程 SIM 切换", settings.allowSimSwitch) {
            if (it) confirm("授权远程切卡？", "持有有效凭据的人将能切换运营商配置，可能中断移动网络。") {
                settings.allowSimSwitch = true
            } else settings.allowSimSwitch = false
            render()
        }
        toggle(controls, "开机后同步推送路由", settings.autoStart) { settings.autoStart = it }
        toggle(controls, "常驻通知与前台服务", settings.keepAlive) { settings.keepAlive = it; service() }
        val sms = card()
        text(sms, "短信", 18, bold = true)
        for ((id, label) in smsLabels) {
            val enabled = id in settings.smsActions
            toggle(sms, "允许远程${label}短信", enabled) { smsPermission(id, it) }
            if (enabled) smsProblem(id)?.let { reason ->
                text(sms, "$label · $reason", 13, warning)
                if (smsAccess.missing(id).isNotEmpty())
                    action(sms, "重新授权$label") { smsPermission(id, true) }
            }
        }
        text(sms, "所有有效命令凭据都能使用这里开启的功能，开关更改后立即生效。", 13, muted)
        val access = card()
        val permissions = buildList {
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
            add(Manifest.permission.READ_PHONE_STATE)
        }
        for (permission in permissions) {
            val name = if (permission == Manifest.permission.READ_PHONE_STATE) "读取订阅信息" else "显示通知"
            if (checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
                text(access, "$name · 已授权", tint = muted)
            else action(access, "授权$name") { requestPermissions(arrayOf(permission), 100) }
        }
        action(access, "系统电池优化   ›") { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        val advanced = card()
        settings.replyTiming?.let { text(advanced, it, 13, muted) }
        action(advanced, "诊断工具   ›") { tools.diagnostics() }
        action(advanced, "重新连接网关   ›") { show(Page.SETUP) }
    }

    private val smsLabels = mapOf("list" to "读取", "send" to "发送")

    private fun smsProblem(id: String): String? = when {
        smsAccess.missing(id).isNotEmpty() -> "缺少系统权限"
        id == "send" && !smsAccess.supportsSending() -> "设备不支持发送"
        else -> null
    }

    private fun smsScope() = smsLabels.filterKeys { it in settings.smsActions }
        .entries.joinToString("、") { (id, label) ->
            smsProblem(id)?.let { "$label（$it）" } ?: label
        }

    private fun smsPermission(action: String, enable: Boolean) {
        if (!enable) {
            settings.smsActions = settings.smsActions - action
            render()
            return
        }
        val reading = action == "list"
        val warning = if (reading) "已授权的发送端能看到系统允许访问的收件箱内容，可能包含私人信息。"
            else "已授权的发送端可以使用当前有效卡槽发短信，无需在此手机再次确认，可能产生费用。"
        confirm(if (reading) "允许远程读取短信？" else "允许远程发送短信？", warning) {
            val missing = smsAccess.missing(action)
            if (missing.isEmpty()) settings.smsActions = settings.smsActions + action
            else requestPermissions(missing.toTypedArray(), if (reading) 101 else 102)
        }
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        if (code == 101 || code == 102) {
            val id = if (code == 101) "list" else "send"
            if (results.isNotEmpty() && smsAccess.missing(id).isEmpty())
                settings.smsActions = settings.smsActions + id
            else notice("短信未授权", "请检查系统权限和安装来源限制。")
        }
        render()
    }

    private fun enableRemote() {
        confirm("允许签名的远程命令？", "启用后，持有有效凭据的发送端可查询设备信息。远程切卡和短信读写各需独立授权。") {
            settings.remoteCommands = true
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 100)
        }
    }

    private fun background(enabled: Boolean) {
        settings.backgroundEnabled = enabled
        if (enabled) TokenSyncWorker.schedule(this)
        service()
        render()
    }

    private fun service() {
        val intent = Intent(this, KeepAliveService::class.java)
        if (settings.keepAlive && settings.backgroundEnabled) {
            runCatching { startForegroundService(intent) }.onFailure { notice("无法启动前台服务", "请检查系统后台限制") }
        } else stopService(intent)
    }

    private fun checkConnection() = runTask("正在检查连接", {
        FcmRegistration(this, settings).sync(settings.routeError)
        GatewayClient(settings.connection()).sendTestNotification()
    }) { toast("网关已受理，请核对最近接收时间") }

    internal fun confirm(title: String, detail: String, yes: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setPositiveButton("确认") { _, _ -> yes() }
            .setNegativeButton("取消", null).setOnDismissListener { if (page != Page.SETUP) render() }.show()
    }

    internal fun notice(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("好", null).show()
    }

    internal fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    internal fun <T> runTask(title: String, work: () -> T, cancellable: Boolean = false, done: (T) -> Unit) {
        if (task != null) return toast("上一项操作正在结束，请稍候")
        progress = AlertDialog.Builder(this).setMessage(title).setCancelable(false)
            .apply { if (cancellable) setNegativeButton("取消") { _, _ -> task?.interrupt() } }.show()
        task = Thread {
            val result = runCatching(work)
            val thread = Thread.currentThread()
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                progress?.dismiss()
                task = null
                if (!thread.isInterrupted && result.exceptionOrNull() !is InterruptedException)
                    result.onSuccess(done).onFailure { notice("操作未完成", it.message ?: "请检查网络和权限") }
                if (page != Page.SETUP) render()
            }
        }.also { it.start() }
    }

    override fun onRetainNonConfigurationInstance(): Any? = tools.pendingShortcut
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DeviceTools.SAVE) tools.save(resultCode, data?.data)
    }
}
