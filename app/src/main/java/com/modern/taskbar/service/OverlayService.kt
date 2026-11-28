package com.modern.taskbar.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import com.modern.taskbar.R
import com.modern.taskbar.activity.MainActivity
import com.modern.taskbar.activity.PermissionActivity
import com.modern.taskbar.util.AppEntry
import com.modern.taskbar.util.AppUtils
import com.modern.taskbar.util.CapabilityUtils
import com.modern.taskbar.util.Prefs
import com.modern.taskbar.util.ScreenUtils

/**
 * Foreground service hosting the sidebar overlay + floating window bubbles.
 *
 * Draws a slim edge handle and a slide-out app sidebar. The sidebar is fully
 * user-customizable: left/right side, width, icon size, color/opacity,
 * auto-hide, and drag-to-reorder app icons.
 */
class OverlayService : Service() {

    companion object {
        const val ACTION_START = "com.modern.taskbar.action.START_OVERLAY"
        const val ACTION_STOP = "com.modern.taskbar.action.STOP_OVERLAY"
        const val ACTION_TOGGLE_SIDEBAR = "com.modern.taskbar.action.TOGGLE_SIDEBAR"

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java)
                .setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.startService(Intent(context, OverlayService::class.java).setAction(ACTION_STOP))
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var floating: FloatingWindowController

    // Overlay views
    private var handleView: View? = null
    private var sidebarView: View? = null
    private var handleParams: WindowManager.LayoutParams? = null
    private var sidebarParams: WindowManager.LayoutParams? = null

    // Sidebar state
    private var sidebarExpanded = false
    private var apps: List<AppEntry> = emptyList()
    private var onLeft = true

    private val handler = Handler(Looper.getMainLooper())
    private var hideRunnable: Runnable? = null

    // Service context has no Material3 theme — ?attr/* attributes (like selectableItemBackground)
    // fail to resolve and cause InflateException. Wrap with app theme before inflating any layout.
    private val themedContext: Context by lazy {
        ContextThemeWrapper(this, R.style.Theme_ModernTaskbar)
    }

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Prefs.SIDEBAR_ON_LEFT,
            Prefs.SIDEBAR_WIDTH,
            Prefs.SIDEBAR_ICON_SIZE,
            Prefs.SIDEBAR_COLOR,
            Prefs.SIDEBAR_OPACITY -> {
                rebuildSidebar()
            }
            // SIDEBAR_PINNED_APPS is updated in-place by drag-reorder; rebuilding
            // here would tear down the list mid-drag.
        }
    }

    // ------------------------------------------------------------------ lifecycle

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        // Pass themedContext so FloatingWindowController inflates with Material3 theme
        floating = FloatingWindowController(themedContext, windowManager)
        Prefs.prefs(this).registerOnSharedPreferenceChangeListener(listener)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopOverlay()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_SIDEBAR -> toggleSidebar()
            else -> {
                startForegroundCompat()
                if (!CapabilityUtils.canDrawOverlays(this)) {
                    val permIntent = Intent(this, PermissionActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(permIntent)
                    stopSelf()
                    return START_NOT_STICKY
                }
                showOverlay()
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        Prefs.prefs(this).unregisterOnSharedPreferenceChangeListener(listener)
        stopOverlay()
        super.onDestroy()
    }

    // ------------------------------------------------------------- foreground

    private fun startForegroundCompat() {
        val channelId = "overlay_service"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                getString(R.string.notif_channel_overlay),
                NotificationManager.IMPORTANCE_LOW
            )
            channel.setShowBadge(false)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java)
        val pending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification: Notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle(getString(R.string.notif_overlay_title))
            .setContentText(getString(R.string.notif_overlay_text))
            .setSmallIcon(R.drawable.ic_sidebar)
            .setContentIntent(pending)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.action_stop), stopIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, notification)
        }
    }

    // ----------------------------------------------------------------- overlay

    private fun showOverlay() {
        apps = loadPinnedApps()
        onLeft = Prefs.getBoolean(this, Prefs.SIDEBAR_ON_LEFT, true)
        showHandle()
        showSidebar()
        // Start collapsed by default
        if (!sidebarExpanded) collapseSidebar(true)
    }

    private fun stopOverlay() {
        hideRunnable?.let { handler.removeCallbacks(it) }
        hideRunnable = null
        handleView?.let { runCatching { windowManager.removeView(it) } }
        sidebarView?.let { runCatching { windowManager.removeView(it) } }
        handleView = null
        sidebarView = null
        handleParams = null
        sidebarParams = null
        floating.closeAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ----------------------------------------------------------------- handle

    private fun showHandle() {
        val size = ScreenUtils.dp(this, 80)
        val width = ScreenUtils.dp(this, 20)
        val handle = LayoutInflater.from(themedContext).inflate(R.layout.sidebar_handle, null, false)

        val params = WindowManager.LayoutParams(
            width,
            size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (onLeft) Gravity.START or Gravity.CENTER_VERTICAL
            else Gravity.END or Gravity.CENTER_VERTICAL
        }

        handle.setOnClickListener {
            toggleSidebar()
        }
        handle.setOnLongClickListener {
            // Quick full-hide from the handle
            Prefs.putBoolean(this, Prefs.SIDEBAR_COLLAPSED, true)
            collapseSidebar(true)
            true
        }

        windowManager.addView(handle, params)
        handleView = handle
        handleParams = params
    }

    private fun toggleSidebar() {
        if (sidebarExpanded) collapseSidebar() else expandSidebar()
    }

    // ---------------------------------------------------------------- sidebar

    private fun showSidebar() {
        val sidebar = LayoutInflater.from(themedContext).inflate(R.layout.sidebar_root, null, false)
        val widthDp = ScreenUtils.sidebarWidthDp(
            Prefs.getInt(this, Prefs.SIDEBAR_WIDTH, 280)
        )
        val params = WindowManager.LayoutParams(
            widthDp,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = if (onLeft) Gravity.START or Gravity.TOP
            else Gravity.END or Gravity.TOP
        }

        windowManager.addView(sidebar, params)
        sidebarView = sidebar
        sidebarParams = params

        applySidebarStyle(sidebar)
        bindSidebar(sidebar)
        renderAppList()
    }

    private fun applySidebarStyle(sidebar: View) {
        val colorHex = Prefs.getString(this, Prefs.SIDEBAR_COLOR, "#1E1E2E")
        val opacity = Prefs.getInt(this, Prefs.SIDEBAR_OPACITY, 90) // 0..100
        val color = runCatching { Color.parseColor(colorHex) }.getOrDefault(Color.parseColor("#1E1E2E"))
        val alpha = (opacity * 255 / 100).coerceIn(80, 240)   // keep readable minimum

        // Glass card background with rounded corners
        val cornerDp = ScreenUtils.dp(this, if (onLeft) 0 else 24).toFloat()
        val cornerDpRight = ScreenUtils.dp(this, if (onLeft) 24 else 0).toFloat()
        val bg = GradientDrawable().apply {
            cornerRadii = floatArrayOf(
                cornerDp, cornerDp,          // top-left
                cornerDpRight, cornerDpRight, // top-right
                cornerDpRight, cornerDpRight, // bottom-right
                cornerDp, cornerDp            // bottom-left
            )
            setColor(applyAlpha(color, alpha))
            setStroke(ScreenUtils.dp(this@OverlayService, 1), applyAlpha(Color.WHITE, 50))
        }
        sidebar.background = bg

        // Header subtle tint (no separate bg needed — handled in layout)
    }

    private fun applyAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun bindSidebar(sidebar: View) {
        // Collapse button
        sidebar.findViewById<View>(R.id.sidebar_collapse).setOnClickListener {
            collapseSidebar()
        }

        // Settings gear
        sidebar.findViewById<View>(R.id.sidebar_settings).setOnClickListener {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        }

        // Add apps button
        sidebar.findViewById<View>(R.id.sidebar_add).setOnClickListener {
            val intent = Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(MainActivity.EXTRA_OPEN_PICKER, true)
            startActivity(intent)
        }
    }

    private fun renderAppList() {
        val sidebar = sidebarView ?: return
        val container = sidebar.findViewById<LinearLayout>(R.id.sidebar_apps)

        container.removeAllViews()
        val iconSizeDp = ScreenUtils.iconSizeDp(
            Prefs.getString(this, Prefs.SIDEBAR_ICON_SIZE, Prefs.ICON_MEDIUM)
        )
        val iconSize = ScreenUtils.dp(this, iconSizeDp)

        val pinned = loadPinnedApps()
        val entries = if (pinned.isNotEmpty()) pinned else apps.take(24)

        for (entry in entries) {
            container.addView(buildAppIcon(entry, iconSize, container))
        }
    }

    private fun buildAppIcon(entry: AppEntry, iconSize: Int, container: LinearLayout): View {
        val item = LayoutInflater.from(themedContext).inflate(R.layout.sidebar_app_item, container, false)

        item.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            iconSize + ScreenUtils.dp(this, 16)
        )
        item.tag = entry

        val icon = item.findViewById<ImageView>(R.id.sidebar_app_icon)
        icon.layoutParams = LinearLayout.LayoutParams(iconSize, iconSize)
        AppUtils.getIcon(this, entry)?.let { icon.setImageDrawable(it) }

        item.findViewById<TextView>(R.id.sidebar_app_label).text = entry.label

        bindReorder(item, container)
        return item
    }

    /**
     * Handles both tap-to-open and drag-to-reorder.
     * A tap (small movement, quick release) opens the floating window;
     * dragging past the slop threshold reorders the app in the sidebar.
     */
    private fun bindReorder(item: View, container: LinearLayout) {
        var downY = 0f
        var downX = 0f
        var origIndex = -1
        var dragging = false
        val slop = ScreenUtils.dp(this, 12)
        val threshold = ScreenUtils.dp(this, 24)

        item.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = event.rawY
                    downX = event.rawX
                    origIndex = container.indexOfChild(view)
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - downY
                    if (!dragging && kotlin.math.abs(event.rawY - downY) > slop) {
                        dragging = true
                    }
                    if (dragging) {
                        val currentIndex = container.indexOfChild(view)
                        val targetIndex = (origIndex + (dy / (view.height + threshold)).toInt())
                            .coerceIn(0, (container.childCount - 1).coerceAtLeast(0))
                        if (targetIndex != currentIndex) {
                            container.removeView(view)
                            container.addView(view, targetIndex)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        val entry = view.tag as? AppEntry ?: return@setOnTouchListener true
                        floating.openFloating(entry)
                        if (Prefs.getBoolean(this@OverlayService, Prefs.SIDEBAR_AUTO_HIDE, false)) {
                            collapseSidebar()
                        }
                    } else {
                        persistOrder(container)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) persistOrder(container)
                    true
                }
                else -> false
            }
        }
    }

    private fun persistOrder(container: LinearLayout) {
        val newOrder = (0 until container.childCount).mapNotNull { i ->
            (container.getChildAt(i).tag as? AppEntry)?.let { app ->
                Prefs.encodeApp(app)
            }
        }
        if (newOrder.isNotEmpty()) {
            Prefs.setPinnedApps(this, newOrder)
            apps = loadPinnedApps()
        }
    }

    // ----------------------------------------------------------------- collapse / expand

    private fun expandSidebar() {
        val sidebar = sidebarView ?: return
        val params = sidebarParams ?: return
        sidebarExpanded = true
        Prefs.putBoolean(this, Prefs.SIDEBAR_COLLAPSED, false)

        val width = ScreenUtils.sidebarWidthDp(Prefs.getInt(this, Prefs.SIDEBAR_WIDTH, 280))
        params.x = 0
        params.width = width
        sidebar.translationX = if (onLeft) -width.toFloat() else width.toFloat()
        windowManager.updateViewLayout(sidebar, params)
        sidebar.visibility = View.VISIBLE
        sidebar.animate().translationX(0f).setDuration(220).start()

        scheduleAutoHide()
    }

    private fun collapseSidebar(instant: Boolean = false) {
        val sidebar = sidebarView ?: return
        val params = sidebarParams ?: return
        sidebarExpanded = false
        Prefs.putBoolean(this, Prefs.SIDEBAR_COLLAPSED, true)

        val width = params.width
        if (instant) {
            sidebar.visibility = View.GONE
            sidebar.animate().cancel()
            sidebar.translationX = if (onLeft) -width.toFloat() else width.toFloat()
        } else {
            sidebar.animate()
                .translationX(if (onLeft) -width.toFloat() else width.toFloat())
                .setDuration(200)
                .withEndAction {
                    sidebar.visibility = View.GONE
                }
                .start()
        }

        cancelAutoHide()
    }

    private fun scheduleAutoHide() {
        cancelAutoHide()
        if (!Prefs.getBoolean(this, Prefs.SIDEBAR_AUTO_HIDE, false)) return

        val delay = Prefs.getInt(this, Prefs.SIDEBAR_AUTO_HIDE_DELAY, 4) * 1000
        hideRunnable = Runnable { if (sidebarExpanded) collapseSidebar() }
        handler.postDelayed(hideRunnable!!, delay.toLong())
    }

    private fun cancelAutoHide() {
        hideRunnable?.let { handler.removeCallbacks(it) }
        hideRunnable = null
    }

    // ------------------------------------------------------------------- data

    private fun loadPinnedApps(): List<AppEntry> {
        val encoded = Prefs.getPinnedApps(this)
        if (encoded.isNotEmpty()) {
            val entries = encoded.mapNotNull { AppUtils.resolveEntry(this, it) }
            if (entries.isNotEmpty()) return entries
        }
        return AppUtils.getLaunchableApps(this)
    }

    // Refresh when user edits apps while the service runs
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        rebuildSidebar()
    }

    private fun rebuildSidebar() {
        if (sidebarView == null) return
        val wasExpanded = sidebarExpanded

        val widthDp = ScreenUtils.sidebarWidthDp(
            Prefs.getInt(this, Prefs.SIDEBAR_WIDTH, 280)
        )
        onLeft = Prefs.getBoolean(this, Prefs.SIDEBAR_ON_LEFT, true)

        sidebarView?.let { runCatching { windowManager.removeView(it) } }
        sidebarView = null
        sidebarParams = null
        sidebarExpanded = false

        showSidebar()
        applySidebarStyle(sidebarView!!)

        // Re-gravity handle to the new edge
        handleView?.let { h ->
            runCatching { windowManager.removeView(h) }
        }
        handleView = null
        handleParams = null
        showHandle()

        if (wasExpanded) expandSidebar() else collapseSidebar(true)
    }
}
