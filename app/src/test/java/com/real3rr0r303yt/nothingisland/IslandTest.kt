package com.real3rr0r303yt.nothingisland

import org.junit.Assert.assertEquals
import org.junit.Test

class IslandTest {

    @Test
    fun torchFollowsTheArc() {
        assertEquals(0, Island.torchLevel(0f, 5))
        assertEquals(1, Island.torchLevel(0.1f, 5))
        assertEquals(3, Island.torchLevel(0.5f, 5))
        assertEquals(5, Island.torchLevel(1f, 5))
        // Phones without strength levels: any position above the off zone is simply on.
        assertEquals(1, Island.torchLevel(0.3f, 1))
    }

    @Test
    fun arcFollowsTheThumb() {
        val eps = 0.01f
        // Arc from lower left (150°) over the top to lower right (30°).
        assertEquals(0f, Island.arcValue(-0.866f, 0.5f, 150f, 240f), eps)
        assertEquals(0.5f, Island.arcValue(0f, -1f, 150f, 240f), eps)
        assertEquals(1f, Island.arcValue(0.866f, 0.5f, 150f, 240f), eps)
        // Straight down is in the gap: left half snaps to 0, right half to 1.
        assertEquals(0f, Island.arcValue(-0.1f, 1f, 150f, 240f), eps)
        assertEquals(1f, Island.arcValue(0.1f, 1f, 150f, 240f), eps)
    }
    @Test fun liveClockAndButtons() {
        assertEquals("0:30", Island.liveTime(base = 30_000, countDown = true, now = 0))
        assertEquals("1:05", Island.liveTime(base = 0, countDown = false, now = 65_000))
        assertEquals(1, Island.tone("Annehmen"))
        assertEquals(-1, Island.tone("Hang up"))
        assertEquals(0, Island.tone("+1 min"))
        assertEquals(Mode.CALL, Island.pick(setOf(Mode.ALERT, Mode.CALL, Mode.LIVE)))
    }

    @Test fun readsClockText() {
        assertEquals("04:59", Island.timeIn("Timer 04:59 left"))
        assertEquals("1:02:03", Island.timeIn("1:02:03"))
        assertEquals("", Island.timeIn("Uhr"))
        assertEquals(true, Island.isPaused(listOf("Fortsetzen", "Löschen")))
        assertEquals(false, Island.isPaused(listOf("Anhalten", "1 Min. hinzufügen")))
    }

    @Test fun pickPrefersHighestRank() {
        assertEquals(Mode.IDLE, Island.pick(emptySet()))
        assertEquals(Mode.MEDIA, Island.pick(setOf(Mode.MEDIA)))
        assertEquals(Mode.ALERT, Island.pick(setOf(Mode.MEDIA, Mode.ALERT, Mode.VOLUME)))
        assertEquals(Mode.VOLUME, Island.pick(setOf(Mode.CHARGE, Mode.VOLUME)))
    }

    @Test fun clockFormats() {
        assertEquals("0:00", Island.clock(-5))
        assertEquals("1:23", Island.clock(83_000))
        assertEquals("61:01", Island.clock(3_661_000))
    }

    @Test fun dotsRoundUpAndClamp() {
        assertEquals(0, Island.dots(0, 15, 16))
        assertEquals(2, Island.dots(1, 15, 16)) // 16/15 rounds up
        assertEquals(1, Island.dots(1, 100, 16))
        assertEquals(16, Island.dots(15, 15, 16))
        assertEquals(8, Island.dots(50, 100, 16))
        assertEquals(0, Island.dots(5, 0, 16))
    }

    @Test fun lerpMovesBetween() {
        assertEquals(100, Island.lerp(100, 300, 0f))
        assertEquals(200, Island.lerp(100, 300, 0.5f))
        assertEquals(300, Island.lerp(100, 300, 1f))
    }

    @Test fun recordingAndHeadsetBeatMedia() {
        assertEquals(Mode.RECORD, Island.pick(setOf(Mode.MEDIA, Mode.RECORD)))
        assertEquals(Mode.BLUETOOTH, Island.pick(setOf(Mode.MEDIA, Mode.RECORD, Mode.BLUETOOTH)))
    }

    @Test fun remainingTime() {
        assertEquals("-1:15", Island.remaining(29_000, 104_000))
        assertEquals("-0:00", Island.remaining(200_000, 104_000))
        assertEquals("--:--", Island.remaining(0, 0))
    }

    @Test fun detectsScreenRecorderNotification() {
        assertEquals(true, Island.isScreenRecording("screen_record", null, true))
        assertEquals(true, Island.isScreenRecording("x", "Bildschirmaufnahme läuft", true))
        assertEquals(true, Island.isScreenRecording(null, "Recording screen", true))
        assertEquals(false, Island.isScreenRecording("screen_record", "Recording screen", false))
        assertEquals(false, Island.isScreenRecording("chat", "New message", true))
    }
}
