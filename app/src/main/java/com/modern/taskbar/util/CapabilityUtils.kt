package com.modern.taskbar.util

import android.app.ActivityManager
import android.app.AppOpsManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Process
import android.provider.Settings

/** Checks the Android system capabilities this app depends on. */
object CapabilityUtils {

    /** Whether the app may draw overlays on top of other apps. */
    fun canDrawOverlays(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else true

    /** Whether the device's window manager supports freeform windowing mode. */
    fun hasFreeformSupport(context: Context): Boolean =
        context.packageManager.hasSystemFeature("android.software.freeform_window_management")

    /** Try to put the system into freeform mode (works on many OEM / desktop builds). */
    fun enableFreeformSupport(context: Context): Boolean = try {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val method = ActivityManager::class.java.getMethod(
            "setSupportsMultiWindow", Boolean::class.javaPrimitiveType
        )
        method.invoke(am, true)
        true
    } catch (e: Exception) {
        false
    }

    fun hasUsageStatsPermission(context: Context): Boolean = try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (e: Exception) {
        false
    }
}
