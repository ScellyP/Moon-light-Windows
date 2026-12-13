package com.scell.moonlight.library

import com.scell.moonlight.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SongSimilarityTest {
    @Test
    fun matchesTitlesIgnoringVideoNoiseAndWordOrder() {
        val tracks = listOf(
            Track("1", "", "Songs/a.mp3", "Midnight City", "M83"),
            Track("2", "", "Songs/b.mp3", "Other Song", "Nobody"),
        )
        val matches = SongSimilarity.find("M83 - Midnight City (Official Video 4K)", tracks)
        assertEquals(1, matches.size)
        assertEquals("Midnight City", matches.first().track.title)
        assertTrue(matches.first().score >= 0.9)
    }
}
