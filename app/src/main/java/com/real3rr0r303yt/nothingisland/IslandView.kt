package com.real3rr0r303yt.nothingisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/** The black pill. Fills its overlay window; the service animates the window size. */
class IslandView(context: Context) : View(context) {

    interface Listener {
        fun onTap()
        fun onLongPress()
        fun onPrev()
        fun onPlayPause()
        fun onNext()
    }

    var listener: Listener? = null
    var mode = Mode.IDLE
    var expanded = false
    var media: Media? = null
    var alert: Alert? = null
    var volume = 0
    var volumeMax = 1
    var battery = 0
    /** 0..1, fades content in while the pill morphs. */
    var contentAlpha = 1f
    /** Free-running phase for the red dot and equalizer. */
    var pulse = 0f

    private val dm = resources.displayMetrics
    private val dp = dm.density
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x2EFFFFFF; style = Paint.Style.STROKE; strokeWidth = dp
    }
    private val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = RED }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dim = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x40FFFFFF }
    private val big = text(15f, true, Color.WHITE)
    private val body = text(12f, false, 0xCCFFFFFF.toInt())
    private val small = text(10f, false, 0x99FFFFFF.toInt())

    private val prevRect = RectF()
    private val playRect = RectF()
    private val nextRect = RectF()
    private val path = Path()

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            val l = listener ?: return true
            if (mode == Mode.MEDIA && expanded) {
                when {
                    prevRect.contains(e.x, e.y) -> { l.onPrev(); return true }
                    playRect.contains(e.x, e.y) -> { l.onPlayPause(); return true }
                    nextRect.contains(e.x, e.y) -> { l.onNext(); return true }
                }
            }
            l.onTap()
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            listener?.onLongPress()
        }
    })

    private fun text(sp: Float, bold: Boolean, color: Int) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, dm)
        typeface = Typeface.create(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = gestures.onTouchEvent(event) || true

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = min(h / 2f, 30 * dp)
        canvas.drawRoundRect(0f, 0f, w, h, r, r, bg)
        canvas.drawRoundRect(dp / 2, dp / 2, w - dp / 2, h - dp / 2, r, r, outline)
        if (contentAlpha <= 0.02f) return

        canvas.saveLayerAlpha(0f, 0f, w, h, (contentAlpha * 255).toInt())
        when (mode) {
            Mode.ALERT -> alert?.let { drawAlert(canvas, it, w, h) }
            Mode.VOLUME -> drawLevel(canvas, "VOL", volume, volumeMax, w, h)
            Mode.CHARGE -> drawLevel(canvas, "$battery%", battery, 100, w, h)
            Mode.MEDIA -> media?.let { if (expanded) drawMediaFull(canvas, it, w, h) else drawMediaMini(canvas, w, h) }
            Mode.IDLE -> Unit
        }
        canvas.restore()
    }

    private fun drawLevel(c: Canvas, label: String, level: Int, max: Int, w: Float, h: Float) {
        val pad = h / 2
        c.drawCircle(pad, h / 2, h * 0.12f, red)
        c.drawText(label, pad + h * 0.35f, baseline(body, h / 2), body)
        val count = 16
        val lit = Island.dots(level, max, count)
        val radius = h * 0.075f
        val step = radius * 3f
        var x = w - pad - step * (count - 1)
        for (i in 0 until count) {
            c.drawCircle(x, h / 2, radius, if (i < lit) white else dim)
            x += step
        }
    }

    private fun drawMediaMini(c: Canvas, w: Float, h: Float) {
        val pad = h / 2
        val s = 0.8f + 0.2f * sin(pulse * 6.283f)
        c.drawCircle(pad, h / 2, h * 0.16f * s, red)
        // four bouncing bars on the right
        val bw = h * 0.08f
        for (i in 0 until 4) {
            val amp = 0.25f + 0.2f * (1 + sin(pulse * 6.283f * 2 + i * 1.3f))
            val bh = h * amp
            val x = w - pad - (3 - i) * bw * 2f
            c.drawRoundRect(x - bw / 2, h / 2 - bh / 2, x + bw / 2, h / 2 + bh / 2, bw, bw, white)
        }
    }

    private fun drawMediaFull(c: Canvas, m: Media, w: Float, h: Float) {
        val pad = 22 * dp
        val avail = w - pad * 2 - 18 * dp
        c.drawCircle(pad + 4 * dp, pad + 2 * dp, 4 * dp, red)
        c.drawText(ellipsize(m.title, big, avail), pad + 18 * dp, pad + 8 * dp, big)
        c.drawText(ellipsize(m.artist, body, avail), pad + 18 * dp, pad + 28 * dp, body)

        // progress
        val py = pad + 52 * dp
        val frac = if (m.duration > 0) (m.position.toFloat() / m.duration).coerceIn(0f, 1f) else 0f
        c.drawRoundRect(pad, py - dp, w - pad, py + dp, dp, dp, dim)
        c.drawRoundRect(pad, py - dp, pad + (w - 2 * pad) * frac, py + dp, dp, dp, white)
        c.drawText(Island.clock(m.position), pad, py + 16 * dp, small)
        val end = Island.clock(m.duration)
        c.drawText(end, w - pad - small.measureText(end), py + 16 * dp, small)

        // controls
        val cy = h - pad - 8 * dp
        val size = 22 * dp
        val cx = w / 2
        val gap = 70 * dp
        prevRect.set(cx - gap - size, cy - size, cx - gap + size, cy + size)
        playRect.set(cx - size, cy - size, cx + size, cy + size)
        nextRect.set(cx + gap - size, cy - size, cx + gap + size, cy + size)
        drawSkip(c, cx - gap, cy, forward = false)
        c.drawCircle(cx, cy, 18 * dp, white)
        if (m.playing) {
            c.drawRect(cx - 6 * dp, cy - 7 * dp, cx - 2 * dp, cy + 7 * dp, bg)
            c.drawRect(cx + 2 * dp, cy - 7 * dp, cx + 6 * dp, cy + 7 * dp, bg)
        } else {
            triangle(c, cx - 4 * dp, cy, 11 * dp, forward = true, paint = bg)
        }
        drawSkip(c, cx + gap, cy, forward = true)
    }

    private fun drawSkip(c: Canvas, x: Float, y: Float, forward: Boolean) {
        val s = 8 * dp
        val dir = if (forward) 1 else -1
        triangle(c, x - dir * s * 0.6f, y, s, forward, white)
        c.drawRect(
            min(x + dir * s * 0.5f, x + dir * s * 0.75f), y - s * 0.7f,
            maxOf(x + dir * s * 0.5f, x + dir * s * 0.75f), y + s * 0.7f, white,
        )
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

    private fun drawAlert(c: Canvas, a: Alert, w: Float, h: Float) {
        val pad = 20 * dp
        val left = pad + 16 * dp
        val avail = w - left - pad
        c.drawCircle(pad + 3 * dp, h / 2, 4 * dp, red)
        c.drawText(ellipsize(a.app.uppercase(), small, avail), left, pad + 2 * dp, small)
        c.drawText(ellipsize(a.title, big, avail), left, pad + 22 * dp, big)
        c.drawText(ellipsize(a.text, body, avail), left, pad + 40 * dp, body)
    }

    private fun ellipsize(s: String, p: TextPaint, avail: Float): String =
        TextUtils.ellipsize(s, p, avail.coerceAtLeast(0f), TextUtils.TruncateAt.END).toString()

    private fun baseline(p: Paint, centerY: Float) = centerY - (p.descent() + p.ascent()) / 2

    companion object {
        const val RED = 0xFFD71921.toInt()
    }
}
