package io.phonegateway.android.sms

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.telephony.SmsManager
import io.phonegateway.android.core.commandError
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.json.JSONObject

internal class SmsSender(private val context: Context) {
    @Suppress("DEPRECATION")
    fun send(subscriptionId: Int, number: String, body: String): JSONObject {
        val manager = if (Build.VERSION.SDK_INT >= 31)
            context.getSystemService(SmsManager::class.java).createForSubscriptionId(subscriptionId)
        else SmsManager.getSmsManagerForSubscriptionId(subscriptionId)
        if (manager.divideMessage(body).size != 1)
            return commandError("MULTIPART", "内容需要分多条计费，请缩短后再发送")
        val action = "${context.packageName}.SENT.${UUID.randomUUID()}"
        val sent = PendingIntent.getBroadcast(context, 0, Intent(action).setPackage(context.packageName),
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE)
        val done = CountDownLatch(1)
        var status: Int? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                status = resultCode
                done.countDown()
            }
        }
        if (Build.VERSION.SDK_INT >= 33)
            context.registerReceiver(receiver, IntentFilter(action), Context.RECEIVER_NOT_EXPORTED)
        else context.registerReceiver(receiver, IntentFilter(action))
        try {
            // The callback confirms sending, not recipient delivery. Never retry a submission.
            manager.sendTextMessage(number, null, body, sent, null)
            if (!done.await(12, TimeUnit.SECONDS)) return unknown()
            return when (status) {
                Activity.RESULT_OK -> JSONObject().put("status", "sent").put("message", "短信已发送，尚未确认对方收到")
                SmsManager.RESULT_ERROR_NO_SERVICE -> commandError("NO_SERVICE", "当前卡暂无服务")
                SmsManager.RESULT_ERROR_RADIO_OFF -> commandError("RADIO_OFF", "移动网络已关闭")
                else -> commandError("SEND_FAILED", "系统报告短信发送失败（$status）")
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return unknown()
        } finally {
            context.unregisterReceiver(receiver)
            sent.cancel()
        }
    }

    private fun unknown() = commandError("SEND_UNKNOWN", "发送结果未知，请先核对手机，避免重复发送")
}
