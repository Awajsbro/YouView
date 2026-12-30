package app.youview

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process

/**
 * GeckoView spawns child processes (:gpu, :tab, …). Android still instantiates the
 * app's Application in each of them. GeckoRuntime must only be created in the main
 * process — otherwise child GeckoThread races ServiceChildProcess and the app is
 * SIGKILL'd (see Mozilla bug 1513404 / android-components#2312).
 */
object ProcessUtils {
    fun isMainProcess(context: Context): Boolean {
        val processName = currentProcessName(context) ?: return true
        return processName == context.packageName
    }

    private fun currentProcessName(context: Context): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return Application.getProcessName()
        }
        val pid = Process.myPid()
        val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        return manager?.runningAppProcesses?.firstOrNull { it.pid == pid }?.processName
    }
}
