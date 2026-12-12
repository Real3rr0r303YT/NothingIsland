package com.real3rr0r303yt.nothingisland

import java.util.Locale

/** What the island shows. Higher [rank] wins when several are active. */
enum class Mode(val rank: Int) { IDLE(0), MEDIA(1), CHARGE(2), VOLUME(3), ALERT(4) }

data class Media(val title: String, val artist: String, val playing: Boolean, val position: Long, val duration: Long)

data class Alert(val app: String, val title: String, val text: String)

/** Pure logic, unit-tested without a device. */
object Island {
    /** Short events (alert, volume, charge) beat media; media beats idle. */
    fun pick(active: Set<Mode>): Mode = active.maxByOrNull { it.rank } ?: Mode.IDLE

    /** 83000 ms -> "1:23". */
    fun clock(ms: Long): String {
        val s = ms.coerceAtLeast(0) / 1000
        return String.format(Locale.ROOT, "%d:%02d", s / 60, s % 60)
    }

    /** Lit dots for [level] of [max] on a row of [count]; at least one when level > 0. */
    fun dots(level: Int, max: Int, count: Int): Int {
        if (max <= 0 || level <= 0 || count <= 0) return 0
        return ((level.toLong() * count + max - 1) / max).toInt().coerceIn(1, count)
    }

    /** Linear interpolation for the morph animation. */
    fun lerp(from: Int, to: Int, f: Float): Int = (from + (to - from) * f).toInt()
}
