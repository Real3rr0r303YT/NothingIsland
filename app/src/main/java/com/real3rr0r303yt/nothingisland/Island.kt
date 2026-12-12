package com.real3rr0r303yt.nothingisland

import android.graphics.Bitmap
import java.util.Locale

/** What the island shows. Higher [rank] wins when several are active. */
enum class Mode(val rank: Int) { IDLE(0), MEDIA(1), RECORD(2), CHARGE(3), BLUETOOTH(4), VOLUME(5), ALERT(6) }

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

/** [battery] is -1 until the headset reports it. */
data class Headset(val name: String, val battery: Int = -1)

/** Pure logic, unit-tested without a device. */
object Island {
    /** Short events beat recording, recording beats media, media beats idle. */
    fun pick(active: Set<Mode>): Mode = active.maxByOrNull { it.rank } ?: Mode.IDLE

    /** 83000 ms -> "1:23". */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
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
