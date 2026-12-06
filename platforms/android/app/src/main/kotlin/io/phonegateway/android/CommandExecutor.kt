package io.phonegateway.android

import android.content.Context
import io.phonegateway.android.sim.SimManager

/** Dispatches validated commands to Android capabilities. */
class CommandExecutor(context: Context) {
    private val appContext = context.applicationContext

    fun execute(name: String, args: List<String>, allowSimSwitch: Boolean): String =
        when (name) {
            "sim" -> SimManager(appContext).execute(args, allowSimSwitch)
            else -> "不支持的命令 /$name"
        }
}
