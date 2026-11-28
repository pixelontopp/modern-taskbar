package com.modern.taskbar.util

import android.content.Context
import android.graphics.Point
import android.util.DisplayMetrics
import android.view.WindowManager

/** Screen and density helpers. */
object ScreenUtils {

    fun getScreenSize(context: Context): Point {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val displayMetrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        wm.defaultDisplay.getRealMetrics(displayMetrics)
        return Point(displayMetrics.widthPixels, displayMetrics.heightPixels)
    }

    fun dp(context: Context, value: Int): Int {
        val density = context.resources.displayMetrics.density
        return (value * density).toInt()
    }

    fun pxToDp(context: Context, px: Int): Float {
        val density = context.resources.displayMetrics.density
        return px / density
    }

    fun sp(context: Context, value: Float): Float {
        val scaledDensity = context.resources.displayMetrics.scaledDensity
        return value * scaledDensity
    }

    fun clamp(value: Int, min: Int, max: Int): Int = value.coerceIn(min, max)

    /** Icon dp size for a given preference value. */
    fun iconSizeDp(pref: String): Int = when (pref) {
        Prefs.ICON_SMALL -> 36
        Prefs.ICON_LARGE -> 64
        else -> 48 // medium
    }

    fun sidebarWidthDp(pref: Int): Int = pref.coerceIn(200, 480)
}
