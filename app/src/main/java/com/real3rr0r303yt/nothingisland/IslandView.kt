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
        /** Long-press card: tap in the middle switches the flashlight on or off. */
        fun onControlToggle()
        /** A swipe down on the compact pill or beside a card: opens quick settings. */
        fun onPullDown()
        /** Tap on the small bubble: its state takes the big pill. */
        fun onSecond()
        /** A tap anywhere outside the island (home screen, an app). */
        fun onOutside()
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
    /** Long-press card: flashlight strength 0..1 on the arc, and whether the phone has a flash at all. */
    var control = 0f
    var hasTorch = true
    /** Beam width 0 (focused) .. 1 (wide). Android cannot steer the real beam, so this is the picture only. */
    var beam = 0.5f
    /** When the phone was unlocked, for the unlock ring. */
    var unlockSince = 0L
    /** Face ID square only for phones unlocked by face; fingerprint phones keep the padlock. */
    var faceUnlock = false
    /** AudioManager ringer mode for the ring / silent flash. */
    var ringer = 2
    var focus = false
    var micSince = 0L
    /** The second lasting state, shown as a bubble right of the pill; [split] 0..1 animates it out. */
    var second: Mode? = null
    var split = 0f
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

    /** Our own, shorter hold: Android's long press waits 400 ms or more (longer with a slow touch-and-hold setting). */
    private val press = Runnable {
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        val cancel = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        gestures.onTouchEvent(cancel) // the rest of this touch is no tap
        cancel.recycle()
        listener?.onLongPress()
    }
    private var pressX = 0f
    private var pressY = 0f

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

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
            val l = listener ?: return false
            if (abs(vx) > abs(vy) && mode == Mode.MEDIA) {
                if (vx < 0) l.onNext() else l.onPrev()
            } else if (vy < 0) {
                l.onSwipeUp()
            }
            return true
        }
    }).apply { setIsLongpressEnabled(false) }

    private fun text(sp: Float, bold: Boolean, color: Int, face: Typeface) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
        typeface = Typeface.create(face, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    private fun offsetX() = (width - pillW) / 2
    private fun gap() = 6 * dp
    private var bubbleDown = false
    private var outsideDownY = -1f
    private var pillDownY = -1f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) { listener?.onOutside(); return true }
        val ox = offsetX()
        if (mode == Mode.CONTROL) { controlTouch(event, event.x - ox, event.y); return true }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            val bx = ox + pillW + gap()
            bubbleDown = second != null && split > 0.9f && event.x >= bx && event.x <= bx + pillH && event.y <= pillH
        }
        if (bubbleDown) {
            if (event.actionMasked == MotionEvent.ACTION_UP) { bubbleDown = false; listener?.onSecond() }
            return true
        }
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
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pressX = event.x; pressY = event.y; removeCallbacks(press); postDelayed(press, HOLD_MS) }
            MotionEvent.ACTION_MOVE -> if (kotlin.math.hypot(event.x - pressX, event.y - pressY) > 10 * dp) removeCallbacks(press)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(press)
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
        second?.let { if (split > 0f) drawBubble(canvas, it, w, h) }
        if (mode == Mode.ALERT) drawGlass(canvas, w, h, r) else {
            canvas.drawRoundRect(0f, 0f, w, h, r, r, bg)
            val inset = outline.strokeWidth / 2
            canvas.drawRoundRect(inset, inset, w - inset, h - inset, r, r, outline)
        }
        if (contentAlpha <= 0.02f) return

        canvas.saveLayerAlpha(0f, 0f, w, h, (contentAlpha * 255).toInt())
        choiceRects.forEach { it.setEmpty() }
        when (mode) {
            Mode.ALERT -> alert?.let { drawAlert(canvas, it, w, h) }
            Mode.VOLUME -> drawLevel(canvas, ::speaker, "${volume * 100 / volumeMax.coerceAtLeast(1)}", volume, volumeMax, w, h)
            Mode.CHARGE -> drawLevel(canvas, ::bolt, "$battery", battery, 100, w, h)
            Mode.BLUETOOTH -> headset?.let { drawHeadset(canvas, it, w, h) }
            Mode.RECORD -> drawRecord(canvas, w, h)
            Mode.MIC -> drawMic(canvas, w, h)
            Mode.RINGER -> drawRinger(canvas, w, h)
            Mode.FOCUS -> drawFocus(canvas, w, h)
            Mode.BATTERY -> drawLowBattery(canvas, w, h)
            Mode.CALL -> live?.let { drawCard(canvas, it, w) }
            Mode.LIVE -> live?.let { if (expanded) drawCard(canvas, it, w) else drawLive(canvas, it, w, h) }
            Mode.MEDIA -> media?.let { if (expanded) drawPlayer(canvas, it, w, h) else drawMini(canvas, it, w, h) }
            Mode.UNLOCK -> if (faceUnlock) drawFace(canvas, w, h) else drawPadlock(canvas, w, h)
            Mode.CONTROL -> drawControl(canvas, w, h)
            Mode.TORCH -> drawLevel(canvas, ::torch, if (control >= 0.04f) "${(control * 100).roundToInt()}" else "", (control * 100).roundToInt(), 100, w, h)
            Mode.IDLE -> Unit
        }
        canvas.restore()
    }

    // ---------- media ----------

    /** Like the iPhone: cover on the left, a waveform in the cover's own colour on the right. */
    private fun drawMini(c: Canvas, m: Media, w: Float, h: Float) {
        val s = h * 0.66f
        art(c, m.art, leftEar(w) - s / 2, (h - s) / 2, s, s * 0.28f)
        val ww = 20 * dp
        waveform(c, rightEar(w) - ww / 2, h / 2, ww, h * 0.5f, m.playing, accent(m.art))
    }

    private fun drawPlayer(c: Canvas, m: Media, w: Float, h: Float) {
        val pad = 18 * dp
        val artSize = 58 * dp
        val tint = accent(m.art)
        art(c, m.art, pad, pad, artSize, 14 * dp)
        val tx = pad + artSize + 12 * dp
        val avail = w - tx - pad - 34 * dp
        c.drawText(ellipsize(m.title.ifEmpty { "Audio" }, big, avail), tx, pad + 24 * dp, big)
        c.drawText(ellipsize(m.artist.ifEmpty { "Now playing" }, body, avail), tx, pad + 44 * dp, body)
        waveform(c, w - pad - 22 * dp, pad + 16 * dp, 22 * dp, 20 * dp, m.playing, tint)

        // progress: a thin solid bar, elapsed below left, time left below right
        val py = pad + artSize + 20 * dp
        val frac = if (m.duration > 0) (m.position.toFloat() / m.duration).coerceIn(0f, 1f) else 0f
        val x0 = pad
        val x1 = w - pad
        tmp.set(x0, py - 2.5f * dp, x1, py + 2.5f * dp)
        c.drawRoundRect(tmp, 3 * dp, 3 * dp, dim)
        tmp.set(x0, py - 2.5f * dp, x0 + (x1 - x0) * frac, py + 2.5f * dp)
        c.drawRoundRect(tmp, 3 * dp, 3 * dp, white)
        val left = Island.clock(m.position)
        val right = Island.remaining(m.position, m.duration)
        c.drawText(left, x0, py + 18 * dp, small)
        c.drawText(right, x1 - small.measureText(right), py + 18 * dp, small)

        // controls: plain glyphs like the iPhone; open app and volume small at the edges
        val cy = h - pad - 16 * dp
        val slots = 5
        val step = (w - 2 * pad) / slots
        val rects = arrayOf(openRect, prevRect, playRect, nextRect, volRect)
        for (i in 0 until slots) {
            val cx = pad + step * (i + 0.5f)
            rects[i].set(cx - step / 2, cy - 26 * dp, cx + step / 2, cy + 26 * dp)
            when (i) {
                0 -> { tmp.set(cx - 7 * dp, cy - 7 * dp, cx + 7 * dp, cy + 7 * dp); stroke.alpha = 150; c.drawRoundRect(tmp, 3 * dp, 3 * dp, stroke); stroke.alpha = 255; c.drawCircle(cx + 7 * dp, cy - 7 * dp, 3 * dp, red) }
                1 -> skip(c, cx, cy, forward = false)
                2 -> if (m.playing) {
                    c.drawRoundRect(cx - 9 * dp, cy - 12 * dp, cx - 3 * dp, cy + 12 * dp, 2 * dp, 2 * dp, white)
                    c.drawRoundRect(cx + 3 * dp, cy - 12 * dp, cx + 9 * dp, cy + 12 * dp, 2 * dp, 2 * dp, white)
                } else triangle(c, cx - 7 * dp, cy, 20 * dp, true, white)
                3 -> skip(c, cx, cy, forward = true)
                4 -> { white.alpha = 150; stroke.alpha = 150; speaker(c, cx - 2 * dp, cy, 8 * dp); white.alpha = 255; stroke.alpha = 255 }
            }
        }
    }

    /** iPhone-style waveform: rounded bars in [color] that sway while playing. */
    private fun waveform(c: Canvas, x: Float, cy: Float, width: Float, height: Float, playing: Boolean, color: Int) {
        val bars = 6
        val gap = width / (bars - 1)
        val bw = gap * 0.55f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        for (i in 0 until bars) {
            val f = if (playing) 0.25f + 0.75f * (0.5f + 0.5f * sin(pulse * 12.566f * (1 + i % 3 * 0.35f) + i * 1.3f)) else 0.18f
            val bh = (height * f).coerceAtLeast(bw)
            val bx = x + i * gap
            c.drawRoundRect(bx - bw / 2, cy - bh / 2, bx + bw / 2, cy + bh / 2, bw / 2, bw / 2, paint)
        }
    }

    private var accentFor: Bitmap? = null
    private var accentColor = RED

    /** The cover's most colourful bright tone, so the waveform matches the song. */
    private fun accent(bmp: Bitmap?): Int {
        if (bmp == null) return RED
        if (bmp === accentFor) return accentColor
        accentFor = bmp
        accentColor = runCatching {
            val small = Bitmap.createScaledBitmap(bmp, 16, 16, true)
            val hsv = FloatArray(3)
            var best = RED
            var score = -1f
            for (y in 0 until 16) for (x in 0 until 16) {
                val px = small.getPixel(x, y)
                Color.colorToHSV(px, hsv)
                val sc = hsv[1] * hsv[2]
                if (hsv[2] > 0.35f && sc > score) { score = sc; best = px }
            }
            if (small !== bmp) small.recycle()
            // too grey: fall back to white, like the iPhone does for black & white covers
            if (score < 0.12f) Color.WHITE else {
                Color.colorToHSV(best, hsv); hsv[2] = hsv[2].coerceAtLeast(0.8f); Color.HSVToColor(hsv)
            }
        }.getOrDefault(RED)
        return accentColor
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

    private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassShine = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * dp }
    private var glassW = 0f
    private var glassH = 0f

    /** Liquid glass: see-through tint, a soft top sheen and a rim lit top-left and bottom-right. */
    private fun drawGlass(c: Canvas, w: Float, h: Float, r: Float) {
        if (w != glassW || h != glassH) {
            glassW = w; glassH = h
            glassFill.shader = android.graphics.LinearGradient(0f, 0f, 0f, h,
                0x8C2A2A30.toInt(), 0xA6101014.toInt(), Shader.TileMode.CLAMP)
            glassShine.shader = android.graphics.LinearGradient(0f, 0f, 0f, h * 0.55f,
                0x30FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP)
            glassRim.shader = android.graphics.LinearGradient(0f, 0f, w, h,
                intArrayOf(0xE6FFFFFF.toInt(), 0x30FFFFFF, 0x14FFFFFF, 0x99FFFFFF.toInt()),
                floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRoundRect(0f, 0f, w, h, r, r, glassFill)
        c.drawRoundRect(0f, 0f, w, h, r, r, glassShine)
        val i = glassRim.strokeWidth / 2
        c.drawRoundRect(i, i, w - i, h - i, r - i, r - i, glassRim)
    }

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

    /** Voice memo, like the iPhone: a red waveform left, the time and a stop ring right. */
    private fun drawMic(c: Canvas, w: Float, h: Float) {
        val ww = ear(w) * 0.62f
        waveform(c, leftEar(w) - ww / 2, h / 2, ww, h * 0.5f, true, RED)
        val sr = h * 0.27f
        val sx = w - h / 2
        redLine.alpha = 255; c.drawCircle(sx, h / 2, sr, redLine)
        val q = sr * 0.42f
        c.drawRoundRect(sx - q, h / 2 - q, sx + q, h / 2 + q, q * 0.3f, q * 0.3f, red)
        val secs = if (micSince > 0) (System.currentTimeMillis() - micSince) / 1000 else 0
        val t = String.format(java.util.Locale.ROOT, "%02d:%02d", secs / 60, secs % 60)
        mono.color = RED
        c.drawText(t, sx - sr - 6 * dp - mono.measureText(t), baseline(mono, h / 2), mono)
        mono.color = Color.WHITE
    }

    /** Ring / silent switch, like the iPhone: a bell left, the word right; silent is red with a slash. */
    private fun drawRinger(c: Canvas, w: Float, h: Float) {
        val silent = ringer == 0
        val vibrate = ringer == 1
        val tint = if (silent) red else white
        val x = leftEar(w)
        val s = h * 0.22f
        if (vibrate) {
            stroke.alpha = 255
            c.drawRoundRect(x - s * 0.5f, h / 2 - s, x + s * 0.5f, h / 2 + s, s * 0.2f, s * 0.2f, stroke)
            for (k in intArrayOf(-1, 1)) {
                c.drawLine(x + k * s * 0.95f, h / 2 - s * 0.5f, x + k * s * 0.95f, h / 2 + s * 0.5f, stroke)
                c.drawLine(x + k * s * 1.35f, h / 2 - s * 0.3f, x + k * s * 1.35f, h / 2 + s * 0.3f, stroke)
            }
        } else {
            val ring = if (silent) 0f else 12f * sin(pulse * 37.7f) * (1f - pulse).coerceAtLeast(0f)
            c.save(); c.rotate(ring, x, h / 2 - s)
            c.drawRoundRect(x - s * 0.72f, h / 2 - s, x + s * 0.72f, h / 2 + s * 0.6f, s * 0.72f, s * 0.72f, tint)
            c.drawRoundRect(x - s, h / 2 + s * 0.38f, x + s, h / 2 + s * 0.66f, s * 0.14f, s * 0.14f, tint)
            c.drawCircle(x, h / 2 + s * 0.88f, s * 0.2f, tint)
            c.restore()
            if (silent) {
                val cut = Paint(stroke).apply { color = Color.BLACK; strokeWidth = 5 * dp }
                c.drawLine(x - s * 1.05f, h / 2 - s * 1.05f, x + s * 1.05f, h / 2 + s * 1.05f, cut)
                val line = Paint(stroke).apply { color = RED }
                c.drawLine(x - s * 1.05f, h / 2 - s * 1.05f, x + s * 1.05f, h / 2 + s * 1.05f, line)
            }
        }
        val word = when { silent -> "Silent"; vibrate -> "Vibrate"; else -> "Ring" }
        big.color = if (silent) RED else Color.WHITE
        c.drawText(word, w - h / 2 - big.measureText(word), baseline(big, h / 2), big)
        big.color = Color.WHITE
    }

    /** Do Not Disturb switched, as on iOS: a purple moon left, "On" / "Off" right. */
    private fun drawFocus(c: Canvas, w: Float, h: Float) {
        val x = leftEar(w)
        val s = h * 0.24f
        val moon = Paint(red).apply { color = if (focus) PURPLE else 0xFF8E8E93.toInt() }
        c.drawCircle(x, h / 2, s, moon)
        c.drawCircle(x + s * 0.55f, h / 2 - s * 0.45f, s * 0.82f, Paint(red).apply { color = Color.BLACK })
        val word = if (focus) "On" else "Off"
        big.color = if (focus) PURPLE else 0xFF8E8E93.toInt()
        c.drawText(word, w - h / 2 - big.measureText(word), baseline(big, h / 2), big)
        big.color = Color.WHITE
    }

    /** Low battery warning, as on iOS: a red battery left, the percentage right. */
    private fun drawLowBattery(c: Canvas, w: Float, h: Float) {
        val x = leftEar(w)
        val bw = h * 0.62f
        val bh = h * 0.32f
        val line = Paint(stroke).apply { color = 0x99FFFFFF.toInt() }
        tmp.set(x - bw / 2, h / 2 - bh / 2, x + bw / 2, h / 2 + bh / 2)
        c.drawRoundRect(tmp, bh * 0.28f, bh * 0.28f, line)
        c.drawRect(x + bw / 2 + 2 * dp, h / 2 - bh * 0.2f, x + bw / 2 + 4 * dp, h / 2 + bh * 0.2f, Paint(red).apply { color = 0x99FFFFFF.toInt() })
        val pad = 3 * dp
        val fill = (bw - 2 * pad) * battery.coerceIn(3, 100) / 100f
        c.drawRoundRect(x - bw / 2 + pad, h / 2 - bh / 2 + pad, x - bw / 2 + pad + fill, h / 2 + bh / 2 - pad, 2 * dp, 2 * dp, red)
        val word = "$battery%"
        big.color = RED
        c.drawText(word, w - h / 2 - big.measureText(word), baseline(big, h / 2), big)
        big.color = Color.WHITE
    }

    /**
     * The bubble of a second state. It pulls out of the pill's right end like a drop of liquid:
     * a neck joins both while [split] is small, then snaps and the bubble settles beside the pill.
     */
    private fun drawBubble(c: Canvas, m: Mode, w: Float, h: Float) {
        val t = split.coerceIn(0f, 1f)
        val r = h / 2
        val cx = (w - r) + (gap() + 2 * r) * t
        val cy = h / 2
        if (t < 0.75f) {
            val neck = h * (0.75f - t) / 0.75f * 0.8f
            c.drawRect(w - r, cy - neck / 2, cx, cy + neck / 2, bg)
        }
        val br = r * (0.6f + 0.4f * t)
        c.drawCircle(cx, cy, br, bg)
        outline.alpha = (t * 46).toInt(); c.drawCircle(cx, cy, br - outline.strokeWidth / 2, outline); outline.alpha = 46
        if (t < 0.6f) return
        val a = ((t - 0.6f) / 0.4f * 255).toInt()
        c.saveLayerAlpha(cx - r, 0f, cx + r, h, a)
        val s = h * 0.24f
        when (m) {
            Mode.MEDIA -> media?.let { val q = h * 0.56f; art(c, it.art, cx - q / 2, cy - q / 2, q, q / 2) }
            Mode.TORCH -> torch(c, cx, cy, s)
            Mode.LIVE -> {
                val orange = Paint(stroke).apply { color = 0xFFFF9F0A.toInt() }
                c.drawCircle(cx, cy, s, orange)
                c.drawLine(cx, cy, cx, cy - s * 0.65f, orange)
                c.drawLine(cx, cy, cx + s * 0.45f, cy, orange)
            }
            Mode.MIC -> waveform(c, cx - s, cy, s * 2, h * 0.42f, true, RED)
            Mode.RECORD -> c.drawCircle(cx, cy, h * 0.15f, red)
            else -> Unit
        }
        c.restore()
    }

    // ---------- unlock & control ----------

    // Reused every frame: no allocations while the unlock animates.
    private val ringPaint = Paint(stroke).apply { color = GREEN }
    private val glyphPaint = Paint(stroke).apply { strokeWidth = 3 * dp }
    private val measure = android.graphics.PathMeasure()
    private val part = Path()

    private fun seg(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
    private fun easeOut(t: Float) = 1 - (1 - t) * (1 - t) * (1 - t)
    private fun easeInOut(t: Float) = if (t < 0.5f) 4 * t * t * t else 1 - (2 - 2 * t).let { it * it * it } / 2
    /** Ends a little past 1 and settles back: the soft spring Apple uses. */
    private fun spring(t: Float): Float { val u = t - 1; return 1 + 2.70158f * u * u * u + 1.70158f * u * u }
    private fun mix(a: Int, b: Int, f: Float) = Color.argb(
        255,
        (Color.red(a) + (Color.red(b) - Color.red(a)) * f).toInt(),
        (Color.green(a) + (Color.green(b) - Color.green(a)) * f).toInt(),
        (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f).toInt(),
    )

    /** Draws the first [k] (0..1) of the current [path]. */
    private fun drawPart(c: Canvas, k: Float, paint: Paint) {
        if (k <= 0f) return
        measure.setPath(path, false)
        part.reset()
        measure.getSegment(0f, measure.length * k, part, true)
        c.drawPath(part, paint)
    }

    /** Milliseconds since unlock, minus the moment the morph keeps the content faded out. */
    private fun unlockMs() = (System.currentTimeMillis() - unlockSince - 120).toFloat()

    /** The padlock pops in, its shackle springs open, then a green ring closes around a check. */
    private fun drawPadlock(c: Canvas, w: Float, h: Float) {
        val t = unlockMs()
        val pop = spring(seg(t, 0f, 380f))
        val open = spring(seg(t, 120f, 620f))
        val ring = easeInOut(seg(t, 60f, 700f))
        val check = easeOut(seg(t, 620f, 920f))
        val lx = leftEar(w)
        val s = h * 0.2f * (0.55f + 0.45f * pop)
        val cy = h / 2 + s * 0.35f
        c.drawRoundRect(lx - s, cy - s * 0.2f, lx + s, cy + s * 1.1f, s * 0.25f, s * 0.25f, white)
        // shackle: lifts and swings open
        val lift = s * 0.55f * open
        tmp.set(lx - s * 0.65f, cy - s * 1.3f - lift, lx + s * 0.65f, cy + s * 0.1f - lift)
        c.save(); c.rotate(-25f * open, lx - s * 0.65f, cy - lift)
        c.drawArc(tmp, 180f, 180f, false, stroke)
        c.drawLine(tmp.left, tmp.centerY(), tmp.left, cy - lift * 0.4f, stroke)
        c.restore()
        val rx = rightEar(w)
        val rad = h * 0.3f * (0.85f + 0.15f * spring(seg(t, 560f, 900f)))
        tmp.set(rx - rad, h / 2 - rad, rx + rad, h / 2 + rad)
        ringPaint.alpha = (seg(t, 0f, 160f) * 255).toInt()
        c.drawArc(tmp, -90f, 360f * ring, false, ringPaint)
        ringPaint.alpha = 255
        path.reset()
        path.moveTo(rx - rad * 0.45f, h / 2)
        path.lineTo(rx - rad * 0.1f, h / 2 + rad * 0.35f)
        path.lineTo(rx + rad * 0.5f, h / 2 - rad * 0.35f)
        drawPart(c, check, ringPaint)
    }

    /**
     * Face ID, like the iPhone: the brackets pop in and breathe while the face is "looked at",
     * then everything blends to green, the face melts away and a check draws itself in.
     */
    private fun drawFace(c: Canvas, w: Float, h: Float) {
        val t = unlockMs()
        val appear = spring(seg(t, 0f, 420f))
        val breathe = sin(seg(t, 80f, 620f) * Math.PI.toFloat()) * 0.06f
        val green = easeInOut(seg(t, 560f, 800f))
        val settle = spring(seg(t, 560f, 960f))
        val faceLeft = 1 - easeOut(seg(t, 560f, 760f))
        val check = easeOut(seg(t, 660f, 980f))
        val cx = w / 2
        val cy = h / 2
        val half = min(w, h) * 0.26f * (0.7f + 0.3f * appear) * (1 + breathe) * (1 - 0.08f * settle)
        val arm = half * 0.42f
        val bend = arm * 0.5f
        glyphPaint.color = mix(Color.WHITE, GREEN, green)
        glyphPaint.alpha = (seg(t, 0f, 140f) * 255).toInt()
        // four rounded corner brackets
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
            val x = cx + sx * half
            val y = cy + sy * half
            path.reset()
            path.moveTo(x - sx * arm, y)
            path.lineTo(x - sx * bend, y)
            path.quadTo(x, y, x, y - sy * bend)
            path.lineTo(x, y - sy * arm)
            c.drawPath(path, glyphPaint)
        }
        if (faceLeft > 0f) {
            val f = half * (0.8f + 0.2f * faceLeft)
            glyphPaint.alpha = (faceLeft * glyphPaint.alpha).toInt()
            c.drawLine(cx - f * 0.38f, cy - f * 0.3f, cx - f * 0.38f, cy - f * 0.1f, glyphPaint)
            c.drawLine(cx + f * 0.38f, cy - f * 0.3f, cx + f * 0.38f, cy - f * 0.1f, glyphPaint)
            c.drawLine(cx, cy - f * 0.3f, cx, cy + f * 0.12f, glyphPaint)
            c.drawLine(cx, cy + f * 0.12f, cx - f * 0.1f, cy + f * 0.12f, glyphPaint)
            tmp.set(cx - f * 0.42f, cy - f * 0.05f, cx + f * 0.42f, cy + f * 0.5f)
            c.drawArc(tmp, 30f, 120f, false, glyphPaint)
        }
        glyphPaint.alpha = 255
        path.reset()
        path.moveTo(cx - half * 0.45f, cy + half * 0.02f)
        path.lineTo(cx - half * 0.1f, cy + half * 0.36f)
        path.lineTo(cx + half * 0.5f, cy - half * 0.32f)
        drawPart(c, check, glyphPaint)
    }

    private var downX = 0f
    private var downY = 0f
    private var downLevel = 0f
    private var downBeam = 0f
    /** The long press that opened the card is still down; its rest must not count as a tap or drag. */
    private var cardDown = false

    /** Like the iPhone flashlight: up/down sets the strength, left/right the beam, a tap switches it. */
    private fun controlTouch(e: MotionEvent, x: Float, y: Float) {
        val l = listener ?: return
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = x; downY = y; downLevel = control; downBeam = beam; dragging = false; cardDown = true }
            MotionEvent.ACTION_CANCEL -> cardDown = false
        }
        if (!cardDown) return
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && kotlin.math.hypot(x - downX, y - downY) > 8 * dp) dragging = true
                if (dragging) {
                    beam = (downBeam + (x - downX) / (pillW * 0.7f)).coerceIn(0f, 1f)
                    l.onControl((downLevel - (y - downY) / (pillH * 0.8f)).coerceIn(0f, 1f))
                }
            }
            MotionEvent.ACTION_UP -> { cardDown = false; if (!dragging) l.onControlToggle() }
        }
    }

    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val oval = android.graphics.RectF()

    /**
     * The flashlight card, like iOS 18: the lamp at the bottom throws a soft white cone upwards that ends
     * in a curved line. Brightness makes the cone longer and brighter, the beam makes the curve wider.
     */
    private fun drawControl(c: Canvas, w: Float, h: Float) {
        val on = hasTorch && control >= 0.04f
        val cx = w / 2
        val y0 = h - 42 * dp
        val reach = y0 - 30 * dp
        // off: a faint outline where the light would fall
        val k = if (on) 0.3f + 0.7f * control else 0.55f
        val y1 = y0 - reach * k
        val top = 9 * dp
        val rx = 28 * dp + (w * 0.36f - 28 * dp) * beam
        val ry = rx * 0.16f
        path.reset()
        path.moveTo(cx - top, y0); path.lineTo(cx + top, y0)
        path.lineTo(cx + rx, y1); path.lineTo(cx - rx, y1); path.close()
        if (on) {
            beamPaint.shader = android.graphics.LinearGradient(0f, y0, 0f, y1 - ry,
                Color.argb((120 + 120 * control).toInt(), 255, 255, 255), Color.argb((25 + 45 * control).toInt(), 255, 255, 255),
                Shader.TileMode.CLAMP)
            c.drawPath(path, beamPaint)
            oval.set(cx - rx, y1 - ry, cx + rx, y1 + ry)
            c.drawOval(oval, beamPaint)
            beamPaint.shader = null
        }
        // the curved line at the end of the beam
        oval.set(cx - rx, y1 - ry, cx + rx, y1 + ry)
        rimPaint.strokeWidth = 2.5f * dp
        rimPaint.color = if (on) Color.WHITE else 0x40FFFFFF
        c.drawArc(oval, 180f, 180f, false, rimPaint)
        // lamp at the bottom, head up into the cone, lit or grey; drawn last, so path can be reused
        white.alpha = if (on) 255 else 110
        torch(c, cx, h - 26 * dp, 11 * dp)
        white.alpha = 255
        if (!hasTorch) c.drawText("NO FLASH", cx - small.measureText("NO FLASH") / 2, 22 * dp, small)
    }

    /** Small flashlight for the compact pill. */
    private fun torch(c: Canvas, x: Float, y: Float, s: Float) {
        c.drawRoundRect(x - s * 0.35f, y - s * 0.2f, x + s * 0.35f, y + s, s * 0.15f, s * 0.15f, white)
        path.reset()
        path.moveTo(x - s * 0.7f, y - s); path.lineTo(x + s * 0.7f, y - s)
        path.lineTo(x + s * 0.35f, y - s * 0.3f); path.lineTo(x - s * 0.35f, y - s * 0.3f); path.close()
        c.drawPath(path, white)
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
        /** Hold time that opens the flashlight; iOS feels about this quick. */
        const val HOLD_MS = 280L
        const val RED = 0xFFD71921.toInt()
        const val GREEN = 0xFF30D158.toInt()
        const val PURPLE = 0xFF7D6BFF.toInt()
        private const val CHIP = 0xFF1C1C1C.toInt()
    }
}
