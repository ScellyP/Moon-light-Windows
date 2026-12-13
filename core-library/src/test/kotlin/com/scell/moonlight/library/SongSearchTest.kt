package com.scell.moonlight.library

import com.scell.moonlight.model.Track
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SongSearchTest {
    private val sampleTracks = listOf(
        Track("1", "", "Songs/cafe.mp3", "Café Lights", "Aurora; Guest", "Neon", 190.0, listOf("Chill"), genre = "Synthwave"),
        Track("2", "", "Songs/moon.mp3", "Moonbeam", "Sol", "Sky", 210.0, listOf("Night"), genre = "Ambient"),
    )

    @Test
    fun supportsAccentsTyposHighlightsAndRecents() {
        val index = SongSearch.index(sampleTracks)
        val playlists = listOf(SongSearch.PlaylistRow("Chill", "Chill", 1, "1"))

        val accentRes = SongSearch.search("cafe", index, playlists)
        assertEquals("Café Lights", accentRes.songs.first().track.title)

        val typoRes = SongSearch.search("moombeem", index, playlists)
        assertEquals("Moonbeam", typoRes.songs.first().track.title)

        val runs = SongSearch.highlight("Café Lights", listOf("cafe"))
        assertTrue(runs.any { it.second && it.first == "Café" })

        val recents = SongSearch.addRecent(listOf("old1", "Moon", "old2"), "moon", max = 3)
        assertEquals(listOf("moon", "old1", "old2"), recents)
    }
}
