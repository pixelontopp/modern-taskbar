package com.modern.taskbar.util

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Persistent settings for the sidebar + floating windows. */
object Prefs {
    private const val FILE = "modern_taskbar_settings"

    // Sidebar
    const val SIDEBAR_ON_LEFT = "sidebar_on_left"
    const val SIDEBAR_WIDTH = "sidebar_width_dp"
    const val SIDEBAR_ICON_SIZE = "sidebar_icon_size"
    const val SIDEBAR_COLOR = "sidebar_color"
    const val SIDEBAR_OPACITY = "sidebar_opacity"
    const val SIDEBAR_AUTO_HIDE = "sidebar_auto_hide"
    const val SIDEBAR_AUTO_HIDE_DELAY = "sidebar_auto_hide_delay"
    const val SIDEBAR_COLLAPSED = "sidebar_collapsed"
    const val SIDEBAR_PINNED_APPS = "sidebar_pinned_apps"
    const val START_ON_BOOT = "start_on_boot"

    // Floating windows
    const val FLOAT_WINDOW_SIZE = "float_window_scale"

    const val ICON_SMALL = "small"
    const val ICON_MEDIUM = "medium"
    const val ICON_LARGE = "large"

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun getBoolean(context: Context, key: String, def: Boolean): Boolean =
        prefs(context).getBoolean(key, def)

    fun getInt(context: Context, key: String, def: Int): Int =
        prefs(context).getInt(key, def)

    fun getString(context: Context, key: String, def: String): String =
        prefs(context).getString(key, def) ?: def

    fun putBoolean(context: Context, key: String, value: Boolean) {
        prefs(context).edit { putBoolean(key, value) }
    }

    fun putInt(context: Context, key: String, value: Int) {
        prefs(context).edit { putInt(key, value) }
    }

    fun putString(context: Context, key: String, value: String) {
        prefs(context).edit { putString(key, value) }
    }

    /** Pinned app list, stored as comma-separated "pkg/activity" tokens. */
    fun getPinnedApps(context: Context): List<String> {
        val raw = getString(context, SIDEBAR_PINNED_APPS, "")
        if (raw.isBlank()) return emptyList()
        return raw.split(",").filter { it.isNotBlank() }
    }

    fun setPinnedApps(context: Context, apps: List<String>) {
        putString(context, SIDEBAR_PINNED_APPS, apps.joinToString(","))
    }

    /** Serialize a component as "pkg/activity". */
    fun encodeComponent(pkg: String, activity: String): String = "$pkg/$activity"

    /** Serialize an AppEntry for storage. */
    fun encodeApp(entry: AppEntry): String = encodeComponent(entry.packageName, entry.activityName)
}
