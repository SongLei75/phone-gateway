package io.phonegateway.android.background

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.firebase.FirebaseApp
import io.phonegateway.android.core.SettingsStore

/** System may start the process on boot; no illegal FGS launch from background. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val settings = SettingsStore(context)
        if (!settings.backgroundEnabled || !settings.autoStart || settings.deviceKey.isBlank()) return
        if (FirebaseApp.getApps(context).isEmpty()) return
        TokenSyncWorker.schedule(context)
    }
}
