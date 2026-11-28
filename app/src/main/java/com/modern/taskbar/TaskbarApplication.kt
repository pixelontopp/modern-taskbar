package com.modern.taskbar

import android.app.Application
import com.modern.taskbar.service.OverlayService

class TaskbarApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Auto-start the sidebar after the process comes up if the user has
        // enabled "start on boot" and we have overlay permission. Without this,
        // the notification tap / launcher flow is still fully functional.
        // (BootReceiver handles the actual boot-completed case.)
    }
}
