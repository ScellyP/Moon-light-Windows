package com.scell.moonlight.audio

import java.util.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlayQueueTest {
    @Test
    fun shufflePlaysEachSongOncePerRoundAndNeverRepeatsLastAcrossRepeatAll() {
        val q = PlayQueue(Random(42))
        val ids = listOf("a", "b", "c", "d")
        q.setShuffle(true, null)
        q.cycleRepeat() // OFF -> ALL
        q.buildFrom(ids, "b")

        val round1 = mutableListOf<String>()
        round1.add(q.current!!)
        q.noteStarted(q.current!!)
        repeat(3) {
            val next = q.advance()!!
            round1.add(next)
            q.noteStarted(next)
        }
        assertEquals(ids.toSet(), round1.toSet())
        assertEquals(4, round1.size)

        val firstOfRound2 = q.advance()!!
        assertNotEquals(round1.last(), firstOfRound2)
    }

    @Test
    fun moveAddNextRemoveAndSnapshotRestorePreserveCurrentSong() {
        val q = PlayQueue(Random(1))
        q.buildFrom(listOf("1", "2", "3", "4"), "2")
        assertEquals("2", q.current)

        assertTrue(q.addNext("4"))
        assertEquals(listOf("1", "2", "4", "3"), q.order)
        assertEquals("2", q.current)

        assertTrue(q.move(3, 0)) // move "3" to front -> current "2" shifts right
        assertEquals("2", q.current)

        assertFalse(q.remove("2")) // cannot remove current song
        assertTrue(q.remove("1"))

        val snap = q.snapshot()
        val restored = PlayQueue(Random(1))
        restored.restore(snap, valid = setOf("2", "3", "4"), currentId = "2")
        assertEquals("2", restored.current)
        assertEquals(q.order, restored.order)

        q.buildFrom(listOf("1"), "1")
        assertNull(q.advance()) // Repeat OFF at end
    }
}
