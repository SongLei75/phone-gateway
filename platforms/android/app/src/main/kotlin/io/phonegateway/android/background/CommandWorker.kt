package io.phonegateway.android.background

import android.content.Context
import android.os.Build
import android.os.SystemClock
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.phonegateway.android.CommandExecutor
import io.phonegateway.android.core.ActivityHistory
import io.phonegateway.android.core.CommandVerifier
import io.phonegateway.android.core.NativeCore
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.core.commandError
import io.phonegateway.android.core.fitsReply
import io.phonegateway.android.push.NotificationPublisher

// Pre-Android 12 expedited requests require a foreground service. Use regular work there.
internal fun OneTimeWorkRequest.Builder.urgent() = apply {
    if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
}

class CommandWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val started = SystemClock.elapsedRealtime()
        val settings = SettingsStore(applicationContext)
        val registration = inputData.getString("registration") ?: return Result.failure()
        val id = inputData.getString("id") ?: return Result.failure()
        val raw = inputData.getString("message") ?: return Result.failure()
        val history = ActivityHistory(applicationContext)
        if (registration != settings.registration || !settings.backgroundEnabled || !settings.remoteCommands)
            return Result.success()

        val verified = runCatching { CommandVerifier.inspect(id, raw, settings) }.getOrNull()
        if (verified == null || !settings.rememberCommand(id)) {
            history.add("拒绝远程命令", "凭据、时间或请求编号无效")
            return Result.failure()
        }
        val start = SystemClock.elapsedRealtime()
        val queued = (started - inputData.getLong("received", started)).coerceAtLeast(0)
        val parsed = verified.parsed
        val cmd = parsed.optJSONObject("command")
        val action = cmd?.optString("action").orEmpty()
        val label = CommandExecutor.label(cmd)
        settings.received()
        val result = if (cmd == null) commandError(parsed.getString("code"), parsed.getString("message"))
            else CommandExecutor(applicationContext).execute(cmd, CommandExecutor.Access(
                settings.allowSimSwitch, settings.smsActions))
        val sealed = parsed.optBoolean("sealed")
        val serialized = result.toString()
        val tooLarge = !fitsReply(serialized, sealed)
        val elapsed = SystemClock.elapsedRealtime() - start
        val error = tooLarge || result.getString("outcome") == "error"
        val detail = when {
            tooLarge -> "结果过大，无法完整传送"
            error -> result.getString("message")
            else -> "执行完成"
        }
        // Only delivery can retry. Never re-run the device operation on a handoff failure.
        try {
            val reply = if (tooLarge) commandError("RESULT_TOO_LARGE", detail).toString() else serialized
            val payload = if (sealed) checkNotNull(NativeCore.sealResult(verified.key, id, reply)) else reply
            ReplyWorker.schedule(applicationContext, settings, registration, id, payload,
                inputData.getLong("expires", 0L))
        } catch (_: Exception) {
            history.add(label, "$detail，回执未能保存")
            NotificationPublisher.show(applicationContext, label, "结果未能回传，请核对设备状态")
            return Result.failure()
        }
        val reading = !error && cmd?.optString("module") == "sms" && action == "list"
        val continuation = reading && !cmd.isNull("cursor")
        if (!continuation)
            history.add(label, "$detail · 调度 ${queued}ms · 验证 ${start - started}ms · 执行 ${elapsed}ms")
        NotificationPublisher.show(applicationContext, label, detail,
            grouped = continuation || (!error && !reading && action != "switch" && action != "send"),
            notificationId = if (reading) NotificationPublisher.SMS_READ_ID else null)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context, registration: String, id: String, raw: String, sent: Long) {
            val time = if (sent > 0) sent else System.currentTimeMillis()
            val work = OneTimeWorkRequestBuilder<CommandWorker>().urgent()
                .setInputData(workDataOf("id" to id, "message" to raw, "registration" to registration,
                    "received" to SystemClock.elapsedRealtime(), "expires" to time + 600_000))
                .build()
            WorkManager.getInstance(context).enqueue(work)
        }
    }
}
