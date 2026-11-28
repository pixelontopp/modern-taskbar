package com.modern.taskbar.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.modern.taskbar.service.OverlayService
import com.modern.taskbar.util.CapabilityUtils
import com.modern.taskbar.util.Prefs

/**
 * Restarts the sidebar overlay after the device boots.
 * Only acts when the user enabled "start on boot" and granted overlay access.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val startOnBoot = Prefs.getBoolean(context, Prefs.START_ON_BOOT, true)
        if (!startOnBoot) return
        if (!CapabilityUtils.canDrawOverlays(context)) return

        OverlayService.start(context)
    }
}
