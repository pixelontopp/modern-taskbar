package com.modern.taskbar.activity

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.slider.Slider
import com.google.android.material.switchmaterial.SwitchMaterial
import com.modern.taskbar.R
import com.modern.taskbar.service.OverlayService
import com.modern.taskbar.util.AppEntry
import com.modern.taskbar.util.AppUtils
import com.modern.taskbar.util.CapabilityUtils
import com.modern.taskbar.util.Prefs
import com.modern.taskbar.util.ScreenUtils

/**
 * Settings screen. Material You style. Lets the user configure the sidebar and
 * the floating windows, pick apps for the sidebar, and reorder them.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_OPEN_PICKER = "open_picker"

        private val PRESET_COLORS = intArrayOf(
            Color.parseColor("#1E1E2E"), // dark slate
            Color.parseColor("#2D2A4F"), // deep purple
            Color.parseColor("#10375C"), // deep blue
            Color.parseColor("#1B5E20"), // deep green
            Color.parseColor("#4A148C"), // deep violet
            Color.parseColor("#3E2723"), // espresso
            Color.parseColor("#B71C1C"), // deep red
            Color.parseColor("#FFFFFF"), // light
            Color.parseColor("#ECEFF1"), // blue gray light
            Color.parseColor("#FFE0B2")  // warm light
        )
    }

    private lateinit var appsContainer: LinearLayout
    private lateinit var sidebarSwitch: SwitchMaterial
    private var suppressSwitchListener = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        sidebarSwitch = findViewById(R.id.sidebar_switch)
        appsContainer = findViewById(R.id.pinned_apps_container)

        // Set initial value BEFORE attaching the listener so it doesn't fire OverlayService
        suppressSwitchListener = true
        sidebarSwitch.isChecked = CapabilityUtils.canDrawOverlays(this) &&
            !Prefs.getBoolean(this, Prefs.SIDEBAR_COLLAPSED, true)
        suppressSwitchListener = false

        requestNotificationPermission()

        bindGeneralSettings()
        bindSidebarSettings()
        bindAppList()

        if (intent?.getBooleanExtra(EXTRA_OPEN_PICKER, false) == true) {
            openAppPicker()
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        suppressSwitchListener = true
        sidebarSwitch.isChecked = CapabilityUtils.canDrawOverlays(this) &&
            !Prefs.getBoolean(this, Prefs.SIDEBAR_COLLAPSED, true)
        suppressSwitchListener = false
        refreshPinnedList()
    }

    // ------------------------------------------------------------------ general

    private fun bindGeneralSettings() {
        // Sidebar enable/disable switch
        findViewById<SwitchMaterial>(R.id.sidebar_switch).setOnCheckedChangeListener { _, checked ->
            if (suppressSwitchListener) return@setOnCheckedChangeListener
            if (checked) {
                if (CapabilityUtils.canDrawOverlays(this)) {
                    Prefs.putBoolean(this, Prefs.SIDEBAR_COLLAPSED, false)
                    OverlayService.start(this)
                } else {
                    suppressSwitchListener = true
                    sidebarSwitch.isChecked = false
                    suppressSwitchListener = false
                    startActivity(Intent(this, PermissionActivity::class.java))
                }
            } else {
                OverlayService.stop(this)
            }
        }

        // Start on boot
        findViewById<SwitchMaterial>(R.id.start_on_boot).apply {
            isChecked = Prefs.getBoolean(this@MainActivity, Prefs.START_ON_BOOT, true)
            setOnCheckedChangeListener { _, checked ->
                Prefs.putBoolean(this@MainActivity, Prefs.START_ON_BOOT, checked)
            }
        }
    }

    // ----------------------------------------------------------------- sidebar

    private fun bindSidebarSettings() {
        // Side
        val side = Prefs.getBoolean(this, Prefs.SIDEBAR_ON_LEFT, true)
        findViewById<MaterialButton>(R.id.btn_side_left).isChecked = side
        findViewById<MaterialButton>(R.id.btn_side_right).isChecked = !side
        findViewById<MaterialButton>(R.id.btn_side_left).setOnClickListener {
            Prefs.putBoolean(this, Prefs.SIDEBAR_ON_LEFT, true)
        }
        findViewById<MaterialButton>(R.id.btn_side_right).setOnClickListener {
            Prefs.putBoolean(this, Prefs.SIDEBAR_ON_LEFT, false)
        }

        // Width
        findViewById<Slider>(R.id.slider_width).apply {
            value = Prefs.getInt(this@MainActivity, Prefs.SIDEBAR_WIDTH, 280).toFloat()
            addOnChangeListener { _, value, _ ->
                Prefs.putInt(this@MainActivity, Prefs.SIDEBAR_WIDTH, value.toInt())
            }
        }

        // Icon size
        val iconPref = Prefs.getString(this, Prefs.SIDEBAR_ICON_SIZE, Prefs.ICON_MEDIUM)
        findViewById<MaterialButton>(R.id.btn_icon_small).isChecked = iconPref == Prefs.ICON_SMALL
        findViewById<MaterialButton>(R.id.btn_icon_medium).isChecked = iconPref == Prefs.ICON_MEDIUM
        findViewById<MaterialButton>(R.id.btn_icon_large).isChecked = iconPref == Prefs.ICON_LARGE

        findViewById<MaterialButton>(R.id.btn_icon_small).setOnClickListener {
            setIconSize(Prefs.ICON_SMALL)
        }
        findViewById<MaterialButton>(R.id.btn_icon_medium).setOnClickListener {
            setIconSize(Prefs.ICON_MEDIUM)
        }
        findViewById<MaterialButton>(R.id.btn_icon_large).setOnClickListener {
            setIconSize(Prefs.ICON_LARGE)
        }

        // Auto-hide
        findViewById<SwitchMaterial>(R.id.auto_hide).apply {
            isChecked = Prefs.getBoolean(this@MainActivity, Prefs.SIDEBAR_AUTO_HIDE, false)
            setOnCheckedChangeListener { _, checked ->
                Prefs.putBoolean(this@MainActivity, Prefs.SIDEBAR_AUTO_HIDE, checked)
            }
        }

        // Color presets
        val colorRow = findViewById<LinearLayout>(R.id.color_presets)
        val presetSize = ScreenUtils.dp(this, 36)
        for (color in PRESET_COLORS) {
            val dot = ImageView(this)
            val lp = LinearLayout.LayoutParams(presetSize, presetSize)
            lp.setMargins(ScreenUtils.dp(this, 4), 0, ScreenUtils.dp(this, 4), 0)
            dot.layoutParams = lp
            dot.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(color)
            }
            dot.setOnClickListener {
                Prefs.putString(this, Prefs.SIDEBAR_COLOR, String.format("#%06X", 0xFFFFFF and color))
            }
            colorRow.addView(dot)
        }

        // Opacity
        findViewById<Slider>(R.id.slider_opacity).apply {
            value = Prefs.getInt(this@MainActivity, Prefs.SIDEBAR_OPACITY, 90).toFloat()
            addOnChangeListener { _, value, _ ->
                Prefs.putInt(this@MainActivity, Prefs.SIDEBAR_OPACITY, value.toInt())
            }
        }
    }

    private fun setIconSize(pref: String) {
        Prefs.putString(this, Prefs.SIDEBAR_ICON_SIZE, pref)
        findViewById<MaterialButton>(R.id.btn_icon_small).isChecked = pref == Prefs.ICON_SMALL
        findViewById<MaterialButton>(R.id.btn_icon_medium).isChecked = pref == Prefs.ICON_MEDIUM
        findViewById<MaterialButton>(R.id.btn_icon_large).isChecked = pref == Prefs.ICON_LARGE
    }

    // ------------------------------------------------------------------- apps

    private fun bindAppList() {
        findViewById<MaterialButton>(R.id.btn_add_app).setOnClickListener {
            openAppPicker()
        }
    }

    private fun refreshPinnedList() {
        appsContainer.removeAllViews()

        val encoded = Prefs.getPinnedApps(this)
        val entries = if (encoded.isNotEmpty()) {
            encoded.mapNotNull { AppUtils.resolveEntry(this, it) }
        } else AppUtils.getLaunchableApps(this)

        if (entries.isEmpty()) {
            appsContainer.visibility = View.GONE
            return
        }
        appsContainer.visibility = View.VISIBLE

        for ((index, entry) in entries.withIndex()) {
            appsContainer.addView(buildPinnedRow(entry, index, entries.size))
        }
    }

    private fun buildPinnedRow(entry: AppEntry, index: Int, count: Int): View {
        val row = LayoutInflater.from(this)
            .inflate(R.layout.row_pinned_app, appsContainer, false)

        row.findViewById<ImageView>(R.id.row_icon)
            .setImageDrawable(AppUtils.getIcon(this, entry))
        row.findViewById<TextView>(R.id.row_label).text = entry.label

        // Remove
        row.findViewById<ImageView>(R.id.row_remove).setOnClickListener {
            removeApp(entry)
        }

        // Reorder: up / down buttons (simple + reliable; drag-reorder is in the sidebar overlay)
        row.findViewById<ImageView>(R.id.row_up).apply {
            isEnabled = index > 0
            setOnClickListener { moveApp(entry, index - 1) }
        }
        row.findViewById<ImageView>(R.id.row_down).apply {
            isEnabled = index < count - 1
            setOnClickListener { moveApp(entry, index + 1) }
        }

        return row
    }

    private fun removeApp(entry: AppEntry) {
        val current = Prefs.getPinnedApps(this)
        val filtered = current.filterNot { it == Prefs.encodeApp(entry) }
        Prefs.setPinnedApps(this, filtered)
        refreshPinnedList()
    }

    private fun moveApp(entry: AppEntry, newIndex: Int) {
        val current = Prefs.getPinnedApps(this).toMutableList()
        val idx = current.indexOf(Prefs.encodeApp(entry))
        if (idx < 0) return
        current.removeAt(idx)
        current.add(newIndex.coerceIn(0, current.size), Prefs.encodeApp(entry))
        Prefs.setPinnedApps(this, current)
        refreshPinnedList()
    }

    private fun openAppPicker() {
        val allApps = AppUtils.getLaunchableApps(this)
        if (allApps.isEmpty()) return

        val pinned = Prefs.getPinnedApps(this).toMutableSet()
        val adapter = AppPickerAdapter(allApps, pinned, this)
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.picker_title)
            .setAdapter(adapter) { _, which ->
                val entry = allApps[which]
                if (pinned.contains(Prefs.encodeApp(entry))) {
                    pinned.remove(Prefs.encodeApp(entry))
                } else {
                    pinned.add(Prefs.encodeApp(entry))
                }
                adapter.notifyDataSetChanged()
            }
            .setPositiveButton(R.string.action_done) { _, _ ->
                Prefs.setPinnedApps(this, pinned.toList())
                refreshPinnedList()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .create()

        dialog.show()
    }

    private class AppPickerAdapter(
        private val apps: List<AppEntry>,
        private val selected: MutableSet<String>,
        private val context: Context
    ) : android.widget.BaseAdapter() {

        override fun getCount() = apps.size
        override fun getItem(position: Int) = apps[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = convertView ?: LayoutInflater.from(context)
                .inflate(R.layout.row_app_picker, parent, false)
            val entry = apps[position]
            view.findViewById<ImageView>(R.id.row_icon)
                .setImageDrawable(AppUtils.getIcon(context, entry))
            view.findViewById<TextView>(R.id.row_label).text = entry.label
            view.findViewById<ImageView>(R.id.row_check).apply {
                visibility = if (selected.contains(Prefs.encodeApp(entry))) View.VISIBLE
                else View.GONE
            }
            return view
        }
    }
}
