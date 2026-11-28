package com.modern.taskbar.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable

/** Lists launchable apps and resolves their icons. */
object AppUtils {

    fun getLaunchableApps(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolveInfos = pm.queryIntentActivities(intent, 0)
        val map = LinkedHashMap<String, AppEntry>()

        for (info in resolveInfos) {
            if (info.activityInfo == null) continue
            val activity = info.activityInfo
            val pkg = activity.packageName
            val name = activity.name
            val key = "$pkg/$name"
            if (map.containsKey(key)) continue
            val label = info.loadLabel(pm)?.toString() ?: pkg
            map[key] = AppEntry(pkg, name, label)
        }
        return map.values.sortedBy { it.label.lowercase() }
    }

    fun resolveEntry(context: Context, encoded: String): AppEntry? {
        // encoded = "pkg/activity"
        val idx = encoded.lastIndexOf('/')
        if (idx <= 0 || idx == encoded.length - 1) return null
        val pkg = encoded.substring(0, idx)
        val activity = encoded.substring(idx + 1)
        return runCatching {
            val info = context.packageManager.getActivityInfo(
                ComponentName(pkg, activity), 0
            )
            AppEntry(pkg, activity, info.loadLabel(context.packageManager)?.toString() ?: pkg)
        }.getOrNull()
    }

    fun getIcon(context: Context, entry: AppEntry): Drawable? = runCatching {
        context.packageManager.getActivityIcon(entry.componentName)
    }.getOrNull()

    fun launchApp(context: Context, entry: AppEntry) {
        runCatching {
            context.startActivity(entry.toIntent())
        }
    }
}
