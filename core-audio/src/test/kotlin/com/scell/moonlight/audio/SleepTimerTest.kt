package com.scell.moonlight.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SleepTimerTest {
    @Test
    fun computesFadeMultiplierAndLabels() {
        var clock = 1_000_000L
        val timer = SleepTimer { clock }
        assertEquals("Off", timer.label())
        assertNull(timer.remainingMs())

        timer.set(15)
        assertEquals("15 min", timer.label())
        assertEquals(1f, timer.fadeMultiplier())

        // 10 seconds before deadline -> 50% fade
        clock += 15 * 60_000L - 10_000L
        assertEquals(0.5f, timer.fadeMultiplier(), 0.01f)

        // Past deadline -> 0
        clock += 15_000L
        assertTrue(timer.remainingMs()!! <= 0L)
        assertEquals(0f, timer.fadeMultiplier())

        timer.set(SleepTimer.END_OF_TRACK)
        assertEquals("End of track", timer.label())
        assertNull(timer.remainingMs())
    }
}
