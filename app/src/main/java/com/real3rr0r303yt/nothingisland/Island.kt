package com.real3rr0r303yt.nothingisland

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.roundToInt

/** What the island shows. Higher [rank] wins when several are active. */
/** LIVE is a running timer or call, CALL is one that rings. */
enum class Mode(val rank: Int) { IDLE(0), MEDIA(1), LIVE(2), RECORD(3), CHARGE(4), BLUETOOTH(5), VOLUME(6), UNLOCK(7), ALERT(8), CALL(9), CONTROL(10) }

/** [controllable] is false when audio plays without a media session (e.g. TikTok); then only media keys work. */
data class Media(
    val title: String,
    val artist: String,
    val playing: Boolean,
    val position: Long,
    val duration: Long,
    val art: Bitmap? = null,
    val controllable: Boolean = true,
)

data class Alert(val app: String, val title: String, val text: String, val avatar: Bitmap? = null, val appIcon: Bitmap? = null)

/** A notification button; [tone] is 1 for accept (green), -1 for decline (red), 0 neutral. */
data class Choice(val label: String, val tone: Int = 0, val intent: android.app.PendingIntent? = null)

/** A call, timer, stopwatch or alarm. [base] is the chronometer's epoch time, 0 if it has none ([fixed] is shown then). */
data class Live(
    val key: String,
    val isCall: Boolean,
    val title: String,
    val text: String,
    val base: Long = 0,
    val countDown: Boolean = false,
    val fixed: String = "",
    val avatar: Bitmap? = null,
    val choices: List<Choice> = emptyList(),
    val open: android.app.PendingIntent? = null,
)

/** [battery] is -1 until the headset reports it. */
data class Headset(val name: String, val battery: Int = -1)

/** Pure logic, unit-tested without a device. */
object Island {
    /** Short events beat recording, recording beats media, media beats idle. */
    fun pick(active: Set<Mode>): Mode = active.maxByOrNull { it.rank } ?: Mode.IDLE

    /**
     * 0..1 along an arc that starts at [start] degrees (0 = right, clockwise) and sweeps [sweep] degrees.
     * A touch in the gap below the arc snaps to the nearer end.
     */
    fun arcValue(dx: Float, dy: Float, start: Float, sweep: Float): Float {
        val deg = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        val a = ((deg - start) % 360f + 360f) % 360f
        if (a <= sweep) return a / sweep
        return if (a > sweep + (360f - sweep) / 2) 0f else 1f
    }

    /** Arc 0..1 to the 0..255 brightness setting; squared so the low end is as fine as the eye is. */
    fun brightnessLevel(v: Float): Int = (v.coerceIn(0f, 1f) * v.coerceIn(0f, 1f) * 254 + 1).roundToInt()

    fun brightnessValue(level: Int): Float = kotlin.math.sqrt(((level - 1).coerceIn(0, 254)) / 254f)

    /** 83000 ms -> "1:23". */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    /** Elapsed time since [base], or time left until it for a countdown. */
    fun liveTime(base: Long, countDown: Boolean, now: Long): String = clock(if (countDown) base - now + 999 else now - base)

    fun isClock(category: String?, pkg: String): Boolean =
        category == "alarm" || category == "stopwatch" || pkg.contains("clock", ignoreCase = true)

    /** "04:59" or "1:02:03" inside any text, else "". */
    fun timeIn(text: CharSequence): String = Regex("\\d{1,3}(:\\d\\d)+").find(text)?.value ?: ""

    /** A clock that offers to resume is standing still. */
    fun isPaused(buttons: List<String>): Boolean =
        buttons.any { b -> listOf("resume", "fortsetzen", "weiter", "start").any { b.contains(it, true) } }

    /** Accept / decline meaning of a notification button, by its label. */
    fun tone(label: String): Int = when {
        listOf("answer", "accept", "annehmen", "abheben").any { label.contains(it, true) } -> 1
        listOf("decline", "reject", "hang up", "ablehnen", "auflegen", "beenden", "dismiss", "stop").any { label.contains(it, true) } -> -1
        else -> 0
    }

    /** Time left as shown on the right of the progress bar: "-1:15". */
    fun remaining(position: Long, duration: Long): String =
        if (duration <= 0) "--:--" else "-" + clock(duration - position.coerceIn(0, duration))

    /** Lit dots for [level] of [max] on a row of [count]; at least one when level > 0. */
    fun dots(level: Int, max: Int, count: Int): Int {
        if (max <= 0 || level <= 0 || count <= 0) return 0
        return ((level.toLong() * count + max - 1) / max).toInt().coerceIn(1, count)
    }

    /** Linear interpolation for the morph animation. */
    fun lerp(from: Int, to: Int, f: Float): Int = (from + (to - from) * f).toInt()

    private val recordWords = listOf("record", "aufnahme", "aufzeichn", "grabación", "enregistr")

    /** True for the ongoing notification a screen recorder shows while it records. */
    fun isScreenRecording(channel: String?, title: String?, ongoing: Boolean): Boolean {
        if (!ongoing) return false
        if (channel?.contains("screen_record", ignoreCase = true) == true) return true
        val t = title ?: return false
        return (t.contains("screen", true) || t.contains("bildschirm", true)) && recordWords.any { t.contains(it, true) }
    }
}
