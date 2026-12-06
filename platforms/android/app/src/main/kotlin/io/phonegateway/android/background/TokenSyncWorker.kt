package io.phonegateway.android.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import androidx.work.WorkManager
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.TimeUnit
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.transport.GatewayClient

/** Reconciles a changed FCM token without running a permanent polling service. */
class TokenSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val settings = SettingsStore(applicationContext)
        if (!settings.backgroundEnabled || settings.deviceKey.isBlank()) return Result.success()
        if (FirebaseApp.getApps(applicationContext).isEmpty()) return Result.success()
        return try {
            val token = inputData.getString("token").takeUnless { it.isNullOrBlank() }
                ?: Tasks.await(FirebaseMessaging.getInstance().token, 20, TimeUnit.SECONDS)
            if (token.isBlank() || token == settings.lastFcmToken) return Result.success()
            GatewayClient(settings).updateToken(token)
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        fun schedule(context: Context, token: String = "") {
            val work = OneTimeWorkRequestBuilder<TokenSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf("token" to token))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "gateway_token_sync", ExistingWorkPolicy.REPLACE, work
            )
        }
    }
}
