package com.real3rr0r303yt.nothingisland

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.util.Log
import com.nothing.ketchum.Common
import com.nothing.ketchum.Glyph
import com.nothing.ketchum.GlyphManager

/**
 * The back Glyph lights of a Nothing phone as a second flashlight, through Nothing's Glyph Developer Kit.
 * Every LED gets the same brightness, following the flashlight's strength.
 */
class Glyphs(context: Context) {
    private val app = context.applicationContext
    private var manager: GlyphManager? = null
    private var ready = false
    /** Wanted brightness 0..1; applied as soon as the Glyph service is connected. */
    private var level = 0f

    fun set(value: Float) {
        level = value.coerceIn(0f, 1f)
        if (target == null) return
        if (manager == null) {
            if (level <= 0f) return
            connect()
        } else if (ready) apply()
    }

    fun release() {
        manager?.let { m ->
            runCatching { m.turnOff() }
            runCatching { m.closeSession() }
            runCatching { m.unInit() }
        }
        manager = null
        ready = false
    }

    private fun connect() {
        val m = GlyphManager.getInstance(app)
        manager = m
        runCatching {
            m.init(object : GlyphManager.Callback {
                override fun onServiceConnected(name: ComponentName) {
                    val ok = runCatching { m.register(target!!.first); m.openSession() }
                    ready = ok.isSuccess
                    if (ready) apply() else Log.w(TAG, "Glyph session refused", ok.exceptionOrNull())
                }
                override fun onServiceDisconnected(name: ComponentName) { ready = false }
            })
        }.onFailure { Log.w(TAG, "Glyph service not available", it); manager = null }
    }

    private fun apply() {
        val m = manager ?: return
        val (_, size) = target ?: return
        runCatching {
            if (level <= 0f) m.turnOff()
            else {
                val light = (MAX * level).toInt().coerceIn(MAX / 10, MAX)
                val b = m.getGlyphFrameBuilder()
                for (i in 0 until size) b.buildChannel(i, light)
                m.toggle(b.build())
            }
        }.onFailure { Log.w(TAG, "Glyph light failed", it) }
    }

    companion object {
        private const val TAG = "NIsland"
        private const val MAX = 4000

        /** Device code and LED count, or null when this is no Glyph phone the SDK knows. */
        val target: Pair<String, Int>? by lazy {
            if (!Build.MANUFACTURER.equals("Nothing", true) || Build.VERSION.SDK_INT < 34) null
            else runCatching {
                when {
                    Common.is20111() -> Glyph.DEVICE_20111 to 15
                    Common.is22111() -> Glyph.DEVICE_22111 to 33
                    Common.is23111() -> Glyph.DEVICE_23111 to 26
                    Common.is23113() -> Glyph.DEVICE_23113 to 26
                    Common.is24111() -> Glyph.DEVICE_24111 to 36
                    else -> null
                }
            }.getOrNull()
        }
    }
}
