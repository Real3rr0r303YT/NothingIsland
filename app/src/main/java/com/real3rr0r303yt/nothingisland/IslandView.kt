package com.real3rr0r303yt.nothingisland

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The black pill. Fills its overlay window; the service animates the window size. */
class IslandView(context: Context) : View(context) {

    interface Listener {
        fun onTap()
        fun onLongPress()
        fun onPrev()
        fun onPlayPause()
        fun onNext()
        fun onOpenApp()
        fun onVolume()
        fun onSwipeUp()
        fun onChoice(index: Int)
        /** Long-press card: the thumb moved the arc to [value] 0..1. */
        fun onControl(value: Float)
        /** Long-press card: 0 brightness, 1 volume. */
        fun onControlTarget(target: Int)
        /** A swipe down on the compact pill or beside a card: opens quick settings. */
        fun onPullDown()
    }

    var listener: Listener? = null
    var mode = Mode.IDLE
    var expanded = false
    var media: Media? = null
    var alert: Alert? = null
    var headset: Headset? = null
    var volume = 0
    var volumeMax = 1
    var battery = 0
    var recordSince = 0L
    var live: Live? = null
    /** Long-press card: arc value 0..1, what it controls, and whether brightness may be written. */
    var control = 0f
    var controlTarget = 0
    var brightnessAllowed = false
    /** When the phone was unlocked, for the unlock ring. */
    var unlockSince = 0L
    private val tabRects = Array(2) { RectF() }
    private var dragging = false
    private val choiceRects = Array(3) { RectF() }
    /** Width of the idle pill, i.e. the camera area that compact content must leave free. */
    var cameraWidth = 0
    /** 0..1, fades content in while the pill morphs. */
    var contentAlpha = 1f
    /** Drawn pill size while morphing (0 = fill the window); the pill is centred horizontally. */
    var pillW = 0f
    var pillH = 0f
    /** Free-running 0..1 phase for dots, rings and pulses. */
    var pulse = 0f

    private val dm = resources.displayMetrics
    private val dp = dm.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2EFFFFFF; style = Paint.Style.STROKE; strokeWidth = dp
    }
    private val redLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = RED; style = Paint.Style.STROKE; strokeWidth = 2 * dp
    }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val chip = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF1C1C1C.toInt() }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 2 * dp; strokeCap = Paint.Cap.ROUND
    }
    private val big = text(16f, true, Color.WHITE, Typeface.SANS_SERIF)
    private val body = text(12f, false, 0xCCFFFFFF.toInt(), Typeface.SANS_SERIF)
    private val small = text(11f, false, 0x99FFFFFF.toInt(), Typeface.SANS_SERIF)
    private val mono = text(12f, true, Color.WHITE, Typeface.MONOSPACE)
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private val openRect = RectF()
    private val prevRect = RectF()
    private val playRect = RectF()
    private val nextRect = RectF()
    private val volRect = RectF()
    private val path = Path()
    private val tmp = RectF()
    private val matrix = Matrix()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val l = listener ?: return true
            if (mode == Mode.MEDIA && expanded) {
                when {
                    openRect.contains(e.x, e.y) -> { l.onOpenApp(); return true }
                    prevRect.contains(e.x, e.y) -> { l.onPrev(); return true }
                    playRect.contains(e.x, e.y) -> { l.onPlayPause(); return true }
                    nextRect.contains(e.x, e.y) -> { l.onNext(); return true }
                    volRect.contains(e.x, e.y) -> { l.onVolume(); return true }
                }
            }
            if (mode == Mode.CALL || (mode == Mode.LIVE && expanded)) {
                val i = choiceRects.indexOfFirst { it.contains(e.x, e.y) }
                if (i >= 0) { l.onChoice(i); return true }
            }
            l.onTap()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            listener?.onLongPress()
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val l = listener ?: return false
            if (abs(vx) > abs(vy) && mode == Mode.MEDIA) {
                if (vx < 0) l.onNext() else l.onPrev()
            } else if (vy < 0) {
                l.onSwipeUp()
            }
            return true
        }
    })

    private fun text(sp: Float, bold: Boolean, color: Int, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
        typeface = Typeface.create(face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun offsetX() = (width - pillW) / 2
    private var outsideDownY = -1f
    private var pillDownY = -1f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val ox = offsetX()
        if (mode == Mode.CONTROL) { controlTouch(event, event.x - ox, event.y); return true }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val inside = event.x >= ox && event.x <= ox + pillW && event.y <= pillH
            outsideDownY = if (inside) -1f else event.y
            pillDownY = if (inside && !expanded) event.y else -1f
        }
        if (outsideDownY >= 0) {
            // Beside the pill: a swipe down still opens the notification shade.
            if (event.actionMasked == MotionEvent.ACTION_MOVE && event.y - outsideDownY > 24 * dp) {
                outsideDownY = -1f
                listener?.onPullDown()
            }
            return true
        }
        // Pull down on the compact pill: control centre, like pulling the status bar.
        if (pillDownY >= 0 && event.actionMasked == MotionEvent.ACTION_MOVE && event.y - pillDownY > 24 * dp) {
            pillDownY = -1f
            listener?.onPullDown()
            event.action = MotionEvent.ACTION_CANCEL
        }
        val ev = MotionEvent.obtain(event).apply { offsetLocation(-ox, 0f) }
        gestures.onTouchEvent(ev)
        ev.recycle()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val w = pillW
        val h = pillH
        if (w <= 0 || h <= 0) return
        canvas.translate(offsetX(), 0f)
        val r = min(h / 2f, 32 * dp)
        canvas.drawRoundRect(0f, 0f, w, h, r, r, bg)
        val border = if (mode == Mode.ALERT) redLine else outline
        val inset = border.strokeWidth / 2
        canvas.drawRoundRect(inset, inset, w - inset, h - inset, r, r, border)
        if (contentAlpha <= 0.02f) return

        canvas.saveLayerAlpha(0f, 0f, w, h, (contentAlpha * 255).toInt())
        choiceRects.forEach { it.setEmpty() }
        when (mode) {
            Mode.ALERT -> alert?.let { drawAlert(canvas, it, w, h) }
            Mode.VOLUME -> drawLevel(canvas, ::speaker, "${volume * 100 / volumeMax.coerceAtLeast(1)}", volume, volumeMax, w, h)
            Mode.CHARGE -> drawLevel(canvas, ::bolt, "$battery", battery, 100, w, h)
            Mode.BLUETOOTH -> headset?.let { drawHeadset(canvas, it, w, h) }
            Mode.RECORD -> drawRecord(canvas, w, h)
            Mode.CALL -> live?.let { drawCard(canvas, it, w) }
            Mode.LIVE -> live?.let { if (expanded) drawCard(canvas, it, w) else drawLive(canvas, it, w, h) }
            Mode.MEDIA -> media?.let { if (expanded) drawPlayer(canvas, it, w, h) else drawMini(canvas, it, w, h) }
            Mode.UNLOCK -> drawUnlock(canvas, w, h)
            Mode.CONTROL -> drawControl(canvas, w, h)
            Mode.IDLE -> Unit
        }
        canvas.restore()
    }

    // ---------- media ----------

    private fun drawMini(c: Canvas, m: Media, w: Float, h: Float) {
        val s = h * 0.66f
        art(c, m.art, leftEar(w) - s / 2, (h - s) / 2, s, s * 0.3f)
        val ww = 20 * dp
        waveform(c, rightEar(w) - ww / 2, h / 2, ww, h * 0.46f, m.playing)
    }

    private fun drawPlayer(c: Canvas, m: Media, w: Float, h: Float) {
        val pad = 18 * dp
        val artSize = 54 * dp
        art(c, m.art, pad, pad, artSize, 12 * dp)
        val tx = pad + artSize + 12 * dp
        val avail = w - tx - pad - 34 * dp
        c.drawText(ellipsize(m.artist.ifEmpty { "Now playing" }, body, avail), tx, pad + 20 * dp, body)
        c.drawText(ellipsize(m.title.ifEmpty { "Audio" }, big, avail), tx, pad + 44 * dp, big)
        waveform(c, w - pad - 22 * dp, pad + 12 * dp, 22 * dp, 16 * dp, m.playing)

        // progress: elapsed · dotted red track with a white knob · remaining
        val py = pad + artSize + 22 * dp
        val left = Island.clock(m.position)
        val right = Island.remaining(m.position, m.duration)
        c.drawText(left, pad, py + 4 * dp, mono)
        val rw = mono.measureText(right)
        c.drawText(right, w - pad - rw, py + 4 * dp, mono)
        val x0 = pad + mono.measureText("00:00") + 8 * dp
        val x1 = w - pad - rw - 10 * dp
        val frac = if (m.duration > 0) (m.position.toFloat() / m.duration).coerceIn(0f, 1f) else 0f
        val knob = x0 + (x1 - x0) * frac
        var x = x0
        while (x <= x1) {
            c.drawCircle(x, py, 1.3f * dp, if (x <= knob) red else dim)
            x += 5 * dp
        }
        if (m.duration > 0) c.drawCircle(knob, py, 5 * dp, white)

        // controls: open app · prev · play/pause · next · volume
        val cy = h - pad - 20 * dp
        val slots = 5
        val step = (w - 2 * pad) / slots
        val rects = arrayOf(openRect, prevRect, playRect, nextRect, volRect)
        for (i in 0 until slots) {
            val cx = pad + step * (i + 0.5f)
            val rad = 21 * dp
            rects[i].set(cx - step / 2, cy - rad - 6 * dp, cx + step / 2, cy + rad + 6 * dp)
            c.drawCircle(cx, cy, rad, if (i == 2) white else chip)
            when (i) {
                0 -> { tmp.set(cx - 7 * dp, cy - 7 * dp, cx + 7 * dp, cy + 7 * dp); c.drawRoundRect(tmp, 3 * dp, 3 * dp, stroke); c.drawCircle(cx + 7 * dp, cy - 7 * dp, 3 * dp, red) }
                1 -> skip(c, cx, cy, forward = false)
                2 -> if (m.playing) {
                    c.drawRoundRect(cx - 6 * dp, cy - 8 * dp, cx - 2 * dp, cy + 8 * dp, dp, dp, bg)
                    c.drawRoundRect(cx + 2 * dp, cy - 8 * dp, cx + 6 * dp, cy + 8 * dp, dp, dp, bg)
                } else triangle(c, cx - 4 * dp, cy, 12 * dp, true, bg)
                3 -> skip(c, cx, cy, forward = true)
                4 -> speaker(c, cx - 2 * dp, cy, 8 * dp)
            }
        }
    }

    /** Dot-matrix equalizer: columns of red dots that bounce while playing. */
    private fun waveform(c: Canvas, x: Float, cy: Float, width: Float, height: Float, playing: Boolean) {
        val cols = 5
        val rows = 4
        val gap = width / (cols - 1)
        val rad = min(gap, height / rows) * 0.28f
        for (i in 0 until cols) {
            val lvl = if (playing) 1 + ((0.5f + 0.5f * sin(pulse * 12.566f + i * 1.7f)) * (rows - 1)).toInt() else 1
            for (j in 0 until rows) {
                val y = cy + height / 2 - j * (height / (rows - 1))
                c.drawCircle(x + i * gap, y, rad, if (j < lvl) red else dim)
            }
        }
    }

    private fun art(c: Canvas, bmp: Bitmap?, x: Float, y: Float, size: Float, radius: Float) {
        tmp.set(x, y, x + size, y + size)
        if (bmp == null) {
            c.drawRoundRect(tmp, radius, radius, chip)
            c.drawCircle(x + size / 2, y + size / 2, size * 0.12f, red)
            return
        }
        val shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = size / min(bmp.width, bmp.height)
        matrix.setScale(scale, scale)
        matrix.postTranslate(x - (bmp.width * scale - size) / 2, y - (bmp.height * scale - size) / 2)
        shader.setLocalMatrix(matrix)
        bitmapPaint.shader = shader
        c.drawRoundRect(tmp, radius, radius, bitmapPaint)
        bitmapPaint.shader = null
    }

    // ---------- alerts & status ----------

    private fun drawAlert(c: Canvas, a: Alert, w: Float, h: Float) {
        val pad = 14 * dp
        val s = h - pad * 2
        val avatar = a.avatar ?: a.appIcon
        if (avatar != null) art(c, avatar, pad, pad, s, s / 2) else { c.drawCircle(pad + s / 2, h / 2, s / 2, chip); c.drawCircle(pad + s / 2, h / 2, 5 * dp, red) }
        val tx = pad + s + 12 * dp
        val iconSize = 20 * dp
        val avail = w - tx - pad - iconSize - 10 * dp
        c.drawText(ellipsize(a.title, big, avail), tx, h / 2 - 2 * dp, big)
        c.drawText(ellipsize(a.text.ifEmpty { a.app }, body, avail), tx, h / 2 + 16 * dp, body)
        a.appIcon?.let { if (a.avatar != null) art(c, it, w - pad - iconSize - 4 * dp, (h - iconSize) / 2, iconSize, iconSize / 2) }
    }

    private fun drawLevel(c: Canvas, icon: (Canvas, Float, Float, Float) -> Unit, label: String, level: Int, max: Int, w: Float, h: Float) {
        icon(c, leftEar(w), h / 2, h * 0.24f)
        // Right ear: the number, with a thin ring that fills like the level (as in the video).
        val rx = rightEar(w)
        val rad = h * 0.3f
        tmp.set(rx - rad, h / 2 - rad, rx + rad, h / 2 + rad)
        stroke.alpha = 60; c.drawCircle(rx, h / 2, rad, stroke); stroke.alpha = 255
        c.drawArc(tmp, -90f, 360f * level / max.coerceAtLeast(1), false, stroke)
        c.drawText(label, rx - small.measureText(label) / 2, baseline(small, h / 2), small)
    }

    private fun drawHeadset(c: Canvas, hs: Headset, w: Float, h: Float) {
        val pad = 16 * dp
        val cx = pad + 22 * dp
        val cy = h / 2
        // two rings that grow and fade out, like a pairing ping
        for (k in 0 until 2) {
            val f = (pulse + k * 0.5f) % 1f
            redLine.alpha = ((1 - f) * 255).toInt()
            c.drawCircle(cx, cy, 14 * dp + f * 14 * dp, redLine)
        }
        redLine.alpha = 255
        headphones(c, cx, cy, 11 * dp)
        val tx = cx + 34 * dp
        val avail = w - tx - pad - 60 * dp
        c.drawText(ellipsize(hs.name, big, avail), tx, cy - 2 * dp, big)
        c.drawText("Connected", tx, cy + 16 * dp, small)
        if (hs.battery >= 0) {
            val bx = w - pad - 22 * dp
            stroke.alpha = 70
            c.drawCircle(bx, cy, 16 * dp, stroke)
            stroke.alpha = 255
            tmp.set(bx - 16 * dp, cy - 16 * dp, bx + 16 * dp, cy + 16 * dp)
            c.drawArc(tmp, -90f, 3.6f * hs.battery, false, stroke)
            val t = "${hs.battery}"
            c.drawText(t, bx - small.measureText(t) / 2, baseline(small, cy), small)
        }
    }

    private fun drawRecord(c: Canvas, w: Float, h: Float) {
        val lx = leftEar(w)
        val s = 0.75f + 0.25f * sin(pulse * 6.283f)
        red.alpha = 70; c.drawCircle(lx, h / 2, h * 0.3f * s, red); red.alpha = 255
        c.drawCircle(lx, h / 2, h * 0.15f, red)
        val secs = if (recordSince > 0) (System.currentTimeMillis() - recordSince) / 1000 else 0
        val t = String.format(java.util.Locale.ROOT, "%d:%02d", secs / 60, secs % 60)
        c.drawText(t, rightEar(w) - mono.measureText(t) / 2, baseline(mono, h / 2), mono)
    }

    // ---------- unlock & control ----------

    /** A green ring closes around a check while the padlock's shackle lifts. */
    private fun drawUnlock(c: Canvas, w: Float, h: Float) {
        val p = ((System.currentTimeMillis() - unlockSince) / 700f).coerceIn(0f, 1f)
        val lx = leftEar(w)
        val s = h * 0.2f
        val cy = h / 2 + s * 0.35f
        c.drawRoundRect(lx - s, cy - s * 0.2f, lx + s, cy + s * 1.1f, s * 0.25f, s * 0.25f, white)
        // shackle: lifts and swings open
        val lift = s * 0.55f * p
        tmp.set(lx - s * 0.65f, cy - s * 1.3f - lift, lx + s * 0.65f, cy + s * 0.1f - lift)
        c.save(); c.rotate(-25f * p, lx - s * 0.65f, cy - lift)
        c.drawArc(tmp, 180f, 180f, false, stroke)
        c.drawLine(tmp.left, tmp.centerY(), tmp.left, cy - lift * 0.4f, stroke)
        c.restore()
        val rx = rightEar(w)
        val rad = h * 0.3f
        tmp.set(rx - rad, h / 2 - rad, rx + rad, h / 2 + rad)
        val ring = Paint(stroke).apply { color = GREEN }
        c.drawArc(tmp, -90f, 360f * p, false, ring)
        if (p >= 1f) {
            path.reset()
            path.moveTo(rx - rad * 0.45f, h / 2)
            path.lineTo(rx - rad * 0.1f, h / 2 + rad * 0.35f)
            path.lineTo(rx + rad * 0.5f, h / 2 - rad * 0.35f)
            c.drawPath(path, ring)
        }
    }

    private fun arcGeometry(w: Float, h: Float) = Triple(w / 2, h * 0.6f, min(w, h) * 0.34f)

    private fun controlTouch(e: MotionEvent, x: Float, y: Float) {
        val l = listener ?: return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val t = tabRects.indexOfFirst { it.contains(x, y) }
                dragging = t < 0
                if (t >= 0) l.onControlTarget(t) else controlAt(x, y)
            }
            MotionEvent.ACTION_MOVE -> if (dragging) controlAt(x, y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
    }

    private fun controlAt(x: Float, y: Float) {
        val (cx, cy, _) = arcGeometry(pillW, pillH)
        listener?.onControl(Island.arcValue(x - cx, y - cy, ARC_START, ARC_SWEEP))
    }

    /**
     * The long-press card from the video, done the Nothing way: a dot-matrix arc you drag with
     * your thumb, red fill, the icon riding on the knob, and a switch between brightness and volume.
     */
    private fun drawControl(c: Canvas, w: Float, h: Float) {
        // tabs: sun | speaker
        val ty = 30 * dp
        val tr = 16 * dp
        for (i in 0..1) {
            val tx = w / 2 + (i * 2 - 1) * 24 * dp
            tabRects[i].set(tx - tr - 4 * dp, ty - tr - 4 * dp, tx + tr + 4 * dp, ty + tr + 4 * dp)
            c.drawCircle(tx, ty, tr, if (i == controlTarget) white else chip)
            val ip = if (i == controlTarget) Color.BLACK else Color.WHITE
            if (i == 0) sun(c, tx, ty, tr * 0.42f, ip) else { stroke.color = ip; white.color = ip; speaker(c, tx, ty, tr * 0.42f); stroke.color = Color.WHITE; white.color = Color.WHITE }
        }
        val (cx, cy, rad) = arcGeometry(w, h)
        // dot-matrix track
        val dots = 33
        for (k in 0 until dots) {
            val a = Math.toRadians((ARC_START + ARC_SWEEP * k / (dots - 1)).toDouble())
            val on = k.toFloat() / (dots - 1) <= control
            c.drawCircle(cx + rad * cos(a).toFloat(), cy + rad * sin(a).toFloat(), 2.2f * dp, if (on) red else dim)
        }
        tmp.set(cx - rad, cy - rad, cx + rad, cy + rad)
        val fill = Paint(redLine).apply { strokeWidth = 4 * dp; strokeCap = Paint.Cap.ROUND; alpha = 110 }
        c.drawArc(tmp, ARC_START, ARC_SWEEP * control, false, fill)
        // knob with the icon
        val ka = Math.toRadians((ARC_START + ARC_SWEEP * control).toDouble())
        val kx = cx + rad * cos(ka).toFloat()
        val ky = cy + rad * sin(ka).toFloat()
        c.drawCircle(kx, ky, 13 * dp, red)
        if (controlTarget == 0) sun(c, kx, ky, 5 * dp, Color.WHITE) else speaker(c, kx, ky, 5 * dp)
        // value
        val pct = "${(control * 100).roundToInt()}"
        val num = Paint(big).apply { textSize = 34 * dm.scaledDensity; typeface = Typeface.MONOSPACE; isFakeBoldText = true }
        c.drawText(pct, cx - num.measureText(pct) / 2, baseline(num, cy - 4 * dp), num)
        val label = when {
            controlTarget == 1 -> "VOLUME"
            brightnessAllowed -> "BRIGHTNESS"
            else -> "TAP ☀ TO ALLOW"
        }
        c.drawText(label, cx - small.measureText(label) / 2, cy + 22 * dp, small)
    }

    private fun sun(c: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val p = Paint(stroke).apply { this.color = color; strokeWidth = 1.6f * dp }
        c.drawCircle(x, y, r * 0.55f, p)
        for (k in 0 until 8) {
            val a = Math.toRadians(k * 45.0)
            val cs = cos(a).toFloat(); val sn = sin(a).toFloat()
            c.drawLine(x + cs * r * 0.95f, y + sn * r * 0.95f, x + cs * r * 1.4f, y + sn * r * 1.4f, p)
        }
    }

    // ---------- calls & clock ----------

    private fun time(l: Live) =
        if (l.base > 0) Island.liveTime(l.base, l.countDown, System.currentTimeMillis()) else l.fixed

    private fun drawLive(c: Canvas, l: Live, w: Float, h: Float) {
        icon(c, l.isCall, leftEar(w), h / 2, h * 0.26f)
        val t = time(l)
        mono.color = if (l.isCall) GREEN else Color.WHITE
        c.drawText(t, rightEar(w) - mono.measureText(t) / 2, baseline(mono, h / 2), mono)
        mono.color = Color.WHITE
    }

    /** Ringing call or alarm, and the opened timer or call: who, how long, and its buttons. */
    private fun drawCard(c: Canvas, l: Live, w: Float) {
        val pad = 14 * dp
        val s = 46 * dp
        val avatar = l.avatar
        if (avatar != null) art(c, avatar, pad, pad, s, s / 2) else {
            c.drawCircle(pad + s / 2, pad + s / 2, s / 2, chip)
            icon(c, l.isCall, pad + s / 2, pad + s / 2, 11 * dp)
        }
        val tx = pad + s + 12 * dp
        val t = time(l)
        val tw = if (t.isEmpty()) 0f else big.measureText(t) + 8 * dp
        val avail = w - tx - pad - tw
        c.drawText(ellipsize(l.title, big, avail), tx, pad + 20 * dp, big)
        c.drawText(ellipsize(l.text, body, avail), tx, pad + 39 * dp, body)
        if (t.isNotEmpty()) c.drawText(t, w - pad - big.measureText(t), pad + 29 * dp, big)

        val n = min(l.choices.size, choiceRects.size)
        if (n == 0) return
        val gap = 8 * dp
        val bw = (w - 2 * pad - gap * (n - 1)) / n
        val top = pad + s + 12 * dp
        for (i in 0 until n) {
            val choice = l.choices[i]
            val r = choiceRects[i]
            r.set(pad + i * (bw + gap), top, pad + i * (bw + gap) + bw, top + 40 * dp)
            chip.color = when (choice.tone) { 1 -> GREEN; -1 -> RED; else -> CHIP }
            c.drawRoundRect(r, 20 * dp, 20 * dp, chip)
            val label = ellipsize(choice.label, body, bw - 12 * dp)
            body.color = Color.WHITE
            c.drawText(label, r.centerX() - body.measureText(label) / 2, baseline(body, r.centerY()), body)
            body.color = 0xCCFFFFFF.toInt()
        }
        chip.color = CHIP
    }

    /** Green handset for calls, red clock face for timers and alarms. */
    private fun icon(c: Canvas, call: Boolean, x: Float, y: Float, s: Float) {
        if (call) {
            stroke.color = GREEN
            stroke.strokeWidth = s * 0.45f
            tmp.set(x - s * 0.3f, y - s * 1.3f, x + s * 1.3f, y + s * 0.3f)
            c.drawArc(tmp, 90f, 90f, false, stroke)
        } else {
            stroke.color = RED
            c.drawCircle(x, y, s, stroke)
            c.drawLine(x, y, x, y - s * 0.6f, stroke)
            c.drawLine(x, y, x + s * 0.45f, y, stroke)
        }
        stroke.color = Color.WHITE
        stroke.strokeWidth = 2 * dp
    }

    // ---------- icons ----------

    private fun skip(c: Canvas, x: Float, y: Float, forward: Boolean) {
        val s = 8 * dp
        val dir = if (forward) 1 else -1
        triangle(c, x - dir * s * 0.6f, y, s, forward, white)
        val bx = x + dir * s * 0.6f
        c.drawRect(min(bx, bx + dir * 2.5f * dp), y - s * 0.7f, max(bx, bx + dir * 2.5f * dp), y + s * 0.7f, white)
    }

    private fun triangle(c: Canvas, x: Float, y: Float, s: Float, forward: Boolean, paint: Paint) {
        val dir = if (forward) 1 else -1
        path.reset()
        path.moveTo(x, y - s * 0.7f)
        path.lineTo(x + dir * s, y)
        path.lineTo(x, y + s * 0.7f)
        path.close()
        c.drawPath(path, paint)
    }

    private fun speaker(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x - s, y - s * 0.35f)
        path.lineTo(x - s * 0.45f, y - s * 0.35f)
        path.lineTo(x + s * 0.2f, y - s)
        path.lineTo(x + s * 0.2f, y + s)
        path.lineTo(x - s * 0.45f, y + s * 0.35f)
        path.lineTo(x - s, y + s * 0.35f)
        path.close()
        c.drawPath(path, white)
        tmp.set(x, y - s * 0.7f, x + s * 1.1f, y + s * 0.7f)
        c.drawArc(tmp, -50f, 100f, false, stroke)
    }

    private fun bolt(c: Canvas, x: Float, y: Float, s: Float) {
        path.reset()
        path.moveTo(x + s * 0.2f, y - s)
        path.lineTo(x - s * 0.5f, y + s * 0.15f)
        path.lineTo(x, y + s * 0.15f)
        path.lineTo(x - s * 0.2f, y + s)
        path.lineTo(x + s * 0.5f, y - s * 0.15f)
        path.lineTo(x, y - s * 0.15f)
        path.close()
        c.drawPath(path, red)
    }

    private fun headphones(c: Canvas, x: Float, y: Float, s: Float) {
        tmp.set(x - s, y - s, x + s, y + s)
        c.drawArc(tmp, 180f, 180f, false, stroke)
        c.drawRoundRect(x - s - 2 * dp, y - 1 * dp, x - s + 4 * dp, y + s * 0.9f, 2 * dp, 2 * dp, white)
        c.drawRoundRect(x + s - 4 * dp, y - 1 * dp, x + s + 2 * dp, y + s * 0.9f, 2 * dp, 2 * dp, white)
    }

    /** Centres of the two "ears" left and right of the camera in a compact pill. */
    private fun ear(w: Float) = ((w - cameraWidth) / 2).coerceAtLeast(pillH)
    private fun leftEar(w: Float) = ear(w) / 2 + 3 * dp
    private fun rightEar(w: Float) = w - ear(w) / 2 - 3 * dp

    private fun ellipsize(s: String, p: TextPaint, avail: Float): String =
        TextUtils.ellipsize(s, p, avail.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()

    private fun baseline(p: Paint, centerY: Float) = centerY - (p.descent() + p.ascent()) / 2

    companion object {
        const val RED = 0xFFD71921.toInt()
        const val GREEN = 0xFF30D158.toInt()
        private const val ARC_START = 150f
        private const val ARC_SWEEP = 240f
        private const val CHIP = 0xFF1C1C1C.toInt()
    }
}
