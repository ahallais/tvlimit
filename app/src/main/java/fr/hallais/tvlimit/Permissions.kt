package fr.hallais.tvlimit

import android.app.AppOpsManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.provider.Settings

object Permissions {

    @Suppress("DEPRECATION")
    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        return when (ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            AppOpsManager.MODE_DEFAULT ->
                context.checkCallingOrSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
            else -> false
        }
    }

    fun hasOverlay(context: Context) = Settings.canDrawOverlays(context)

    fun allGranted(context: Context) = hasUsageAccess(context) && hasOverlay(context)

    /** Shell commands that grant everything, for the Android user this app runs as. */
    fun shellCommands(context: Context): List<String> {
        val user = Process.myUid() / 100_000
        return listOf("GET_USAGE_STATS", "SYSTEM_ALERT_WINDOW").map {
            "appops set --user $user ${context.packageName} $it allow"
        }
    }
}
