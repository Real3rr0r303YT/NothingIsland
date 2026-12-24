package com.real3rr0r303yt.nothingisland

import android.graphics.Bitmap
import java.util.Locale
import kotlin.math.roundToInt

/** What the island shows. Higher [rank] wins when several are active. */
/** LIVE is a running timer or call, CALL is one that rings. */
/** MIC is an app recording with the microphone (voice memo), RINGER the ring / silent switch. */
enum class Mode(val rank: Int) { IDLE(0), MEDIA(1), TORCH(2), LIVE(3), MIC(4), RECORD(4), CHARGE(5), BLUETOOTH(6), VOLUME(7), RINGER(7), FOCUS(7), BATTERY(7), UNLOCK(8), ALERT(9), CALL(10), CONTROL(11) }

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
    /** Do Not Disturb is on for every filter stricter than "all" (1); 0 is unknown. */
    fun focusOn(filter: Int) = filter > 1

    /** Short events beat recording, recording beats media, media beats idle. */
    /** States that stay on screen; two of them at once split the island into a pill and a bubble. */
    private val lasting = setOf(Mode.MEDIA, Mode.TORCH, Mode.LIVE, Mode.MIC, Mode.RECORD)

    /** The highest state wins; a tap on the bubble ([favor]) brings a lasting state to the front. */
    fun pick(active: Set<Mode>, favor: Mode? = null): Mode {
        val top = active.maxByOrNull { it.rank } ?: return Mode.IDLE
        return if (favor != null && favor in active && top in lasting) favor else top
    }

    /** The lasting state shown in the bubble next to [main], or null when there is none. */
    fun second(active: Set<Mode>, main: Mode): Mode? =
        if (main !in lasting) null else active.filter { it in lasting && it != main }.maxByOrNull { it.rank }

    /** A recorder the user started (voice memo, video), not the assistant's hotword or a muted background app. */
    fun isUserRecording(source: Int, silenced: Boolean): Boolean =
        !silenced && source in setOf(0, 1, 5, 9, 10) // DEFAULT, MIC, CAMCORDER, UNPROCESSED, VOICE_PERFORMANCE

    /** Publishers and games whose apps do not declare the game category. */
    private val gamePrefixes = listOf(
        "com.supercell.", "com.roblox.", "com.mojang.", "com.tencent.ig", "com.pubg.", "com.activision.",
        "com.miHoYo.", "com.HoYoverse.", "com.epicgames.", "com.innersloth.", "com.king.", "com.dts.freefire",
        "com.garena.", "com.ea.", "com.gameloft.", "com.kiloo.", "com.outfit7.", "com.mobile.legends",
        "com.riotgames.", "com.netease.", "com.nianticlabs.", "com.ketchapp.", "com.rovio.", "com.playrix.",
    )

    fun isGamePackage(pkg: String): Boolean = gamePrefixes.any { pkg.startsWith(it, ignoreCase = true) }

    /** Native libraries of game engines (Unity, Unreal, Godot, Cocos, Roblox, Supercell's engine). */
    private val engineLibs = setOf(
        "libunity.so", "libil2cpp.so", "libue4.so", "libunreal.so", "libgodot_android.so",
        "libcocos2dcpp.so", "libcocos2djs.so", "libroblox.so", "libg.so", "libgdx.so", "libgame.so",
    )

    fun isEngineLib(entry: String): Boolean =
        entry.startsWith("lib/") && entry.substringAfterLast('/').lowercase() in engineLibs

    /** Android's own pop-ups go off only while the island really shows notifications in their place. */
    fun hidePopups(enabled: Boolean, alerts: Boolean, wanted: Boolean, shown: Boolean, hidden: Boolean) =
        enabled && alerts && wanted && shown && !hidden

    /** Gaming mode: steps aside for a game or a phone on its side (games, videos); a ringing call still shows. */
    fun stepsAside(enabled: Boolean, mode: Mode, gaming: Boolean, sideways: Boolean) =
        enabled && mode != Mode.CALL && (gaming || sideways)

    /** Android can't say which biometric unlocked the phone, so the face animation only plays without fingerprints. */
    fun faceUnlock(hasFace: Boolean, hasFingerprint: Boolean) = hasFace && !hasFingerprint

    /** 0..1 to a torch strength 1..[max]; 0 means off (the first few percent of the arc). */
    fun torchLevel(v: Float, max: Int): Int = if (v < 0.04f) 0 else (v * max).roundToInt().coerceIn(1, max.coerceAtLeast(1))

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
