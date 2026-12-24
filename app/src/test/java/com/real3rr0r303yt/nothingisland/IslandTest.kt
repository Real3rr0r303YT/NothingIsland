package com.real3rr0r303yt.nothingisland

import org.junit.Assert.assertEquals
import org.junit.Test

class IslandTest {

    @Test
    fun doNotDisturbIsEveryStricterFilter() {
        assertEquals(false, Island.focusOn(0)) // unknown
        assertEquals(false, Island.focusOn(1)) // all
        assertEquals(true, Island.focusOn(2)) // priority only
        assertEquals(true, Island.focusOn(3)) // none
        assertEquals(true, Island.focusOn(4)) // alarms only
    }

    @Test
    fun spotsGamesThatHideIt() {
        assertEquals(true, Island.isGamePackage("com.supercell.brawlstars"))
        assertEquals(true, Island.isGamePackage("com.roblox.client"))
        assertEquals(false, Island.isGamePackage("com.spotify.music"))
        assertEquals(true, Island.isEngineLib("lib/arm64-v8a/libunity.so"))
        assertEquals(true, Island.isEngineLib("lib/arm64-v8a/libroblox.so"))
        assertEquals(false, Island.isEngineLib("assets/libunity.so"))
        assertEquals(false, Island.isEngineLib("lib/arm64-v8a/libspotify.so"))
    }

    @Test
    fun twoLastingStatesSplitTheIsland() {
        val both = setOf(Mode.MEDIA, Mode.LIVE)
        assertEquals(Mode.LIVE, Island.pick(both))
        assertEquals(Mode.MEDIA, Island.second(both, Mode.LIVE))
        assertEquals(Mode.MEDIA, Island.pick(both, favor = Mode.MEDIA))
        assertEquals(Mode.LIVE, Island.second(both, Mode.MEDIA))
        // a flash (volume) always wins and hides the bubble
        assertEquals(Mode.VOLUME, Island.pick(both + Mode.VOLUME, favor = Mode.MEDIA))
        assertEquals(null, Island.second(both + Mode.VOLUME, Mode.VOLUME))
        assertEquals(null, Island.second(setOf(Mode.MEDIA), Mode.MEDIA))
    }

    @Test
    fun onlyRealRecordingsShowTheMic() {
        assertEquals(true, Island.isUserRecording(1, silenced = false))
        assertEquals(false, Island.isUserRecording(1, silenced = true))
        assertEquals(false, Island.isUserRecording(1999, silenced = false)) // hotword
        assertEquals(false, Island.isUserRecording(7, silenced = false)) // voice call
    }

    @Test
    fun faceIdOnlyWithoutFingerprint() {
        assertEquals(true, Island.faceUnlock(hasFace = true, hasFingerprint = false))
        assertEquals(false, Island.faceUnlock(hasFace = true, hasFingerprint = true))
        assertEquals(false, Island.faceUnlock(hasFace = false, hasFingerprint = false))
    }

    @Test
    fun androidPopupsGoOffOnlyWhileTheIslandShowsNotifications() {
        assertEquals(true, Island.hidePopups(enabled = true, alerts = true, wanted = true, shown = true, hidden = false))
        assertEquals(false, Island.hidePopups(enabled = true, alerts = true, wanted = false, shown = true, hidden = false))
        assertEquals(false, Island.hidePopups(enabled = true, alerts = false, wanted = true, shown = true, hidden = false))
        assertEquals(false, Island.hidePopups(enabled = true, alerts = true, wanted = true, shown = false, hidden = false))
        // a game hides the island: Android's pop-ups come back meanwhile
        assertEquals(false, Island.hidePopups(enabled = true, alerts = true, wanted = true, shown = true, hidden = true))
    }

    @Test
    fun stepsAsideForGamesAndAPhoneOnItsSide() {
        assertEquals(true, Island.stepsAside(enabled = true, mode = Mode.MEDIA, gaming = true, sideways = false))
        assertEquals(true, Island.stepsAside(enabled = true, mode = Mode.MEDIA, gaming = false, sideways = true))
        assertEquals(false, Island.stepsAside(enabled = true, mode = Mode.MEDIA, gaming = false, sideways = false))
        assertEquals(false, Island.stepsAside(enabled = true, mode = Mode.CALL, gaming = true, sideways = true))
        assertEquals(false, Island.stepsAside(enabled = false, mode = Mode.MEDIA, gaming = true, sideways = true))
    }

    @Test
    fun torchFollowsTheArc() {
        assertEquals(0, Island.torchLevel(0f, 5))
        assertEquals(1, Island.torchLevel(0.1f, 5))
        assertEquals(3, Island.torchLevel(0.5f, 5))
        assertEquals(5, Island.torchLevel(1f, 5))
        // Phones without strength levels: any position above the off zone is simply on.
        assertEquals(1, Island.torchLevel(0.3f, 1))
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
