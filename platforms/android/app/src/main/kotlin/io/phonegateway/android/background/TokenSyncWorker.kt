package io.phonegateway.android.background

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.Worker
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import io.phonegateway.android.core.SettingsStore
import io.phonegateway.android.push.FcmRegistration

/** Reconciles a changed FCM token without running a permanent polling service. */
class TokenSyncWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val settings = SettingsStore(applicationContext)
        if (!settings.backgroundEnabled || !settings.registered) return Result.success()
        return try {
            FcmRegistration(applicationContext, settings).sync()
            Result.success()
        } catch (_: Exception) {
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    companion object {
        fun schedule(context: Context) {
            val work = OneTimeWorkRequestBuilder<TokenSyncWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "gateway_token_sync", ExistingWorkPolicy.REPLACE, work
            )
        }
    }
}
