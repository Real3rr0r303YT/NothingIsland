package com.real3rr0r303yt.nothingisland

import android.app.Activity
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/** Setup screen: grant the two permissions, then tune the island. Plain views, no AndroidX. */
class MainActivity : Activity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var overlayRow: Button
    private lateinit var accessRow: Button
    private lateinit var btRow: Button
    private lateinit var popupRow: TextView
    private lateinit var layerRow: Button
    private val dp get() = resources.displayMetrics.density

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences(IslandService.PREFS, MODE_PRIVATE)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (20 * dp).toInt()
            setPadding(p, (48 * dp).toInt(), p, p)
        }

        col.addView(label("NOTHING ISLAND", 26f, bold = true))
        col.addView(label("A live island around your camera: music, notifications, headphones, screen recording, volume and charging.", 13f, grey = true))
        col.addView(space())

        col.addView(label("01  SETUP", 12f, red = true))
        overlayRow = button { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        accessRow = button { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        btRow = button {
            if (Build.VERSION.SDK_INT >= 31) requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
        }
        layerRow = button { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(layerRow)
        col.addView(label("Turn on NothingIsland under Accessibility so the island sits above the clock and icons, like the real one. If it is greyed out: App info → ⋮ → Allow restricted settings.", 11f, grey = true))
        col.addView(overlayRow)
        col.addView(accessRow)
        col.addView(btRow)
        col.addView(space())

        col.addView(label("02  SHOW", 12f, red = true))
        col.addView(toggle("Island on", IslandService.KEY_ENABLED))
        col.addView(toggle("Music player", IslandService.KEY_MEDIA))
        col.addView(toggle("Notifications", IslandService.KEY_ALERTS))
        col.addView(toggle("Only island notifications (hide Android pop-ups)", IslandService.KEY_NO_POPUPS, false))
        popupRow = label("", 11f, grey = true)
        col.addView(popupRow)
        col.addView(toggle("Volume bar", IslandService.KEY_VOLUME))
        col.addView(toggle("Charging", IslandService.KEY_CHARGE))
        col.addView(toggle("Headphones (Bluetooth)", IslandService.KEY_BLUETOOTH))
        col.addView(toggle("Screen recording", IslandService.KEY_RECORD))
        col.addView(toggle("Voice recording (microphone)", IslandService.KEY_MIC))
        col.addView(toggle("Ring / silent", IslandService.KEY_RINGER))
        col.addView(toggle("Do Not Disturb on / off", IslandService.KEY_FOCUS))
        col.addView(toggle("Low battery warning", IslandService.KEY_LOW_BATTERY))
        col.addView(toggle("Phone calls", IslandService.KEY_CALL))
        col.addView(toggle("Timer, stopwatch, alarm", IslandService.KEY_CLOCK))
        col.addView(toggle("Gaming mode (hide in games and landscape)", IslandService.KEY_GAMING))
        col.addView(toggle("Unlock animation (Face ID style)", IslandService.KEY_UNLOCK))
        col.addView(toggle("Flashlight (hold the island)", IslandService.KEY_TORCH))
        if (Glyphs.target != null) col.addView(toggle("Glyph lights with the flashlight", IslandService.KEY_GLYPH, false))
        col.addView(space())

        col.addView(label("03  FIT YOUR CAMERA", 12f, red = true))
        col.addView(slider("Width", IslandService.KEY_WIDTH, 110, 60, 220))
        col.addView(slider("Height", IslandService.KEY_HEIGHT, 34, 20, 60))
        col.addView(slider("Top offset", IslandService.KEY_Y, 10, 0, 60))
        col.addView(space())

        col.addView(button("PREVIEW ALL STATES") { prefs.edit().putLong(IslandService.KEY_TEST, System.nanoTime()).apply() })
        col.addView(space())
        col.addView(label("Tap: open / expand · Hold: flashlight · Pull down: quick settings · Swipe left/right: next/previous · Swipe up: hide · 100% offline, no internet permission · GPL-3.0", 11f, grey = true))
        col.addView(space())
        val version = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "?"
        col.addView(label("v$version · Made by 3rr0r303YT", 12f, grey = true).apply { gravity = Gravity.CENTER; layoutParams = LinearLayout.LayoutParams(-1, -2) })

        setContentView(ScrollView(this).apply { addView(col) })
        // `adb shell am start -n <pkg>/.MainActivity --ez preview true` runs the preview (used by CI screenshots).
        if (intent.getBooleanExtra("preview", false)) prefs.edit().putLong(IslandService.KEY_TEST, System.nanoTime()).apply()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun refreshStatus() {
        val overlay = Settings.canDrawOverlays(this)
        val access = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        val layer = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.contains("$packageName/") == true
        layerRow.text = (if (layer) "●  " else "○  ") + "Above status bar (accessibility)"
        overlayRow.text = (if (overlay || layer) "●  " else "○  ") + "Draw over other apps" + if (layer) " (not needed)" else ""
        accessRow.text = (if (access) "●  " else "○  ") + "Notification access (music + alerts)"
        val bt = Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        btRow.text = (if (bt) "●  " else "○  ") + "Nearby devices (headphone animation)"
        val secure = checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED
        popupRow.text = if (secure) "Ready. Turn it off before uninstalling, so Android's pop-ups come back."
        else "Needs a one-time command from a PC (USB debugging on):\nadb shell pm grant $packageName android.permission.WRITE_SECURE_SETTINGS"
        // Lets a running service attach once both permissions are there.
        prefs.edit().putLong(IslandService.KEY_POKE, System.nanoTime()).apply()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshStatus()
    }

    private fun label(text: String, sp: Float, bold: Boolean = false, grey: Boolean = false, red: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = sp
            typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (red) IslandView.RED else if (grey) 0x99FFFFFF.toInt() else Color.WHITE)
            setPadding(0, (4 * dp).toInt(), 0, (4 * dp).toInt())
        }

    private fun space() = View(this).apply { minimumHeight = (20 * dp).toInt() }

    private fun button(text: String = "", onClick: () -> Unit) = Button(this).apply {
        this.text = text
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        typeface = Typeface.MONOSPACE
        setTextColor(Color.WHITE)
        setBackgroundColor(0xFF1A1A1A.toInt())
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = (6 * dp).toInt() }
        setOnClickListener { onClick() }
    }

    @Suppress("DEPRECATION") // android.widget.Switch keeps us free of AndroidX
    private fun toggle(text: String, key: String, def: Boolean = true) = Switch(this).apply {
        this.text = text
        typeface = Typeface.MONOSPACE
        setTextColor(Color.WHITE)
        isChecked = prefs.getBoolean(key, def)
        setPadding(0, (8 * dp).toInt(), 0, (8 * dp).toInt())
        setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean(key, on).apply() }
    }

    private fun slider(name: String, key: String, def: Int, min: Int, max: Int): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = label("", 12f)
        fun show(v: Int) { title.text = "$name  $v dp" }
        show(prefs.getInt(key, def))
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = prefs.getInt(key, def) - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    show(p + min)
                    if (fromUser) prefs.edit().putInt(key, p + min).apply()
                }
                override fun onStartTrackingTouch(s: SeekBar) = Unit
                override fun onStopTrackingTouch(s: SeekBar) = Unit
            })
        }
        box.addView(title)
        box.addView(bar)
        return box
    }
}
