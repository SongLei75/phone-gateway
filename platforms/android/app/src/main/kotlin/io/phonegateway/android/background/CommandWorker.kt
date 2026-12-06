package io.phonegateway.android.background

import android.content.Context
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import androidx.work.WorkManager
import io.phonegateway.android.CommandExecutor
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.push.NotificationPublisher
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.transport.GatewayClient
import org.json.JSONObject

/** Signed commands are validated and replay-checked before any OS capability is called. */
class CommandWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val settings = SettingsStore(applicationContext)
        if (!settings.backgroundEnabled || !settings.remoteCommands) return Result.success()
        val raw = inputData.getString("message") ?: return Result.failure()
        val type = inputData.getString("content_type") ?: return Result.failure()

        val parsed = try {
            JSONObject(NativeCore.inspect(type, raw, settings.commandKey, System.currentTimeMillis() / 1000))
        } catch (_: Exception) {
            return Result.failure()
        }
        if (parsed.optString("kind") != "command") {
            settings.addHistory("远程命令拒绝", parsed.optString("message", "协议错误"))
            return Result.success()
        }
        val id = parsed.getString("id")
        if (!settings.rememberCommand(id)) {
            settings.addHistory("远程命令拒绝", "重复或无法持久记录的编号")
            return Result.success()
        }
        val result = try {
            val name = parsed.getString("name")
            val args = parsed.getJSONArray("args")
            val parts = (0 until args.length()).map(args::getString)
            CommandExecutor(applicationContext).execute(name, parts, settings.allowSimSwitch)
        } catch (e: Exception) {
            "执行失败：${e.message ?: e.javaClass.simpleName}"
        }

        settings.addHistory("远程命令 $id", result)
        NotificationPublisher.show(applicationContext, "Phone Gateway 命令已执行", "请在应用内查看结果")
        try {
            GatewayClient(settings).sendResult(id, result)
        } catch (e: Exception) {
            settings.addHistory("结果回传", "失败：${e.message ?: "网络错误"}")
        }
        // Never retry a potentially destructive SIM operation.
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, contentType: String, raw: String) {
            val work = OneTimeWorkRequestBuilder<CommandWorker>()
                .setInputData(workDataOf("content_type" to contentType, "message" to raw))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueue(work)
        }
    }
}
