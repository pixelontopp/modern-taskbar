package com.modern.taskbar.activity

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.appcompat.app.AlertDialog
import com.modern.taskbar.R
import com.modern.taskbar.service.OverlayService
import com.modern.taskbar.util.CapabilityUtils

/**
 * Requests the "display over other apps" permission. After the user grants it,
 * the sidebar overlay starts automatically.
 */
class PermissionActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (CapabilityUtils.canDrawOverlays(this)) {
            startOverlayAndFinish()
            return
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.permission_title)
            .setMessage(R.string.permission_message)
            .setCancelable(false)
            .setPositiveButton(R.string.permission_grant) { _, _ ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                }
            }
            .setNegativeButton(R.string.action_cancel) { _, _ -> finish() }
            .show()
    }

    override fun onResume() {
        super.onResume()
        if (CapabilityUtils.canDrawOverlays(this)) {
            startOverlayAndFinish()
        }
    }

    private fun startOverlayAndFinish() {
        OverlayService.start(this)
        finish()
    }
}
