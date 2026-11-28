package com.modern.taskbar.service

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.modern.taskbar.R
import com.modern.taskbar.util.AppEntry
import com.modern.taskbar.util.AppUtils
import com.modern.taskbar.util.CapabilityUtils
import com.modern.taskbar.util.ScreenUtils

/**
 * FloatingWindowController — Modern rebuild.
 *
 * Samsung / Tecno-style floating windows:
 *   • Small draggable bubble per app
 *   • Tap bubble → expands to resizable glass window
 *   • Title bar: [icon][title] [─][snap][❐][✕]
 *   • Minimize  → shrinks back to bubble (animates to bubble position)
 *   • Maximize  → fills screen, title bar persists
 *   • Restore   → returns to saved size/pos
 *   • Snap L/R  → half-screen snap with 300ms spring animation
 *   • Resize    → 4 corner handles + bottom-center edge
 *   • Double-tap title bar → minimize to bubble
 *   • Long-press bubble → context menu (open / minimize / pin / close)
 *   • Focus ring → raises elevation + accent border on the active window
 */
class FloatingWindowController(
    private val context: Context,
    private val windowManager: WindowManager
) {

    // ── State ──────────────────────────────────────────────────────────────────

    enum class WinState { FLOATING, MINIMIZED, MAXIMIZED, SNAPPED_LEFT, SNAPPED_RIGHT }

    data class FloatingApp(
        val entry: AppEntry,
        var bubble: View,
        var window: View?,
        var state: WinState = WinState.FLOATING,
        var bubbleX: Int = 0,
        var bubbleY: Int = 0,
        // Saved floating bounds for restore
        var savedX: Int = 0,
        var savedY: Int = 0,
        var savedW: Int = 0,
        var savedH: Int = 0
    )

    private val apps = LinkedHashMap<String, FloatingApp>()
    private val handler = Handler(Looper.getMainLooper())

    // Track which window is focused (topmost)
    private var focusedKey: String? = null

    // Overlay for snap-zone highlight
    private var snapZoneView: View? = null

    // ── Public API ─────────────────────────────────────────────────────────────

    fun openFloating(entry: AppEntry) {
        val key = entry.toString()
        val existing = apps[key]
        if (existing != null) {
            when (existing.state) {
                WinState.MINIMIZED -> restoreFromMinimize(existing)
                else -> focusWindow(existing)
            }
            return
        }
        addBubble(entry)
    }

    fun closeAll() {
        apps.keys.toList().forEach { key -> apps[key]?.let { closeApp(it) } }
    }

    fun getAll(): List<FloatingApp> = apps.values.toList()

    fun isFloating(entry: AppEntry) = apps.containsKey(entry.toString())

    // ── Bubble ─────────────────────────────────────────────────────────────────

    private fun addBubble(entry: AppEntry) {
        val screen = ScreenUtils.getScreenSize(context)
        val bubbleSize = ScreenUtils.dp(context, 52)
        val bubble = LayoutInflater.from(context)
            .inflate(R.layout.float_bubble, null, false)

        AppUtils.getIcon(context, entry)?.let {
            bubble.findViewById<ImageView>(R.id.float_bubble_icon).setImageDrawable(it)
        }

        val startX = screen.x - bubbleSize - ScreenUtils.dp(context, 16)
        val startY = screen.y / 3

        val params = overlayParams(bubbleSize, bubbleSize).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX; y = startY
        }

        val app = FloatingApp(entry, bubble, null, WinState.MINIMIZED, startX, startY)
        apps[entry.toString()] = app

        windowManager.addView(bubble, params)
        animateIn(bubble)
        bindBubble(bubble, app)

        // Auto-expand after a short delay so the user sees the bubble first
        handler.postDelayed({ if (app.state == WinState.MINIMIZED) expandWindow(app) }, 400)
    }

    private fun bindBubble(bubble: View, app: FloatingApp) {
        val params get() = bubble.layoutParams as WindowManager.LayoutParams
        var downRawX = 0; var downRawY = 0
        var origBx = 0; var origBy = 0
        var dragged = false
        val slop = ScreenUtils.dp(context, 10)

        bubble.setOnLongClickListener { showBubbleMenu(app); true }

        bubble.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX.toInt(); downRawY = event.rawY.toInt()
                    origBx = params.x; origBy = params.y
                    dragged = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX.toInt() - downRawX
                    val dy = event.rawY.toInt() - downRawY
                    if (!dragged && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                        dragged = true
                    }
                    if (dragged) {
                        params.x = origBx + dx; params.y = origBy + dy
                        safeUpdate(bubble, params)
                        app.bubbleX = params.x; app.bubbleY = params.y
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragged) {
                        if (app.state == WinState.MINIMIZED) expandWindow(app)
                        else focusWindow(app)
                    } else {
                        snapBubbleToEdge(bubble, params)
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** Snap bubble to left or right edge after drag, with spring animation */
    private fun snapBubbleToEdge(bubble: View, params: WindowManager.LayoutParams) {
        val screen = ScreenUtils.getScreenSize(context)
        val mid = screen.x / 2
        val targetX = if (params.x + params.width / 2 < mid) 0
                      else screen.x - params.width
        bubble.animate()
            .translationX((targetX - params.x).toFloat())
            .setDuration(250)
            .setInterpolator(DecelerateInterpolator(2f))
            .withEndAction {
                params.x = targetX
                bubble.translationX = 0f
                safeUpdate(bubble, params)
            }.start()
    }

    // ── Window expand/collapse ─────────────────────────────────────────────────

    private fun expandWindow(app: FloatingApp) {
        val screen = ScreenUtils.getScreenSize(context)
        val defW = (screen.x * 0.65f).toInt()
        val defH = (screen.y * 0.52f).toInt()

        // Centre-ish, offset from bubble
        val startX = ((screen.x - defW) / 2).coerceAtLeast(0)
        val startY = ScreenUtils.dp(context, 60)

        val win = LayoutInflater.from(context).inflate(R.layout.float_window, null, false)

        val params = overlayParams(defW, defH).apply {
            gravity = Gravity.TOP or Gravity.START
            x = startX; y = startY
            flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        }

        app.window = win
        app.state = WinState.FLOATING
        app.savedX = startX; app.savedY = startY; app.savedW = defW; app.savedH = defH

        windowManager.addView(win, params)
        bindWindow(win, app, params)
        focusWindow(app)

        // Animate from bubble position outward
        win.scaleX = 0.1f; win.scaleY = 0.1f; win.alpha = 0f
        win.pivotX = (app.bubbleX - startX + ScreenUtils.dp(context, 26)).toFloat()
        win.pivotY = (app.bubbleY - startY + ScreenUtils.dp(context, 26)).toFloat()
        win.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(320).setInterpolator(OvershootInterpolator(1.2f)).start()

        // Hide bubble (but keep it for minimize target)
        app.bubble.animate().alpha(0f).scaleX(0.4f).scaleY(0.4f).setDuration(180).start()

        // Try to launch app content in freeform if device supports it
        launchFreeform(app.entry, Rect(startX, startY, startX + defW, startY + defH))
    }

    private fun bindWindow(win: View, app: FloatingApp, params: WindowManager.LayoutParams) {
        // Icon + title
        win.findViewById<ImageView>(R.id.float_window_icon)
            .setImageDrawable(AppUtils.getIcon(context, app.entry))
        win.findViewById<TextView>(R.id.float_window_title).text = app.entry.label

        // ── Title bar drag ──
        val titleBar = win.findViewById<View>(R.id.float_window_titlebar)
        var downRawX = 0; var downRawY = 0
        var origX = 0; var origY = 0
        var dragging = false
        val slop = ScreenUtils.dp(context, 8)
        var lastTap = 0L
        var dragStartX = 0; var dragStartY = 0
        var snapShown = false

        titleBar.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    focusWindow(app)
                    val now = System.currentTimeMillis()
                    if (now - lastTap < 300) {
                        // Double-tap → minimize
                        minimizeWindow(app)
                        return@setOnTouchListener true
                    }
                    lastTap = now
                    downRawX = event.rawX.toInt(); downRawY = event.rawY.toInt()
                    origX = params.x; origY = params.y
                    dragStartX = origX; dragStartY = origY
                    dragging = false; snapShown = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX.toInt() - downRawX
                    val dy = event.rawY.toInt() - downRawY
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) {
                        dragging = true
                        // Allow window to receive touch during drag
                        params.flags = params.flags and
                                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    }
                    if (dragging && app.state == WinState.FLOATING) {
                        params.x = origX + dx; params.y = origY + dy
                        safeUpdate(win, params)
                        // Show snap zones at screen edges
                        val screen = ScreenUtils.getScreenSize(context)
                        val px = event.rawX
                        when {
                            px < ScreenUtils.dp(context, 48) -> showSnapZone(true)
                            px > screen.x - ScreenUtils.dp(context, 48) -> showSnapZone(false)
                            else -> hideSnapZone()
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        // Commit snap if released in snap zone
                        val screen = ScreenUtils.getScreenSize(context)
                        val px = event.rawX
                        when {
                            px < ScreenUtils.dp(context, 48) -> snapWindow(app, win, params, left = true)
                            px > screen.x - ScreenUtils.dp(context, 48) -> snapWindow(app, win, params, left = false)
                            else -> clampToBounds(params, win)
                        }
                        hideSnapZone()
                        dragging = false
                    }
                    true
                }
                else -> false
            }
        }

        // ── Control buttons ──
        win.findViewById<View>(R.id.float_window_close).setOnClickListener { closeApp(app) }
        win.findViewById<View>(R.id.btn_minimize).setOnClickListener { minimizeWindow(app) }
        win.findViewById<View>(R.id.btn_maximize).setOnClickListener {
            when (app.state) {
                WinState.MAXIMIZED -> restoreWindow(app, win, params)
                WinState.SNAPPED_LEFT, WinState.SNAPPED_RIGHT -> restoreWindow(app, win, params)
                else -> maximizeWindow(app, win, params)
            }
        }
        win.findViewById<View>(R.id.btn_snap).setOnClickListener {
            when (app.state) {
                WinState.SNAPPED_LEFT -> snapWindow(app, win, params, left = false)
                else -> snapWindow(app, win, params, left = true)
            }
            updateSnapIcon(win, app.state)
        }

        // Tap outside → unfocus (not close)
        win.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) focusWindow(app)
            false
        }

        // ── Resize handles ──
        listOf(
            R.id.resize_handle_se to (1 to 1),
            R.id.resize_handle_sw to (-1 to 1),
            R.id.resize_handle_ne to (1 to -1),
            R.id.resize_handle_nw to (-1 to -1)
        ).forEach { (id, dir) ->
            win.findViewById<View>(id)?.let { handle ->
                bindResizeHandle(handle, win, app, params, dir.first, dir.second)
            }
        }

        // Bottom edge resize
        win.findViewById<View>(R.id.resize_handle_bottom)?.let { h ->
            bindResizeHandle(h, win, app, params, 0, 1)
        }
    }

    // ── Window state transitions ───────────────────────────────────────────────

    /** Shrink window back to its bubble */
    private fun minimizeWindow(app: FloatingApp) {
        val win = app.window ?: return
        app.state = WinState.MINIMIZED

        // Animate to bubble position
        val params = win.layoutParams as WindowManager.LayoutParams
        val targetTx = (app.bubbleX - params.x + ScreenUtils.dp(context, 2)).toFloat()
        val targetTy = (app.bubbleY - params.y + ScreenUtils.dp(context, 2)).toFloat()

        win.animate()
            .translationX(targetTx).translationY(targetTy)
            .scaleX(0.08f).scaleY(0.08f).alpha(0f)
            .setDuration(260).setInterpolator(DecelerateInterpolator(2f))
            .withEndAction {
                windowManager.removeView(win)
                app.window = null
                win.translationX = 0f; win.translationY = 0f
            }.start()

        // Restore bubble
        app.bubble.animate().alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(200).setInterpolator(OvershootInterpolator(1.5f)).start()

        showBadge(app.bubble, minimized = true)
    }

    private fun restoreFromMinimize(app: FloatingApp) {
        if (app.window != null) { focusWindow(app); return }
        showBadge(app.bubble, minimized = false)
        expandWindow(app)
    }

    private fun maximizeWindow(app: FloatingApp, win: View, params: WindowManager.LayoutParams) {
        // Save current bounds
        app.savedX = params.x; app.savedY = params.y
        app.savedW = params.width; app.savedH = params.height

        val screen = ScreenUtils.getScreenSize(context)
        win.animate().translationX(-params.x.toFloat()).translationY(-params.y.toFloat())
            .setDuration(0).start()
        params.x = 0; params.y = 0; params.width = screen.x; params.height = screen.y
        safeUpdate(win, params)
        win.translationX = 0f; win.translationY = 0f
        app.state = WinState.MAXIMIZED

        updateMaximizeIcon(win, true)
    }

    private fun snapWindow(
        app: FloatingApp, win: View, params: WindowManager.LayoutParams, left: Boolean
    ) {
        // Save if coming from free-floating
        if (app.state == WinState.FLOATING) {
            app.savedX = params.x; app.savedY = params.y
            app.savedW = params.width; app.savedH = params.height
        }
        val screen = ScreenUtils.getScreenSize(context)
        val halfW = screen.x / 2
        val targetX = if (left) 0 else halfW
        val targetY = 0

        win.animate()
            .translationX((targetX - params.x).toFloat())
            .translationY((targetY - params.y).toFloat())
            .setDuration(300).setInterpolator(DecelerateInterpolator(2f))
            .withEndAction {
                params.x = targetX; params.y = targetY
                params.width = halfW; params.height = screen.y
                win.translationX = 0f; win.translationY = 0f
                safeUpdate(win, params)
            }.start()

        app.state = if (left) WinState.SNAPPED_LEFT else WinState.SNAPPED_RIGHT
        updateMaximizeIcon(win, true)
        updateSnapIcon(win, app.state)
    }

    private fun restoreWindow(app: FloatingApp, win: View, params: WindowManager.LayoutParams) {
        params.x = app.savedX; params.y = app.savedY
        params.width = app.savedW; params.height = app.savedH
        win.animate().translationX(0f).translationY(0f)
            .setDuration(0).start()
        safeUpdate(win, params)
        app.state = WinState.FLOATING
        updateMaximizeIcon(win, false)
        updateSnapIcon(win, WinState.FLOATING)
    }

    private fun closeApp(app: FloatingApp) {
        val key = app.entry.toString()
        app.window?.let { win ->
            win.animate().scaleX(0.8f).scaleY(0.8f).alpha(0f).setDuration(180)
                .withEndAction { safeRemove(win) }.start()
        }
        app.bubble.animate().scaleX(0f).scaleY(0f).alpha(0f).setDuration(140)
            .withEndAction { safeRemove(app.bubble) }.start()
        apps.remove(key)
        hideSnapZone()
    }

    // ── Focus / z-order ───────────────────────────────────────────────────────

    private fun focusWindow(app: FloatingApp) {
        val key = app.entry.toString()
        if (focusedKey == key) return

        // Unfocus previous
        focusedKey?.let { prev ->
            apps[prev]?.window?.let { w ->
                w.background = context.getDrawable(R.drawable.float_window_bg)
                w.elevation = 16f
            }
        }
        focusedKey = key

        // Focus new
        app.window?.let { w ->
            w.background = context.getDrawable(R.drawable.float_window_bg_focused)
            w.elevation = 32f
            // Bring to front by re-adding at top (remove + re-add with same params)
            val params = w.layoutParams as WindowManager.LayoutParams
            safeRemove(w)
            windowManager.addView(w, params)
            bindWindow(w, app, params) // rebind after re-add
        }
    }

    // ── Snap zones ────────────────────────────────────────────────────────────

    private fun showSnapZone(left: Boolean) {
        if (snapZoneView != null) return
        val screen = ScreenUtils.getScreenSize(context)
        val zone = View(context).apply { background = context.getDrawable(R.drawable.snap_zone_bg) }
        val margin = ScreenUtils.dp(context, 8)
        val params = overlayParams(screen.x / 2 - margin * 2, screen.y - margin * 2).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (left) margin else screen.x / 2 + margin
            y = margin
            flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        windowManager.addView(zone, params)
        snapZoneView = zone
        zone.alpha = 0f
        zone.animate().alpha(1f).setDuration(150).start()
    }

    private fun hideSnapZone() {
        snapZoneView?.let { z ->
            z.animate().alpha(0f).setDuration(120).withEndAction { safeRemove(z) }.start()
            snapZoneView = null
        }
    }

    // ── Resize ────────────────────────────────────────────────────────────────

    private fun bindResizeHandle(
        handle: View, win: View, app: FloatingApp,
        params: WindowManager.LayoutParams,
        dirX: Int, dirY: Int          // ±1 or 0
    ) {
        var startRawX = 0f; var startRawY = 0f
        var startW = 0; var startH = 0
        var startX = 0; var startY = 0
        val minW = ScreenUtils.dp(context, 220); val minH = ScreenUtils.dp(context, 180)

        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawX = event.rawX; startRawY = event.rawY
                    startW = params.width; startH = params.height
                    startX = params.x; startY = params.y
                    focusWindow(app)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - startRawX).toInt()
                    val dy = (event.rawY - startRawY).toInt()

                    if (dirX != 0) {
                        val newW = (startW + dx * dirX).coerceAtLeast(minW)
                        params.width = newW
                        if (dirX < 0) params.x = startX + startW - newW  // anchor right edge
                    }
                    if (dirY != 0) {
                        val newH = (startH + dy * dirY).coerceAtLeast(minH)
                        params.height = newH
                        if (dirY < 0) params.y = startY + startH - newH  // anchor bottom edge
                    }
                    safeUpdate(win, params)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    // Save for restore
                    app.savedX = params.x; app.savedY = params.y
                    app.savedW = params.width; app.savedH = params.height
                    true
                }
                else -> false
            }
        }
    }

    // ── Freeform launch ───────────────────────────────────────────────────────

    private fun launchFreeform(entry: AppEntry, bounds: Rect) {
        if (!CapabilityUtils.hasFreeformSupport(context)) return
        try {
            val opts = ActivityOptions.makeBasic()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                opts.launchBounds = bounds
            }
            context.startActivity(entry.toIntent(), opts.toBundle())
        } catch (_: Exception) {
            // Fallback: regular launch
            AppUtils.launchApp(context, entry)
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun overlayParams(w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT
    )

    private fun safeUpdate(view: View, params: WindowManager.LayoutParams) {
        try { if (view.isAttachedToWindow) windowManager.updateViewLayout(view, params) }
        catch (_: Exception) {}
    }

    private fun safeRemove(view: View) {
        try { if (view.isAttachedToWindow) windowManager.removeView(view) }
        catch (_: Exception) {}
    }

    private fun clampToBounds(params: WindowManager.LayoutParams, win: View) {
        val screen = ScreenUtils.getScreenSize(context)
        params.x = params.x.coerceIn(-params.width / 2, screen.x - params.width / 2)
        params.y = params.y.coerceIn(0, screen.y - ScreenUtils.dp(context, 48))
        safeUpdate(win, params)
    }

    private fun animateIn(view: View) {
        view.scaleX = 0.4f; view.scaleY = 0.4f; view.alpha = 0f
        view.animate().scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(250).setInterpolator(OvershootInterpolator(1.4f)).start()
    }

    private fun showBadge(bubble: View, minimized: Boolean) {
        val badge = bubble.findViewById<TextView?>(R.id.float_bubble_badge)
        badge?.visibility = if (minimized) View.VISIBLE else View.GONE
    }

    private fun updateMaximizeIcon(win: View, isMaximized: Boolean) {
        win.findViewById<ImageView>(R.id.btn_maximize)?.setImageResource(
            if (isMaximized) R.drawable.ic_restore else R.drawable.ic_maximize
        )
    }

    private fun updateSnapIcon(win: View, state: WinState) {
        win.findViewById<ImageView>(R.id.btn_snap)?.setImageResource(
            if (state == WinState.SNAPPED_LEFT) R.drawable.ic_snap_right else R.drawable.ic_snap_left
        )
    }

    // ── Bubble context menu ────────────────────────────────────────────────────

    private fun showBubbleMenu(app: FloatingApp) {
        val menu = LayoutInflater.from(context).inflate(R.layout.float_bubble_menu, null, false)
        val params = overlayParams(
            ScreenUtils.dp(context, 148),
            WindowManager.LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = app.bubbleX
            y = app.bubbleY + ScreenUtils.dp(context, 60)
            flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        windowManager.addView(menu, params)
        animateIn(menu)

        fun dismiss() = menu.animate().alpha(0f).scaleX(0.9f).scaleY(0.9f)
            .setDuration(120).withEndAction { safeRemove(menu) }.start()

        menu.findViewById<View>(R.id.menu_open).setOnClickListener {
            dismiss()
            if (app.state == WinState.MINIMIZED) restoreFromMinimize(app)
            else focusWindow(app)
        }
        menu.findViewById<View>(R.id.menu_minimize).setOnClickListener {
            dismiss()
            app.window?.let { w -> minimizeWindow(app) }
        }
        menu.findViewById<View>(R.id.menu_pin).setOnClickListener {
            dismiss()
            // Pin = keep the bubble pinned on screen (no-op toggle, persisted via prefs elsewhere)
        }
        menu.findViewById<View>(R.id.menu_close).setOnClickListener {
            dismiss()
            closeApp(app)
        }
    }
}
