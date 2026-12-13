package com.scell.moonlight.library

import com.scell.moonlight.model.Track
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SongMemoryTest {
    @TempDir
    lateinit var root: File

    @Test
    fun readsAndroidFavoritesAndWritesCompatibleTsv() {
        File(root, "favorites.txt").writeText(
            "# Moonlight favourites\n" +
                "2026-12-01 10:30\tStarlight\tMuse\tBlack Holes\tRock\t4:00\t/storage/emulated/0/Moonlight/Songs/Starlight.mp3\n",
        )
        File(root, "recents.txt").writeText(
            "2026-12-02 20:00\t2AM\tChill\t\tChill\t3:15\t/storage/emulated/0/Novel/Audio/Chill/2AM.mp3\n",
        )

        val mem = SongMemory(root)
        assertTrue(mem.load())
        assertEquals(listOf("Songs/Starlight.mp3"), mem.likedRefs.value)
        assertEquals(listOf("Audio/Chill/2AM.mp3"), mem.recentRefs.value)
        assertTrue(mem.isLikedRef("Songs/Starlight.mp3"))

        val track2 = Track(
            id = File(root, "Songs/New.mp3").absolutePath,
            uri = "",
            ref = "Songs/New.mp3",
            title = "New Song",
            artist = "Artist",
            durationSec = 125.0,
        )
        assertTrue(mem.toggleLike(track2))
        mem.recordPlayed(track2)

        assertEquals(listOf("Songs/Starlight.mp3", "Songs/New.mp3"), mem.likedRefs.value)
        assertEquals(listOf("Songs/New.mp3", "Audio/Chill/2AM.mp3"), mem.recentRefs.value)

        val favText = File(root, "favorites.txt").readText()
        assertTrue(favText.contains("/storage/emulated/0/Moonlight/Songs/New.mp3"))
        assertFalse(favText.contains("C:\\"))
    }
}
