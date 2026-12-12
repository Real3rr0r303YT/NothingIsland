package com.real3rr0r303yt.nothingisland

import android.app.Activity
import android.content.Intent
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
        col.addView(label("A live island around your camera: music, volume, charging and notifications.", 13f, grey = true))
        col.addView(space())

        col.addView(label("01  SETUP", 12f, red = true))
        overlayRow = button { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) }
        accessRow = button { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        col.addView(overlayRow)
        col.addView(accessRow)
        col.addView(space())

        col.addView(label("02  SHOW", 12f, red = true))
        col.addView(toggle("Island on", IslandService.KEY_ENABLED))
        col.addView(toggle("Music player", IslandService.KEY_MEDIA))
        col.addView(toggle("Notifications", IslandService.KEY_ALERTS))
        col.addView(toggle("Volume bar", IslandService.KEY_VOLUME))
        col.addView(toggle("Charging", IslandService.KEY_CHARGE))
        col.addView(space())

        col.addView(label("03  FIT YOUR CAMERA", 12f, red = true))
        col.addView(slider("Width", IslandService.KEY_WIDTH, 110, 60, 220))
        col.addView(slider("Height", IslandService.KEY_HEIGHT, 34, 20, 60))
        col.addView(slider("Top offset", IslandService.KEY_Y, 10, 0, 60))
        col.addView(space())

        col.addView(button("TEST NOTIFICATION") { prefs.edit().putLong(IslandService.KEY_TEST, System.nanoTime()).apply() })
        col.addView(space())
        col.addView(label("Tap: open / expand · Long-press: hide · 100% offline, no internet permission · GPL-3.0", 11f, grey = true))

        setContentView(ScrollView(this).apply { addView(col) })
    }

    override fun onResume() {
        super.onResume()
        val overlay = Settings.canDrawOverlays(this)
        val access = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
            ?.contains(packageName) == true
        overlayRow.text = (if (overlay) "●  " else "○  ") + "Draw over other apps"
        accessRow.text = (if (access) "●  " else "○  ") + "Notification access (music + alerts)"
        // Lets a running service attach once both permissions are there.
        prefs.edit().putLong(IslandService.KEY_POKE, System.nanoTime()).apply()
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
    private fun toggle(text: String, key: String) = Switch(this).apply {
        this.text = text
        typeface = Typeface.MONOSPACE
        setTextColor(Color.WHITE)
        isChecked = prefs.getBoolean(key, true)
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
