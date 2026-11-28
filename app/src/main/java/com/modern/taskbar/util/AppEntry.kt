package com.modern.taskbar.util

import android.content.ComponentName
import android.content.Intent

/**
 * A single app entry shown in the sidebar. The pair (packageName, activityName)
 * is the stable identity used for the user's custom ordering / pinned list.
 */
data class AppEntry(
    val packageName: String,
    val activityName: String,
    val label: String
) {
    val componentName: ComponentName
        get() = ComponentName(packageName, activityName)

    fun toIntent(): Intent = Intent(Intent.ACTION_MAIN).apply {
        addCategory(Intent.CATEGORY_LAUNCHER)
        component = componentName
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
    }

    override fun toString(): String = "$packageName/$activityName"
}
