package io.phonegateway.android.background

import android.content.Context
import android.os.SystemClock
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import io.phonegateway.android.CommandExecutor
import io.phonegateway.android.core.ActivityHistory
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.transport.GatewayClient
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Encrypted, network-constrained delivery only. There is no command to replay here. */
class ReplyWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private fun failed(reason: String): Result {
        ActivityHistory(applicationContext).add("回执未送达", reason)
        return Result.failure()
    }

    override fun doWork(): Result {
        val start = SystemClock.elapsedRealtime()
        val settings = SettingsStore(applicationContext)
        val id = inputData.getString("id") ?: return Result.failure()
        if (System.currentTimeMillis() >= inputData.getLong("expires", 0L)) return failed("请求已过期")
        return try {
            val connection = settings.connection()
            if (inputData.getString("registration") != connection.registration) return failed("设备注册已更换")
            val result = settings.openReply(inputData.getString("result") ?: return Result.failure())
            when (val status = GatewayClient(connection).sendResult(id, result)) {
                204 -> {
                    val delay = (start - inputData.getLong("queued", start)).coerceAtLeast(0)
                    if (connection.registration == settings.registration)
                        settings.replied(delay, SystemClock.elapsedRealtime() - start)
                    Result.success()
                }
                408, 425, 429, in 500..599 -> Result.retry()
                404 -> failed("请求已过期或网关已重启")
                else -> failed("网关返回 HTTP $status")
            }
        } catch (_: IOException) {
            Result.retry()
        } catch (_: Exception) {
            failed("无法读取回执或设备凭据")
        }
    }

    companion object {
        fun schedule(context: Context, settings: SettingsStore, registration: String, id: String,
                     result: String, expires: Long) {
            val payload = if (result.toByteArray().size <= 6500 &&
                JSONObject().put("result", result).toString().toByteArray().size <= 7800) result
                else CommandExecutor.failure("结果过大，无法完整传送").toString()
            val work = OneTimeWorkRequestBuilder<ReplyWorker>().urgent()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
                .setInputData(workDataOf("id" to id, "result" to settings.sealReply(payload),
                    "registration" to registration, "expires" to expires, "queued" to SystemClock.elapsedRealtime()))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("reply_$id", ExistingWorkPolicy.KEEP, work)
                .result.get()
        }
    }
}
