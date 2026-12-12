package com.real3rr0r303yt.nothingisland

import org.junit.Assert.assertEquals
import org.junit.Test

class IslandTest {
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
}
